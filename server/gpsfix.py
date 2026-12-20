"""Weak-GPS handling for RoadPulse (server side).

What this does, in order:
  1. read_fixes()      reads the phone's GPS csv WITH its accuracy and source columns
                       (time,lat,lon,speed,accuracy[,src]; src is 'gps' or 'dr' = dead reckoning in the app)
  2. clean()           drops fixes whose accuracy is worse than MAX_ACC_M (default 40 m), impossible jumps
                       and single-point spikes
  3. smooth()          Kalman filter + Rauch-Tung-Striebel smoother in local metres: uses the fixes before AND
                       after a gap, weights each fix by its own accuracy, and returns a position uncertainty
  4. RefinedTrack      a GPSTrack whose locate() returns, besides lat/lon, an honest radius_m and a class:
                       'good' | 'estimated' | 'approximate'

Nothing here can create precision that the satellites did not give. It keeps a pothole on the right ROAD SEGMENT
and says how sure it is.
"""
from __future__ import annotations

import csv
import io
import math
import os
from dataclasses import dataclass, field

import numpy as np

import roadpulse_core as rp

MAX_ACC_M = float(os.environ.get("ROADPULSE_MAX_ACC_M", "40"))       # real GPS fixes worse than this are dropped
MAX_DR_ACC_M = 80.0                                                  # dead-reckoned fixes are kept up to this
MAX_SPEED_MS = 60.0                                                  # 216 km/h: faster than this between fixes = jump
DEFAULT_SIGMA_M = 10.0                                               # used when a file carries no accuracy
MIN_SIGMA_M = 3.0
ACCEL_SIGMA = 1.5                                                    # process noise: vehicle acceleration (m/s^2)
BRIDGE_ACCEL_SIGMA = 1.0                                             # extra uncertainty while bridging a gap
GOOD_RADIUS_M = float(os.environ.get("ROADPULSE_GOOD_RADIUS_M", "20"))
EST_RADIUS_M = float(os.environ.get("ROADPULSE_EST_RADIUS_M", "50"))
GOOD_MAX_REAL_GAP_S = 3.0                                            # 'good' needs a real satellite fix this close

CLASS_WEIGHT = {"good": 1.0, "estimated": 0.5, "approximate": 0.2}


# ------------------------------------------------------------------ data
@dataclass
class Fixes:
    t: np.ndarray            # epoch seconds (or relative seconds)
    lat: np.ndarray
    lon: np.ndarray
    sigma: np.ndarray        # 1-sigma position error in metres
    dr: np.ndarray           # True where the fix came from dead reckoning (not from satellites)
    absolute: bool = True
    source: str = ""
    note: str = ""
    dropped: dict = field(default_factory=dict)

    def __len__(self):
        return len(self.t)


def _bad(v) -> bool:
    return v is None or (isinstance(v, float) and math.isnan(v))


