# RoadPulse

## RoadPulse v2.3 Build 27

**[Download RoadPulse v2.3 Build 27 APK](https://github.com/dhruvvasaniya07/RoadPulse/releases/download/v2.3-build27/RoadPulse_v2.3_user_build27.apk)** · [Release notes and checksum](https://github.com/dhruvvasaniya07/RoadPulse/releases/latest)

[Build 27 changes and verification](BUILD_27.md) cover navigation categories, independent IMU calibration, Record appearance and optional local cleanup. See [Build 26](BUILD_26.md) for the startup checklist and tutorial. See the [Build 25 pilot](BUILD_25.md) for route guidance changes.

**Road health monitoring and pothole detection for Android**

RoadPulse is an engineering prototype that helps drivers record road conditions, analyse possible defects using computer vision and view community reports on a map. Detection locations are estimates, not surveyed measurements or navigation safety guarantees.

## Installation and testing

Android 8.0 or newer. Signed driver APK (14.2 MiB). SHA-256:

```text
17f95b2768f64ce685dbddb3a9e4d88eaddd3675d8023179c1cb2bf45f462051
```

1. Download the APK above and verify the checksum.
2. Open the APK and follow Android's installation prompts.
3. Keep your existing installation for an in-place upgrade. Back up important recordings before updating.
4. Review privacy and automatic upload settings before recording.

Build 27 passed clean launches and upgrades from Build 26 on an Android API 36 emulator. Real-road alert accuracy remains unverified.

## What RoadPulse does

- **Record road conditions:** Android camera footage, location and motion information support trip documentation.
- **Review local recordings:** Drivers can view recorded clips and work with their trip history.
- **Analyse road defects:** The backend processes submitted footage to identify possible potholes and associate detections with estimated locations.
- **View community reports:** A map presents road reports from contributed trips. Detection and position accuracy depend on camera placement, lighting, motion and GPS quality.
- **Access processed footage:** With consent, successfully processed new uploads may be available for later viewing by the trip owner and authorized project administrators. This is a change from the older temporary-video-only workflow.

## Privacy and security

- Read the current in-app notice before uploading. Once consent is given, a video-only copy of a successfully processed new upload is retained for authorized access. The retained copy has no audio; faces and vehicle registration plates may still appear.
- The trip owner and authorized project administrators can access retained footage. Older trips without archived video require a fresh import of the original recording to make footage available.
- Check automatic-upload settings before testing. Do not assume that processing or removing temporary files deletes all retained copies.
- Back up footage before uninstalling. Removing server records does not necessarily remove recordings stored on the device.
- Do not post credentials, private footage, precise travel history or account records in public issues. A verified privacy mailbox is not yet confirmed in the repository's security documentation.

See [Security and privacy](SECURITY.md). The privacy terms for the active service are the ones presented in the app. Production readiness, privacy-contact verification and remaining real-device tests must be completed separately.

## How the system works

```mermaid
flowchart TD
    A[Android camera and location/motion data] --> B[Local recordings and trip metadata]
    B --> C[Consent and upload selection]
    C --> D[Backend video analysis]
    D --> E[Possible pothole detections and estimated locations]
    E --> F[Trip results and community map]
    D --> G[Authorized retained footage when applicable]
```

The Android client uses Kotlin, Jetpack Compose, CameraX and WorkManager. The checked-in backend architecture uses FastAPI, SQLite and a computer-vision inference pipeline. These describe project architecture; they do not establish which backend version is currently running on Azure.

## Source code and development

| Source | Purpose |
| --- | --- |
| [Driver build 27 source](https://github.com/dhruvvasaniya07/RoadPulse/tree/release/v2.3) | Driver-only source distribution. The signed APK uses the driver variant of the shared build. |
| [v2.3.0 tag](https://github.com/dhruvvasaniya07/RoadPulse/tree/v2.3.0) | Historical source from build 8. For build 11 use the [build 11 tag](https://github.com/dhruvvasaniya07/RoadPulse/tree/v2.3-build11). |
| [`master`](https://github.com/dhruvvasaniya07/RoadPulse/tree/master) | Latest published driver source and documentation. |

The build 27 driver source excludes the developer dashboard and on-device demo inference components. Its server directory is historical reference code and does not implement the current hosted retention service. Do not deploy it as a current backend without a separate review. Installing the APK does not upgrade the server.

For earlier source and deployment work, consult the branch-specific documents:

- [Getting started](START_HERE.md)
- [Build guide](BUILD_GUIDE.md)
- [Changelog](CHANGELOG.md)
- [Release notes](RELEASE_NOTES.md)
- [Test report](TEST_REPORT.md)
- [Security](SECURITY.md)

These documents describe the versions in their respective source tree and may not reflect the current driver build or hosted service. Keep keys, signing material, credentials, databases, recordings and other private data out of version control.

## Release history

| Release | Highlights |
| --- | --- |
| [v2.3 build 11](https://github.com/dhruvvasaniya07/RoadPulse/releases/tag/v2.3-build11) | Signed driver update with hosted video analysis. |
| [v2.3.0 — build 10](https://github.com/dhruvvasaniya07/RoadPulse/releases/tag/v2.3.0) | Consent-based access to saved processed footage. |
| [v2.2.0](https://github.com/dhruvvasaniya07/RoadPulse/releases/tag/v2.2.0) | Native admin panel, trip and account views, detection snapshots and live processing previews. |
| [v2.1.0](https://github.com/dhruvvasaniya07/RoadPulse/releases/tag/v2.1.0) | Dashcam recording, local playback, registration and sign-in separation, 720p H.264 upload conversion. |
| [v2.0](https://github.com/dhruvvasaniya07/RoadPulse/releases/tag/v2.0) | Earlier Android release with consent and account-data controls. |
| [v1.0.0](https://github.com/dhruvvasaniya07/RoadPulse/releases/tag/v1.0.0) | Initial working Android prototype. |

[View all releases](https://github.com/dhruvvasaniya07/RoadPulse/releases)

## Project status

RoadPulse is an evolving engineering prototype. Test results, model limitations, privacy and dependency reviews should be considered before any production deployment.
