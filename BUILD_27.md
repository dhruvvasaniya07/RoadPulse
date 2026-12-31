# RoadPulse v2.3 Build 27 · Driver

Choose a navigation category independently of bump calibration, use light mode on Record, and decide whether to keep phone copies after successful analysis.

Download **RoadPulse_v2.3_user_build27.apk** from Assets. Install over Build 26 of the same edition to preserve your settings. The matching SHA-256 file is included.

## Navigation

While parked, open Community map, tap Navigate and choose a category before requesting directions. Compare ranks the available routes by estimated seconds plus a penalty per weighted report. The displayed ETA excludes the penalty.

| Category | Seconds per weighted report | Warning target |
|---|---:|---:|
| Two-wheeler | 45 | 11 s |
| Car / SUV / Van | 12 | 8 s |
| Heavy vehicle | 25 | 12 s |
| Emergency vehicle | 0 | 12 s |

Emergency selects the fastest available estimate. These are experimental preferences for ordinary driving routes. No vehicle access, bridge clearance, weight limits, emergency privileges, dispatch integration or traffic priority are provided. Monsoon adds five seconds to the warning target and multiplies nonzero penalties by 1.7. Speed, distance caps, report coverage and GPS quality affect actual warnings.

Previous Motorcycle selections map to Two-wheeler. Previous Car and Van selections use Car / SUV / Van. Changing categories leaves Record’s IMU calibration unchanged. Choose the actual vehicle in Recording options for sensor calibration, including when using Emergency vehicle.

## Recording and storage

- Record now follows the app theme. Choose System, Light or Dark from Recording options or Trips. Camera overlays retain contrast against live footage.
- Delete phone copy after upload is off by default, including after upgrades. Enable it in Record or Upload and confirm. The setting applies to this account on this device. It is independent of automatic upload.
- Only newly queued, unprotected videos are eligible. After Azure reports successful analysis with a trip ID, RoadPulse checks the setting, session and protection again before removing its local copy and companion files. A failed upload does not trigger this cleanup. The regular dashcam cap still applies separately.
- The source of an imported video outside the app remains untouched. This setting does not remove Azure trip data. Background masking may still be running or fail after the local copy is removed. Protect important clips or keep deletion off if you need an original.

## Verification

Both signed editions passed fresh launch and Build 26 upgrade tests on a disposable Android 16 emulator. The 36 unit tests passed. Three additional Compose tests passed on a separate debug installation for category choice and IMU independence, appearance selection and opt-in confirmation. The emulator needed a longer installation timeout and a test-runner restart. No real driver uploads, end-to-end deletion of a live trip, field navigation or physical phone checks were performed.

## SHA-256

    17f95b2768f64ce685dbddb3a9e4d88eaddd3675d8023179c1cb2bf45f462051  RoadPulse_v2.3_user_build27.apk
