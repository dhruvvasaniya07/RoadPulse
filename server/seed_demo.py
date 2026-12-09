"""Fills the app with SAMPLE data so you can try the admin and community screens.
The videos are synthetic (a grey frame with a dark patch) and the route is only approximate.
This is NOT real detection output - delete the data folder before collecting real data.
    python seed_demo.py"""
import random
import tempfile
import time
from pathlib import Path

import cv2
import numpy as np

import db
import roadpulse_core as rp

W, H, FPS, SECS = 640, 360, 30, 24
db.init_db()
if not db.has_admin():
    db.create_user("admin", "roadpulse-demo", "admin")
for name in ("asha", "rohan", "meera"):
    try:
        db.create_user(name, "roadpulse-demo")
    except ValueError:
        pass
users = {u["username"]: u["id"] for u in db.list_users()}
admin_id = users["admin"]

ROUTE = ((19.0596, 72.8295), (19.0612, 72.8306))   # approximate sample route (about 9 m/s)


def make_video(path, hits):
    wr = cv2.VideoWriter(str(path), cv2.VideoWriter_fourcc(*"mp4v"), FPS, (W, H))
    for i in range(FPS * SECS):
        t = i / FPS
        f = np.full((H, W, 3), 150, np.uint8)
        cv2.rectangle(f, (0, 0), (W, 120), (205, 190, 170), -1)
        cv2.line(f, (320, 120), (320, H), (230, 230, 230), 3)
        if any(a <= t <= b for a, b in hits):
            cv2.ellipse(f, (310, 260), (70, 28), 0, 0, 360, (15, 15, 15), -1)
        wr.write(f)
    wr.release()


def detect(frame):
    g = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
    ys, xs = np.where(g < 40)
    if len(xs) < 500:
        return []
    return [(float(xs.min()), float(ys.min()), float(xs.max()), float(ys.max()), random.uniform(0.35, 0.9))]


def run(user, title, hits, jitter_m, days_ago, approve):
    tmp = Path(tempfile.mkdtemp())
    vid = tmp / "sample.mp4"
    make_video(vid, hits)
    t0 = time.time() - days_ago * 86400
    pts = []
    for s in range(SECS + 1):
        k = s / SECS
        la = ROUTE[0][0] + (ROUTE[1][0] - ROUTE[0][0]) * k + random.gauss(0, jitter_m) / 111320
        lo = ROUTE[0][1] + (ROUTE[1][1] - ROUTE[0][1]) * k + random.gauss(0, jitter_m) / 111320
        pts.append((t0 + s, la, lo))
    trk = rp.GPSTrack.from_points(pts, "sample GPX")
    info = rp.video_info(vid)
    out = db.TRIPS_DIR / f"sample_{user}_{int(t0)}"
    res = rp.process_video(vid, detect, out, trk, rp.make_clock(trk, info), stride=2, tz_hours=5.5)
    tid = db.save_trip(users[user], title, "sample.mp4", res, "sample GPX", dict(h264=res["h264"], sample=True))
    db._x("UPDATE trips SET created_at=? WHERE id=?", (t0, tid))
    db._x("UPDATE potholes SET created_at=? WHERE trip_id=?", (t0, tid))
    ids = [p["id"] for p in db.trip_potholes(tid)]
    db.set_status(ids[:approve], "approved", admin_id)
    print(f"{user}: '{title}' -> {len(ids)} potholes ({approve} approved)")


random.seed(7)
run("asha", "SAMPLE · morning commute", [(5, 6.2), (12, 13), (19, 20)], 2.0, 6, 3)
run("rohan", "SAMPLE · evening ride", [(5, 6.2), (16, 17)], 2.5, 4, 2)
run("meera", "SAMPLE · cab shift", [(5, 6.2), (12, 13), (21, 22)], 2.0, 2, 1)
run("asha", "SAMPLE · weekend loop", [(12, 13), (19, 20)], 3.0, 1, 0)
print("\nSample logins (password: roadpulse-demo):  admin, asha, rohan, meera")
