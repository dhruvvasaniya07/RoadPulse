# RoadPulse V2.3

Open **Admin panel > Live > Live boxes** to select a video and run YOLOv8s on the phone. The demo samples five frames per video second and displays boxes and confidence scores without uploading the clip. **Azure processing** shows server jobs.

Admins can delete individual detections, entire trips or accounts and their associated server data. Account deletion requires typing the username. Recordings saved on phones remain on those devices.

Version 2.3 adds account creation, access controls and password resets in the Users tab. Changes to an account revoke its prior sessions. The video converter handles small end-time differences and retries larger timing discrepancies while preserving every input frame.

RoadPulse includes a native admin panel for accounts, trips, maps, detection snapshots and live processing. Admins can preview sampled frames with detection boxes on their own uploads. Driver accounts open the regular recording interface.

**Pre-release for testing only.** Physical-device testing and verification of a monitored privacy contact are pending. Production verification is incomplete.

Install RoadPulse_v2.3_release.apk directly on Android 8 or newer. No earlier install is required. Compare the SHA-256 checksum before installing. Debug builds use a different signing key. Back up recordings before switching builds because uninstalling removes app data.

The app points to the live service and automatic upload defaults to on. Disable it before testing. Use synthetic data and keep test content off the production service. Account management requires the 2.3 API. For a recording that previously failed conversion, update in place and use Retry on the Upload screen.

RoadPulse helps drivers document possible potholes and see where multiple reports agree. A phone records road video and time-aligned motion and location data. GPS gaps, lighting, device mounting and camera vibration all affect the result. A pin is an estimate, not a surveyed road defect.

## From phone to map

1. MainActivity hosts Compose screens for authentication, consent, recording, uploads, trips and the map. Core holds the fixed HTTPS endpoint and session state.
2. CameraController and RecordingService own CameraX preview and HD recording, overlay time, position and speed and write segmented files. The service receives fused location updates and motion events. Loop mode discards unflagged footage. Review settings before recording.
3. BumpDetector uses acceleration. DeadReckoner uses gravity and gyro when available to bridge short gaps. The app stores bump events and position estimates, not a raw gyroscope stream.
4. WorkManager schedules uploads with network constraints. OkHttp sends video, optional GPS and motion data. A client ID supports retries. The worker polls an analysis job.
5. FastAPI authenticates users and stores records in SQLite. The pipeline refines GPS, tries metadata and printed overlays when needed, matches motion events and runs model inference. Processing attempts snapshot anonymization and removes temporary video in cleanup.
6. Trip details show detections and uncertainty. The osmdroid map uses OpenStreetMap tiles, report counts and circles for uncertain locations. Dashboard figures are summaries of contributed trips. There is no independently validated road-health score.

## API

Base URL is https://roadpulse-dhruv.indiasouthcentral.cloudapp.azure.com. The public schema is at /openapi.json. All paths below start with /api. Private calls use the Authorization header with a Bearer token.

| Method and path | Input and result |
| --- | --- |
| GET /health | Public status, time and backend version |
| POST /register and POST /login | Public form fields username and password. Login returns token, role and consent state |
| GET /me | Account and consent status including consent_version |
| POST /consent | Form version matching 2026-12-v1. A stale version returns 409 |
| DELETE /me | Confirmed account and server data removal |
| POST /trips | Multipart video, optional gps and imu_file, title, start_epoch, vehicle, client_id and source. Returns job_id |
| GET /jobs/{job_id} | Status, progress, found, trip_id, potholes and error |
| GET /trips | Own trips by default. Admin scope=all |
| GET /trips/{trip_id} | Metadata and potholes_list |
| DELETE /trips/{trip_id} | Confirmed server trip removal |
| GET /trips/{trip_id}/snapshots/{n} | Authorized JPEG |
| GET /stats and GET /community | Personal and aggregate statistics, or community points |

Common responses include 400 for bad input, 401 for invalid sessions, 403 for restricted operations, 404 for unavailable records, 413 for oversized uploads and 422 for form validation. Retry temporary network failures. Check consent before retrying rejected uploads.

## Operations

The existing hosted system uses Caddy, systemd, Uvicorn and SQLite on Ubuntu. The API still reports 2.0. Local source changes require a separate review before any deployment. The existing web dashboard is retained from the previous repository version. Its compatibility with the V5 backend has not been verified. Review the Compose template before deployment.

See [Build guide](BUILD_GUIDE.md), [Security](SECURITY.md), [Change history](CHANGELOG.md), [Release notes](RELEASE_NOTES.md) and [Tests](TEST_REPORT.md).
