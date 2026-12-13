# RoadPulse V2.1

Android 8.0 or later. Package `com.roadpulse.app`, version 2.1, code 3.

**Pre-release for testing only.** Physical-device testing and verification of a monitored privacy contact are pending. Production verification is incomplete.

The release APK uses a different signing key from debug builds and the earlier local V2 build. If either is installed, export your recordings and uninstall that build before installing V2.1. Uninstalling can erase local data. Then install `RoadPulse_v2.1_release.apk`. Check its SHA-256 against the accompanying checksum first.

The app points to the live service and automatic upload defaults to on. Disable it before testing. Use synthetic data and keep test content off the production service. No backend deployment is included.

V5 adds consent and deletion controls, account-separated recordings, location uncertainty, gyro-assisted estimates during GPS gaps, OCR recovery and community reports. Snapshot masking can miss identifying details.

Notice approval, model and asset rights review and authenticated end-to-end testing are also pending.

## Integrity

Production signing certificate SHA-256 fingerprint

`DA:0A:D6:1E:DA:62:D5:04:4D:22:33:B4:C5:F1:43:7A:C4:0A:A7:A9:61:31:29:B7:15:A1:FB:DE:23:86:5B:72`

APK SHA-256

`58407721404f48c160c4e0bd9c48ddefd059fc5a9014e7029eb52dd41a1e4d59`
