# Patch notes

This revision applies the supplied issue list to the original nine-file Android project.

## Changes
- Uses `ImageProxyTransformFactory` and `CoordinateTransform` to map ML Kit face centers into the actual `PreviewView` coordinate space, accounting for crop and rotation metadata. This also delegates front-camera preview mirroring to CameraX's output transform instead of manually guessing a horizontal inversion.
- Adds ML Kit tracking-ID-aware focus decisions and movement thresholding to reduce refocusing caused by small detection jitter.
- Converts hardcoded layout dimensions and padding to density-independent pixels.
- Prevents recording start while a prior recording is active or finalizing; protects the saving status from timer updates; disables controls while recording is preparing/finalizing.
- Stops active recording and unbinds camera use cases when the activity leaves the foreground, then rebinds on return.
- Adds permission/readiness checks and diagnostic logging for image analysis, ML Kit, camera binding, recording, and focus-metering errors.
- Updates the theme font family and accent attribute.

## Important limitations
- This project has not been built or run on a physical Android device in this environment. Verify Gradle sync/build in Android Studio and test front/rear cameras on the target phone.
- `CoordinateTransform` corrects the app-side coordinate mapping; it cannot guarantee that a specific camera module supports autofocus or focus metering.
- ML Kit face tracking follows detected faces, not arbitrary full-body subjects. It does not verify optical sharpness.
- Camera behavior, video quality fallback, audio capture, and lifecycle behavior must be validated on the target device.
