# Build RoadPulse 2.2

## Android

Use a short writable project path. Open the folder containing settings.gradle.kts in Android Studio. The tested environment uses Android Studio AI-262.10968.63.2623.17128235, its JetBrains Runtime 25.0.4.1, Android platform 37.0 and SDK Build Tools 36.1.0. Set JAVA_HOME to the JDK and ANDROID_HOME to the SDK for the shell. Studio can generate local.properties. Never commit machine-specific paths.

The wrapper downloads Gradle 9.6.0 and verifies its distribution checksum. The catalog selects Android Gradle Plugin 9.5.3 and Compose compiler plugin 2.2.10 with built-in Kotlin and Compose BOM 2026.02.01. Source and target Java compatibility remain 11. No separate Kotlin Android plugin is needed.

On Windows run the following from the source root.

    .\gradlew.bat projects
    .\gradlew.bat assembleDebug test lintDebug
    .\gradlew.bat assembleDebugAndroidTest
    .\gradlew.bat assembleRelease

On Unix use sh gradlew with the same tasks. CameraX 1.5.2 handles [Android 17 dynamic range profiles](https://developer.android.com/jetpack/androidx/releases/camera) that broke camera binding with 1.4.2. Android instrumentation uses Espresso 3.7.0 and AndroidX test JUnit 1.3.0. Earlier Espresso 3.5.1 attempted to access an unavailable input method on API 37. The debug and release folders are under app/build/outputs/apk. Release output is unsigned. Use a disposable API 37 emulator with a fresh install and no camera or location grants for connectedDebugAndroidTest. Avoid running it with personal devices attached. The screen tests use the public health endpoint and map tiles. They do not submit credentials.

Before public release, set roadpulsePrivacyEmail in the local user Gradle properties to the monitored address, rebuild and check the notice. Empty configuration shows a pending contact. The syntax check does not verify a mailbox. Reconcile the text and server consent version before release. Sign only with an authorized production identity and verify with apksigner verify --verbose --print-certs.

## Standalone release APKs

For each version, assemble the complete release APK and sign it with the RoadPulse release key. Use the same package and a higher version code for updates. Stage only the signed APK and its SHA-256 file as Android release assets. Keep preview, unsigned and split packages out of the release folder.

Use a disposable, booted Android emulator without RoadPulse installed. On Windows run the following with the appropriate APK path, version, code, emulator serial and AVD name. Pass --java with the path to the Studio JBR java.exe if necessary.

    python tools/check_release.py path/to/signed.apk --version 2.2 --code 5 --serial emulator-5584 --avd YourDisposableAVD --output dist

The check verifies the signer, alignment, version and package. It installs the APK alone, checks for one base APK, starts the launcher and checks the account fields and version label. It uninstalls its own installation afterward. For an existing GitHub asset, add --sha256 with the digest from the GitHub release. The check covers standalone installation and startup only. Check signed-in features separately before publishing.

## Local backend tests

Use a disposable Python environment. Install server/requirements_api.txt and httpx for TestClient. Use FFmpeg with libx264 and Tesseract with English data on PATH. Install ExifTool for embedded dashcam metadata. Choose an isolated ROADPULSE_DATA directory. From server run each script with Python.

- selftest_gpsfix.py checks filtering, gaps and merging.
- selftest_ocr.py generates compressed videos using the original engine. Run python selftest_ocr.py --api to exercise the additional lower-right clock recovery used by the local API. It may take several minutes.
- selftest_api.py uses local TestClient, a temporary database and a fake detector.
- selftest_privacy.py checks blur behavior and optionally downloads a sample and general COCO weights. Use a disposable working directory.

For local inference provide authorized pothole weights via ROADPULSE_WEIGHTS. Keep ROADPULSE_BLUR enabled. Review requirements and pin the environment before any server deployment. The Android app always targets the hosted API. Local tests do not redirect it.

## Troubleshooting

If sync fails, check the Gradle JVM and platform 37.0 first. Use one Gradle worker on memory-constrained computers. Escape drive colons in local.properties or let Studio regenerate it. If an update is rejected, compare signer fingerprints and version codes before doing anything that risks app data. For queued uploads check consent, network metering and background restrictions. Missing tracks can indicate weak GPS, unsupported overlays or unavailable OCR tools.

References include [AGP compatibility](https://developer.android.com/build/releases/agp-9-5-0-release-notes), [Gradle JVM compatibility](https://docs.gradle.org/current/userguide/compatibility.html), [built-in Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin) and [Android signing](https://developer.android.com/studio/publish/app-signing).
