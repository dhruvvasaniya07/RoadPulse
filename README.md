# RoadPulse

## Current source · v2.3 build 18

[Build 18 changes and verification](BUILD_18.md) cover navigation, map appearance, impact reviews and testing. The downloadable build 11 below predates these changes.

**Road health monitoring and pothole detection for Android**

RoadPulse is an engineering prototype that helps drivers record road conditions, analyse possible defects using computer vision and view community reports on a map. Detection locations are estimates, not surveyed measurements or navigation safety guarantees.

## Published APK · build 11

| Published testing APK | RoadPulse v2.3 — Driver edition, build 11 |
| --- | --- |
| Android | 8.0 or newer |
| APK | Signed driver build (14.1 MB) |
| Status | Pre-release for testing |

**[Download RoadPulse v2.3 APK](https://github.com/dhruvvasaniya07/RoadPulse/releases/download/v2.3-build11/RoadPulse_v2.3_user_build11.apk)** · [Release notes](https://github.com/dhruvvasaniya07/RoadPulse/releases/tag/v2.3-build11) · [Checksum file](https://github.com/dhruvvasaniya07/RoadPulse/releases/download/v2.3-build11/RoadPulse_v2.3_user_build11.apk.sha256)

SHA-256 (APK, as listed by GitHub):

```text
0f8802ff7d7df7f414e90652fa990eaac8906d189541c033621eb8f99afa8eba
```

### Installation and testing

1. Download the APK from the release above and check its SHA-256 against the published checksum.
2. Install on an Android 8.0+ device. A previous installation is not required. Android may ask for permission to install from the downloading app.
3. An earlier compatible driver build can be upgraded in place. Back up important recordings before changing builds; uninstalling can remove local app data.
4. Review the privacy notice and automatic-upload preference before recording or uploading anything. Use synthetic or non-sensitive test footage.

Build 11 passed clean installation and upgrade from build 10 on an API 36 emulator. The build 8 upgrade launched on a Samsung API 37 phone. Physical-device playback verification remains pending.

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
| [Driver build 18 source](https://github.com/dhruvvasaniya07/RoadPulse/tree/release/v2.3) | Driver-only source distribution. The signed APK uses the driver variant of the shared build. |
| [v2.3.0 tag](https://github.com/dhruvvasaniya07/RoadPulse/tree/v2.3.0) | Historical source from build 8. For build 11 use the [build 11 tag](https://github.com/dhruvvasaniya07/RoadPulse/tree/v2.3-build11). |
| [`master`](https://github.com/dhruvvasaniya07/RoadPulse/tree/master) | Latest published driver source and documentation. |

The build 18 driver source excludes the developer dashboard and on-device demo inference components. Its server directory is historical reference code and does not implement the current hosted retention service. Do not deploy it as a current backend without a separate review. Installing the APK does not upgrade the server.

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
