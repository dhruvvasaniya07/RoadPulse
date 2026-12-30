"""
RoadPulse core: video + GPS  ->  timestamped, geo-tagged pothole events.

Pipeline
  1. Read GPS (GPX / CSV / NMEA / dashcam-embedded via exiftool / manual points)
  2. Map every video frame time to a GPS clock time (sync)
  3. Run the YOLO model on frames, merge consecutive hits into one pothole event
  4. Write: annotated video, CSV, GeoJSON, interactive map (HTML), snapshots

This module has no Streamlit dependency, so it also works from a script / Kaggle.
"""
from __future__ import annotations

import base64
import csv
import io
import json
import math
import os
import re
import shutil
import subprocess
import time
import zipfile
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from pathlib import Path
import xml.etree.ElementTree as ET

import cv2
import numpy as np

ABS_EPOCH_MIN = 1e9  # values above this are treated as absolute UTC epoch seconds


# --------------------------------------------------------------------------
# Time helpers
# --------------------------------------------------------------------------
def parse_time_value(v):
    """Return epoch seconds (absolute), or small float seconds (relative), or None."""
    if v is None:
        return None
    s = str(v).strip()
    if not s:
        return None
    try:
        x = float(s)
        if x > 1e11:  # milliseconds
            x /= 1000.0
        return x
    except ValueError:
        pass
    m = re.fullmatch(r"(\d+):(\d{1,2}):(\d{1,2}(?:\.\d+)?)", s)
    if m:  # clock-only value: treated as relative (no date)
        return int(m.group(1)) * 3600 + int(m.group(2)) * 60 + float(m.group(3))
    m = re.fullmatch(r"(\d+):(\d{1,2}(?:\.\d+)?)", s)
    if m:
        return int(m.group(1)) * 60 + float(m.group(2))
    dt = None
    try:
        dt = datetime.fromisoformat(s.replace("Z", "+00:00"))
    except ValueError:
        for fmt in (
            "%Y-%m-%d %H:%M:%S.%f", "%Y-%m-%d %H:%M:%S", "%d/%m/%Y %H:%M:%S",
            "%Y/%m/%d %H:%M:%S", "%Y:%m:%d %H:%M:%SZ", "%Y:%m:%d %H:%M:%S.%fZ",
            "%Y:%m:%d %H:%M:%S%z", "%Y:%m:%d %H:%M:%S",
        ):
            try:
                dt = datetime.strptime(s, fmt)
                break
            except ValueError:
                continue
    if dt is None:
        return None
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt.timestamp()


def fmt_video_time(t: float) -> str:
    m, s = divmod(max(t, 0.0), 60)
    h, m = divmod(int(m), 60)
    return f"{h:02d}:{m:02d}:{s:04.1f}" if h else f"{m:02d}:{s:04.1f}"


def fmt_utc(epoch: float | None, tz_hours: float = 0.0) -> str:
    if epoch is None:
        return ""
    tz = timezone(timedelta(hours=tz_hours))
    return datetime.fromtimestamp(epoch, tz).strftime("%Y-%m-%d %H:%M:%S")


