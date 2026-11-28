package com.joester.subjectfocus

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.view.transform.CoordinateTransform
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.camera.view.transform.ImageProxyTransformFactory
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

private const val TAG = "SubjectFocusCamera"

class MainActivity : ComponentActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var statusText: TextView
    private lateinit var recordButton: Button
    private lateinit var switchButton: Button
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var detector: FaceDetector

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null

    private var usingFrontCamera = false
    private var isRecording = false
    private var isStoppingRecording = false
    private var restartCameraOnStart = false
    private var lastFocusTime = 0L
    private var lastTrackingId: Int? = null
    private var lastFocusX = Float.NaN
    private var lastFocusY = Float.NaN

    private val analysisBusy = AtomicBoolean(false)

    // Both transforms use crop rectangles and rotation, so ML Kit's rotated
    // face coordinates can be mapped into PreviewView's actual cropped view.
    private val imageTransformFactory = ImageProxyTransformFactory().apply {
        setUsingCropRect(true)
        setUsingRotationDegrees(true)
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (grants[Manifest.permission.CAMERA] == true) {
                if (grants[Manifest.permission.RECORD_AUDIO] != true) {
                    Toast.makeText(
                        this,
                        "Microphone permission denied; video will record without audio.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                startCamera()
            } else {
                statusText.text = "Camera permission is required."
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraExecutor = Executors.newSingleThreadExecutor()

        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .enableTracking()
            .build()
        detector = FaceDetection.getClient(options)

        buildInterface()
        requestPermissionsIfNeeded()
    }

    override fun onStart() {
        super.onStart()
        if (restartCameraOnStart &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            restartCameraOnStart = false
            startCamera()
        }
    }

    override fun onStop() {
        // Finalize an active recording before releasing the camera use cases.
        if (recording != null) stopRecording()
        cameraProvider?.unbindAll()
        camera = null
        imageAnalysis = null
        videoCapture = null
        restartCameraOnStart = true
        super.onStop()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun buildInterface() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF101114.toInt())
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        val heading = TextView(this).apply {
            text = "SUBJECT FOCUS"
            textSize = 22f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER_VERTICAL
            letterSpacing = 0.12f
        }
        root.addView(heading, LinearLayout.LayoutParams(-1, dp(48)))

        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        root.addView(previewView, LinearLayout.LayoutParams(-1, 0, 1f))

        statusText = TextView(this).apply {
            text = "Starting camera..."
            textSize = 15f
            setTextColor(0xFFD8FF55.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(10), dp(4), dp(10))
        }
        root.addView(statusText, LinearLayout.LayoutParams(-1, dp(54)))

        switchButton = Button(this).apply {
            text = "SWITCH FRONT / REAR"
            setOnClickListener {
                if (recording != null || isStoppingRecording) {
                    Toast.makeText(
                        this@MainActivity,
                        "Stop recording and wait for saving to finish before switching cameras.",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    usingFrontCamera = !usingFrontCamera
                    startCamera()
                }
            }
        }
        root.addView(
            switchButton,
            LinearLayout.LayoutParams(-1, dp(48)).apply {
                bottomMargin = dp(8)
            }
        )

        recordButton = Button(this).apply {
            text = "START RECORDING"
            setOnClickListener {
                if (recording != null && isRecording && !isStoppingRecording) {
                    stopRecording()
                } else if (recording == null && !isStoppingRecording) {
                    startRecording()
                }
            }
        }
        root.addView(recordButton, LinearLayout.LayoutParams(-1, dp(54)))

        setContentView(root)
    }

    private fun requestPermissionsIfNeeded() {
        val needed = listOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            startCamera()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun startCamera() {
        if (isFinishing || isDestroyed) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            statusText.text = "Camera permission is required."
            return
        }

        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (isFinishing || isDestroyed) return@addListener

            try {
                val provider = future.get()
                cameraProvider = provider

                val selector = if (usingFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }

                if (!provider.hasCamera(selector)) {
                    statusText.text = "Selected camera is unavailable."
                    return@addListener
                }

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                val recorder = Recorder.Builder()
                    .setQualitySelector(
                        QualitySelector.from(
                            Quality.FHD,
                            FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                        )
                    )
                    .build()
                val newVideoCapture = VideoCapture.withOutput(recorder)

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetResolution(Size(640, 480))
                    .build()

                analysis.setAnalyzer(cameraExecutor) { proxy ->
                    analyzeFrame(proxy)
                }

                provider.unbindAll()
                camera = provider.bindToLifecycle(
                    this,
                    selector,
                    preview,
                    newVideoCapture,
                    analysis
                )
                videoCapture = newVideoCapture
                imageAnalysis = analysis
                resetSubjectTracking()

                if (recording == null) {
                    statusText.text = "Looking for your face..."
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unable to bind camera use cases", e)
                statusText.text = "Camera error: ${e.localizedMessage ?: "Unknown error"}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyzeFrame(proxy: ImageProxy) {
        if (!analysisBusy.compareAndSet(false, true)) {
            proxy.close()
            return
        }

        try {
            val mediaImage = proxy.image
            if (mediaImage == null) {
                proxy.close()
                analysisBusy.set(false)
                return
            }

            val sourceTransform = imageTransformFactory.getOutputTransform(proxy)
            val inputImage = InputImage.fromMediaImage(
                mediaImage,
                proxy.imageInfo.rotationDegrees
            )

            detector.process(inputImage)
                .addOnSuccessListener(ContextCompat.getMainExecutor(this)) { faces ->
                    handleFaces(faces, sourceTransform)
                }
                .addOnFailureListener(ContextCompat.getMainExecutor(this)) { error ->
                    Log.e(TAG, "ML Kit face detection failed", error)
                    if (!isRecording && !isStoppingRecording) {
                        statusText.text = "Face detection unavailable"
                    }
                }
                .addOnCompleteListener {
                    proxy.close()
                    analysisBusy.set(false)
                }
        } catch (e: Exception) {
            Log.e(TAG, "Image analysis failed", e)
            proxy.close()
            analysisBusy.set(false)
        }
    }

    private fun handleFaces(
        faces: List<Face>,
        sourceTransform: androidx.camera.view.transform.OutputTransform
    ) {
        if (isDestroyed || isFinishing) return

        if (faces.isEmpty()) {
            resetSubjectTracking()
            if (!isRecording && !isStoppingRecording) {
                statusText.text = "SEARCHING FOR SUBJECT"
            }
            return
        }

        val face = faces.maxByOrNull {
            it.boundingBox.width().toLong() * it.boundingBox.height().toLong()
        } ?: return

        if (!isRecording && !isStoppingRecording) {
            statusText.text = "FACE DETECTED - TRACKING"
        }

        val previewTransform = previewView.outputTransform
        if (previewTransform == null || previewView.width <= 0 || previewView.height <= 0) {
            return
        }

        val box = face.boundingBox
        val points = floatArrayOf(box.exactCenterX(), box.exactCenterY())

        try {
            CoordinateTransform(sourceTransform, previewTransform).mapPoints(points)
        } catch (e: Exception) {
            Log.e(TAG, "Unable to transform face coordinates into preview coordinates", e)
            return
        }

        val viewX = points[0].coerceIn(0f, previewView.width.toFloat())
        val viewY = points[1].coerceIn(0f, previewView.height.toFloat())
        val point = previewView.meteringPointFactory.createPoint(viewX, viewY)

        val trackingId = face.trackingId
        val now = System.currentTimeMillis()
        val subjectChanged = trackingId != lastTrackingId
        val movedEnough = lastFocusX.isNaN() || lastFocusY.isNaN() ||
            abs(viewX - lastFocusX) > previewView.width * 0.045f ||
            abs(viewY - lastFocusY) > previewView.height * 0.045f

        // Re-focus on a new tracked face immediately; otherwise avoid reacting
        // to tiny bounding-box jitter from frame to frame.
        if (!subjectChanged && !movedEnough && now - lastFocusTime < 1_500L) return
        if (!subjectChanged && !movedEnough) return

        lastFocusTime = now
        lastTrackingId = trackingId
        lastFocusX = viewX
        lastFocusY = viewY

        try {
            val action = FocusMeteringAction.Builder(point)
                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                .build()
            val control = camera?.cameraControl
            if (control == null) {
                Log.w(TAG, "Focus request skipped: camera control is not ready")
                return
            }
            control.startFocusAndMetering(action)
                .addListener(
                    {
                        // Future completion is diagnostic only; the CameraX result
                        // indicates whether the request was accepted by the camera.
                    },
                    ContextCompat.getMainExecutor(this)
                )
        } catch (e: Exception) {
            Log.w(TAG, "Focus metering request failed", e)
        }
    }

    private fun resetSubjectTracking() {
        lastTrackingId = null
        lastFocusX = Float.NaN
        lastFocusY = Float.NaN
        lastFocusTime = 0L
    }

    private fun startRecording() {
        if (recording != null || isRecording || isStoppingRecording) return

        val capture = videoCapture
        if (capture == null) {
            statusText.text = "Camera is not ready."
            return
        }

        try {
            val name = "SubjectFocus_" +
                SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) +
                ".mp4"

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/SubjectFocus")
                }
            }

            val output = MediaStoreOutputOptions.Builder(
                contentResolver,
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            ).setContentValues(values).build()

            var pending = capture.output.prepareRecording(this, output)
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                pending = pending.withAudioEnabled()
            }

            isStoppingRecording = false
            recordButton.isEnabled = false
            statusText.text = "Preparing recording..."

            recording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> {
                        isRecording = true
                        isStoppingRecording = false
                        recordButton.isEnabled = true
                        recordButton.text = "STOP RECORDING"
                        statusText.text = "RECORDING - TRACKING ACTIVE"
                    }

                    is VideoRecordEvent.Status -> {
                        if (isRecording && !isStoppingRecording) {
                            val seconds =
                                event.recordingStats.recordedDurationNanos / 1_000_000_000L
                            statusText.text = "REC ${seconds / 60}:" +
                                (seconds % 60).toString().padStart(2, '0')
                        }
                    }

                    is VideoRecordEvent.Finalize -> {
                        isRecording = false
                        isStoppingRecording = false
                        recording = null
                        recordButton.isEnabled = true
                        recordButton.text = "START RECORDING"
                        statusText.text = if (!event.hasError()) {
                            "SAVED TO Movies/SubjectFocus"
                        } else {
                            "Recording error: ${event.error}"
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unable to start recording", e)
            recording = null
            isRecording = false
            isStoppingRecording = false
            recordButton.isEnabled = true
            recordButton.text = "START RECORDING"
            statusText.text = "Recording could not start: ${e.localizedMessage ?: "Unknown error"}"
        }
    }

    private fun stopRecording() {
        val activeRecording = recording ?: return
        if (isStoppingRecording) return

        isStoppingRecording = true
        recordButton.isEnabled = false
        statusText.text = "Saving recording..."

        try {
            activeRecording.stop()
        } catch (e: Exception) {
            Log.e(TAG, "Unable to stop recording cleanly", e)
            // Finalize normally owns state cleanup. If stop itself throws, restore
            // controls so the user is not permanently locked out.
            isStoppingRecording = false
            recordButton.isEnabled = true
            statusText.text = "Could not stop recording: ${e.localizedMessage ?: "Unknown error"}"
        }
    }

    override fun onDestroy() {
        imageAnalysis?.clearAnalyzer()
        cameraProvider?.unbindAll()
        try {
            recording?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Recording stop during destruction failed", e)
        }
        cameraExecutor.shutdown()
        detector.close()
        super.onDestroy()
    }
}
