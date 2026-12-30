"""RoadPulse mobile API (v2). Run:  uvicorn api:app --host 0.0.0.0 --port 8000

What the Android app does through this API:
  sign in / register, upload a video (+ GPS file + optional bump file), follow the analysis, list trips,
  see the community map, delete a trip. Admins can list every user's trips; normal users only see their own.

Privacy / storage rules built in:
  * the uploaded video is deleted as soon as the analysis finishes (or fails): the server keeps NO video;
  * the only pictures kept are one snapshot per pothole, with people's heads and vehicle plate areas pixelated;
  * detections go straight to the community map (no admin approval step); an admin can still reject a bad one
    on the website.
"""
from __future__ import annotations

import base64
import csv
import json
import hashlib
import hmac
import os
import secrets
import shutil
import tempfile
import threading
import time
import logging
import uuid
from contextlib import closing
from datetime import datetime
from pathlib import Path

from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, Response, UploadFile
from fastapi.responses import FileResponse

import db
import imu
import gpsfix
import ocr_recovery
import privacy
import roadpulse_core as rp

WEIGHTS = os.environ.get("ROADPULSE_WEIGHTS", "models/best.pt")
CONF = float(os.environ.get("ROADPULSE_CONF", "0.25"))
TZ_HOURS = float(os.environ.get("ROADPULSE_TZ", "5.5"))          # IST, only used for the local_time column
TOKEN_DAYS = 30
MAX_UPLOAD_MB = int(os.environ.get("ROADPULSE_MAX_MB", "1500"))
COMMUNITY_MIN_CONF = float(os.environ.get("ROADPULSE_COMMUNITY_MIN_CONF", "0.30"))
BLUR = os.environ.get("ROADPULSE_BLUR", "1") != "0"
VEHICLES = ("two_wheeler", "auto", "car", "bus_truck")

app = FastAPI(title="RoadPulse mobile API", version="2.3")
db.init_db()


def _init_sessions():
    # Keep pre-2.3 sessions on unchanged accounts. Revoke older tokens atomically
    # when a password, role or enabled state changes through any database writer.
    with closing(db._conn()) as conn, conn:
        conn.execute("BEGIN IMMEDIATE")
        if "session_version" not in {row[1] for row in conn.execute("PRAGMA table_info(users)")}:
            conn.execute("ALTER TABLE users ADD COLUMN session_version INTEGER NOT NULL DEFAULT 0")
        conn.execute("""CREATE TRIGGER IF NOT EXISTS invalidate_user_sessions
            AFTER UPDATE OF pw_hash, role, active ON users
            WHEN OLD.pw_hash != NEW.pw_hash OR OLD.role != NEW.role OR OLD.active != NEW.active
            BEGIN
                UPDATE users SET session_version = session_version + 1 WHERE id = NEW.id;
            END""")


_init_sessions()
_account_lock = threading.Lock()


# --------------------------------------------------------------------------- tokens
def _secret() -> bytes:
    p = db.DATA / "api_secret.key"
    db.DATA.mkdir(parents=True, exist_ok=True)
    if not p.exists():
        p.write_text(secrets.token_hex(32))
    return p.read_text().strip().encode()


def make_token(uid: int, session_version: int) -> str:
    expiry = int(time.time()) + TOKEN_DAYS * 86400
    body = base64.urlsafe_b64encode(f"{uid}:{expiry}:{session_version}".encode()).decode()
    sig = hmac.new(_secret(), body.encode(), hashlib.sha256).hexdigest()
    return f"{body}.{sig}"


def current_user(authorization: str = Header(default="")):
    try:
        body, sig = authorization.removeprefix("Bearer ").strip().split(".")
        good = hmac.new(_secret(), body.encode(), hashlib.sha256).hexdigest()
        if not hmac.compare_digest(sig, good):
            raise ValueError
        fields = base64.urlsafe_b64decode(body).decode().split(":")
        uid, exp, version = map(int, fields + ["0"] if len(fields) == 2 else fields)
        if exp < time.time():
            raise ValueError
    except Exception:
        raise HTTPException(401, "Please sign in again.")
    user = db.get_user(uid)
    if user is None or not user["active"] or user["session_version"] != version:
        raise HTTPException(401, "Account access changed. Please sign in again.")
    return user