# --------------------------------------------------------------------------
# GPS track
# --------------------------------------------------------------------------
@dataclass
class GPSTrack:
    t: np.ndarray
    lat: np.ndarray
    lon: np.ndarray
    absolute: bool
    source: str = ""
    note: str = ""

    @classmethod
    def from_points(cls, points, source="", note=""):
        """points: iterable of (t_or_None, lat, lon)."""
        pts = []
        for t, la, lo in points:
            if la is None or lo is None:
                continue
            if not (-90 <= la <= 90 and -180 <= lo <= 180):
                continue
            if abs(la) < 1e-9 and abs(lo) < 1e-9:  # (0,0) = no fix
                continue
            pts.append((t, la, lo))
        if not pts:
            raise ValueError("No valid GPS points found in the file.")
        if all(p[0] is None for p in pts):
            note = (note + " No timestamps in file: assumed 1 fix per second.").strip()
            pts = [(float(i), p[1], p[2]) for i, p in enumerate(pts)]
        else:
            pts = [p for p in pts if p[0] is not None]
        pts.sort(key=lambda p: p[0])
        ded = []
        for p in pts:
            if ded and p[0] <= ded[-1][0]:
                continue
            ded.append(p)
        t = np.array([p[0] for p in ded], float)
        lat = np.array([p[1] for p in ded], float)
        lon = np.array([p[2] for p in ded], float)
        absolute = bool(t[0] > ABS_EPOCH_MIN)
        if not absolute:
            t = t - t[0]
        return cls(t, lat, lon, absolute, source, note)

    @property
    def duration(self) -> float:
        return float(self.t[-1] - self.t[0]) if len(self.t) > 1 else 0.0

    def locate(self, t: float, max_gap: float = 10.0, edge_tol: float = 3.0):
        n = len(self.t)
        if n == 0:
            return None
        if n == 1:
            return dict(lat=float(self.lat[0]), lon=float(self.lon[0]), quality="single-point")
        if t < self.t[0] - edge_tol or t > self.t[-1] + edge_tol:
            return None
        lat = float(np.interp(t, self.t, self.lat))
        lon = float(np.interp(t, self.t, self.lon))
        i = int(np.searchsorted(self.t, t))
        gap = float(self.t[min(i, n - 1)] - self.t[max(i - 1, 0)])
        q = "ok" if gap <= max_gap else "sparse"
        if t < self.t[0] or t > self.t[-1]:
            q = "edge"
        return dict(lat=lat, lon=lon, quality=q)

    def distance_km(self, t0: float, t1: float) -> float:
        m = (self.t >= t0) & (self.t <= t1)
        la, lo = self.lat[m], self.lon[m]
        if len(la) < 2:
            return 0.0
        return float(sum(haversine_km(la[i], lo[i], la[i + 1], lo[i + 1]) for i in range(len(la) - 1)))


def haversine_km(lat1, lon1, lat2, lon2):
    r = 6371.0088
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = p2 - p1, math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))


# ---- parsers ---------------------------------------------------------------
def _local(tag):
    return tag.rsplit("}", 1)[-1].lower()


def parse_gpx(data: bytes) -> GPSTrack:
    root = ET.fromstring(data)
    for kinds in (("trkpt", "rtept"), ("wpt",)):
        pts = []
        for el in root.iter():
            if _local(el.tag) in kinds:
                t = None
                for ch in el:
                    if _local(ch.tag) == "time":
                        t = parse_time_value(ch.text)
                pts.append((t, float(el.get("lat")), float(el.get("lon"))))
        if pts:
            return GPSTrack.from_points(pts, "GPX")
    raise ValueError("GPX file has no track points.")


_TIME_KEYS = ("time", "timestamp", "datetime", "date_time", "utc", "time_utc",
              "gps_time", "time_ms", "elapsed", "seconds")


def parse_csv(data: bytes) -> GPSTrack:
    text = data.decode("utf-8-sig", errors="replace")
    try:
        dialect = csv.Sniffer().sniff(text[:4096], delimiters=",;\t")
    except csv.Error:
        dialect = csv.excel
    rows = [r for r in csv.reader(io.StringIO(text), dialect) if r]
    header = [h.strip().lower().replace(" ", "_") for h in rows[0]]

    def find(keys):
        for k in keys:
            if k in header:
                return header.index(k)
        for i, h in enumerate(header):
            if any(len(k) >= 3 and h.startswith(k) for k in keys):
                return i
        return None

    li, oi = find(("lat", "latitude")), find(("lon", "lng", "long", "longitude"))
    ti, di = find(_TIME_KEYS), (header.index("date") if "date" in header else None)
    if li is None or oi is None:
        raise ValueError(f"CSV needs latitude/longitude columns. Found columns: {header}")
    pts = []
    for r in rows[1:]:
        try:
            la, lo = float(r[li]), float(r[oi])
        except (ValueError, IndexError):
            continue
        t = None
        if ti is not None and ti < len(r):
            tv = r[ti].strip()
            if di is not None and di < len(r) and re.fullmatch(r"\d+:\d+:\d+(\.\d+)?", tv):
                tv = r[di].strip() + " " + tv
            t = parse_time_value(tv)
        pts.append((t, la, lo))
    return GPSTrack.from_points(pts, "CSV")


