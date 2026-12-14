# Natural Portrait Camera — clean rebuild

Fresh Android camera implementation targeting Samsung Galaxy A53 / Android 16.

## Rebuild branch
This branch starts a clean implementation and retires the previous experimental accessibility zoom helper.

## Current foundation
- Rear-facing main camera through CameraX (Camera2 backend)
- Live full-height preview
- 1x / 2x / 3x zoom controls, bounded by camera-reported zoom range
- Tap-to-focus and auto-exposure metering
- Quality-priority JPEG capture
- Requests a still size near 4624 × 3468 (~16 MP), with a supported-size fallback
- Saves the camera-produced JPEG without resizing or software upscaling
- Flash toggle

## Important image-quality facts
The app uses the device camera HAL/ISP processing exposed to third-party apps. It cannot call Samsung Camera's private app pipeline or guarantee identical Stock Camera output.

A 16 MP JPEG file at 2x/3x does not mean 16 MP of native optical detail. Zoom uses the main sensor crop and camera HAL. Multi-frame super-resolution and AI detail reconstruction are not implemented in this first foundation.

Portrait blur is not yet enabled. Next: detect CameraX OEM Bokeh extension support on the A53, then compare it against a depth/segmentation pipeline. Do not claim Samsung-equivalent blur until tested on-device.

## Build and test
Open in Android Studio, sync Gradle, and run the app on a Galaxy A53. Verify actual saved JPEG dimensions and detail at 1x, 2x and 3x.
