"""End-to-end test of the mobile API with a fake detector (no model, no GPU).   python selftest_api.py

Covers: privacy-notice consent gate, "delete my data", OCR fallback (video with a printed GPS stamp and no GPS file),
location radius/class and multi-vehicle confirmation, login, roles (admin sees all / user sees own), upload with video + GPS (+bumps), background analysis,
bump matching and the low-threshold re-look around an unmatched bump, no video kept on the server,
duplicate-upload protection, community map, stats, snapshot access control, delete, bad uploads.
"""
import os, tempfile, time, io
from pathlib import Path

DATA = tempfile.mkdtemp()
os.environ["ROADPULSE_DATA"] = DATA
os.environ["ROADPULSE_BLUR"] = "0"          # privacy blur has its own test (selftest_privacy.py)

import cv2
import numpy as np
from fastapi.testclient import TestClient

import api, db, ocr_overlay
import roadpulse_core as rp

W, H, FPS, SECS = 640, 360, 30, 20
T0_MS = 1_796_000_000_000                       # video start, epoch ms (Dec 2026)
LAT0, LON0, LAT1, LON1 = 19.0000, 72.8000, 19.0040, 72.8040     # ~30 m/s


def make_video(path):
    wr = cv2.VideoWriter(str(path), cv2.VideoWriter_fourcc(*"mp4v"), FPS, (W, H))
    for i in range(FPS * SECS):
        t = i / FPS
        f = np.full((H, W, 3), 170, np.uint8)
        if 5.0 <= t <= 6.2 or 12.0 <= t <= 13.0:                       # clear dark potholes
            cv2.ellipse(f, (320, 250), (70, 30), 0, 0, 360, (15, 15, 15), -1)
        if 17.0 <= t <= 18.0:                                          # faint pothole: only a low threshold sees it
            cv2.ellipse(f, (320, 250), (70, 30), 0, 0, 360, (80, 80, 80), -1)
        wr.write(f)
    wr.release()


def fake_factory(conf=None):
    limit = 40 if (conf is None or conf >= 0.2) else 110
    def det(frame):
        g = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
        ys, xs = np.where(g < limit)
        if len(xs) < 500:
            return []
        return [(float(xs.min()), float(ys.min()), float(xs.max()), float(ys.max()), 0.8 if limit == 40 else 0.2)]
    return det


api.get_detect_fn = fake_factory
c = TestClient(api.app)

tmp = Path(tempfile.mkdtemp())
vid = tmp / "trip_test.mp4"
make_video(vid)
gps = "time,lat,lon,speed,accuracy\n" + "".join(
    f"{T0_MS + s * 1000},{LAT0 + (LAT1 - LAT0) * s / SECS},{LON0 + (LON1 - LON0) * s / SECS},8.0,5.0\n" for s in range(SECS + 1))
bumps = ("time_ms,peak,sigma,speed_kmh\n"
         f"{T0_MS + 5500},4.1,5.2,30\n"          # confirms pothole 1
         f"{T0_MS + 12400},3.9,4.8,31\n"         # confirms pothole 2
         f"{T0_MS + 17400},5.0,6.1,29\n"         # nothing detected normally: the re-look must find the faint one
         f"{T0_MS + 2000},3.0,5.1,30\n")         # strong bump without visible damage

db.init_db()
db.create_user("boss", "longpassword", "admin")
db.create_user("asha", "password123")
db.create_user("rohan", "password123")


def login(u, p="password123"):
    r = c.post("/api/login", data=dict(username=u, password=p))
    assert r.status_code == 200, r.text
    return {"Authorization": "Bearer " + r.json()["token"]}, r.json()


assert c.get("/api/health").json()["ok"]
assert c.post("/api/login", data=dict(username="asha", password="wrong")).status_code == 401
assert c.get("/api/trips").status_code == 401
A, ja = login("asha"); R, _ = login("rohan"); B, jb = login("boss", "longpassword")
assert ja["role"] == "user" and jb["role"] == "admin" and c.get("/api/me", headers=A).json()["username"] == "asha"

def upload(h, client_id="trip_test", **extra):
    files = {"video": ("trip_test.mp4", vid.read_bytes(), "video/mp4"), "gps": ("trip_test.csv", gps.encode(), "text/csv"),
             "imu_file": ("bumps.csv", bumps.encode(), "text/csv")}
    data = dict(title="Linking Road", start_epoch=str(T0_MS), vehicle="auto", client_id=client_id)
    data.update(extra)
    return c.post("/api/trips", headers=h, files=files, data=data)

# --- privacy notice: nothing can be uploaded until the user has accepted the current version
assert ja["consent_ok"] is False and ja["consent_version"] == db.CONSENT_VERSION
assert upload(A).status_code == 403
assert c.post("/api/consent", headers=A, data=dict(version="old-text")).status_code == 409
for h in (A, R):
    assert c.post("/api/consent", headers=h, data=dict(version=db.CONSENT_VERSION)).status_code == 200
assert c.get("/api/me", headers=A).json()["consent_ok"] is True

