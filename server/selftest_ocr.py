"""OCR test: (1) text parser on many stamp formats, (2) synthetic videos with a stamp printed on noisy road pictures,
H.264-compressed like a dashcam.   python selftest_ocr.py   (needs the tesseract program)"""
import math, subprocess, tempfile, shutil
from datetime import datetime, timedelta
from pathlib import Path
import cv2, numpy as np
import ocr_overlay as oc
import sys
import ocr_recovery

# Exercise either the original calibration or the same recovery path used by the API.
read_track = ocr_recovery.track_from_video if "--api" in sys.argv else oc.track_from_video

# ---------- 1. parser
cases = [
    ("2026-12-11 14:03:22   19.07601, 72.87771   37 km/h", (19.07601, 72.87771)),
    ("2026/12/11 14:03:22 N19.07601 E072.87771 37km/h", (19.07601, 72.87771)),
    ("11/12/2026 14:03:22 LAT:19.0760 LON:72.8777", (19.0760, 72.8777)),
    ("N 19.07601  E 72.87771", (19.07601, 72.87771)),
    ("19.07601N 72.87771E", (19.07601, 72.87771)),
    ("19°04'33.6\"N 72°52'39.8\"E", (19 + 4/60 + 33.6/3600, 72 + 52/60 + 39.8/3600)),
    ("N19 04.560 E072 52.663", (19 + 4.560/60, 72 + 52.663/60)),
    ("S33.86882 E151.20929", (-33.86882, 151.20929)),
]
for txt, (la, lo) in cases:
    r = oc.parse_stamp(txt)
    assert r and abs(r["lat"] - la) < 1e-4 and abs(r["lon"] - lo) < 1e-4, (txt, r)
assert oc.parse_stamp("2026-12-11 14:03:22   GPS: searching") is None
assert oc.parse_stamp("2026-12-11 14:03:22  37 km/h") is None
r = oc.parse_stamp("11/12/2026 14:03:22 19.0760 72.8777")
assert r["local_dt"] == datetime(2026, 12, 11, 14, 3, 22), r
assert oc.parse_stamp("2026-12-11 14:03:22   19.07601, 72.87771   37 km/h")["speed_kmh"] == 37
print("parser OK:", len(cases), "formats")

if not oc.available():
    raise SystemExit("tesseract missing: image tests skipped")

# ---------- 2. synthetic videos
W, H, FPS, SECS = 1280, 720, 15, 30
T0 = datetime(2026, 12, 11, 14, 3, 0)
LAT0, LON0 = 19.07600, 72.87770


def truth(s):                       # 12 m/s north-east drift
    return LAT0 + 0.000085 * s, LON0 + 0.000060 * s


def stamp(style, s):
    la, lo = truth(s)
    dt = T0 + timedelta(seconds=int(s))
    if style == "app":      return f"{dt:%Y-%m-%d %H:%M:%S}   {la:.5f}, {lo:.5f}   {int(40 + s % 7)} km/h"
    if style == "dashcam":  return f"N{la:.5f} E{lo:08.5f}  {int(40 + s % 7)}km/h  {dt:%Y/%m/%d} {dt:%H:%M:%S}"
    if style == "lat_lon":  return f"{dt:%d/%m/%Y} {dt:%H:%M:%S}  LAT:{la:.4f} LON:{lo:.4f}"


def make(path, style, pos, color, outline):
    raw = Path(tempfile.mkdtemp()) / "raw.mp4"
    wr = cv2.VideoWriter(str(raw), cv2.VideoWriter_fourcc(*"mp4v"), FPS, (W, H))
    rng = np.random.default_rng(1)
    base = (rng.random((H, W)) * 60 + 90).astype(np.uint8)
    for i in range(FPS * SECS):
        s = i / FPS
        f = cv2.cvtColor(np.roll(base, i * 3, axis=1), cv2.COLOR_GRAY2BGR)
        cv2.rectangle(f, (0, int(H * .45)), (W, H), (95, 95, 100), -1)               # road
        cv2.line(f, (W // 2, int(H * .45)), (W // 2 + (i % 40) - 20, H), (230, 230, 230), 6)
        txt = stamp(style, s)
        (tw, th), _ = cv2.getTextSize(txt, cv2.FONT_HERSHEY_SIMPLEX, 0.9, 2)
        x = 20 if pos[0] == "l" else W - tw - 20
        y = 44 if pos[1] == "t" else H - 24
        if outline:
            cv2.putText(f, txt, (x, y), cv2.FONT_HERSHEY_SIMPLEX, 0.9, (0, 0, 0), 5, cv2.LINE_AA)
        cv2.putText(f, txt, (x, y), cv2.FONT_HERSHEY_SIMPLEX, 0.9, color, 2, cv2.LINE_AA)
        wr.write(f)
    wr.release()
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(raw), "-c:v", "libx264", "-crf", "30", "-pix_fmt", "yuv420p", str(path)], check=True)


results = []
for style, pos, color, outline in [("app", "lb", (255, 255, 255), True), ("dashcam", "lt", (0, 255, 255), True),
                                   ("lat_lon", "rb", (255, 255, 255), False)]:
    p = Path(tempfile.mkdtemp()) / f"{style}.mp4"
    make(p, style, pos, color, outline)
    trk, start, rep = read_track(p, tz_hours=5.5)
    errs = []
    for s in range(2, SECS - 2):
        t = (start + s) if start is not None else s
        loc = trk.locate(t)
        la, lo = truth(s)
        errs.append(math.hypot((loc["lat"] - la) * 111_320, (loc["lon"] - lo) * 111_320 * math.cos(math.radians(la))))
    med, p95 = float(np.median(errs)), float(np.percentile(errs, 95))
    exp_start = (T0 - timedelta(hours=5.5)).replace(tzinfo=None)
    clock_ok = start is not None and abs(start - exp_start.replace(tzinfo=__import__("datetime").timezone.utc).timestamp()) < 2.0
    print(f"{style:8s} parsed {rep['parsed']}/{rep['samples']}  kept {rep['kept_after_outlier_check']}  "
          f"median err {med:.1f} m  95% {p95:.1f} m  clock read: {clock_ok}  | {rep['region']}")
    results.append((style, med, p95, clock_ok, rep["parsed"] / rep["samples"]))
for style, med, p95, clock_ok, frac in results:
    assert frac >= 0.8, (style, frac)
    assert med < 15.0 and p95 < 40.0, (style, med, p95)
    assert clock_ok, style

# a video with NO stamp must fail with a clear message, not invent a track
p = Path(tempfile.mkdtemp()) / "plain.mp4"
raw = Path(tempfile.mkdtemp()) / "r.mp4"
wr = cv2.VideoWriter(str(raw), cv2.VideoWriter_fourcc(*"mp4v"), 15, (640, 360))
for i in range(90):
    wr.write((np.random.default_rng(i).random((360, 640, 3)) * 255).astype(np.uint8))
wr.release()
try:
    read_track(raw)
    raise AssertionError("must fail on a video without a stamp")
except ValueError as e:
    print("no-stamp video ->", str(e)[:90])
print("ALL OK")
