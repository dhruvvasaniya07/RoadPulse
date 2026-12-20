"""SQLite storage for RoadPulse: users, trips, potholes (+ admin review state)."""
from __future__ import annotations

import hashlib
import hmac
import json
import math
import os
import re
import secrets
import shutil
import sqlite3
import time
from contextlib import closing
from pathlib import Path

import gpsfix

DATA = Path(os.environ.get("ROADPULSE_DATA", "data"))
TRIPS_DIR = DATA / "trips"
DB_PATH = DATA / "roadpulse.db"

SCHEMA = """
CREATE TABLE IF NOT EXISTS users(
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  username TEXT UNIQUE NOT NULL,
  pw_salt TEXT NOT NULL, pw_hash TEXT NOT NULL,
  role TEXT NOT NULL DEFAULT 'user',
  active INTEGER NOT NULL DEFAULT 1,
  created_at REAL NOT NULL);
CREATE TABLE IF NOT EXISTS trips(
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id INTEGER NOT NULL REFERENCES users(id),
  title TEXT, video_name TEXT, created_at REAL NOT NULL, out_dir TEXT NOT NULL,
  gps_source TEXT, km REAL DEFAULT 0, video_duration REAL DEFAULT 0,
  n_potholes INTEGER DEFAULT 0, settings TEXT);
CREATE TABLE IF NOT EXISTS potholes(
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  trip_id INTEGER NOT NULL REFERENCES trips(id) ON DELETE CASCADE,
  user_id INTEGER NOT NULL REFERENCES users(id),
  n INTEGER, video_time_s REAL, video_time TEXT, gps_time_utc TEXT, local_time TEXT,
  lat REAL, lon REAL, gps_quality TEXT, confidence REAL, hits INTEGER,
  duration_s REAL, area_pct REAL, snapshot TEXT,
  status TEXT NOT NULL DEFAULT 'pending',
  reviewed_by INTEGER, reviewed_at REAL, created_at REAL NOT NULL);
CREATE INDEX IF NOT EXISTS ix_p_trip ON potholes(trip_id);
CREATE INDEX IF NOT EXISTS ix_p_status ON potholes(status);
CREATE INDEX IF NOT EXISTS ix_t_user ON trips(user_id);
CREATE TABLE IF NOT EXISTS jobs(
  id TEXT PRIMARY KEY, user_id INTEGER NOT NULL, client_id TEXT,
  status TEXT NOT NULL, progress REAL DEFAULT 0, found INTEGER DEFAULT 0,
  trip_id INTEGER, potholes INTEGER, error TEXT, created_at REAL NOT NULL, updated_at REAL NOT NULL);
CREATE INDEX IF NOT EXISTS ix_j_client ON jobs(user_id, client_id);
"""

# Columns added after the first release (added to existing databases by _migrate)
MIGRATIONS = [
    ("trips", "vehicle", "TEXT"),
    ("trips", "client_id", "TEXT"),
    ("trips", "imu_bumps", "INTEGER DEFAULT 0"),
    ("trips", "imu_matched", "INTEGER DEFAULT 0"),
    ("trips", "source", "TEXT"),
    ("potholes", "source", "TEXT DEFAULT 'vision'"),
    ("potholes", "imu_confirmed", "INTEGER DEFAULT 0"),
    ("potholes", "severity", "REAL"),
    ("potholes", "loc_radius_m", "REAL"),          # ~95% position radius in metres (from gpsfix.py)
    ("potholes", "loc_class", "TEXT"),             # good | estimated | approximate
    ("users", "consent_version", "TEXT"),
    ("users", "consent_at", "REAL"),
]


# ----------------------------------------------------------------- plumbing
def _conn():
    DATA.mkdir(parents=True, exist_ok=True)
    c = sqlite3.connect(DB_PATH, timeout=15)
    c.row_factory = sqlite3.Row
    c.execute("PRAGMA foreign_keys=ON")
    return c


def _q(sql, args=()):
    with closing(_conn()) as c:
        return [dict(r) for r in c.execute(sql, args).fetchall()]


def _one(sql, args=()):
    r = _q(sql, args)
    return r[0] if r else None


def _x(sql, args=()):
    with closing(_conn()) as c, c:
        return c.execute(sql, args).lastrowid