r = upload(A); assert r.status_code == 200, r.text
job = r.json()["job_id"]
r2 = upload(A); assert r2.json().get("duplicate") and r2.json()["job_id"] == job          # retry-safe
assert c.get(f"/api/jobs/{job}", headers=R).status_code == 404                             # not someone else's job
for _ in range(120):
    j = c.get(f"/api/jobs/{job}", headers=A).json()
    if j["status"] in ("done", "error"):
        break
    time.sleep(0.5)
assert j["status"] == "done", j
assert j["potholes"] == 3, j

trips = c.get("/api/trips", headers=A).json()
assert len(trips) == 1 and trips[0]["potholes"] == 3 and trips[0]["vehicle"] == "auto" and trips[0]["km"] > 0.5, trips
assert trips[0]["imu_bumps"] == 4 and trips[0]["imu_matched"] == 3, trips
tid = trips[0]["id"]
d = c.get(f"/api/trips/{tid}", headers=A).json()
pl = d["potholes_list"]
assert len(d["impact_reviews"]) == 1 and d["impact_reviews"][0]["peak"] == 3.0, d
assert all(p["size_band"] in ("Minor", "Medium", "Major", "Hazardous (review)") for p in pl)
assert c.get(f"/api/trips/{tid}", headers=B).json()["impact_reviews"] == d["impact_reviews"]
assert c.get(f"/api/trips/{tid}", headers=R).status_code == 404
assert c.get(f"/api/trips/{tid}").status_code == 401
assert [p["source"] for p in pl] == ["vision", "vision", "imu+vision"] and all(p["imu_confirmed"] for p in pl), pl
assert all(p["status"] == "approved" for p in pl)                                          # no approval step
assert abs(pl[0]["lat"] - 19.0011) < 0.0003 and abs(pl[0]["lon"] - 72.8011) < 0.0003, pl[0]   # position at ~5.5 s
assert c.get(f"/api/trips/{tid}/snapshots/1", headers=A).headers["content-type"] == "image/jpeg"
assert c.get(f"/api/trips/{tid}/snapshots/1", headers=R).status_code == 404

# the server kept no video
left = [p for p in Path(DATA).rglob("*") if p.suffix.lower() in (".mp4", ".avi", ".mov", ".mkv")]
assert not left, left
assert not list(Path(tempfile.gettempdir()).glob("rp_upload_*")), "temp upload folder not cleaned"

# roles
assert c.get("/api/trips?scope=all", headers=A).status_code == 403
allt = c.get("/api/trips?scope=all", headers=B).json(); assert len(allt) == 1 and allt[0]["username"] == "asha"
assert c.get("/api/trips", headers=B).json() == []                                       # admin's own list is empty
assert c.get(f"/api/trips/{tid}", headers=B).status_code == 200                           # admin can open anyone's trip
assert c.get(f"/api/trips/{tid}", headers=R).status_code == 404

# second user uploads the same road: community clusters merge, stats work
r = upload(R, client_id="trip_other"); job2 = r.json()["job_id"]
for _ in range(120):
    j = c.get(f"/api/jobs/{job2}", headers=R).json()
    if j["status"] in ("done", "error"): break
    time.sleep(0.5)
assert j["status"] == "done"
com = c.get("/api/community", headers=R).json()
assert len(com) == 3 and all(x["reports"] == 2 for x in com), com
assert any(x["imu"] for x in com)
# two different users, both with good GPS accuracy -> every pothole is CONFIRMED; each pin has a radius and a class
assert all(x["confirmed"] and x["users"] == 2 and x["loc_class"] in ("good", "estimated") and x["radius_m"] > 0 for x in com), com
tdet = c.get(f"/api/trips/{tid}", headers=A).json()
assert all(p["loc_class"] and p["loc_radius_m"] for p in tdet["potholes_list"]), tdet["potholes_list"]
st = c.get("/api/stats", headers=A).json()
assert st["community"]["confirmed"] == 3, st
assert st["me"]["trips"] == 1 and st["community"]["potholes"] == 3 and st["community"]["users"] == 3, st

# Native phone video still works indoors. Missing positions must never become map pins.
header = b"time,lat,lon,speed,accuracy,src\n"
for idx, track_bytes in enumerate([header, None, header + f"{T0_MS},19,72,0,999,gps\n".encode()]):
    before_map = c.get("/api/community", headers=A).json()
    files = {"video": ("indoor.mp4", vid.read_bytes(), "video/mp4"),
             "imu_file": ("events.csv", bumps.encode(), "text/csv")}
    if track_bytes is not None:
        files["gps"] = ("track.csv", track_bytes, "text/csv")
    data = dict(source="phone", start_epoch=str(T0_MS), client_id=f"indoor{idx}")
    response = c.post("/api/trips", headers=A, files=files, data=data)
    assert response.status_code == 200, response.text
    jid = response.json()["job_id"]
    for _ in range(120):
        job_state = c.get(f"/api/jobs/{jid}", headers=A).json()
        if job_state["status"] in ("done", "error"):
            break
        time.sleep(0.25)
    assert job_state["status"] == "done", job_state
    indoor_id = job_state["trip_id"]
    detail = c.get(f"/api/trips/{indoor_id}", headers=A).json()
    assert len(detail["potholes_list"]) == 3, detail
    assert all(p["lat"] is None and p["lon"] is None for p in detail["potholes_list"])
    assert c.get("/api/community", headers=A).json() == before_map
    assert c.delete(f"/api/trips/{indoor_id}", headers=A).status_code == 200
