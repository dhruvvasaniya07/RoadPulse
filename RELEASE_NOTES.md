# RoadPulse driver releases

## RoadPulse v2.3 for drivers

Build 11 is a signed, standalone Android testing release. Install the driver APK over an earlier signed driver build to keep your existing app data. You can also install it on a new device running Android 8.0 or later.

- Recording, upload consent and trip review work as in build 10. Uploaded footage uses server-side analysis. The driver APK does not bundle an on-device model.
- Review your automatic upload setting and the privacy notice before recording. New uploads processed under the retention notice can retain silent video for the trip owner and authorized administrators. Faces and license plates may remain visible.
- Detection boxes and locations are estimates. Do not rely on them for navigation or safety decisions.

Clean installation and upgrade from build 10 passed on an API 36 emulator. Build 8 upgraded and launched on a Samsung phone running API 37. Physical-device playback remains unverified.

Verify the APK with the accompanying SHA-256 file.

## Build 10

Build 10 updates consent for retaining silent video on new uploads. A complete signed APK and checksum are available on the v2.3 release page. The driver edition excludes the bundled on-device detection model. Use the driver package to upgrade an existing driver installation.