# --------------------------------------------------------------------------- model + analysis
_model = None
_model_lock = threading.Lock()
_work_lock = threading.Lock()          # one video is analysed at a time (keeps a small server responsive)


NIGHT_HASH = "abfb2f7d273cd9a095d32ae0c740d230c35bb4cb3c6b1d0ccf510c89e420a03c"
_night_model = None


class AdaptiveDetector:
    """One brightness history per pass. Only load the verified model in dim scenes."""
    def __init__(self, conf=None):
        self.day = get_detect_fn(conf)
        self.conf = CONF if conf is None else conf
        self.night = None
        self.level = None
        self.dim = False
        self.night_frames = 0
        self.fallback = False

    def __call__(self, frame):
        import cv2
        global _night_model
        sample = cv2.resize(frame, (32, 24), interpolation=cv2.INTER_AREA)
        light = float(cv2.cvtColor(sample, cv2.COLOR_BGR2GRAY)[8:21].mean())
        self.level = light if self.level is None else 0.9 * self.level + 0.1 * light
        self.dim = self.level < (85 if self.dim else 58)
        if self.dim and not self.fallback:
            try:
                if self.night is None:
                    if _night_model is None:
                        path = Path(WEIGHTS).with_name("night_best.pt")
                        if hashlib.sha256(path.read_bytes()).hexdigest() != NIGHT_HASH:
                            raise ValueError("Unexpected night model")
                        _night_model = rp.load_model(str(path))
                    self.night = rp.make_detect_fn(_night_model, conf=self.conf)
                boxes = self.night(frame)
                self.night_frames += 1
                return boxes
            except Exception:
                self.fallback = True
        return self.day(frame)


def get_detect_fn(conf: float | None = None):
    """Loaded once, on first use. Tests replace this function with a fake."""
    global _model
    with _model_lock:
        if _model is None:
            _model = rp.load_model(WEIGHTS)
    return rp.make_detect_fn(_model, conf=conf if conf is not None else CONF)


def _snap_filter():
    return privacy.blur_snapshot if BLUR else None


# Only the uploading admin can watch their own demo. Keep one filtered sample
# in memory during the job. Ordinary uploads never enter this preview path.
_preview_lock = threading.Lock()
_previews = {}
_watch_until = {}


def _preview_detector(detect, job_id, uid, fps):
    import cv2
    index, next_sample, hold_hit = -2, 0.0, 0.0

    def sample(frame):
        nonlocal index, next_sample, hold_hit
        index += 2  # process_video samples frame zero and every second frame
        boxes = detect(frame)
        now = time.monotonic()
        # Prioritise a new hit and keep it visible long enough for the phone to poll.
        if not boxes and now < hold_hit:
            return boxes
        if now < next_sample and (not boxes or now < hold_hit):
            return boxes
        with _preview_lock:
            if _watch_until.get(uid, 0) <= now:
                return boxes
        next_sample = now + 0.8
        try:
            h, w = frame.shape[:2]
            scale = min(1.0, 800 / max(w, h))
            small = cv2.resize(frame, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA)
            image = privacy.blur_snapshot(small)
            rp._draw_boxes(image, [(x1*scale, y1*scale, x2*scale, y2*scale, c)
                                   for x1, y1, x2, y2, c in boxes])
            ok, jpg = cv2.imencode(".jpg", image, [cv2.IMWRITE_JPEG_QUALITY, 78])
            if ok:
                if boxes:
                    hold_hit = now + 2.5
                data = dict(frame=index + 1, seconds=round(index / fps, 2), boxes=len(boxes),
                            confidence=max((b[4] for b in boxes), default=0),
                            jpeg=base64.b64encode(jpg).decode("ascii"))
                with _preview_lock:
                    _previews[job_id] = data
        except Exception:
            logging.warning("Live sample unavailable")
        return boxes
    return sample


