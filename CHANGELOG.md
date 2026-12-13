# Change history

## 2.1 (V5 pre-release, version code 3)

**Pre-release for testing only.** Physical-device testing and verification of a monitored privacy contact are pending. Production verification is incomplete.

The release APK uses a different signing key from debug builds and the earlier local V2 build. If either is installed, export your recordings and uninstall that build before installing V2.1. Uninstalling can erase local data. Then install `RoadPulse_v2.1_release.apk`. Check its SHA-256 against the accompanying checksum first.

The app points to the live service and automatic upload defaults to on. Disable it before testing. Use synthetic data and keep test content off the production service. No backend deployment is included.

- Includes the V5 consent and deletion flows, location uncertainty, gyro-assisted gap estimates, OCR recovery and community reporting.
- Preserves the tested OCR calibration and privacy fallback patches byte for byte.
- Restores a standalone Gradle build and corrects resources, font compilation, polygon drawing and foreground service version checks.
- Updates CameraX for Android 17 and Android instrumentation dependencies for API 37.
- Adds configurable privacy contact, backup exclusions, account-separated recordings, safer job error messages and automated Android tests.
- The local API retries clock recovery for bright lower-right overlays when the first pass finds coordinates without an absolute clock. It checks sample quality and positional agreement before adopting a retry.
- Local API changes isolate upload filenames and limit each GPS and motion attachment to 32 MiB. These changes have not been deployed.

## Earlier versions

- 2.0 (version code 2)
- 1.0 (version code 1)
