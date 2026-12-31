# RoadPulse v2.3 • Build 25 candidate

## Changes since Build 20

- 21. In route preview tap Voice to cycle English, Hindi, Gujarati and off. Install the required Android voices first. The map must stay open. Unavailable speech leaves the visual warning active.
- 22. Preview shows stretches with at least two reports in 150 m. During guidance a separate cue appears up to 500 m before a group. Individual alerts take precedence. Identical paths are collapsed in Compare.
- 23. The updated server flags low-visibility samples and wet-mode impacts in trip analysis. Poor evidence can prevent a trip from suggesting a repair. No new model weights or claims of rain accuracy.
- 24. Maintenance staff can prioritize repeat reports and inspect apparent growth. These are experimental visual signals.
- 25. After obtaining directions, open Upcoming turns to see up to six cues or Use cached route to suspend new tile requests and rerouting. GPS works with the current route and loaded reports while the map stays open. Some tiles may be missing. Resume online before requesting another route. This does not turn off other app networking or save a route across restarts.

Check the preview while parked. Real-world accuracy, audio availability and coverage still need validation.

## Pilot checks

Release signer matches Build 20. Fresh launch and in-place upgrade from 20 passed on an Android 16 emulator. Android System UI stalled on the first Driver check. The clean retry passed. 31 Android tests passed. Sign-in, GPS, voice packs, actual driving and field maintenance decisions need device testing. This pilot does not include full offline maps, a predictive model, or new damage classes.

## Signed pilot checksum

    c5271c416259f583eb29a8310cb075831aeb77fe1f50728258b4bc818b3b5b7a  RoadPulse_v2.3_user_build25.apk