def _choose_clock(track, info, start_epoch):
    if start_epoch and track.absolute:                       # phone recording: exact start moment is known
        return rp.make_clock(track, info, "manual_utc", manual_epoch=start_epoch)
    ce = info.get("creation_epoch")
    if track.absolute and ce and track.t[0] - 60 <= ce <= track.t[-1]:   # dashcam clip inside a longer GPS log
        return rp.make_clock(track, info, "creation_time")
    return rp.make_clock(track, info, "first_fix")


def _run_job(job_id, user, video_path: Path, gps_path: Path | None, imu_path: Path | None, title: str,
             start_epoch: float | None, vehicle: str, client_id: str, source: str):
    last = {"p": -1.0}
    try:
        with _work_lock:
            db.job_update(job_id, status="processing")
            if gps_path is not None:                            # phone/dashcam GPS file: filter + smooth + uncertainty
                track = gpsfix.load_and_refine(gps_path.name, gps_path.read_bytes())
            elif source in ("phone", "demo"):
                # A phone recording can start indoors without a location lock.
                # Never infer a map pin from an old location burned into the image.
                track = None
            else:
                try:                                            # dashcam with GPS stored inside the video
                    track = gpsfix.refine_track(rp.parse_exiftool(video_path), source="video metadata GPS + smoothed")
                except Exception as meta_err:                   # no metadata GPS: read the position printed on the picture
                    try:
                        track, ocr_start, rep = ocr_recovery.track_from_video(video_path, tz_hours=TZ_HOURS)
                        start_epoch = start_epoch or ocr_start
                        track.source = f"OCR of printed stamp ({rep.get('parsed')}/{rep.get('samples')} frames read)"
                    except ValueError:
                        # A missing or unreadable stamp should still allow video analysis.
                        track = None
            info = rp.video_info(video_path)
            clock = _choose_clock(track, info, start_epoch) if track is not None else rp.make_clock(None, info)
            out = db.TRIPS_DIR / f"u{user['id']}_{datetime.now().strftime('%Y%m%d_%H%M%S')}_{job_id[:4]}"

            def cb(done, total, found):
                p = round(min(done / max(total, 1), 1.0) * 0.92, 3)      # last 8% = bump check + saving
                if p - last["p"] >= 0.01:
                    last["p"] = p
                    db.job_update(job_id, progress=p, found=found)

            detector = AdaptiveDetector()
            detect = detector
            if user["role"] == "admin":
                detect = _preview_detector(detect, job_id, user["id"], info["fps"])
            res = rp.process_video(video_path, detect, out, track, clock, stride=2, cooldown=1.5,
                                   min_hits=2, annotate=False, tz_hours=TZ_HOURS, progress_cb=cb,
                                   snap_filter=_snap_filter())
            reviews = []
            imu_stats = {}
            if imu_path is not None and start_epoch:
                bumps = imu.to_video_time(imu.parse_bumps(imu_path.read_bytes()), start_epoch, res["info"]["duration"])
                matched, unmatched = imu.match(res["events"], bumps)
                extra = imu.rescan_around(video_path, AdaptiveDetector(imu.RESCAN_CONF), unmatched, out, track, clock,
                                          TZ_HOURS, len(res["events"]) + 1, _snap_filter())
                reviews = imu.impact_reviews(unmatched, track, clock)
                res["events"].extend(extra)
                if extra:
                    res["files"] = rp.write_outputs(res["events"], out, track, clock, res["info"])
                imu_stats = dict(bumps=len(bumps), matched=matched + len(extra))
            frames = res["frames_analysed"]
            seconds = res["seconds"]
            analysis = f"Day {frames - detector.night_frames} · Night {detector.night_frames} frames"
            if detector.fallback:
                analysis += " · Night unavailable, using day model"
            if seconds > 0:
                analysis += f" · {frames / seconds:.1f} analyzed FPS · {seconds:.1f} s first pass"
            sizes = {str(e["id"]): imu.size_band(e["adjusted_area"])
                     for e in res["events"] if "adjusted_area" in e}
            settings = dict(analysis=analysis, sizes=sizes, conf=CONF, stride=2, weights=WEIGHTS, via="android", blur=BLUR, impact_reviews=reviews)
            trip_id = db.save_trip(user["id"], title or video_path.stem, video_path.name, res, track.source if track is not None else "No GPS position", settings,
                                   status="approved", vehicle=vehicle, client_id=client_id, imu=imu_stats,
                                   source=source)
            db.job_update(job_id, status="done", progress=1.0, trip_id=trip_id, potholes=len(res["events"]),
                          found=len(res["events"]))
    except Exception as ex:                                  # report the reason to the phone
        db.job_update(job_id, status="error", error="Analysis failed. Check the video and GPS data.")
        logging.error("Analysis failed (%s)", type(ex).__name__)
    finally:
        with _preview_lock:
            _previews.pop(job_id, None)
        shutil.rmtree(video_path.parent, ignore_errors=True)  # the server keeps no video, ever


