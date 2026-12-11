# RoadPulse v2 — what you have and how to use it

This package is an **overlay for your GitHub repo** (`dhruvvasaniya07/RoadPulse`). The folders match the repo, so you copy them on top of what you already have.

```
RoadPulse_full/
├── START_HERE.md                 ← this guide
├── app/                          ← Android app (copy over your Android Studio project's app/ folder)
├── gradle/libs.versions.toml     ← updated library versions (replace the existing file)
├── server/                       ← server: API, database, detection pipeline (copy over your server/ folder)
└── deploy/                       ← free cloud hosting files (Docker + automatic HTTPS)
```

---

## 0. The honest status (read this first)

| Part | What I could do here | Status |
|---|---|---|
| **Server** (accounts, roles, upload, analysis, bump matching, privacy blur, community map, stats, migration of your old database) | Ran it with a synthetic video, a stand-in detector and fake phones | **Tested: 4 test suites pass** (`selftest_api.py`, `selftest_db.py`, `selftest.py`, `selftest_privacy.py`) |
| **Bump detector** (the vehicle-calibrated IMU logic) | Compiled with the real Kotlin compiler and unit-tested with simulated vibration | **Tested** |
| **Android app** (screens, recording service, uploads, map) | Written carefully against the Stitch design, but this sandbox has no Android SDK | **NOT compiled, NOT run.** Expect to fix a few small red errors on the first build. Send me the exact error text and I will fix it. |
| **Privacy blur with the real people/vehicle model** | Geometry and the fail-safe were tested; the real `yolov8n` model could not be installed here (disk) | **Test it once on your server** (step 6.5) |
| **Free cloud deployment** | Files written from the standard recipe | **Not run.** The first `docker compose up` is the real test |
| **Real-road accuracy** | — | **Unknown.** Your model's recall on the public dataset was 0.55. Only your own road tests can tell more |

---

## 1. What changed, in plain words

**Accounts and roles.** One login screen. A normal user sees only their own trips. An **admin** gets an "All users" switch on the Trips screen and can open anybody's trip. Make an admin with `manage_users.py` (step 3).

**No admin approval.** New detections go straight to the community map. A detection shows on the map if the model is at least 30% confident **or** the phone also felt a bump there (two independent signals). An admin can still reject a wrong one on the website.

**No video kept on the server.** The uploaded video is deleted as soon as analysis ends (or fails). The only pictures kept are one snapshot per pothole, with heads of people and the lower band of vehicles (number plates) pixelated. If the blur model is missing the server blurs the *whole* snapshot instead of saving it readable.

**Recording that survives the screen turning off.** A foreground service records the trip in parts (1, 2 or 5 minutes). Each part has its own video, GPS file and bump file. A notification shows while recording and has a Stop button.

**Dashcam-style stamp.** Date, time, latitude/longitude and speed are burned into the recorded video, like your dashcam.

**Bump tagging (IMU).** The phone learns what a calm road feels like for your vehicle type (Two-wheeler 60 s, Auto 60 s, Car 90 s, Bus/Truck 120 s, above 10 or 15 km/h), then logs jolts that are several standard deviations above that baseline. The server (a) marks detections that have a bump within 2 seconds as *bump confirmed*, and (b) takes a second, more sensitive look at the video around strong bumps that the camera model missed.

**Loop mode** (optional): keeps only parts in which the phone felt a bump, plus the part before it. Saves storage.

**Automatic upload** with WorkManager: waits for Wi-Fi (switchable), retries when the network drops, and resumes polling the server for the result. A recording is never uploaded twice (the server recognises the recording name).

**Notifications** when a trip has been analysed (local notifications; no Firebase needed).

**Dashcam import** (Upload tab): pick the dashcam video, and optionally its GPS file (`.gpx`, `.nmea`, `.csv`). If the GPS is stored inside the video, leave the GPS file empty — the server tries to read it with ExifTool.

**Community map inside the app** (OpenStreetMap, no API key) and a **trip detail** screen with pothole snapshots, coordinates and confidence.

---

## 2. About the logo and design

