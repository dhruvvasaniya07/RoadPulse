# Change history

## 2.3 (version code 8)

Open **Admin panel > Live > Live boxes** to select a video and run YOLOv8s on the phone. The demo samples five frames per video second and displays boxes and confidence scores without uploading the clip. **Azure processing** shows server jobs.

Admins can delete individual detections, entire trips or accounts and their associated server data. Account deletion requires typing the username. Recordings saved on phones remain on those devices.

Admins can create accounts, manage access and reset passwords. The Android upload converter tolerates small frame rounding differences and retries larger discrepancies with full frame timing.

## 2.2 (pre-release, version code 5)

Admin accounts open a separate dashboard with users, trips, detection images, maps and live job status. Admins can watch sampled frames from their own uploads and switch to driver mode. Phone clips without usable GPS can still be analysed and remain off the map.

## 2.1 (pre-release, version code 4)

This version adds dashcam recording, local playback, separate registration and sign-in, and 720p H.264 upload copies with decoder fallback. Original recordings stay at their recorded resolution during conversion. Normal retention rules still apply.

## 2.0 (V5 pre-release, version code 3)

**Pre-release for testing only.** Physical-device testing and verification of a monitored privacy contact are pending. Production verification is incomplete.

Both releases support a fresh installation.

The app points to the live service and automatic upload defaults to on. Disable it before testing. Use synthetic data and keep test content off the production service. No backend deployment is included.

- Includes the V5 consent and deletion flows, location uncertainty, gyro-assisted gap estimates, OCR recovery and community reporting.
- Preserves the tested OCR calibration and privacy fallback patches byte for byte.
- Restores a standalone Gradle build and corrects resources, font compilation, polygon drawing and foreground service version checks.
- Updates CameraX for Android 17 and Android instrumentation dependencies for API 37.
- Adds configurable privacy contact, backup exclusions, account-separated recordings, safer job error messages and automated Android tests.
- The local API retries clock recovery for bright lower-right overlays when the first pass finds coordinates without an absolute clock. It checks sample quality and positional agreement before adopting a retry.
- Local API changes isolate upload filenames and limit each GPS and motion attachment to 32 MiB. These changes have not been deployed.

## Earlier versions

- 1.0 (version code 1)