# --------------------------------------------------------------------------- helpers
def _trip_json(t: dict, with_user: bool = False) -> dict:
    d = dict(id=t["id"], title=t["title"], created_at=t["created_at"], km=round(t["km"] or 0, 2),
             potholes=t["n_potholes"], duration_s=round(t["video_duration"] or 0), vehicle=t.get("vehicle") or "",
             imu_bumps=t.get("imu_bumps") or 0, imu_matched=t.get("imu_matched") or 0, source=t.get("source") or "")
    if with_user:
        d["username"] = t.get("username")
    return d


# --------------------------------------------------------------------------- endpoints
@app.get("/api/health")
def health():
    return {"ok": True, "time": time.time(), "version": app.version, "build": 8}


@app.post("/api/login")
def login(username: str = Form(...), password: str = Form(...)):
    try:
        user = db.verify_login(username, password)
    except ValueError as ex:
        raise HTTPException(403, str(ex))
    if user is None:
        raise HTTPException(401, "Wrong username or password.")
    return {"token": make_token(user["id"], user["session_version"]), "username": user["username"], "role": user["role"],
            "consent_ok": db.consent_ok(user["id"]), "consent_version": db.CONSENT_VERSION}


@app.post("/api/register")
def register(username: str = Form(...), password: str = Form(...)):
    try:
        db.create_user(username, password)
    except ValueError as ex:
        raise HTTPException(400, str(ex))
    return {"ok": True}


@app.get("/api/me")
def me(user=Depends(current_user)):
    return {"id": user["id"], "username": user["username"], "role": user["role"],
            "consent_ok": db.consent_ok(user["id"]), "consent_version": db.CONSENT_VERSION}


@app.post("/api/consent")
def give_consent(version: str = Form(...), user=Depends(current_user)):
    """The user pressed 'I agree' on the privacy notice in the app."""
    try:
        db.set_consent(user["id"], version.strip())
    except ValueError as ex:
        raise HTTPException(409, str(ex))
    return {"ok": True, "consent_version": db.CONSENT_VERSION}


@app.delete("/api/me")
def delete_me(user=Depends(current_user)):
    """'Delete my data': removes the account, every trip, every detection and every snapshot."""
    with _account_lock:
        current = db.get_user(user["id"])
        if not current or current["session_version"] != user["session_version"]:
            raise HTTPException(401, "Please sign in again.")
        if current["role"] == "admin" and not db._other_active_admins(current["id"]):
            raise HTTPException(409, "Make another account an active admin before deleting this account.")
        return {"ok": True, **db.delete_user_data(user["id"])}