def read_fixes(name: str, data: bytes):
    """Phone csv with an accuracy column -> Fixes. Returns None when the file is not that format
    (GPX / NMEA / csv without accuracy), so the caller can fall back to the plain parser."""
    head = data[:4000].lstrip().lower()
    if head.startswith(b"<?xml") or b"<gpx" in head or b"$gprmc" in data[:2000].lower() or b"$gnrmc" in data[:2000].lower():
        return None
    text = data.decode("utf-8-sig", errors="replace")
    try:
        dialect = csv.Sniffer().sniff(text[:4096], delimiters=",;\t")
    except csv.Error:
        dialect = csv.excel
    rows = [r for r in csv.reader(io.StringIO(text), dialect) if r]
    if not rows:
        return None
    header = [h.strip().lower().replace(" ", "_") for h in rows[0]]
    if not any(h in header for h in ("accuracy", "acc", "accuracy_m", "hacc")):
        return None

    def col(*names):
        for n in names:
            if n in header:
                return header.index(n)
        return None

    ti, li, oi = col("time", "timestamp", "time_ms"), col("lat", "latitude"), col("lon", "lng", "longitude")
    ai, si = col("accuracy", "acc", "accuracy_m", "hacc"), col("src", "source")
    if None in (ti, li, oi, ai):
        return None
    out = []
    for r in rows[1:]:
        try:
            t = rp.parse_time_value(r[ti])
            la, lo = float(r[li]), float(r[oi])
            acc = float(r[ai]) if r[ai].strip() else float("nan")
        except (ValueError, IndexError):
            continue
        if t is None:
            continue
        src = r[si].strip().lower() if si is not None and si < len(r) else "gps"
        out.append((t, la, lo, acc, src == "dr"))
    if not out:
        return None
    out.sort(key=lambda p: p[0])
    arr = np.array([(p[0], p[1], p[2], p[3]) for p in out], float)
    dr = np.array([p[4] for p in out], bool)
    return Fixes(arr[:, 0], arr[:, 1], arr[:, 2], np.where(np.isnan(arr[:, 3]), DEFAULT_SIGMA_M, arr[:, 3]),
                 dr, absolute=bool(arr[0, 0] > rp.ABS_EPOCH_MIN), source="CSV")


def fixes_from_track(track: rp.GPSTrack, sigma: float | np.ndarray = DEFAULT_SIGMA_M) -> Fixes:
    sg = np.full(len(track.t), float(sigma)) if np.isscalar(sigma) else np.asarray(sigma, float)
    return Fixes(track.t.copy(), track.lat.copy(), track.lon.copy(), sg, np.zeros(len(track.t), bool),
                 absolute=track.absolute, source=track.source, note=track.note)


# ------------------------------------------------------------------ local metres
def _to_xy(lat, lon, lat0, lon0):
    k = 111_320.0
    return (np.asarray(lon) - lon0) * k * math.cos(math.radians(lat0)), (np.asarray(lat) - lat0) * k


def _to_ll(x, y, lat0, lon0):
    k = 111_320.0
    return lat0 + np.asarray(y) / k, lon0 + np.asarray(x) / (k * math.cos(math.radians(lat0)))


# ------------------------------------------------------------------ 2. clean
def clean(fx: Fixes, max_acc: float = MAX_ACC_M, motion_checks: bool = True) -> Fixes:
    """Drop fixes that should not be trusted. The counts are kept in .dropped so they can be shown/logged."""
    n0 = len(fx)
    keep = np.ones(n0, bool)
    dropped = {"bad_coordinates": 0, "low_accuracy": 0, "jump": 0, "spike": 0}

    valid = (np.abs(fx.lat) <= 90) & (np.abs(fx.lon) <= 180) & ~((np.abs(fx.lat) < 1e-9) & (np.abs(fx.lon) < 1e-9))
    dropped["bad_coordinates"] = int((~valid).sum())
    keep &= valid

    too_vague = np.where(fx.dr, fx.sigma > MAX_DR_ACC_M, fx.sigma > max_acc)
    dropped["low_accuracy"] = int((too_vague & keep).sum())
    keep &= ~too_vague

    idx = np.where(keep)[0]
    if motion_checks and len(idx) >= 2:
        lat0, lon0 = float(fx.lat[idx[0]]), float(fx.lon[idx[0]])
        x, y = _to_xy(fx.lat, fx.lon, lat0, lon0)
        # a) impossible speed between neighbouring kept fixes. Find WHICH of the two is wrong by looking at the
        #    fix on the other side of each; if that does not decide it, drop the one with the worse accuracy.
        def rate(i, j):
            return math.hypot(x[j] - x[i], y[j] - y[i]) / max(fx.t[j] - fx.t[i], 1e-3)

        changed = True
        while changed:
            changed = False
            idx = np.where(keep)[0]
            for k in range(len(idx) - 1):
                a, b = idx[k], idx[k + 1]
                if not (rate(a, b) > MAX_SPEED_MS and fx.t[b] - fx.t[a] < 30):
                    continue
                if k > 0 and rate(idx[k - 1], a) > MAX_SPEED_MS:
                    drop = a
                elif k + 2 < len(idx) and rate(b, idx[k + 2]) > MAX_SPEED_MS:
                    drop = b
                else:
                    drop = a if fx.sigma[a] > fx.sigma[b] else b
                keep[drop] = False
                dropped["jump"] += 1
                changed = True
                break
        # b) single-point spike: far from the straight line (position vs time) through its neighbours within 6 s.
        #    Time-aware, so a moving vehicle, a one-sided edge or a gap (tunnel) does not trigger it.
        idx = np.where(keep)[0]
        for i in idx:
            nb = [j for j in np.where(keep)[0] if j != i and abs(fx.t[j] - fx.t[i]) <= 6.0]
            if len(nb) < 4:
                continue
            tt = fx.t[nb] - fx.t[i]
            dev = math.hypot(float(np.polyval(np.polyfit(tt, x[nb], 1), 0.0)) - x[i],
                             float(np.polyval(np.polyfit(tt, y[nb], 1), 0.0)) - y[i])
            if dev > 60.0 + 3.0 * fx.sigma[i]:
                keep[i] = False
                dropped["spike"] += 1
    out = Fixes(fx.t[keep], fx.lat[keep], fx.lon[keep], np.maximum(fx.sigma[keep], MIN_SIGMA_M), fx.dr[keep],
                fx.absolute, fx.source, fx.note, dropped)
    return out