def _migrate(c):
    for table, col, ddl in MIGRATIONS:
        have = {r[1] for r in c.execute(f"PRAGMA table_info({table})").fetchall()}
        if col not in have:
            c.execute(f"ALTER TABLE {table} ADD COLUMN {col} {ddl}")


def init_db():
    with closing(_conn()) as c, c:
        c.executescript(SCHEMA)
        _migrate(c)
        # a server restart kills running analyses: tell the phone so it can upload again
        c.execute("UPDATE jobs SET status='error', error='The server restarted while analysing. Please upload again.', "
                  "updated_at=? WHERE status IN ('queued','processing')", (time.time(),))


# ----------------------------------------------------------------- users
def _hash(pw: str, salt_hex: str) -> str:
    return hashlib.pbkdf2_hmac("sha256", pw.encode(), bytes.fromhex(salt_hex), 200_000).hex()


def _pub(u):
    return None if u is None else {k: v for k, v in u.items() if k not in ("pw_salt", "pw_hash")}


def has_admin() -> bool:
    return _one("SELECT 1 AS x FROM users WHERE role='admin' AND active=1") is not None


def create_user(username: str, password: str, role: str = "user") -> int:
    u = username.strip().lower()
    if not re.fullmatch(r"[a-z0-9_.-]{3,30}", u):
        raise ValueError("Username must be 3-30 characters: letters, numbers, . _ -")
    if len(password) < 8:
        raise ValueError("Password must be at least 8 characters.")
    if role not in ("user", "admin"):
        raise ValueError("Bad role.")
    salt = secrets.token_hex(16)
    try:
        return _x("INSERT INTO users(username,pw_salt,pw_hash,role,created_at) VALUES(?,?,?,?,?)",
                  (u, salt, _hash(password, salt), role, time.time()))
    except sqlite3.IntegrityError:
        raise ValueError("That username is already taken.")


def verify_login(username: str, password: str):
    """Return the user dict, or None for wrong credentials. Raises ValueError if disabled."""
    u = _one("SELECT * FROM users WHERE username=?", (username.strip().lower(),))
    if u is None:
        _hash(password, "00" * 16)  # keep timing similar
        return None
    if not hmac.compare_digest(_hash(password, u["pw_salt"]), u["pw_hash"]):
        return None
    if not u["active"]:
        raise ValueError("This account has been disabled. Contact an administrator.")
    return _pub(u)


def get_user(uid):
    return _pub(_one("SELECT * FROM users WHERE id=?", (uid,)))


def list_users():
    return _q("""SELECT u.id, u.username, u.role, u.active, u.created_at,
                        (SELECT COUNT(*) FROM trips t WHERE t.user_id=u.id) AS trips,
                        (SELECT COUNT(*) FROM potholes p WHERE p.user_id=u.id) AS potholes
                 FROM users u ORDER BY u.created_at""")


def _other_active_admins(uid) -> int:
    return _one("SELECT COUNT(*) AS n FROM users WHERE role='admin' AND active=1 AND id<>?", (uid,))["n"]


def set_role(uid: int, role: str):
    if role not in ("user", "admin"):
        raise ValueError("Bad role.")
    if role == "user" and _other_active_admins(uid) == 0:
        raise ValueError("There must be at least one active admin.")
    _x("UPDATE users SET role=? WHERE id=?", (role, uid))


def set_active(uid: int, active: bool):
    if not active and _other_active_admins(uid) == 0 and (get_user(uid) or {}).get("role") == "admin":
        raise ValueError("There must be at least one active admin.")
    _x("UPDATE users SET active=? WHERE id=?", (int(active), uid))


def set_password(uid: int, new_pw: str):
    if len(new_pw) < 8:
        raise ValueError("Password must be at least 8 characters.")
    salt = secrets.token_hex(16)
    _x("UPDATE users SET pw_salt=?, pw_hash=? WHERE id=?", (salt, _hash(new_pw, salt), uid))


# ----------------------------------------------------------------- consent + "delete my data"
CONSENT_VERSION = "2026-12-v1"          # bump this text version to ask every user to accept the notice again


def consent_ok(user_id: int) -> bool:
    u = _one("SELECT consent_version FROM users WHERE id=?", (user_id,))
    return bool(u and u["consent_version"] == CONSENT_VERSION)