@app.post("/api/trips")
def upload_trip(video: UploadFile = File(...), gps: UploadFile | None = File(None), imu_file: UploadFile | None = File(None),
                title: str = Form(""), start_epoch: str = Form(""), vehicle: str = Form(""),
                client_id: str = Form(""), source: str = Form("phone"), user=Depends(current_user)):
    """start_epoch = the moment the video started, epoch milliseconds (or seconds). gps may be left out for a dashcam
    video that has GPS stored inside it. client_id = the recording's name on the phone (makes retries safe)."""
    if not db.consent_ok(user["id"]):
        raise HTTPException(403, "Please accept the Privacy Notice in the app before uploading.")
    if source == "demo" and (user["role"] != "admin" or gps is not None or imu_file is not None):
        raise HTTPException(403, "Demo clips require an admin and cannot include a track.")
    prev = db.job_for_client(user["id"], client_id.strip())
    if prev is not None:                                     # same recording sent again after a timeout: no duplicate
        return {"job_id": prev["id"], "duplicate": True}
    d = Path(tempfile.mkdtemp(prefix="rp_upload_"))
    vp = d / "video.mp4"
    suffix = Path(gps.filename or "").suffix.lower() if gps is not None else ""
    gp = d / ("track" + (suffix if suffix in {".gpx", ".nmea", ".txt", ".log", ".kml"} else ".csv")) if gps is not None else None
    ip = d / "bumps.csv" if imu_file is not None else None
    try:
        written = 0
        with open(vp, "wb") as f:
            while chunk := video.file.read(1024 * 1024):
                written += len(chunk)
                if written > MAX_UPLOAD_MB * 1024 * 1024:
                    raise HTTPException(413, f"Video is larger than {MAX_UPLOAD_MB} MB.")
                f.write(chunk)
        try:
            rp.video_info(vp)
        except ValueError as ex:
            raise HTTPException(400, "Cannot read the video. Check local playback and the video format.") from ex
        if gp is not None:
            with open(gp, "wb") as f:
                size = 0
                while chunk := gps.file.read(1024 * 1024):
                    size += len(chunk)
                    if size > 32 * 1024 * 1024:
                        raise HTTPException(413, "Track or motion file exceeds 32 MiB.")
                    f.write(chunk)
            payload = gp.read_bytes()
            try:
                gpsfix.load_and_refine(gp.name, payload)
            except ValueError as ex:
                # Only tolerate unusable fixes for the app's own CSV format.
                # Preserve strict validation for unrelated and imported tracks.
                header = payload.partition(b"\n")[0].strip().lower()
                if source != "phone" or header not in (b"time,lat,lon,speed,accuracy,src",
                                                        b"time,lat,lon,speed,accuracy"):
                    raise HTTPException(400, "Cannot read this GPS track. Check its format and coordinates.") from ex
                logging.warning("Phone recording has no usable GPS. Processing without map coordinates.")
                gp = None
        if ip is not None:
            with open(ip, "wb") as f:
                size = 0
                while chunk := imu_file.file.read(1024 * 1024):
                    size += len(chunk)
                    if size > 32 * 1024 * 1024:
                        raise HTTPException(413, "Track or motion file exceeds 32 MiB.")
                    f.write(chunk)
    except HTTPException:
        shutil.rmtree(d, ignore_errors=True)
        raise
    except OSError as ex:
        shutil.rmtree(d, ignore_errors=True)
        logging.error("Upload I/O failure (errno %s)", ex.errno)
        raise HTTPException(503, "Upload storage temporarily unavailable.") from ex
    except Exception as ex:
        shutil.rmtree(d, ignore_errors=True)
        logging.warning("Upload validation failed (%s)", type(ex).__name__)
        raise HTTPException(400, "Could not read the upload. Check the video and GPS data.")
    se = rp.parse_time_value(start_epoch) if start_epoch.strip() else None
    veh = vehicle if vehicle in VEHICLES else ""
    job_id = uuid.uuid4().hex
    with _account_lock:
        current = db.get_user(user["id"])
        if not current or not current["active"] or current["session_version"] != user["session_version"]:
            shutil.rmtree(d, ignore_errors=True)
            raise HTTPException(401, "Account access changed. Please sign in again.")
        db.job_create(job_id, user["id"], client_id.strip())
    threading.Thread(target=_run_job, args=(job_id, user, vp, gp, ip, title.strip(), se, veh, client_id.strip(),
                                            source if source in ("phone", "dashcam", "demo") else "phone"), daemon=True).start()
    return {"job_id": job_id}