**Logo chosen:** `image.png` — the navy road with the teal pulse line and mint peak (also shown as the horizontal lockup in `image (1).png`). Reasons: it uses exactly the three brand colours of the design system (navy `#1B2A41`, teal `#2C6E63`, mint), it reads clearly at launcher-icon size, and it is a single flat shape with no thin hairlines, unlike the busier waveform-in-a-square versions.
The file had a solid white background, so I cut out the outer white (the white lane dashes inside the road are kept) and made a **dark-mode variant** (the navy road becomes light blue-grey so it is visible on dark screens). Look closely at the icon edges: if you see a faint grey halo, export the logo from your design tool as a transparent PNG and replace `app/src/main/res/drawable-nodpi/logo_mark.png`.

**Design:** colours, fonts (Crimson Pro, Roboto, PT Mono — bundled in the app), shapes, 80 dp bottom bar with the 64×32 pill, the dark Record screen, and all five Stitch screens are implemented. Where the Stitch screens contained *sample* content, I connected real data instead:

| Stitch sample | In the app |
|---|---|
| "Rahul", "Mumbai Auto #402" | your username and your vehicle type/name |
| "318 potholes", "42 community trips" | real numbers from the server |
| "Community Map — Coming soon" sectors | a real community map |
| "Verified" tag | "Analysed" |
| "Camera 1" | removed (there is one camera) |
| state-switcher strips (Default / Loading / Empty…) | removed: they were for design review; the real states are built in |
| Activity timeline | built from your real trips |

Added because you asked for the features but Stitch had no screen for them: a **Recording options** card on the Record screen, a **Wi-Fi only** switch and **Import dashcam video** on the Upload screen, **Trip detail** and **Map** screens, and the **account / appearance** card at the bottom of Trips (Sign out, System/Light/Dark). The bell icon opens Android's notification settings (there is no in-app inbox).

---

## 3. Server on your laptop (15 minutes) — do this first

1. Copy the new `server/` files over your existing `server/` folder (overwrite when asked). Keep your `models/best.pt`.
2. Open a terminal in `server/` and install:
   ```
   pip install -r requirements_api.txt
   ```
3. Run the tests (all four must print OK / ALL OK; the privacy test prints "COCO model part SKIPPED" if the model can't download — that's fine on a laptop without internet):
   ```
   python selftest_api.py
   python selftest_db.py
   python selftest.py
   python selftest_privacy.py
   ```
4. Create your admin account (password at least 8 characters):
   ```
   python manage_users.py add-admin dhruv YourPasswordHere
   ```
   Already created an account in the app or website? Promote it: `python manage_users.py make-admin dhruv`. Check with `python manage_users.py list`.
5. Start the API: double-click `run_api.bat` (or `python -m uvicorn api:app --host 0.0.0.0 --port 8000`).
6. On the **phone's browser** open `http://YOUR-PC-IP:8000/api/health`. You must see `{"ok":true,...}`. If not: same Wi-Fi? Windows Firewall → allow Python on private networks.

Your existing database is upgraded automatically (new columns are added; your old trips stay).

## 4. Put the app into Android Studio

1. Close Android Studio. In your project folder (`...\AndroidStudioProjects\RoadPulse`) **copy this package's `app/` and `gradle/` folders on top**, answering "Replace" to everything.
2. **Delete these old files** (they would clash with the new ones and give "Redeclaration" errors):
   - `app\src\main\java\com\roadpulse\app\TripRecorder.kt`
   - the folder `app\src\main\java\com\roadpulse\app\ui\` (the old template theme)
3. Open the project, click **Sync Now**. First sync downloads CameraX 1.4.2, WorkManager, osmdroid.
4. Open `Core.kt` and set `DEFAULT_SERVER` to your server address (laptop IP for now, `https://...` after step 6). Users can also change it on the sign-in screen (Server chip).
5. Press **▶ Run** with your Samsung F15 connected (USB debugging on).
6. **If you see red errors:** copy the *exact* red text (file, line, message) into a message to me. Do not retype it. Typical first-build issues: a deprecated Compose function, a missing import, or a version number Gradle cannot find.

