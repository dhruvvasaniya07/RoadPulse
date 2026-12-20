# Historical test results

These tests predate the renumbered releases. Version labels below refer to the original test builds.

# Verification record — 12 December 2026

This historical report covers the original V5 debug and unsigned artifacts. It does not establish physical-device testing of the separately signed release APK.

## Build evidence

- PASS — Gradle projects, assembleDebug, assembleDebugAndroidTest, test, lintDebug, lintVitalRelease and assembleRelease. JVM tests executed one simulated dead-reckoning scenario with several assertions, zero failures. A separate release JVM task was unavailable.
- PASS — A separate clean copy with no local.properties built offline using ANDROID_HOME and the local dependency cache. All 46 tasks ran. After the overlay adjustment an offline rebuild in the separate tree passed with 8 tasks executed and 38 current. All 710 final APK entries matched after extraction. Earlier whole-archive checksums differed. An earlier build differed in classes3.dex. Bit-identical output is not assured.
- PASS — Both APKs passed alignment and identity checks. The testing APK passed apksigner and matches the previous APKs. Signature verification correctly rejected the unsigned file.
- PASS with warnings — Debug lint reported 0 errors and 57 warnings. These include dependency updates, unused resources, style and a lifecycle registry mismatch. UnsafeLifecycleWhenUsage and RepeatOnLifecycleWrongUsage could not run. R8 warned about missing companion metadata in Play Services Location.

## Service and synthetic tests

- PASS — Read-only HTTPS health returned ok and server version 2.0. OpenAPI matched all 14 local method/path pairs. No production account or data mutations were attempted.
- PASS — TestClient with a temporary database and substitute pothole detector exercised login, registration, authorization, consent and account removal, trip access, bad uploads, motion matching, duplicate protection, jobs, OCR, community aggregation and snapshots. No real pothole detection accuracy was measured.
- PASS — GPS filtering and gap tests, blur geometry, detector absence, forced detector failure and the optional general COCO sample ran. The sample produced five blur regions. Faces and plates can still be missed.
- FAIL — Standalone selftest_ocr.py on Windows with Tesseract 5.5 and both fast and best English models. All eight parser examples and 30 of 30 position samples per video passed. The app and dashcam styles recovered the clock. On the lower-right LAT/LON example OCR retained time and coordinates but misread date digits. The no-stamp rejection case passed independently. The original OCR and privacy modules remain unchanged.
- PASS — selftest_ocr.py --api with the separate local recovery module and fast English data. All three layouts returned their reference clocks and 30/30 coordinate readings each. Outlier checks retained 30, 30 and 27 samples respectively. Synthetic 95th percentile position errors were 1.2, 0.2 and 2.2 metres. The no-stamp input was rejected. Results depend on layout, model and footage. The fallback has not been deployed.

## Android 17 emulator

A disposable API 37 x86_64 emulator with an emulated camera and GPS was used. The physical phone was inspected only for package metadata and its APK. The emulator accepted the public v1 APK, the installed v2 package and the initial 2.1 debug build in sequence. Login displayed the registration action and Connected status. No registration or login request was sent. An offline synthetic local session with automatic upload disabled was used for recording checks.

The first five instrumentation cases failed during Espresso initialization. The library referenced InputManager.getInstance, unavailable on API 37. The original camera binding also failed on dynamic range profile 8192. See BUILD_REPORT.md for dependency corrections. System UI showed a temporary not-responding dialog during the first emulator run on a memory-constrained host.

- PASS — The final APK installed over the earlier 2.1 testing candidate. All inspected versions have the same package and certificate. No phone installation took place.
- PASS — Five of five Compose cases passed with the updated runner on the emulator. The tests covered empty login validation and registration affordance, disabled consent submission before agreement, the permission screen, local upload controls and a synthetic map marker with uncertainty. They do not prove live tiles or authorized API data render correctly.

- PASS — In offline emulator testing, camera, notifications and precise location were granted through system dialogs. The foreground service reported camera and location types. A synthetic 35-second recording contained 304 decodable frames, 28 GPS rows, metadata and a bump log header. No bump was detected. Upload listed the clip as pending. Trips showed a retry action while offline and displayed the account and appearance controls. The first video had a sideways stamp in portrait playback. The final code accounts for camera rotation and crop.

- PASS — Final portrait recording after rotation correction. The offline emulator produced a 26-second clip with 262 decodable frames and 22 GPS rows. A decoded frame showed upright date, time, coordinates and speed across the bottom. All five UI tests passed again on the final APK.

## Not tested

Authenticated mobile sign-in and registration, real job polling, live community data, physical sensors, night driving, long recordings, all orientations, screen-off endurance and real detection accuracy remain unverified. There was no production account, upload, deletion, service change or publication. Confirm device-specific performance before distribution.
