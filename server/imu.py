"""Phone bump (IMU) data: matching bumps with video detections, and a second look around unmatched bumps.

The app writes bumps.csv:  time_ms,peak,sigma,speed_kmh
  time_ms   epoch milliseconds when the jolt happened
  peak      peak acceleration above gravity (m/s^2)
  sigma     how many standard deviations above this vehicle's own calm-road baseline
  speed_kmh GPS speed at that moment
"""
from __future__ import annotations

import csv
import io
from pathlib import Path

import cv2

import roadpulse_core as rp

MATCH_WINDOW_S = 2.0            # a bump this close to a detection confirms it
RESCAN_HALF_WINDOW_S = 1.5      # look this far either side of an unmatched bump
RESCAN_CONF = 0.12              # lower than the normal threshold: we already have independent evidence (the bump)
RESCAN_MIN_SIGMA = 4.0          # only strong bumps are worth a second look (speed breakers are common)
RESCAN_MAX = 40                 # per trip, to bound processing time


def parse_bumps(data: bytes) -> list[dict]:
    text = data.decode("utf-8-sig", errors="replace")
    rows = list(csv.DictReader(io.StringIO(text)))
    out = []
    for r in rows:
        try:
            t = float(r["time_ms"]) / 1000.0
            out.append(dict(t=t, peak=float(r.get("peak") or 0), sigma=float(r.get("sigma") or 0),
                            speed=float(r.get("speed_kmh") or 0)))
        except (KeyError, ValueError):
            continue
    out.sort(key=lambda b: b["t"])
    return out


def to_video_time(bumps: list[dict], start_epoch: float, duration: float) -> list[dict]:
    """Keep only bumps that fall inside the video and add their position in the video (seconds)."""
    res = []
    for b in bumps:
        v = b["t"] - start_epoch
        if -0.5 <= v <= duration + 0.5:
            res.append({**b, "vt": max(v, 0.0)})
    return res


def match(events: list[dict], bumps: list[dict]) -> tuple[int, list[dict]]:
    """Mark events that have a bump nearby. Returns (matched_count, unmatched_bumps)."""
    used = set()
    for e in events:
        best = None
        for i, b in enumerate(bumps):
            d = abs(b["vt"] - e["video_time_s"])
            if d <= MATCH_WINDOW_S and (best is None or d < best[0]):
                best = (d, i)
        if best is not None:
            b = bumps[best[1]]
            used.add(best[1])
            e["imu_confirmed"] = 1
            e["severity"] = round(b["sigma"], 2)
            e["source"] = e.get("source", "vision")
    # every bump within the window of any event counts as explained
    unmatched = [b for i, b in enumerate(bumps)
                 if i not in used and all(abs(b["vt"] - e["video_time_s"]) > MATCH_WINDOW_S for e in events)]
    return len(used), unmatched


def rescan_around(video_path, detect_low, bumps: list[dict], out_dir, track, clock, tz_hours: float,
                  first_id: int, snap_filter=None, max_gap: float = 10.0) -> list[dict]:
    """Re-run the detector with a lower threshold in a short window around strong, unmatched bumps."""
    cands = [b for b in bumps if b["sigma"] >= RESCAN_MIN_SIGMA][:RESCAN_MAX]
    if not cands:
        return []
    out_dir = Path(out_dir)
    (out_dir / "snapshots").mkdir(parents=True, exist_ok=True)
    cap = cv2.VideoCapture(str(video_path))
    fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
    events, eid = [], first_id
    for b in cands:
        t0, t1 = max(0.0, b["vt"] - RESCAN_HALF_WINDOW_S), b["vt"] + RESCAN_HALF_WINDOW_S
        cap.set(cv2.CAP_PROP_POS_FRAMES, int(t0 * fps))
        i, hits, best = int(t0 * fps), 0, None
        while True:
            t = i / fps
            ok, frame = cap.read()
            if not ok or t > t1:
                break
            if (i % 2) == 0:
                dets = detect_low(frame)
                if dets:
                    hits += 1
                    d = max(dets, key=lambda x: x[4])
                    if best is None or d[4] > best["conf"]:
                        best = dict(conf=d[4], t=t, frame=frame.copy(), dets=list(dets), box=d)
            i += 1
        if best is None or hits < 2:
            continue
        H, W = best["frame"].shape[:2]
        bw, bh = best["box"][2] - best["box"][0], best["box"][3] - best["box"][1]
        ok, jpg = cv2.imencode(".jpg", best["frame"], [cv2.IMWRITE_JPEG_QUALITY, 92])
        name = f"snapshots/pothole_{eid:03d}.jpg"
        (out_dir / name).write_bytes(rp.finish_snapshot(jpg.tobytes() if ok else b"", best["dets"], snap_filter))
        gps_t = clock(best["t"])
        loc = track.locate(gps_t, max_gap) if track is not None else None
        events.append(dict(
            id=eid, video_time_s=round(best["t"], 2), video_time=rp.fmt_video_time(best["t"]),
            gps_time_utc=rp.fmt_utc(gps_t, 0) if track is not None and track.absolute else "",
            local_time=rp.fmt_utc(gps_t, tz_hours) if track is not None and track.absolute else "",
            lat=round(loc["lat"], 6) if loc else None, lon=round(loc["lon"], 6) if loc else None,
            gps_quality=loc["quality"] if loc else "no-gps", confidence=round(float(best["conf"]), 3),
            loc_class=loc.get("loc_class") if loc else None, loc_radius_m=loc.get("radius_m") if loc else None,
            hits=hits, duration_s=round(2 * RESCAN_HALF_WINDOW_S, 2), box_area_pct=round(100.0 * bw * bh / (W * H), 2),
            snapshot=name, source="imu+vision", imu_confirmed=1, severity=round(b["sigma"], 2)))
        eid += 1
    cap.release()
    return events