## 5. First real test (30 minutes, outdoors)

1. Sign in (or Create account). The Server chip should say **Connected**.
2. Record tab → allow Camera, Location, Notifications. Pick your **vehicle type**. Wait for **Good fix** / "GPS satellite lock active".
3. Mount the phone, tick the checklist, **Start recording**. Drive smoothly above 10 km/h for 60–120 seconds so the motion sensor calibrates (the Trip screen shows "Calibrating %" → "Ready").
4. Drive over a known pothole or speed breaker. The bump counter should go up.
5. **Lock the screen**, wait 30 seconds, unlock: the timer must have kept counting. (If it stopped: Samsung battery settings — see 8.)
6. Stop. Open Upload: the part uploads automatically when on Wi-Fi (or tap Upload). Watch Uploading → Analysing → Done, and a notification.
7. Trips tab → open the trip → check the snapshot (people and plate areas should be pixelated), the coordinates, and **Show on map**.
8. Sign in as a second normal user: they must not see your trip. Sign in as the admin: switch to **All users**.

## 6. Free cloud server (Oracle Cloud "Always Free") — for real users

Why Oracle: it is the only free option I know that gives a *permanent disk* and enough memory (the YOLO model needs ~1–2 GB RAM; most free web hosts give 512 MB and reset their disk, which would erase your database).

> **Check before you rely on it.** Recent reports say Oracle cut the free ARM machine to **2 CPUs / 12 GB RAM** in 2026 (it used to be 4 / 24); official pages I found disagree. Either size is enough. Oracle also needs a card for identity check, may show "Out of capacity" in busy regions (retry later or try another availability domain), and reclaims instances that stay almost idle for a long time. Keep a backup of the `data/` folder.

1. Create an Oracle Cloud account. Create a VM: **Ubuntu 22.04/24.04, shape VM.Standard.A1.Flex (Always Free eligible)**, 2 OCPU / 12 GB, add your SSH key, assign a public IP.
2. In the VM's **Security List / Network Security Group**, add ingress rules for TCP **80** and **443** from `0.0.0.0/0`.
3. On the VM (Ubuntu images also block ports in their own firewall):
   ```
   sudo iptables -I INPUT -p tcp --dport 80 -j ACCEPT
   sudo iptables -I INPUT -p tcp --dport 443 -j ACCEPT
   sudo apt update && sudo apt install -y docker.io docker-compose-v2 git
   sudo usermod -aG docker $USER      # then log out and back in
   ```
   (To keep the iptables rules after reboot: `sudo apt install -y iptables-persistent`.)
4. Get two free names at **duckdns.org** (e.g. `roadpulse-api` and `roadpulse-web`) and point both at the VM's public IP.
5. Put the project on the VM (`git clone` your repo, or copy the folders with `scp`). Then:
   ```
   cd RoadPulse/deploy
   cp .env.example .env        # edit the two domain names
   mkdir -p data models
   # copy your best.pt into deploy/models/
   docker compose up -d --build
   ```
   The first build takes 10–20 minutes (it installs PyTorch and downloads the small privacy model).
6. Create the admin on the server: `docker compose exec api python manage_users.py add-admin dhruv YourPasswordHere`
7. Check `https://roadpulse-api.duckdns.org/api/health` in any browser. Put that address in `DEFAULT_SERVER` (Core.kt) and rebuild the app. In `AndroidManifest.xml` you may now remove `android:usesCleartextTraffic="true"`.
8. **Test the privacy blur once:** upload a short clip with people and cars, open the trip detail, look at the snapshots. Also run on the server: `docker compose exec api python selftest_privacy.py` — it should now print "COCO model OK".
9. **Back up** `deploy/data/` regularly (it holds the database and snapshots).

Server speed: it analyses one video at a time. Roughly, a few minutes of 720p video takes a few minutes on a free CPU machine. Many users uploading at once will queue.

Fallback if Oracle gives you trouble: run `run_api.bat` on your laptop and use `cloudflared tunnel --url http://localhost:8000` for a temporary HTTPS address (changes every restart, demo use only).

