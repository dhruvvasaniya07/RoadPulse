# RoadPulse v2.3 Build 19 · Navigation estimates

## How to use it

Open Community map with GPS enabled. While parked, choose a destination and request directions. Check the route duration, arrival time in the phone's time zone and route distance. Compare time and pothole reports to request alternatives. The comparison selects the quickest estimate. If a route has fewer mapped reports, select that card to trade time for fewer reports. Routes may have different reporting coverage. A report count cannot establish road safety or smoothness.

## What changed

- Geoapify requests use the approximated traffic model through the authenticated Azure endpoint. This adjusts likely busy roads without live traffic observations. Existing clients retain free-flow routing. OSRM estimates are labelled separately.
- The preview uses the routing provider's duration in seconds. The clock uses the phone's time format. During navigation, the estimate uses the remaining fraction of route distance. The clock refreshes every five seconds and as GPS updates arrive.
- The phone smooths recent GPS speed over approximately 40 seconds. It waits 10 seconds before increasing the influence of speed over the next minute. Changes are limited to between 79% and 148% of the distance-based estimate. This avoids extreme predictions after a single stop. The speed adjustment resets when GPS is lost or the route changes.
- Automatic rerouting retains a compared route preference when report data remains available. A missing fix or an off-route position suppresses the driving ETA.
- Neither speed adjustment history nor ETA history is uploaded by this feature. Navigation requests still share route endpoints with the routing provider. Comparing routes can send those endpoints to OSRM. Recording a trip has separate GPS and upload settings.

## Limitations and road testing

Congestion, signals and different road speeds along the route can change the actual arrival time. A preview is not a measured prediction error. Have a passenger record predicted and actual arrival times on the same route across peak and off-peak trips. Compare against another navigation app using the same start, destination, departure time and route. Report median absolute error in minutes and whether forecasts consistently arrive early or late. Avoid interacting with a phone while driving.

## Verification

All 26 Android unit tests passed, including ETA progress, speed smoothing, invalid samples and display rounding. Azure returned build 19 after rollback backup, a sample route, map authentication checks and service health verification. Local access and retention tests passed.

Both signed APKs passed clean launch checks on Android API 36 and upgraded in place from build 18 in the Samsung owner profile. The two other profiles have neither edition installed. The driver APK's ETA calculation ran on the emulator with synthetic positions. At the midpoint of a 10 km route, 120 seconds of simulated 5, 10 and 18 m/s samples yielded 13, 9 and 7 minutes remaining respectively. This checks the calculation, not live route accuracy. A signed-in driver preview displayed the route and arrival estimate. Actual driving times remain unverified.

## Signed APK

SHA-256

    d9f2219ea09a54e279bf0a8eb3bd85af9a5e0f0d51efb1e58a3f5a7753bb10c7  RoadPulse_v2.3_user_build19.apk
