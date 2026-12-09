"""RoadPulse mobile API: the Android app talks to this. Run:  uvicorn api:app --host 0.0.0.0 --port 8000

It reuses db.py (users, trips, potholes) and roadpulse_core.py (video + GPS + model), so everything the
phone uploads shows up in the same Streamlit website (My trips, Review queue, Community map).
"""
from __future__ import annotations

import base64
import hashlib
import hmac
import os
import secrets
import shutil
import tempfile
import threading
import time
import traceback
import uuid
from datetime import datetime
from pathlib import Path

from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, UploadFile

import db
import roadpulse_core as rp

WEIGHTS = os.environ.get("ROADPULSE_WEIGHTS", "models/best.pt")
CONF = float(os.environ.get("ROADPULSE_CONF", "0.25"))
TZ_HOURS = float(os.environ.get("ROADPULSE_TZ", "5.5"))          # IST, only used for the local_time column
TOKEN_DAYS = 30
MAX_UPLOAD_MB = int(os.environ.get("ROADPULSE_MAX_MB", "1500"))

app = FastAPI(title="RoadPulse mobile API")
db.init_db()

# --------------------------------------------------------------------------- tokens
def _secret() -> bytes:
    p = db.DATA / "api_secret.key"
    db.DATA.mkdir(parents=True, exist_ok=True)
    if not p.exists():
        p.write_text(secrets.token_hex(32))
    return p.read_text().strip().encode()


def make_token(uid: int) -> str:
    body = base64.urlsafe_b64encode(f"{uid}:{int(time.time()) + TOKEN_DAYS * 86400}".encode()).decode()
    sig = hmac.new(_secret(), body.encode(), hashlib.sha256).hexdigest()
    return f"{body}.{sig}"


def current_user(authorization: str = Header(default="")):
    try:
        body, sig = authorization.removeprefix("Bearer ").strip().split(".")
        good = hmac.new(_secret(), body.encode(), hashlib.sha256).hexdigest()
        if not hmac.compare_digest(sig, good):
            raise ValueError
        uid, exp = map(int, base64.urlsafe_b64decode(body).decode().split(":"))
        if exp < time.time():
            raise ValueError
    except Exception:
        raise HTTPException(401, "Please sign in again.")
    user = db.get_user(uid)
    if user is None or not user["active"]:
        raise HTTPException(401, "Account not available.")
    return user


# --------------------------------------------------------------------------- model + jobs
_model = None
_model_lock = threading.Lock()
_work_lock = threading.Lock()          # only one video is analysed at a time (CPU/GPU friendly)
JOBS: dict[str, dict] = {}


def get_detect_fn():
    """Loaded once, on first use. Tests replace this function with a fake."""
    global _model
    with _model_lock:
        if _model is None:
            _model = rp.load_model(WEIGHTS)
    return rp.make_detect_fn(_model, conf=CONF)


def _run_job(job_id, user, video_path: Path, gps_path: Path, title: str, start_epoch: float | None):
    job = JOBS[job_id]
    try:
        with _work_lock:
            job["status"] = "processing"
            track = rp.load_gps_file(gps_path.name, gps_path.read_bytes())
            info = rp.video_info(video_path)
            if start_epoch and track.absolute:
                clock = rp.make_clock(track, info, "manual_utc", manual_epoch=start_epoch)
            else:
                clock = rp.make_clock(track, info, "first_fix")
            out = db.TRIPS_DIR / f"u{user['id']}_{datetime.now().strftime('%Y%m%d_%H%M%S')}_{job_id[:4]}"

            def cb(done, total, found):
                job["progress"] = round(min(done / max(total, 1), 1.0), 3)
                job["found"] = found

            res = rp.process_video(video_path, get_detect_fn(), out, track, clock, stride=2, cooldown=1.5,
                                   min_hits=2, annotate=True, tz_hours=TZ_HOURS, progress_cb=cb)
            settings = dict(conf=CONF, stride=2, weights=WEIGHTS, via="android")
            job["trip_id"] = db.save_trip(user["id"], title or video_path.stem, video_path.name, res,
                                          track.source, settings)
            job["potholes"] = len(res["events"])
            job["status"] = "done"
    except Exception as ex:                                  # report the reason to the phone
        job["status"] = "error"
        job["error"] = f"{type(ex).__name__}: {ex}"
        traceback.print_exc()
    finally:
        shutil.rmtree(video_path.parent, ignore_errors=True)


