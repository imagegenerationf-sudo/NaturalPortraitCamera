# NaturalPortraitCamera

An Android camera app targeting the Samsung Galaxy A53.

## Current design
- Rear-facing main camera (CameraX default back camera)
- Full-screen live preview
- Capture at the camera's available resolution
- Center-crop the saved photo to a 3:4 aspect ratio
- No artificial portrait blur; preserves the camera's natural optical/computational rendering
- Flash toggle and zoom controls

## Build
Open this project in Android Studio, allow Gradle sync, then run the `:app` configuration on an Android device.

Minimum Android version: Android 8.0 (API 26).

## Important
The app uses the rear default camera selected by CameraX. Actual image quality, available resolution, and natural background rendering depend on the device camera HAL and Samsung's camera stack. The app does not promise telephoto optics or create synthetic bokeh.
