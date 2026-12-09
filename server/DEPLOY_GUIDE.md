# RoadPulse v2: from zero to fleet phones (beginner guide)

## 0. What you are actually building
RoadPulse is a **web app**, not an installable Android app. It runs on one computer (the **server**).
Phones open it in **Chrome**, like a website, and can be added to the home screen so it looks like an app.
Nothing is installed on the phones, and the heavy work (the AI) runs on the server, not on the phone.

    Fleet phone  --records video + GPS-->  uploads to  -->  SERVER (your laptop or a cloud machine)
                                                              runs the model, saves results
    Admin (you)  --opens the same website-->  reviews photos, approves, sees the city map

## 1. How a fleet member records (the workflow)
1. Mount the phone on the windshield, camera facing the road, in landscape. Plug in power.
2. Open a GPS-logger app and start it. Recommended: **GPSLogger** by Mendhak (free, open source, Android).
   In its settings, log every 1 second and choose GPX (or CSV). Wait until it shows a GPS fix.
3. Open the normal Camera app and start recording video.
4. Drive. Do not lock or switch away from the apps (turn off battery saver for both).
5. Stop the video, then stop the logger.
6. Open RoadPulse in Chrome, sign in, **Analyse a video**, pick the video and the GPX file, press **Detect potholes**.
   (Later we can remove steps 2 and 5 with a single recording page. Ask me.)

## 2. Run the server on your laptop and open it from phones (do this first, free, 15 minutes)
### 2.1 Install (once)
1. Install **Python 3.10 or newer** from python.org. On Windows tick **"Add Python to PATH"**.
2. Install **ffmpeg** (needed so the result video plays in the browser).
   Windows: `winget install ffmpeg`. Mac: `brew install ffmpeg`.
3. Unzip `roadpulse_v2.zip`. Open a terminal inside the folder (Windows: open the folder, type `cmd` in the address bar, Enter).
4. Run: `pip install -r requirements.txt`  (this downloads PyTorch, so it takes a few minutes).

### 2.2 First start
5. Windows: double-click `run_for_phones.bat`. Mac/Linux: run `./run_for_phones.sh`.
6. On the laptop open `http://localhost:8501`. The first screen asks you to **create the admin account**. Do that.
7. Optional: `python seed_demo.py` first fills the app with SAMPLE data (fake, synthetic) so you can explore.
   Delete the `data` folder before real use.

### 2.3 Open it from a phone
8. Connect the laptop and the phone to the **same Wi-Fi** (a mobile hotspot from one phone works too).
9. Find the laptop's address. Windows: terminal, type `ipconfig`, look for **IPv4 Address** (like 192.168.1.23).
   Mac: System Settings, Wi-Fi, Details, IP address.
10. On the phone open Chrome and go to `http://192.168.1.23:8501` (use your number).
11. If it does not open, Windows Firewall is blocking it: when Windows asks "allow Python on private networks", click **Allow**.
12. Make it feel like an app: Chrome menu (three dots), **Add to Home screen**, **Install**. An icon appears.

### Limits of this setup
- Works only while the laptop is on, running the app, and on the same network.
- It is plain `http`, so do not reuse an important password. Make fleet passwords throwaway ones.

## 3. Let fleet members use it from anywhere (cloud server)
You need a small always-on computer on the internet with a **persistent disk** (the database and videos live there).
Streamlit Community Cloud erases files on restart, so it is **not suitable** for storing data.
Simplest route for a beginner:
1. Rent a small Linux VPS (DigitalOcean, Hetzner, AWS Lightsail or similar). A CPU-only 4 GB machine is enough to start.
2. Install Docker on it, copy this folder to it, then:
       docker build -t roadpulse .
       docker run -d --restart always -p 8501:8501 -v roadpulse-data:/data roadpulse
3. Put HTTPS in front (needed for safe logins). The easiest way is **Caddy** or a Cloudflare Tunnel, pointing at port 8501.
4. Fleet members open `https://your-domain` on their phones and add it to the home screen as above.
I have not been able to test the Dockerfile in my sandbox, so expect to fix a small thing or two. Send me any error.

## 4. A real Android app (APK) later
A native app would record the video and GPS together on the phone's own clock, and upload automatically on Wi-Fi.
It is a separate project (Android Studio, Kotlin or Flutter) and takes weeks for a beginner, so I recommend:
**competition demo = sections 1 and 2; pilot with a fleet = section 3; native app = future work.**

## 5. Admin quick tour
- **Review queue**: look at each snapshot, Approve or Reject. Only approved potholes appear on the Community map.
- **Overview**: totals, activity, hotspots (most reported). **All trips** and **Users**: manage everything.
- Back up the `data` folder (or the `/data` volume) regularly: it holds users, trips and videos.
- Passwords are stored hashed. Sessions end on browser refresh.