# ------------------------------------------------------------------ 3. smooth (Kalman + RTS)
@dataclass
class Smoothed:
    t: np.ndarray
    e: np.ndarray
    n: np.ndarray
    ve: np.ndarray
    vn: np.ndarray
    var: np.ndarray          # position variance (m^2), same for both axes
    lat0: float
    lon0: float


def smooth(fx: Fixes, accel_sigma: float = ACCEL_SIGMA) -> Smoothed:
    N = len(fx)
    lat0, lon0 = float(np.median(fx.lat)), float(np.median(fx.lon))
    x, y = _to_xy(fx.lat, fx.lon, lat0, lon0)
    z = np.stack([x, y], axis=1)                       # (N, 2) measurements
    R = np.maximum(fx.sigma, MIN_SIGMA_M) ** 2
    # state per axis: [pos, vel]; both axes share the same covariance (same R, same Q)
    xs = np.zeros((N, 2, 2))                           # filtered state:  [fix, axis, (pos, vel)]
    Ps = np.zeros((N, 2, 2))                           # filtered covariance (2x2)
    xp = np.zeros((N, 2, 2))
    Pp = np.zeros((N, 2, 2))
    Fs = np.zeros((N, 2, 2))
    x_est = np.zeros((2, 2))
    x_est[:, 0] = z[0]
    P = np.diag([R[0], 15.0 ** 2])
    xs[0], Ps[0], xp[0], Pp[0] = x_est, P, x_est, P
    Fs[0] = np.eye(2)
    q = accel_sigma ** 2
    for k in range(1, N):
        dt = float(fx.t[k] - fx.t[k - 1])
        F = np.array([[1.0, dt], [0.0, 1.0]])
        Q = q * np.array([[dt ** 4 / 4, dt ** 3 / 2], [dt ** 3 / 2, dt ** 2]])
        xpred = x_est @ F.T                             # (axis, state) @ F^T
        Ppred = F @ P @ F.T + Q
        S = Ppred[0, 0] + R[k]
        K = Ppred[:, 0] / S                            # (2,)
        innov = z[k] - xpred[:, 0]                     # (axis,)
        x_est = xpred + innov[:, None] * K[None, :]
        P = Ppred - np.outer(K, Ppred[0, :])
        xs[k], Ps[k], xp[k], Pp[k], Fs[k] = x_est, P, xpred, Ppred, F
    xm, Pm = xs.copy(), Ps.copy()
    for k in range(N - 2, -1, -1):                      # Rauch-Tung-Striebel backward pass
        F = Fs[k + 1]
        C = Ps[k] @ F.T @ np.linalg.inv(Pp[k + 1])
        xm[k] = xs[k] + (xm[k + 1] - xp[k + 1]) @ C.T
        Pm[k] = Ps[k] + C @ (Pm[k + 1] - Pp[k + 1]) @ C.T
    return Smoothed(fx.t.copy(), xm[:, 0, 0], xm[:, 1, 0], xm[:, 0, 1], xm[:, 1, 1], np.maximum(Pm[:, 0, 0], 0.0),
                    lat0, lon0)