def _nmea_deg(v, hemi):
    dot = v.index(".")
    d = float(v[: dot - 2]) + float(v[dot - 2:]) / 60.0
    return -d if hemi in ("S", "W") else d


def parse_nmea(data: bytes) -> GPSTrack:
    pts = []
    for line in data.decode("utf-8", errors="ignore").splitlines():
        i = line.find("$")
        if i < 0:
            continue
        f = line[i:].split("*")[0].split(",")
        if not f[0].endswith("RMC") or len(f) < 10 or f[2] != "A":
            continue
        try:
            hh, d = f[1], f[9]
            t = datetime(2000 + int(d[4:6]), int(d[2:4]), int(d[0:2]), int(hh[0:2]), int(hh[2:4]),
                         tzinfo=timezone.utc) + timedelta(seconds=float(hh[4:]))
            pts.append((t.timestamp(), _nmea_deg(f[3], f[4]), _nmea_deg(f[5], f[6])))
        except (ValueError, IndexError):
            continue
    return GPSTrack.from_points(pts, "NMEA")


def load_gps_file(name: str, data: bytes) -> GPSTrack:
    """Detect the format from content (not only the extension) and parse."""
    head = data[:4000].lstrip().lower()
    if head.startswith(b"<?xml") or b"<gpx" in head:
        return parse_gpx(data)
    if b"$gprmc" in data[:200000].lower() or b"$gnrmc" in data[:200000].lower():
        return parse_nmea(data)
    return parse_csv(data)


def parse_exiftool(video_path) -> GPSTrack:
    """Best-effort extraction of GPS embedded in dashcam video (needs exiftool)."""
    exe = shutil.which("exiftool")
    if not exe:
        raise RuntimeError("exiftool is not installed (https://exiftool.org). "
                           "Alternatively export a GPX/NMEA file from your dashcam viewer.")
    out = subprocess.run([exe, "-ee", "-G3", "-n", "-j", str(video_path)],
                         capture_output=True, text=True, timeout=600)
    data = json.loads(out.stdout or "[{}]")[0]
    groups = {}
    for k, v in data.items():
        if ":" in k:
            g, name = k.split(":", 1)
            groups.setdefault(g, {})[name] = v
    pts = []
    docs = sorted((g for g in groups if g.startswith("Doc")), key=lambda g: int(re.sub(r"\D", "", g) or 0))
    for g in docs:
        d = groups[g]
        if "GPSLatitude" in d and "GPSLongitude" in d:
            pts.append((parse_time_value(d.get("GPSDateTime")), float(d["GPSLatitude"]), float(d["GPSLongitude"])))
    if pts:
        return GPSTrack.from_points(pts, "embedded (exiftool)")
    for g, d in groups.items():
        if "GPSLatitude" in d and "GPSLongitude" in d:
            return GPSTrack.from_points(
                [(None, float(d["GPSLatitude"]), float(d["GPSLongitude"]))], "embedded (single point)",
                "Only one GPS point is stored in the video, so every pothole gets the same location.")
    raise ValueError("No GPS data found inside the video. Use a GPX/CSV/NMEA file or manual points.")


def manual_track(lat0, lon0, lat1, lon1, duration) -> GPSTrack:
    """Straight line from start to end over the video duration (approximate)."""
    tr = GPSTrack.from_points([(0.0, lat0, lon0), (max(duration, 1.0), lat1, lon1)], "manual line")
    tr.note = "Manual start/end points: locations are straight-line estimates."
    return tr


# --------------------------------------------------------------------------
# Video info + sync
# --------------------------------------------------------------------------
def video_info(path) -> dict:
    cap = cv2.VideoCapture(str(path))
    if not cap.isOpened():
        raise ValueError("Could not open the video file.")
    fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
    n = int(cap.get(cv2.CAP_PROP_FRAME_COUNT) or 0)
    w, h = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH)), int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
    cap.release()
    creation = None
    ffprobe = shutil.which("ffprobe")
    if ffprobe:
        try:
            r = subprocess.run([ffprobe, "-v", "quiet", "-print_format", "json", "-show_entries",
                                "format_tags=creation_time", str(path)],
                               capture_output=True, text=True, timeout=60)
            tag = json.loads(r.stdout).get("format", {}).get("tags", {}).get("creation_time")
            creation = parse_time_value(tag)
        except Exception:
            creation = None
    return dict(fps=fps, frames=n, width=w, height=h, duration=n / fps if fps else 0.0,
                creation_epoch=creation)


