# RoadPulse release requirements

Every Android version must ship as a complete, independently installable, release-signed APK. A fresh phone must be able to install and launch the app without any previous RoadPulse installation, saved preferences, local files or separate APK parts. Initialize required defaults on a fresh install. Preserve normal in-place upgrades using the same package and release signer and a higher version code.

Before marking an APK ready, run tools/check_release.py against the exact signed file on an empty disposable emulator. Check the displayed version, standalone startup and the relevant features. Document which checks passed and any outstanding checks. Keep the matching APK and SHA-256 file together. See BUILD_GUIDE.md. Do not publish debug or unsigned artifacts as releases.
