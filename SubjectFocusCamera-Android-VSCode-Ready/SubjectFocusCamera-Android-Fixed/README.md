# Subject Focus Camera — Android prototype

This is a starter Android Studio project for the itel CITY 100 testing phase.

## What this prototype does
- Uses CameraX for front/rear camera preview and video recording.
- Uses Google ML Kit Face Detection to find the largest visible face.
- Periodically requests CameraX focus metering at the detected face location.
- Records MP4 video to `Movies/SubjectFocus`.
- Requests 1080p (FHD) quality with a fallback if the camera does not support it.

## Important limitations
1. This is an experimental prototype, not a guarantee of continuous sharp focus.
2. Face detection is currently used; body tracking and robust reacquisition are not implemented yet.
3. Face coordinates are mapped with CameraX `ImageProxyTransformFactory` and `CoordinateTransform`, including crop and rotation metadata. Device-specific sensor behavior still needs physical-device testing.
4. ML Kit face tracking IDs are used to reduce repeated focus requests caused by small bounding-box jitter. This is face tracking, not general body/person tracking.
5. CameraX focus metering only works if the camera exposes compatible autofocus/focus-metering capabilities. Fixed-focus cameras cannot be made to autofocus by software.
6. Autofocus cannot remove motion blur caused by fast movement or low light. The app reports face detection and focus requests, not a verified optical-focus measurement.

## Build on Windows
1. Install Android Studio and its Android SDK (API 35) and JDK 17.
2. Extract the ZIP.
3. In Android Studio choose **Open** and select the extracted `SubjectFocusCamera` folder (the one containing `settings.gradle.kts`).
4. Allow Gradle sync and dependency downloads.
5. Connect the phone with USB debugging enabled, or use Build > Build Bundle(s) / APK(s) > Build APK(s).
6. The debug APK is normally at:
   `app/build/outputs/apk/debug/app-debug.apk`
7. Transfer/install it on the phone. If prompted, allow installation from that file manager.

## First test
- Test the rear camera first, then the front camera.
- Put the phone on a tripod, stand at your normal recording distance, and move slowly left/right and forward/back.
- Record a short clip and inspect the saved MP4 at full size.
- Also test the stock camera app to compare autofocus behavior.
- Send back any Gradle errors and describe whether the focus follows your face.

## If Gradle sync fails
Use Android Studio's Build output and share the complete first error, not just the final "failed" line.

## Build from VS Code or GitHub

### VS Code (local build)

VS Code is the editor; it does not include the Android build toolchain. A local build requires JDK 17, Gradle 8.9, Android SDK Platform 35, and Android Build Tools 35.0.0. Open this folder in VS Code, install the recommended extensions, then run the task named **Android: Build debug APK**. The task expects `gradle` to be available on PATH and the Android SDK to be configured.

### GitHub Actions (cloud build)

This project includes `.github/workflows/android-apk.yml`. Push the project to a GitHub repository on the `main` or `master` branch, or open **Actions → Build Android APK → Run workflow**. The workflow installs Java, Gradle, and the Android SDK, builds the debug APK, and uploads it as an artifact named `subject-focus-camera-debug-apk`. Download that artifact from the completed workflow run.

The cloud workflow has been added but has not yet been executed. A successful workflow build is still required before treating the APK as build-verified. Camera behavior must also be tested on a physical phone.