# --------------------------------------------------------------------------- endpoints
@app.get("/api/health")
def health():
    return {"ok": True, "time": time.time()}


@app.post("/api/login")
def login(username: str = Form(...), password: str = Form(...)):
    try:
        user = db.verify_login(username, password)
    except ValueError as ex:
        raise HTTPException(403, str(ex))
    if user is None:
        raise HTTPException(401, "Wrong username or password.")
    return {"token": make_token(user["id"]), "username": user["username"], "role": user["role"]}


@app.post("/api/register")
def register(username: str = Form(...), password: str = Form(...)):
    try:
        db.create_user(username, password)
    except ValueError as ex:
        raise HTTPException(400, str(ex))
    return {"ok": True}


@app.post("/api/trips")
def upload_trip(video: UploadFile = File(...), gps: UploadFile = File(...),
                title: str = Form(""), start_epoch: str = Form(""), user=Depends(current_user)):
    """start_epoch = the moment the video started, in epoch milliseconds (or seconds). Optional."""
    d = Path(tempfile.mkdtemp(prefix="rp_upload_"))
    vp = d / (Path(video.filename or "video.mp4").name)
    gp = d / (Path(gps.filename or "gps.csv").name)
    try:
        written = 0
        with open(vp, "wb") as f:
            while chunk := video.file.read(1024 * 1024):
                written += len(chunk)
                if written > MAX_UPLOAD_MB * 1024 * 1024:
                    raise HTTPException(413, f"Video is larger than {MAX_UPLOAD_MB} MB.")
                f.write(chunk)
        with open(gp, "wb") as f:
            shutil.copyfileobj(gps.file, f)
        rp.video_info(vp)                                     # fail fast if it is not a readable video
        rp.load_gps_file(gp.name, gp.read_bytes())            # fail fast if the GPS file is unusable
    except HTTPException:
        shutil.rmtree(d, ignore_errors=True)
        raise
    except Exception as ex:
        shutil.rmtree(d, ignore_errors=True)
        raise HTTPException(400, f"Could not read the upload: {ex}")
    se = rp.parse_time_value(start_epoch) if start_epoch.strip() else None
    job_id = uuid.uuid4().hex
    JOBS[job_id] = dict(status="queued", progress=0.0, found=0, user_id=user["id"], created=time.time())
    threading.Thread(target=_run_job, args=(job_id, user, vp, gp, title.strip(), se), daemon=True).start()
    return {"job_id": job_id}


@app.get("/api/jobs/{job_id}")
def job_status(job_id: str, user=Depends(current_user)):
    j = JOBS.get(job_id)
    if j is None or j["user_id"] != user["id"]:
        raise HTTPException(404, "Unknown job.")
    return {k: v for k, v in j.items() if k != "user_id"}


@app.get("/api/trips")
def my_trips(user=Depends(current_user)):
    return [dict(id=t["id"], title=t["title"], created_at=t["created_at"], km=round(t["km"] or 0, 2),
                 potholes=t["n_potholes"], duration_s=round(t["video_duration"] or 0))
            for t in db.list_trips(user["id"])]


@app.get("/api/community")
def community(user=Depends(current_user)):
    cl = db.cluster_potholes(db.community_points(("approved",)))
    return [dict(lat=c["lat"], lon=c["lon"], confidence=round(c["confidence"], 2), reports=c["reports"]) for c in cl]