def set_consent(user_id: int, version: str) -> None:
    if version != CONSENT_VERSION:
        raise ValueError("This privacy notice version is out of date. Please update the app.")
    _x("UPDATE users SET consent_version=?, consent_at=? WHERE id=?", (version, time.time(), user_id))


def delete_user_data(user_id: int) -> dict:
    """Erase a user and everything of theirs: trips, detections, snapshots on disk, upload jobs and the account.
    Detections are removed from the community map at the same moment (the map is computed from these rows)."""
    trips = _q("SELECT id, out_dir FROM trips WHERE user_id=?", (user_id,))
    n_p = _one("SELECT COUNT(*) AS n FROM potholes WHERE user_id=?", (user_id,))["n"]
    _x("DELETE FROM potholes WHERE user_id=?", (user_id,))
    _x("DELETE FROM trips WHERE user_id=?", (user_id,))
    _x("DELETE FROM jobs WHERE user_id=?", (user_id,))
    _x("DELETE FROM users WHERE id=?", (user_id,))
    root = TRIPS_DIR.resolve()
    for t in trips:
        d = Path(t["out_dir"]).resolve()
        if root in d.parents and d.exists():
            shutil.rmtree(d, ignore_errors=True)
    return dict(trips=len(trips), potholes=n_p)


# ----------------------------------------------------------------- trips
def save_trip(user_id, title, video_name, res: dict, gps_source: str, settings: dict, *,
              status: str = "pending", vehicle: str = "", client_id: str = "", imu: dict | None = None,
              source: str = "") -> int:
    """status: 'pending' (website review flow) or 'approved' (the phone app: no admin approval step)."""
    now = time.time()
    ev = res["events"]
    imu = imu or {}
    with closing(_conn()) as c, c:
        tid = c.execute(
            "INSERT INTO trips(user_id,title,video_name,created_at,out_dir,gps_source,km,video_duration,n_potholes,settings,"
            "vehicle,client_id,imu_bumps,imu_matched,source) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            (user_id, title, video_name, now, res["out_dir"], gps_source, res.get("km", 0.0),
             res["info"]["duration"], len(ev), json.dumps(settings), vehicle, client_id,
             int(imu.get("bumps", 0)), int(imu.get("matched", 0)), source)).lastrowid
        c.executemany(
            "INSERT INTO potholes(trip_id,user_id,n,video_time_s,video_time,gps_time_utc,local_time,lat,lon,"
            "gps_quality,confidence,hits,duration_s,area_pct,snapshot,created_at,status,source,imu_confirmed,severity,"
            "loc_radius_m,loc_class)"
            " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            [(tid, user_id, e["id"], e["video_time_s"], e["video_time"], e["gps_time_utc"], e["local_time"],
              e["lat"], e["lon"], e["gps_quality"], e["confidence"], e["hits"], e["duration_s"],
              e["box_area_pct"], e["snapshot"], now, status, e.get("source", "vision"),
              int(bool(e.get("imu_confirmed"))), e.get("severity"), e.get("loc_radius_m"), e.get("loc_class"))
             for e in ev])
    return tid


def list_trips(user_id=None):
    sql = "SELECT t.*, u.username FROM trips t JOIN users u ON u.id=t.user_id"
    args = ()
    if user_id is not None:
        sql += " WHERE t.user_id=?"
        args = (user_id,)
    return _q(sql + " ORDER BY t.created_at DESC", args)


def get_trip(trip_id, user):
    """Owner or admin only."""
    t = _one("SELECT t.*, u.username FROM trips t JOIN users u ON u.id=t.user_id WHERE t.id=?", (trip_id,))
    if t is None or (user["role"] != "admin" and t["user_id"] != user["id"]):
        return None
    t["settings"] = json.loads(t["settings"] or "{}")
    return t


def delete_trip(trip_id, user):
    t = get_trip(trip_id, user)
    if t is None:
        raise PermissionError("Not allowed.")
    _x("DELETE FROM potholes WHERE trip_id=?", (trip_id,))
    _x("DELETE FROM trips WHERE id=?", (trip_id,))
    d = Path(t["out_dir"]).resolve()
    if TRIPS_DIR.resolve() in d.parents and d.exists():  # only ever delete inside our data folder
        shutil.rmtree(d, ignore_errors=True)