def make_clock(track: GPSTrack | None, info: dict, mode: str = "first_fix",
               manual_epoch: float | None = None, offset: float = 0.0):
    """Return f(video_seconds) -> GPS-clock seconds.
    gps_time = start + video_time + offset  (positive offset = look later in the GPS log)."""
    if track is None:
        return lambda vt: vt
    if not track.absolute:
        return lambda vt: vt + offset
    if mode == "creation_time":
        if info.get("creation_epoch") is None:
            raise ValueError("Video has no creation_time metadata (or ffprobe is missing). "
                             "Use 'first GPS fix' or enter the start time manually.")
        start = info["creation_epoch"]
    elif mode == "manual_utc":
        if manual_epoch is None:
            raise ValueError("Enter the video start time (UTC).")
        start = manual_epoch
    else:
        start = float(track.t[0])
    return lambda vt: start + vt + offset


# --------------------------------------------------------------------------
# Detector
# --------------------------------------------------------------------------
def load_model(weights):
    from ultralytics import YOLO
    return YOLO(str(weights))


def apparent_area(area, bottom):
    """Normalize toward 75% frame height for a level, forward-facing camera."""
    if not 0.50 <= bottom < 0.98:
        return area
    # A fixed horizon is approximate. Bound the correction for uncalibrated mounts.
    scale = min(2.0, max(0.5, (0.35 / (bottom - 0.40)) ** 2))
    return min(100.0, area * scale)


def make_detect_fn(model, conf=0.25, imgsz=640, device=None):
    def detect(frame):
        r = model.predict(frame, conf=conf, imgsz=imgsz, verbose=False, device=device)[0]
        return [(*map(float, b.xyxy[0].tolist()), float(b.conf[0])) for b in r.boxes]
    return detect


# --------------------------------------------------------------------------
# Drawing
# --------------------------------------------------------------------------
def _draw_boxes(frame, dets):
    for x1, y1, x2, y2, c in dets:
        cv2.rectangle(frame, (int(x1), int(y1)), (int(x2), int(y2)), (40, 40, 255), 3)
        label = f"pothole {c:.2f}"
        (tw, th), _ = cv2.getTextSize(label, cv2.FONT_HERSHEY_SIMPLEX, 0.6, 2)
        y0 = max(int(y1) - th - 8, 0)
        cv2.rectangle(frame, (int(x1), y0), (int(x1) + tw + 8, y0 + th + 8), (40, 40, 255), -1)
        cv2.putText(frame, label, (int(x1) + 4, y0 + th + 2), cv2.FONT_HERSHEY_SIMPLEX, 0.6,
                    (255, 255, 255), 2, cv2.LINE_AA)


def _draw_hud(frame, lines):
    h, w = frame.shape[:2]
    scale = max(0.5, w / 1700)
    th = max(1, int(round(scale * 2)))
    lh = int(34 * scale)
    box_w = int(max(cv2.getTextSize(s, cv2.FONT_HERSHEY_SIMPLEX, scale, th)[0][0] for s in lines) + 24)
    overlay = frame.copy()
    cv2.rectangle(overlay, (0, 0), (box_w, lh * len(lines) + 14), (20, 20, 20), -1)
    cv2.addWeighted(overlay, 0.6, frame, 0.4, 0, frame)
    for i, s in enumerate(lines):
        cv2.putText(frame, s, (12, 10 + lh * (i + 1) - 8), cv2.FONT_HERSHEY_SIMPLEX, scale,
                    (255, 255, 255), th, cv2.LINE_AA)