# ------------------------------------------------------------------ 4. track with uncertainty
def classify(radius_m: float, real_gap_s: float | None = None) -> str:
    if radius_m <= GOOD_RADIUS_M and (real_gap_s is None or real_gap_s <= GOOD_MAX_REAL_GAP_S):
        return "good"
    if radius_m <= EST_RADIUS_M:
        return "estimated"
    return "approximate"


@dataclass
class RefinedTrack(rp.GPSTrack):
    sm: Smoothed | None = None
    real_t: np.ndarray | None = None      # times of the fixes that came from satellites (not dead reckoning)
    stats: dict = field(default_factory=dict)

    def locate(self, t: float, max_gap: float = 10.0, edge_tol: float = 3.0):
        sm = self.sm
        n = len(sm.t)
        if n == 0:
            return None
        if n == 1:
            r = max(2.0 * math.sqrt(sm.var[0]), 5.0)
            return dict(lat=float(self.lat[0]), lon=float(self.lon[0]), quality="single-point", radius_m=r,
                        loc_class=classify(r, None), sigma_m=r / 2)
        if t < sm.t[0] - edge_tol or t > sm.t[-1] + edge_tol:
            return None
        tc = min(max(t, sm.t[0]), sm.t[-1])
        i = int(np.searchsorted(sm.t, tc))
        i = min(max(i, 1), n - 1)
        t0, t1 = sm.t[i - 1], sm.t[i]
        g = max(t1 - t0, 1e-6)
        s = (tc - t0) / g
        # cubic Hermite through the smoothed positions using the smoothed velocities
        h00, h10, h01, h11 = 2 * s ** 3 - 3 * s ** 2 + 1, s ** 3 - 2 * s ** 2 + s, -2 * s ** 3 + 3 * s ** 2, s ** 3 - s ** 2
        e = h00 * sm.e[i - 1] + h10 * g * sm.ve[i - 1] + h01 * sm.e[i] + h11 * g * sm.ve[i]
        nn = h00 * sm.n[i - 1] + h10 * g * sm.vn[i - 1] + h01 * sm.n[i] + h11 * g * sm.vn[i]
        lat, lon = _to_ll(e, nn, sm.lat0, sm.lon0)
        tau = tc - t0
        var = (1 - s) * sm.var[i - 1] + s * sm.var[i] + (BRIDGE_ACCEL_SIGMA ** 2) * (tau * (g - tau)) ** 2 / 4.0
        if t < sm.t[0] or t > sm.t[-1]:                         # outside the recorded fixes: grow the error
            d = max(sm.t[0] - t, t - sm.t[-1])
            var += (ACCEL_SIGMA * d * d / 2) ** 2 + (15.0 * d) ** 2
        radius = max(2.0 * math.sqrt(var), 5.0)
        real_gap = None
        if self.real_t is not None and len(self.real_t):
            real_gap = float(np.min(np.abs(self.real_t - t)))
        q = "ok" if g <= max_gap else "sparse"
        if t < sm.t[0] or t > sm.t[-1]:
            q = "edge"
        return dict(lat=float(lat), lon=float(lon), quality=q, radius_m=round(radius, 1),
                    loc_class=classify(radius, real_gap), sigma_m=radius / 2, real_gap_s=real_gap)


