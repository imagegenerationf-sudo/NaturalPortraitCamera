# Natural Portrait Camera — camera feature build

Targets Samsung Galaxy A53 / Android 16.

## Features in this branch
- Rear main camera, live preview, tap-to-focus and AE/AF metering.
- Live 1x / 2x / 3x digital zoom, limited by the camera-reported range.
- Requests a still size near 4624 × 3468 (~16 MP), then uses the nearest supported CameraX output size. The saved JPEG is not software-upscaled.
- Quality-priority still capture and a request for HAL high-quality noise reduction / edge processing where supported.
- Live composition guides: head-and-shoulders, half-body and full-body framing. Guides do not crop the saved image.
- Optional OEM CameraX Bokeh extension when the phone reports support. If unavailable, the app clearly reports that Portrait mode cannot be enabled rather than pretending a blur effect is active.

## Hardware and image-quality limits
This app can use only the Camera2/HAL features exposed to third-party apps. It cannot call Samsung Camera's private processing pipeline. A 16 MP output file at 2x/3x does not mean 16 MP of native optical detail; the A53 has no telephoto camera, so zoom is a crop of the main sensor. No fake upscale is applied.

Multi-frame super-resolution and AI detail reconstruction are not implemented in this branch. OEM Bokeh availability and actual JPEG dimensions/detail/noise must be verified on the physical Galaxy A53. A successful CI build confirms compilation only, not camera quality or runtime compatibility.

## Build
GitHub Actions builds a debug APK on pushes to this branch. Install on the target phone and test 1x/2x/3x still JPEG dimensions, focus, noise, and Portrait extension behavior.