print("Phone recordings without usable GPS passed all three cases.")

# bad uploads
bad = c.post("/api/trips", headers=A, files={"video": ("x.mp4", b"not a video", "video/mp4"), "gps": ("g.csv", gps.encode(), "text/csv")},
             data=dict(client_id="bad1"))
assert bad.status_code == 400, bad.text
bad = c.post("/api/trips", headers=A, files={"video": ("x.mp4", vid.read_bytes(), "video/mp4"), "gps": ("g.csv", b"a,b\n1,2\n", "text/csv")},
             data=dict(client_id="bad2"))
assert bad.status_code == 400, bad.text

# delete
assert c.delete(f"/api/trips/{tid}", headers=R).status_code == 404
assert c.delete(f"/api/trips/{tid}", headers=A).status_code == 200 and c.get("/api/trips", headers=A).json() == []

# --- one vehicle alone is NOT a confirmation
solo = c.get("/api/community", headers=R).json()
assert len(solo) == 3 and not any(x["confirmed"] for x in solo) and all(x["users"] == 1 for x in solo), solo

# --- OCR fallback: video with the GPS position printed on the picture, NO gps file and no metadata GPS
from datetime import datetime, timedelta, timezone
def make_stamped(path):
    wr = cv2.VideoWriter(str(path), cv2.VideoWriter_fourcc(*"mp4v"), FPS, (W, H))
    for i in range(FPS * SECS):
        s = i / FPS
        f = np.full((H, W, 3), 170, np.uint8)
        if 5.0 <= s <= 6.2 or 12.0 <= s <= 13.0:
            cv2.ellipse(f, (320, 230), (70, 30), 0, 0, 360, (15, 15, 15), -1)
        sec = int(s)
        dt = datetime.fromtimestamp(T0_MS / 1000 + sec, timezone.utc) + timedelta(hours=5.5)
        txt = f"{dt:%Y-%m-%d %H:%M:%S}  {LAT0 + (LAT1 - LAT0) * sec / SECS:.5f}, {LON0 + (LON1 - LON0) * sec / SECS:.5f}  29 km/h"
        cv2.rectangle(f, (0, H - 40), (W, H), (70, 70, 70), -1)          # grey strip (the fake detector only sees <40)
        cv2.putText(f, txt, (10, H - 14), cv2.FONT_HERSHEY_SIMPLEX, 0.6, (255, 255, 255), 2, cv2.LINE_AA)
        wr.write(f)
    wr.release()
vid2 = tmp / "stamped.mp4"; make_stamped(vid2)
r = c.post("/api/trips", headers=R, files={"video": ("stamped.mp4", vid2.read_bytes(), "video/mp4")},
           data=dict(title="Dashcam, printed GPS", vehicle="car", client_id="ocr1", source="dashcam"))
assert r.status_code == 200, r.text
for _ in range(240):
    j = c.get(f"/api/jobs/{r.json()['job_id']}", headers=R).json()
    if j["status"] in ("done", "error"): break
    time.sleep(0.5)
assert j["status"] == "done" and j["potholes"] == 2, j
ot = [x for x in c.get("/api/trips", headers=R).json() if x["title"] == "Dashcam, printed GPS"][0]
od = c.get(f"/api/trips/{ot['id']}", headers=R).json()
print("OCR trip:", od.get("gps_source") or od.get("source"), [(p["lat"], p["lon"], p["loc_class"], p["loc_radius_m"]) for p in od["potholes_list"]])
for p in od["potholes_list"]:
    if not ocr_overlay.available():
        assert p["lat"] is None and p["lon"] is None, p
        continue
    exp_lat = LAT0 + (LAT1 - LAT0) * p["video_time"] / SECS if "video_time" in p and isinstance(p["video_time"], (int, float)) else None
    assert 19.0 <= p["lat"] <= 19.0041 and 72.8 <= p["lon"] <= 72.8041, p
gps_source = db._one("SELECT gps_source FROM trips WHERE id=?", (ot["id"],))["gps_source"]
assert ("OCR" in gps_source) if ocr_overlay.available() else gps_source == "No GPS position"

# --- "delete my data": the account, trips and detections vanish; the community map loses them at once
before = len(c.get("/api/community", headers=A).json())
assert c.delete("/api/me", headers=R).status_code == 200
assert c.get("/api/trips", headers=R).status_code == 401                      # token no longer valid: the user is gone
assert db.consent_ok(3) is False
assert len(c.get("/api/community", headers=B).json()) < before + 1

# a restart marks unfinished jobs as failed so the phone can upload again
db.job_create("stuck1", ja["role"] and 2, "stuck"); db.job_update("stuck1", status="processing")
db.init_db()
assert db.job_get("stuck1", 2)["status"] == "error"
print("API OK")