@app.get("/api/jobs/{job_id}")
def job_status(job_id: str, user=Depends(current_user)):
    j = db.job_get(job_id, user["id"])
    if j is None:
        raise HTTPException(404, "Unknown job.")
    return {k: j[k] for k in ("status", "progress", "found", "trip_id", "potholes", "error")}


@app.get("/api/trips")
def my_trips(scope: str = "mine", user=Depends(current_user)):
    if scope == "all":
        if user["role"] != "admin":
            raise HTTPException(403, "Only admins can see every user's trips.")
        return [_trip_json(t, True) for t in db.list_trips(None)]
    return [_trip_json(t, True) for t in db.list_trips(user["id"])]


@app.get("/api/trips/{trip_id}")
def trip_detail(trip_id: int, user=Depends(current_user)):
    t = db.get_trip(trip_id, user)
    if t is None:
        raise HTTPException(404, "Trip not found.")
    ps = [dict(n=p["n"], lat=p["lat"], lon=p["lon"], video_time=p["video_time"], local_time=p["local_time"],
               confidence=p["confidence"], source=p.get("source") or "vision", imu_confirmed=int(p.get("imu_confirmed") or 0),
               size_band=t["settings"].get("sizes", {}).get(str(p["n"]), imu.size_band(p.get("area_pct"))),
               severity=p.get("severity"), gps_quality=p["gps_quality"], status=p["status"],
               loc_class=p.get("loc_class"), loc_radius_m=p.get("loc_radius_m"))
          for p in db.trip_potholes(trip_id)]
    return {**_trip_json(t, True), "analysis": t["settings"].get("analysis", ""), "impact_reviews": t["settings"].get("impact_reviews", []), "potholes_list": ps}


@app.get("/api/trips/{trip_id}/snapshots/{n}")
def trip_snapshot(trip_id: int, n: int, user=Depends(current_user)):
    t = db.get_trip(trip_id, user)
    if t is None:
        raise HTTPException(404, "Trip not found.")
    if not db._one("SELECT 1 FROM potholes WHERE trip_id=? AND n=?", (trip_id, n)):
        raise HTTPException(404, "No snapshot.")
    p = Path(t["out_dir"]) / "snapshots" / f"pothole_{n:03d}.jpg"
    if db.TRIPS_DIR.resolve() not in p.resolve().parents or not p.exists():
        raise HTTPException(404, "No snapshot.")
    return FileResponse(p, media_type="image/jpeg")


@app.delete("/api/trips/{trip_id}")
def trip_delete(trip_id: int, user=Depends(current_user)):
    with _account_lock:
        try:
            db.delete_trip(trip_id, user)
            db._x("DELETE FROM jobs WHERE trip_id=?", (trip_id,))
        except PermissionError:
            raise HTTPException(404, "Trip not found.")
    return {"ok": True}


@app.get("/api/community")
def community(min_conf: float | None = None, user=Depends(current_user)):
    thr = COMMUNITY_MIN_CONF if min_conf is None else min_conf
    # a detection counts if the model is confident, OR the phone felt the bump too (two independent signals)
    pts = [p for p in db.community_points(("approved", "pending"), 0.0)
           if p["confidence"] >= thr or p.get("imu_confirmed")]
    cl = db.cluster_potholes(pts)
    return [dict(lat=c["lat"], lon=c["lon"], confidence=round(c["confidence"], 2), reports=c["reports"],
                 imu=bool(c["imu_confirmed"]), severity=c["severity"], last_seen=c["last_seen"],
                 confirmed=c["confirmed"], users=c["users"], radius_m=c["radius_m"], loc_class=c["loc_class"])
            for c in cl]


