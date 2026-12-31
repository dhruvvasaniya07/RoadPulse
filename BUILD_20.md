# RoadPulse v2.3 · Build 20 field pilot

## What to try while parked

1. In Community map, tap the vehicle name to cycle through Car, Motorcycle and Van. Set Monsoon before requesting directions if roads are wet.
2. Pin a destination, preview a route and check Road Health Index. Choose Compare to request alternatives. The vehicle pick weighs mapped hazards against travel time. You can override it by selecting the fastest or fewest-reports option.
3. When recording on a wet road, the Wet road setting and Monsoon map switch share the same in-memory setting. Turn it off when conditions change. The setting resets after process exit. It does not detect rain automatically.
4. The maintenance dashboard is restricted to administrators. Only a field-confirmed repair should remove an existing warning.

## How it works

- Road Health Index is a pilot score for the selected route. It uses reports with a location radius up to 25 m that match within 14 m of the route. Independent confirmation counts as 1 and an unconfirmed report counts as 0.45. A nearby IMU match multiplies that weight by 1.35. Weights halve every 90 days from upload. The score is 100 divided by (1 + weighted reports per km / 5), rounded and capped at 99, with a minimum distance denominator of 0.5 km. Under 100 m or with no matching reports in 90 days, it shows insufficient data. Reporting gaps and parallel roads can bias this measure.
- Vehicle preferences apply 12, 45 or 25 seconds per weighted report for car, motorcycle or van respectively. This changes route ranking only, never displayed journey duration. Routes still use driving directions without motorcycle-specific legal checks, height or weight limits. Profiles also select 8, 11 or 10 seconds of warning lead time, subject to distance caps.
- Monsoon increases the penalty by 70% and adds five seconds of warning lead time. It uses mapped reports and the recorder's sharp-impact video review. It cannot see through water or establish whether a road is flooded or safe.
- On new timestamped trips with suitable GPS, the server checks moving passes near previous reports. A match without a nearby detection or review stores the report ID with the trip. Two distinct follow-up accounts can trigger inspection. This is a review signal only. A confirmed repair hides the covered reports. Later detections remain visible. Refresh the map after changes.
- Review status, time and reviewer reference are linked to reports. Trip and report deletion remove the associated evidence from calculations. The portal uses existing admin credentials and keeps the access token in page memory. A new government identity system and municipal integration are outside this pilot.

## Field verification still needed

Compare scores and alert timing on surveyed routes. Test single and repeat reports, real and false repairs, adjacent roads, rain, night conditions and different phone mounts. Have a passenger record observations. Never drive into hazards to test.

## Verification

Both signed APKs passed fresh installation and build 19 upgrade startup on an Android 16 emulator. The Android suite passed 30 tests. Server API, map access, maintenance, authorization and retention tests passed. The production health endpoint returned build 20. The portal login page matched the staged HTML, and anonymous dashboard data access returned 401. Browser checks used simulated data. Signed-in Android route behavior, a production admin review and road testing remain unverified.

## Signed APK

SHA-256

    5a9c3eaa728e67ba6a4f857e9e52292fab27475c1533832daa619fcfb8bc1d5b  RoadPulse_v2.3_user_build20.apk