def build_track(fx: Fixes, source: str = "", note: str = "") -> RefinedTrack:
    """Clean + smooth the fixes and return a track that reports its own uncertainty."""
    raw_n = len(fx)
    cx = clean(fx)
    if raw_n >= 5 and len(cx) < 0.3 * raw_n:             # the jump/spike rules rejected most of the trip: they are
        cx2 = clean(fx, motion_checks=False)             # the problem (e.g. a very fast or sparse log), not the data
        if len(cx2) > len(cx):
            cx = cx2
            note = (note + " Motion checks disabled: they rejected most fixes.").strip()
    if len(cx) < 1:
        raise ValueError("No usable GPS fixes: every fix was worse than %.0f m or invalid." % MAX_ACC_M)
    t = cx.t if cx.absolute else cx.t - cx.t[0]
    cx.t = t
    sm = smooth(cx) if len(cx) >= 2 else Smoothed(cx.t, np.zeros(1), np.zeros(1), np.zeros(1), np.zeros(1),
                                                    cx.sigma[:1] ** 2, float(cx.lat[0]), float(cx.lon[0]))
    lat, lon = _to_ll(sm.e, sm.n, sm.lat0, sm.lon0) if len(cx) >= 2 else (cx.lat, cx.lon)
    note = (note + f" {raw_n - len(cx)} of {raw_n} fixes dropped ({cx.dropped}).").strip() if raw_n != len(cx) else note
    trk = RefinedTrack(t=np.asarray(t, float), lat=np.asarray(lat, float), lon=np.asarray(lon, float),
                       absolute=cx.absolute, source=source or cx.source, note=note, sm=sm,
                       real_t=np.asarray(t, float)[~cx.dr], stats=dict(raw=raw_n, kept=len(cx), **cx.dropped,
                                                                       dead_reckoned=int(cx.dr.sum())))
    return trk


def load_and_refine(name: str, data: bytes) -> rp.GPSTrack:
    """Entry point used by the API for an uploaded GPS file."""
    fx = read_fixes(name, data)
    if fx is None:                                     # GPX / NMEA / csv without accuracy: parse, then still smooth
        raw = rp.load_gps_file(name, data)
        fx = fixes_from_track(raw)
        return build_track(fx, source=raw.source + " + smoothed", note=raw.note)
    return build_track(fx, source="phone GPS + smoothed")


def refine_track(track: rp.GPSTrack, sigma: float | np.ndarray = DEFAULT_SIGMA_M, source: str = "") -> rp.GPSTrack:
    if len(track.t) < 1:
        return track
    return build_track(fixes_from_track(track, sigma), source=source or (track.source + " + smoothed"), note=track.note)


# ------------------------------------------------------------------ outlier rejection for OCR readings
def reject_outliers(t, lat, lon, window: int = 5, max_dev_m: float = 60.0):
    """Boolean mask of readings to keep. A reading whose digits were misread lies far from the straight line
    fitted through its neighbours (positions are fitted against time, so a moving vehicle is not penalised)."""
    t, lat, lon = np.asarray(t, float), np.asarray(lat, float), np.asarray(lon, float)
    n = len(t)
    keep = np.ones(n, bool)
    if n < 6:
        return keep
    x, y = _to_xy(lat, lon, float(np.median(lat)), float(np.median(lon)))
    for _ in range(max(3, n // 8)):                       # a few passes: the worst offenders go first
        worst, worst_i = 0.0, -1
        for i in range(n):
            if not keep[i]:
                continue
            nb = [j for j in range(max(0, i - window), min(n, i + window + 1)) if j != i and keep[j]]
            if len(nb) < 4:
                continue
            tt = t[nb] - t[i]
            dev = math.hypot(np.polyval(np.polyfit(tt, x[nb], 1), 0.0) - x[i],
                             np.polyval(np.polyfit(tt, y[nb], 1), 0.0) - y[i])
            if dev > max_dev_m and dev > worst:
                worst, worst_i = dev, i
        if worst_i < 0:
            break
        keep[worst_i] = False
    return keep