@app.get("/api/stats")
def stats(user=Depends(current_user)):
    pts = [p for p in db.community_points(("approved", "pending"), 0.0)
           if p["confidence"] >= COMMUNITY_MIN_CONF or p.get("imu_confirmed")]
    cl = db.cluster_potholes(pts)
    s = db.stats()
    return {"me": db.user_stats(user["id"]),
            "community": dict(potholes=len(cl), confirmed=sum(1 for c in cl if c["confirmed"]), trips=s["trips"], users=s["users"], km=round(s["km"], 1))}


def current_admin(user=Depends(current_user)):
    if user["role"] != "admin":
        raise HTTPException(403, "Administrator access required.")
    return user


def _check_actor(admin):
    # Recheck after obtaining the lock in case a concurrent admin revoked access.
    actor = db.get_user(admin["id"])
    if not actor or not actor["active"] or actor["session_version"] != admin["session_version"]:
        raise HTTPException(401, "Please sign in again.")
    current_admin(actor)


@app.post("/api/admin/users", status_code=201)
def admin_create(username: str = Form(...), password: str = Form(...),
                 role: str = Form(...), admin=Depends(current_admin)):
    with _account_lock:
        _check_actor(admin)
        try:
            uid = db.create_user(username, password, role)
        except ValueError as ex:
            raise HTTPException(400, str(ex))
    return {"ok": True, "id": uid}


@app.post("/api/admin/users/{uid}")
def admin_change(uid: int, action: str = Form(...), password: str = Form(""),
                 current_password: str = Form(""), admin=Depends(current_admin)):
    with _account_lock:
        _check_actor(admin)
        target = db.get_user(uid)
        if not target:
            raise HTTPException(404, "Account no longer exists. Refresh the user list.")
        if uid == admin["id"]:
            if action != "reset_password":
                raise HTTPException(409, "You cannot change your own role or disable your account.")
            if not db.verify_login(admin["username"], current_password):
                raise HTTPException(400, "Current password is incorrect.")
        try:
            if action in ("promote", "demote"):
                db.set_role(uid, "admin" if action == "promote" else "user")
            elif action in ("enable", "disable"):
                db.set_active(uid, action == "enable")
            elif action == "reset_password":
                db.set_password(uid, password)
            else:
                raise HTTPException(400, "Unknown account action.")
        except ValueError as ex:
            raise HTTPException(400, str(ex))
    return {"ok": True}


@app.delete("/api/admin/users/{uid}")
def delete_account(uid: int, admin=Depends(current_admin)):
    with _account_lock:
        _check_actor(admin)
        if uid == admin["id"]:
            raise HTTPException(409, "Use your personal settings to manage your own account.")
        with closing(db._conn()) as conn, conn:
            conn.execute("BEGIN IMMEDIATE")
            if not conn.execute("SELECT 1 FROM users WHERE id=?", (uid,)).fetchone():
                raise HTTPException(404, "Account not found.")
            if conn.execute("SELECT 1 FROM jobs WHERE user_id=? AND status IN ('queued','processing')", (uid,)).fetchone():
                raise HTTPException(409, "Wait for this account's uploads to finish.")
            folders = [Path(r[0]).resolve() for r in conn.execute("SELECT out_dir FROM trips WHERE user_id=?", (uid,))]
            if any(db.TRIPS_DIR.resolve() not in folder.parents for folder in folders):
                raise HTTPException(409, "Unexpected storage path. Deletion cancelled.")
            conn.execute("UPDATE potholes SET reviewed_by=NULL WHERE reviewed_by=?", (uid,))
            conn.execute("DELETE FROM potholes WHERE user_id=?", (uid,))
            conn.execute("DELETE FROM trips WHERE user_id=?", (uid,))
            conn.execute("DELETE FROM jobs WHERE user_id=?", (uid,))
            conn.execute("DELETE FROM users WHERE id=?", (uid,))
        for folder in folders:
            if folder.exists():
                shutil.rmtree(folder)
        return {"ok": True}