## 7. Make an APK to share

Build → Build Bundle(s)/APK(s) → Build APK(s) → *locate*. Send `app-debug.apk` on WhatsApp/Drive; the receiver allows "Install unknown apps". Everyone needs to reach your server address. For the Play Store you would need a signed release build, a developer account fee and a privacy policy (you record video and location).

## 8. Samsung Galaxy F15 notes

- Settings → Apps → RoadPulse → **Battery → Unrestricted**, and add RoadPulse to *Never sleeping apps* (Settings → Battery → Background usage limits). Without this, One UI may stop recording with the screen off.
- Keep the phone **charging** and shaded; phones get hot behind a windshield.
- Use one fixed mount. A phone that wobbles in its holder produces false bumps.

## 9. Dashcam HPF499X

I could not verify what this dashcam stores. Find out before relying on it, on your PC:
```
exiftool -ee -G1 -a -s YOURCLIP.MP4 | findstr /i "gps latitude longitude"
```
- If GPS lines appear → import the video alone (leave the GPS file empty).
- If the dashcam writes a separate `.nmea`, `.gpx` or `.csv` next to the video → pick that file too.
- If neither, the text printed on the picture is just pixels: the server cannot use it (that would need OCR).

## 10. Where to tune things

| What | Where |
|---|---|
| Bump sensitivity per vehicle (σ, calibration time, minimum speed) | `BumpDetector.kt`, enum `VehicleType` — **my defaults are starting values; tune after test drives, and compare with the σ values on your slide 6** |
| Absolute minimum jolt (m/s²) | `BumpDetector.ABS_FLOOR` |
| Model confidence | env `ROADPULSE_CONF` (server, default 0.25) |
| Minimum confidence for the community map | env `ROADPULSE_COMMUNITY_MIN_CONF` (default 0.30) |
| Re-look sensitivity around bumps | `imu.py`: `RESCAN_CONF`, `RESCAN_MIN_SIGMA` |
| Model file | env `ROADPULSE_WEIGHTS` (any YOLOv8 `.pt`). To try the other repo you found, put its weights next to `best.pt`, point this variable at it and compare both on the **same** clips. I did not evaluate that repo. |
| Turn the blur off (not recommended) | env `ROADPULSE_BLUR=0` |

## 11. What you can safely say in your presentation

- "The app records road video with GPS and a motion sensor, calibrated to the vehicle type, and uploads it automatically on Wi-Fi."
- "The server runs the pothole model, confirms detections with bump data, blurs people and plates in the saved snapshots, deletes the video, and shows detections on a community map. Users see only their own trips; admins see all."
- Say "field testing in progress" until you have driven real roads with it. Quote model numbers exactly as measured (precision 0.73, recall 0.55, mAP@0.5 0.60 on the public dataset).
- Your slide 7 lists *privacy blur*, *loop buffer*, *IMU-tagged evidence* — these are now implemented, but only tested with simulated data here. Do not call them field-validated yet.

## 12. Troubleshooting

| Symptom | Fix |
|---|---|
| Red "Redeclaration" errors | You didn't delete `TripRecorder.kt` and the old `ui/` folder (step 4.2) |
| "Could not resolve androidx.camera:camera-effects" | Check `libs.versions.toml`/internet; if 1.4.2 is not found use the newest 1.4.x or 1.5.x for **all six** CameraX lines |
| Login: "Can't reach the server" | Server not running / wrong IP / different Wi-Fi / firewall. Test `/api/health` in the phone's browser |
| Record screen says permission needed forever | Allow *Precise* location and Camera in app settings |
| Recording stops with the screen off | Step 8 battery settings |
| Upload stays "Queued" | Wi-Fi-only is on and you are on mobile data; switch it off in Upload tab |
| "The server forgot this upload" | The server restarted during analysis: tap Retry |
| Pins in the wrong place | GPS had no fix: wait for *Good fix* before pressing Start |
| 0 potholes | Normal on a smooth road. Lower `ROADPULSE_CONF` to 0.20 and retest |
| Map is blank | Needs internet for tiles; check the phone's connection |