# --------------------------------------------------------------------------
# Main processing
# --------------------------------------------------------------------------
def finish_snapshot(jpg: bytes, dets, snap_filter=None) -> bytes:
    """Decode the stored frame, blur people/plates, draw the pothole boxes, encode the final snapshot."""
    if not jpg:
        return b""
    img = cv2.imdecode(np.frombuffer(jpg, np.uint8), cv2.IMREAD_COLOR)
    if img is None:
        return b""
    if snap_filter is not None:
        try:
            img = snap_filter(img)
        except Exception:      # never lose a detection because the blur failed; fall back to a heavy blur
            img = cv2.GaussianBlur(img, (0, 0), 25)
    _draw_boxes(img, dets)
    ok, out = cv2.imencode(".jpg", img, [cv2.IMWRITE_JPEG_QUALITY, 88])
    return out.tobytes() if ok else b""


def process_video(video_path, detect_fn, out_dir, track: GPSTrack | None = None, clock=None,
                  stride=2, cooldown=1.5, min_hits=2, annotate=True, tz_hours=0.0,
                  max_gap=10.0, progress_cb=None, snap_filter=None):
    """Run detection and write all outputs. Returns a result dict.
    snap_filter(frame_bgr) -> frame_bgr is applied to every saved snapshot (privacy blur)."""
    t_wall = time.time()
    out_dir = Path(out_dir)
    (out_dir / "snapshots").mkdir(parents=True, exist_ok=True)
    info = video_info(video_path)
    fps, total, W, H = info["fps"], info["frames"], info["width"], info["height"]
    clock = clock or make_clock(track, info)

    cap = cv2.VideoCapture(str(video_path))
    tmp_video = out_dir / "_annotated_raw.mp4"
    writer = cv2.VideoWriter(str(tmp_video), cv2.VideoWriter_fourcc(*"mp4v"), fps, (W, H)) if annotate else None

    closed, cur, confirmed_closed = [], None, 0
    last_dets, idx, n_det_frames = [], -1, 0
    while True:
        ok, frame = cap.read()
        if not ok:
            break
        idx += 1
        t = idx / fps
        if idx % max(stride, 1) == 0:
            dets = detect_fn(frame)
            last_dets = dets
            n_det_frames += 1
            if dets:
                best = max(dets, key=lambda d: d[4])
                if cur is None or t - cur["t_last"] > cooldown:
                    if cur is not None:
                        closed.append(cur)
                        confirmed_closed += cur["hits"] >= min_hits
                    cur = dict(t_start=t, t_last=t, hits=0, conf=-1.0)
                cur["t_last"] = t
                cur["hits"] += 1
                if best[4] > cur["conf"]:
                    ok2, jpg = cv2.imencode(".jpg", frame, [cv2.IMWRITE_JPEG_QUALITY, 92])
                    bw, bh = best[2] - best[0], best[3] - best[1]
                    cur.update(conf=best[4], t_best=t, frame_idx=idx, jpg=jpg.tobytes() if ok2 else b"",
                               bottom=best[3] / H, dets=[tuple(d) for d in dets], area_pct=100.0 * bw * bh / (W * H))
        if writer is not None:
            vis = frame
            _draw_boxes(vis, last_dets)
            n_now = confirmed_closed + (1 if cur is not None and cur["hits"] >= min_hits else 0)
            loc = track.locate(clock(t), max_gap) if track is not None else None
            lines = [f"RoadPulse   t = {fmt_video_time(t)}",
                     f"GPS {loc['lat']:.5f}, {loc['lon']:.5f}" if loc else "GPS --",
                     f"Potholes: {n_now}"]
            _draw_hud(vis, lines)
            writer.write(vis)
        if progress_cb and idx % 15 == 0:
            progress_cb(idx + 1, max(total, idx + 1),
                        confirmed_closed + (1 if cur is not None and cur["hits"] >= min_hits else 0))
    cap.release()
    if writer is not None:
        writer.release()
    if cur is not None:
        closed.append(cur)

    # ---- finalise events -------------------------------------------------
    events = []
    for e in (c for c in closed if c["hits"] >= min_hits):
        eid = len(events) + 1
        gps_t = clock(e["t_best"])
        loc = track.locate(gps_t, max_gap) if track is not None else None
        snap_name = f"snapshots/pothole_{eid:03d}.jpg"
        (out_dir / snap_name).write_bytes(finish_snapshot(e.get("jpg", b""), e.get("dets", []), snap_filter))
        events.append(dict(
            id=eid, video_time_s=round(e["t_best"], 2), video_time=fmt_video_time(e["t_best"]),
            gps_time_utc=fmt_utc(gps_t, 0) if track is not None and track.absolute else "",
            local_time=fmt_utc(gps_t, tz_hours) if track is not None and track.absolute else "",
            lat=round(loc["lat"], 6) if loc else None, lon=round(loc["lon"], 6) if loc else None,
            gps_quality=loc["quality"] if loc else "no-gps", confidence=round(e["conf"], 3),
            loc_class=loc.get("loc_class") if loc else None, loc_radius_m=loc.get("radius_m") if loc else None,
            hits=e["hits"], duration_s=round(e["t_last"] - e["t_start"], 2),
            adjusted_area=apparent_area(e["area_pct"], e["bottom"]), box_area_pct=round(e["area_pct"], 2), snapshot=snap_name))

    km = 0.0
    if track is not None:
        km = track.distance_km(clock(0.0), clock(info["duration"]))

    video_out = None
    if annotate and tmp_video.exists():
        video_out = out_dir / "annotated.mp4"
        ff = shutil.which("ffmpeg")
        if ff:  # re-encode to H.264 so browsers can play it
            r = subprocess.run([ff, "-y", "-loglevel", "error", "-i", str(tmp_video), "-c:v", "libx264",
                                "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p",
                                "-movflags", "+faststart", str(video_out)])
            if r.returncode == 0:
                tmp_video.unlink()
            else:
                shutil.move(str(tmp_video), video_out)
        else:
            shutil.move(str(tmp_video), video_out)

    files = write_outputs(events, out_dir, track, clock, info)
    return dict(events=events, out_dir=str(out_dir), video=str(video_out) if video_out else None,
                files=files, info=info, km=km, frames_analysed=n_det_frames,
                per_km=(len(events) / km) if km > 0.05 else None,
                seconds=time.time() - t_wall, h264=bool(shutil.which("ffmpeg")))


