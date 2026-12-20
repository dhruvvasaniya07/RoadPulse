# RoadPulse V2.1

This version adds dashcam recording, local playback, separate registration and sign-in, and 720p H.264 upload copies with decoder fallback. Original recordings stay at their recorded resolution during conversion. Normal retention rules still apply.

Android 8.0 or later. Package `com.roadpulse.app`, version 2.1, code 4.

**Pre-release for testing only.** Physical-device testing and verification of a monitored privacy contact are pending. Production verification is incomplete.

Install RoadPulse_v2.1_release.apk directly on Android 8 or newer. No earlier install is required. Compare the SHA-256 checksum before installing. Debug builds use a different signing key. Back up recordings before switching builds because uninstalling removes app data.

The app points to the live service and automatic upload defaults to on. Disable it before testing. Use synthetic data and keep test content off the production service. No backend deployment is included.

V5 adds consent and deletion controls, account-separated recordings, location uncertainty, gyro-assisted estimates during GPS gaps, OCR recovery and community reports. Snapshot masking can miss identifying details.

Notice approval, model and asset rights review and authenticated end-to-end testing are also pending.

## Integrity

Production signing certificate SHA-256 fingerprint

`DA:0A:D6:1E:DA:62:D5:04:4D:22:33:B4:C5:F1:43:7A:C4:0A:A7:A9:61:31:29:B7:15:A1:FB:DE:23:86:5B:72`
