# RoadPulse v2.3 · build 18

## Changes since build 11

- Open Community map and choose the layers button. Automatic follows Android. Light and Dark override it for this app. Geoapify bright and Dark Matter tiles have an OpenStreetMap fallback.
- Search for a destination or drop a pin while parked. Preview directions, compare routes, and use turn cues, rerouting and voice alerts. Fewer reported potholes can mean a longer route. Travel times assume free-flow traffic on the primary service.
- Route endpoints and viewed areas can reach external providers. Search and routing use Azure and Geoapify. OSRM handles comparisons and fallback routing. Automatic rerouting can send updated positions.
- Trip details include experimental apparent-size categories and separate impact reviews. Wet-road hints and phone motion cannot confirm a hidden pothole or measure its depth. The server can select day and night detectors.

The driver distribution excludes admin tools. Its server folder is historical reference code. The signed APK was produced from the shared driver variant.

## Verification

Both editions upgraded in place from build 17 on a Samsung phone. Map modes were checked on the phone. The clean-install emulator checks were inconclusive. Real-road alert accuracy and travel times remain unverified.

The following identifies the locally tested artifact. [Download the APK and checksum](https://github.com/dhruvvasaniya07/RoadPulse/releases/tag/v2.3-build18).

| Field | Value |
| --- | --- |
| Package | com.roadpulse.app |
| APK | RoadPulse_v2.3_user_build18.apk |
| SHA-256 | 4ba3eb7b38f219c65fe2763d3a1355e7f5608182dcd1f0f691817555250546e7 |
| Version code | 18 |

The APK signature was verified and its signing certificate matched build 11 for this edition.