# --------------------------------------------------------------------------
# Outputs
# --------------------------------------------------------------------------
CSV_COLS = ["id", "video_time_s", "video_time", "gps_time_utc", "local_time", "lat", "lon",
            "gps_quality", "loc_class", "loc_radius_m", "confidence", "hits", "duration_s", "box_area_pct", "snapshot"]


def _thumb_b64(path, width=300):
    img = cv2.imread(str(path))
    if img is None:
        return ""
    h, w = img.shape[:2]
    img = cv2.resize(img, (width, int(h * width / w)))
    ok, buf = cv2.imencode(".jpg", img, [cv2.IMWRITE_JPEG_QUALITY, 75])
    return base64.b64encode(buf.tobytes()).decode() if ok else ""


def write_outputs(events, out_dir, track, clock, info):
    out_dir = Path(out_dir)
    files = {}
    p = out_dir / "potholes.csv"
    with open(p, "w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=CSV_COLS)
        w.writeheader()
        for e in events:
            w.writerow({k: e.get(k) for k in CSV_COLS})
    files["csv"] = str(p)

    feats = []
    for e in events:
        if e["lat"] is None:
            continue
        props = {k: e[k] for k in CSV_COLS if k not in ("lat", "lon")}
        feats.append({"type": "Feature", "properties": props,
                      "geometry": {"type": "Point", "coordinates": [e["lon"], e["lat"]]}})
    if track is not None and len(track.t) > 1:
        feats.append({"type": "Feature", "properties": {"type": "route"},
                      "geometry": {"type": "LineString",
                                   "coordinates": [[float(o), float(a)] for a, o in zip(track.lat, track.lon)]}})
    p = out_dir / "potholes.geojson"
    p.write_text(json.dumps({"type": "FeatureCollection", "features": feats}), encoding="utf-8")
    files["geojson"] = str(p)

    if track is not None:
        try:
            files["map"] = str(_write_map(events, out_dir, track))
        except ImportError:
            pass
    return files


def _write_map(events, out_dir, track):
    import folium
    pts = [(e["lat"], e["lon"]) for e in events if e["lat"] is not None]
    center = pts[0] if pts else (float(track.lat[0]), float(track.lon[0]))
    m = folium.Map(location=center, zoom_start=16, control_scale=True, tiles="OpenStreetMap")
    if len(track.t) > 1:
        folium.PolyLine(list(zip(track.lat.tolist(), track.lon.tolist())), color="#2C6E63",
                        weight=4, opacity=0.65, tooltip="Recorded route").add_to(m)
    for e in events:
        if e["lat"] is None:
            continue
        c = e["confidence"]
        color = "#C0392B" if c >= 0.6 else "#E67E22" if c >= 0.4 else "#F1C40F"
        b64 = _thumb_b64(Path(out_dir) / e["snapshot"])
        img = f'<img src="data:image/jpeg;base64,{b64}" style="width:100%;border-radius:6px"><br>' if b64 else ""
        html = (f"{img}<b>Pothole #{e['id']}</b><br>Video time: {e['video_time']}<br>"
                + (f"Time: {e['local_time']}<br>" if e["local_time"] else "")
                + f"Confidence: {c:.2f}<br>Position: {e['lat']:.6f}, {e['lon']:.6f}<br>GPS: {e['gps_quality']}")
        folium.CircleMarker((e["lat"], e["lon"]), radius=9, color="#222", weight=1.5, fill=True,
                            fill_color=color, fill_opacity=0.9,
                            popup=folium.Popup(html, max_width=330),
                            tooltip=f"#{e['id']}  {e['video_time']}  conf {c:.2f}").add_to(m)
    allp = pts + list(zip(track.lat.tolist(), track.lon.tolist()))
    if len(allp) > 1:
        m.fit_bounds([[min(a for a, _ in allp), min(b for _, b in allp)],
                      [max(a for a, _ in allp), max(b for _, b in allp)]])
    p = Path(out_dir) / "map.html"
    m.save(str(p))
    return p


def zip_dir(out_dir) -> bytes:
    buf = io.BytesIO()
    out_dir = Path(out_dir)
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for f in out_dir.rglob("*"):
            if f.is_file():
                z.write(f, f.relative_to(out_dir))
    return buf.getvalue()


# --------------------------------------------------------------------------
# Command line:  python roadpulse_core.py video.mp4 --weights best.pt --gps trip.gpx
# --------------------------------------------------------------------------
if __name__ == "__main__":
    import argparse
    ap = argparse.ArgumentParser(description="RoadPulse: video + GPS -> pothole map")
    ap.add_argument("video")
    ap.add_argument("--weights", default="best.pt")
    ap.add_argument("--gps", help="GPX / CSV / NMEA file, or 'embedded' for dashcam-embedded GPS")
    ap.add_argument("--conf", type=float, default=0.25)
    ap.add_argument("--imgsz", type=int, default=640)
    ap.add_argument("--stride", type=int, default=2, help="analyse every Nth frame")
    ap.add_argument("--offset", type=float, default=0.0, help="sync offset in seconds")
    ap.add_argument("--sync", default="first_fix", choices=["first_fix", "creation_time"])
    ap.add_argument("--tz", type=float, default=5.5, help="local timezone offset in hours")
    ap.add_argument("--out", default="outputs")
    a = ap.parse_args()

    trk = None
    if a.gps == "embedded":
        trk = parse_exiftool(a.video)
    elif a.gps:
        trk = load_gps_file(a.gps, Path(a.gps).read_bytes())
    inf = video_info(a.video)
    clk = make_clock(trk, inf, a.sync, None, a.offset)
    det = make_detect_fn(load_model(a.weights), a.conf, a.imgsz)
    res = process_video(a.video, det, a.out, trk, clk, a.stride, tz_hours=a.tz,
                        progress_cb=lambda d, t, n: print(f"\r{d}/{t} frames, {n} potholes", end=""))
    print(f"\nDone: {len(res['events'])} potholes -> {res['out_dir']}")