def trip_potholes(trip_id):
    return _q("SELECT * FROM potholes WHERE trip_id=? ORDER BY n", (trip_id,))


# ----------------------------------------------------------------- review
def review_queue(status="pending", min_conf=0.0, limit=9, offset=0):
    where, args = "p.confidence>=?", [min_conf]
    if status != "all":
        where += " AND p.status=?"
        args.append(status)
    rows = _q(f"""SELECT p.*, t.title, t.out_dir, u.username FROM potholes p
                  JOIN trips t ON t.id=p.trip_id JOIN users u ON u.id=p.user_id
                  WHERE {where} ORDER BY p.confidence DESC, p.id LIMIT ? OFFSET ?""", (*args, limit, offset))
    total = _one(f"SELECT COUNT(*) AS n FROM potholes p WHERE {where}", tuple(args))["n"]
    return rows, total


def set_status(ids, status: str, reviewer_id: int):
    if status not in ("pending", "approved", "rejected"):
        raise ValueError("Bad status.")
    with closing(_conn()) as c, c:
        c.executemany("UPDATE potholes SET status=?, reviewed_by=?, reviewed_at=? WHERE id=?",
                      [(status, reviewer_id, time.time(), i) for i in ids])


def approve_pending_above(conf: float, reviewer_id: int) -> int:
    rows = _q("SELECT id FROM potholes WHERE status='pending' AND confidence>=?", (conf,))
    set_status([r["id"] for r in rows], "approved", reviewer_id)
    return len(rows)


# ----------------------------------------------------------------- community map
def community_points(statuses=("approved",), min_conf=0.0):
    ph = ",".join("?" * len(statuses))
    return _q(f"""SELECT p.*, t.title, t.out_dir, u.username FROM potholes p
                  JOIN trips t ON t.id=p.trip_id JOIN users u ON u.id=p.user_id
                  WHERE p.lat IS NOT NULL AND p.lon IS NOT NULL AND p.status IN ({ph}) AND p.confidence>=?""",
                (*statuses, min_conf))


CONFIRM_MIN_USERS = int(os.environ.get("ROADPULSE_CONFIRM_MIN_USERS", "2"))
CONFIRM_SCORE = float(os.environ.get("ROADPULSE_CONFIRM_SCORE", "1.5"))
MERGE_BASE_M, MERGE_MAX_M = 15.0, 40.0


def _radius(p) -> float:
    r = p.get("loc_radius_m")
    return max(float(r), 5.0) if r else 20.0          # reports from before this feature: assume a modest 20 m


def _cls(p) -> str:
    return p.get("loc_class") or gpsfix.classify(_radius(p))


def cluster_potholes(points):
    """Merge reports of the same pothole.

    * The merged position is the AVERAGE of the reports weighted by 1/sigma^2, so a precise report counts more
      than a vague one. The merged radius shrinks as independent reports agree.
    * Two reports are the same pothole if they are within 15 m, widened by their own position uncertainty (max 40 m).
    * 'confirmed' = reported by at least CONFIRM_MIN_USERS different users (vehicles), AND the sum over those users
      of their best location-quality weight (good 1.0, estimated 0.5, approximate 0.2) reaches CONFIRM_SCORE.
      The same user driving the same road twice does NOT confirm it.
    """
    clusters = []
    for p in sorted(points, key=lambda r: -r["confidence"]):
        rp_ = _radius(p)
        w = 1.0 / (rp_ / 2.0) ** 2
        best = None
        for c in clusters:
            dy = (p["lat"] - c["lat"]) * 111_320.0
            dx = (p["lon"] - c["lon"]) * 111_320.0 * math.cos(math.radians(c["lat"]))
            d = math.hypot(dx, dy)
            lim = min(MERGE_BASE_M + 0.5 * (c["radius"] + rp_), MERGE_MAX_M)
            if d <= lim and (best is None or d < best[0]):
                best = (d, c)
        if best is None:
            clusters.append(dict(lat=p["lat"], lon=p["lon"], sw=w, slat=w * p["lat"], slon=w * p["lon"],
                                 radius=rp_, best=p, members=[p]))
        else:
            c = best[1]
            c["members"].append(p)
            c["sw"] += w
            c["slat"] += w * p["lat"]
            c["slon"] += w * p["lon"]
            c["lat"], c["lon"] = c["slat"] / c["sw"], c["slon"] / c["sw"]
            c["radius"] = max(2.0 / math.sqrt(c["sw"]), 5.0)
    out = []
    for c in clusters:
        m = c["members"]
        per_user = {}
        for x in m:
            per_user[x["user_id"]] = max(per_user.get(x["user_id"], 0.0), gpsfix.CLASS_WEIGHT[_cls(x)])
        score = sum(per_user.values())
        users = len(per_user)
        out.append(dict(id=c["best"]["id"], lat=c["lat"], lon=c["lon"], confidence=c["best"]["confidence"],
                        status=c["best"]["status"], reports=len(m), trips=len({x["trip_id"] for x in m}),
                        users=users, snapshot=c["best"]["snapshot"],
                        imu_confirmed=int(any(x.get("imu_confirmed") for x in m)),
                        severity=max([x.get("severity") or 0 for x in m] or [0]),
                        out_dir=c["best"]["out_dir"], last_seen=max(x["created_at"] for x in m),
                        local_time=c["best"]["local_time"],
                        radius_m=round(c["radius"], 1), loc_class=gpsfix.classify(c["radius"]),
                        confirm_score=round(score, 2),
                        confirmed=bool(users >= CONFIRM_MIN_USERS and score >= CONFIRM_SCORE)))
    return out