@app.delete("/api/admin/trips/{trip_id}/detections/{n}")
def delete_detection(trip_id: int, n: int, admin=Depends(current_admin)):
    with _account_lock, closing(db._conn()) as conn, conn:
        conn.execute("BEGIN IMMEDIATE")
        _check_actor(admin)
        row = conn.execute("""SELECT t.out_dir,p.id FROM trips t JOIN potholes p ON p.trip_id=t.id
                              WHERE t.id=? AND p.n=?""", (trip_id, n)).fetchone()
        if not row:
            raise HTTPException(404, "Detection not found.")
        folder = Path(row["out_dir"]).resolve()
        if db.TRIPS_DIR.resolve() not in folder.parents:
            raise HTTPException(409, "Unexpected storage path.")
        conn.execute("DELETE FROM potholes WHERE id=?", (row["id"],))
        count, matched = conn.execute("SELECT COUNT(*),COALESCE(SUM(imu_confirmed),0) FROM potholes WHERE trip_id=?", (trip_id,)).fetchone()
        conn.execute("UPDATE trips SET n_potholes=?,imu_matched=? WHERE id=?", (count, matched, trip_id))
        conn.execute("UPDATE jobs SET found=?,potholes=? WHERE trip_id=?", (count, count, trip_id))
        # Preserve original event numbers and route points in the exports.
        table = folder / "potholes.csv"
        if table.is_file():
            with table.open(encoding="utf-8-sig", newline="") as src:
                reader = csv.DictReader(src)
                rows = [r for r in reader if int(r["id"]) != n]
            with table.with_suffix(".csv.tmp").open("w", encoding="utf-8", newline="") as out:
                writer = csv.DictWriter(out, fieldnames=reader.fieldnames)
                writer.writeheader()
                writer.writerows(rows)
            table.with_suffix(".csv.tmp").replace(table)
        geo = folder / "potholes.geojson"
        if geo.is_file():
            content = json.loads(geo.read_text(encoding="utf-8"))
            content["features"] = [f for f in content["features"] if str(f["properties"].get("id")) != str(n)]
            geo.with_suffix(".geojson.tmp").write_text(json.dumps(content), encoding="utf-8")
            geo.with_suffix(".geojson.tmp").replace(geo)
        (folder / "map.html").unlink(missing_ok=True)
        (folder / "snapshots" / f"pothole_{n:03d}.jpg").unlink(missing_ok=True)
        return {"ok": True}


@app.get("/api/admin/live")
def admin_live(response: Response, user=Depends(current_admin)):
    response.headers["Cache-Control"] = "private, no-store"
    jobs = db._q("""SELECT j.id, j.user_id, u.username, j.status, j.progress, j.found,
                          t.id AS trip_id, j.potholes, j.created_at
                   FROM jobs j JOIN users u ON u.id=j.user_id
                   LEFT JOIN trips t ON t.id=j.trip_id AND t.user_id=j.user_id
                   WHERE j.status != 'done' OR t.id IS NOT NULL
                   ORDER BY CASE j.status WHEN 'processing' THEN 0 WHEN 'queued' THEN 1 ELSE 2 END,
                            j.updated_at DESC LIMIT 30""")
    now = time.monotonic()
    with _preview_lock:
        for uid in list(_watch_until):
            if _watch_until[uid] <= now:
                del _watch_until[uid]
        _watch_until[user["id"]] = now + 5
        for job in jobs:
            if job.pop("user_id") == user["id"] and job["status"] == "processing":
                job["preview"] = _previews.get(job["id"])
    return dict(jobs=jobs, confidence=CONF, stride=2, cooldown=1.5, min_hits=2)


@app.get("/api/admin/users")
def admin_users(user=Depends(current_admin)):
    """Read-only account inventory for authenticated administrators. Never return password material."""
    return [dict(id=r["id"], username=r["username"], role=r["role"], active=bool(r["active"]),
                 created_at=r["created_at"], consent_version=r["consent_version"], consent_at=r["consent_at"])
            for r in db._q("SELECT id,username,role,active,created_at,consent_version,consent_at FROM users ORDER BY created_at DESC")]
