# RoadPulse V2.3

Open **Admin panel > Live > Live boxes** to select a video and run YOLOv8s on the phone. The demo samples five frames per video second and displays boxes and confidence scores without uploading the clip. **Azure processing** shows server jobs.

Admins can delete individual detections, entire trips or accounts and their associated server data. Account deletion requires typing the username. Recordings saved on phones remain on those devices.

Version 2.3 adds account creation, access controls and password resets in the Users tab. Changes to an account revoke its prior sessions. The video converter handles small end-time differences and retries larger timing discrepancies while preserving every input frame.

RoadPulse includes a native admin panel for accounts, trips, maps, detection snapshots and live processing. Admins can preview sampled frames with detection boxes on their own uploads. Driver accounts open the regular recording interface.

Android 8.0 or later. Package `com.roadpulse.app`, version 2.3, code 8.

**Pre-release for testing only.** Physical-device testing and verification of a monitored privacy contact are pending. Production verification is incomplete.

Install RoadPulse_v2.3_release.apk directly on Android 8 or newer. No earlier install is required. Compare the SHA-256 checksum before installing. Debug builds use a different signing key. Back up recordings before switching builds because uninstalling removes app data.

The app points to the live service and automatic upload defaults to on. Disable it before testing. Use synthetic data and keep test content off the production service. Account management requires the 2.3 API. For a recording that previously failed conversion, update in place and use Retry on the Upload screen.

A fresh Android 17 emulator installed the signed APK alone and reached the account screen. Live previews require the 2.2 API or later. Signed-in device testing is pending.

## Integrity

Production signing certificate SHA-256 fingerprint

`DA:0A:D6:1E:DA:62:D5:04:4D:22:33:B4:C5:F1:43:7A:C4:0A:A7:A9:61:31:29:B7:15:A1:FB:DE:23:86:5B:72`

APK SHA-256

934c59c22e0c11d6400fa737e1b9340b5f3e4bb9a2b19c6a4636b7894bbc863b

Android inference returned zero detections on a blank frame. The standalone command-line test crashed while unloading ONNX Runtime. In-app video analysis still needs physical-device testing.