# ----------------------------------------------------------------- jobs (phone uploads)
def job_create(job_id: str, user_id: int, client_id: str = "") -> None:
    now = time.time()
    _x("INSERT INTO jobs(id,user_id,client_id,status,created_at,updated_at) VALUES(?,?,?,'queued',?,?)",
       (job_id, user_id, client_id, now, now))


def job_update(job_id: str, **fields) -> None:
    allowed = {"status", "progress", "found", "trip_id", "potholes", "error"}
    fields = {k: v for k, v in fields.items() if k in allowed}
    if not fields:
        return
    sets = ", ".join(f"{k}=?" for k in fields)
    _x(f"UPDATE jobs SET {sets}, updated_at=? WHERE id=?", (*fields.values(), time.time(), job_id))


def job_get(job_id: str, user_id: int):
    return _one("SELECT * FROM jobs WHERE id=? AND user_id=?", (job_id, user_id))


def job_for_client(user_id: int, client_id: str):
    """The newest job of this phone recording that has not failed (makes uploads safe to retry)."""
    if not client_id:
        return None
    return _one("SELECT * FROM jobs WHERE user_id=? AND client_id=? AND status<>'error' "
                "ORDER BY created_at DESC LIMIT 1", (user_id, client_id))


# ----------------------------------------------------------------- per-user numbers for the app
def user_stats(user_id: int) -> dict:
    r = _one("SELECT COUNT(*) AS trips, COALESCE(SUM(km),0) AS km, COALESCE(SUM(n_potholes),0) AS potholes "
             "FROM trips WHERE user_id=?", (user_id,))
    week = time.time() - 7 * 86400
    w = _one("SELECT COALESCE(SUM(km),0) AS km, COALESCE(SUM(n_potholes),0) AS potholes FROM trips "
             "WHERE user_id=? AND created_at>=?", (user_id, week))
    return dict(trips=r["trips"], km=round(r["km"], 1), potholes=r["potholes"],
                km_week=round(w["km"], 1), potholes_week=w["potholes"])


# ----------------------------------------------------------------- stats
def stats():
    one = lambda s: _one(s)["n"] or 0
    return dict(
        users=one("SELECT COUNT(*) AS n FROM users"),
        trips=one("SELECT COUNT(*) AS n FROM trips"),
        potholes=one("SELECT COUNT(*) AS n FROM potholes"),
        pending=one("SELECT COUNT(*) AS n FROM potholes WHERE status='pending'"),
        approved=one("SELECT COUNT(*) AS n FROM potholes WHERE status='approved'"),
        rejected=one("SELECT COUNT(*) AS n FROM potholes WHERE status='rejected'"),
        km=_one("SELECT COALESCE(SUM(km),0) AS n FROM trips")["n"])
