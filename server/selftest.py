"""Checks the whole pipeline (GPS parsing, sync, event merging, outputs) with a fake detector.
No model or GPU needed:  python selftest.py"""
import json
import tempfile
from datetime import datetime, timedelta, timezone
from pathlib import Path

import cv2
import numpy as np

import roadpulse_core as rp

W, H, FPS, SECS = 640, 360, 30, 20
POTHOLES = [(5.0, 6.2), (12.0, 13.0)]          # seconds when a dark patch is visible
LAT0, LON0, LAT1, LON1 = 19.0000, 72.8000, 19.0100, 72.8100   # straight drive, 20 s
T0 = datetime(2026, 12, 6, 10, 0, 0, tzinfo=timezone.utc)

tmp = Path(tempfile.mkdtemp())
vid = tmp / "test.mp4"
wr = cv2.VideoWriter(str(vid), cv2.VideoWriter_fourcc(*"mp4v"), FPS, (W, H))
for i in range(FPS * SECS):
    t = i / FPS
    f = np.full((H, W, 3), 170, np.uint8)
    if any(a <= t <= b for a, b in POTHOLES):
        cv2.ellipse(f, (320, 250), (70, 30), 0, 0, 360, (15, 15, 15), -1)
    wr.write(f)
wr.release()


def fake_detect(frame):
    g = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
    ys, xs = np.where(g < 40)
    if len(xs) < 500:
        return []
    return [(float(xs.min()), float(ys.min()), float(xs.max()), float(ys.max()), 0.8)]


def pos(s):  # true position at second s
    k = s / SECS
    return LAT0 + (LAT1 - LAT0) * k, LON0 + (LON1 - LON0) * k


# ---- GPS files in the three formats ---------------------------------------
gpx = ['<?xml version="1.0"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>']
csvl = ["time,lat,lon,speed"]
nmea = []
for s in range(SECS + 1):
    la, lo = pos(s)
    ts = T0 + timedelta(seconds=s)
    gpx.append(f'<trkpt lat="{la}" lon="{lo}"><time>{ts.strftime("%Y-%m-%dT%H:%M:%SZ")}</time></trkpt>')
    csvl.append(f"{ts.strftime('%Y-%m-%d %H:%M:%S')},{la},{lo},9")
    d, m = int(la), (la - int(la)) * 60
    d2, m2 = int(lo), (lo - int(lo)) * 60
    nmea.append(f"$GPRMC,{ts.strftime('%H%M%S')}.00,A,{d:02d}{m:07.4f},N,{d2:03d}{m2:07.4f},E,5.0,0.0,{ts.strftime('%d%m%y')},,,A*00")
gpx.append("</trkseg></trk></gpx>")
files = {"trip.gpx": "\n".join(gpx), "trip.csv": "\n".join(csvl), "trip.nmea": "\n".join(nmea)}

ok = True
for name, text in files.items():
    trk = rp.load_gps_file(name, text.encode())
    info = rp.video_info(vid)
    clock = rp.make_clock(trk, info, "first_fix")
    res = rp.process_video(vid, fake_detect, tmp / f"out_{name}", trk, clock, stride=2, tz_hours=5.5)
    ev = res["events"]
    print(f"\n[{name}] source={trk.source} fixes={len(trk.t)} events={len(ev)} km={res['km']:.2f}")
    good = len(ev) == 2
    for e, (a, b) in zip(ev, POTHOLES):
        la, lo = pos(e["video_time_s"])
        err_m = rp.haversine_km(la, lo, e["lat"], e["lon"]) * 1000
        in_win = a - 0.1 <= e["video_time_s"] <= b + 0.1
        print(f"   #{e['id']} t={e['video_time']} utc={e['gps_time_utc']} local={e['local_time']} "
              f"lat={e['lat']} lon={e['lon']} err={err_m:.1f} m")
        good &= in_win and err_m < 3
    ok &= good
    assert (tmp / f"out_{name}" / "map.html").exists() and (tmp / f"out_{name}" / "annotated.mp4").exists()

# ---- offset + relative + manual -------------------------------------------
trk = rp.load_gps_file("trip.csv", files["trip.csv"].encode())
info = rp.video_info(vid)
r1 = rp.process_video(vid, fake_detect, tmp / "o1", trk, rp.make_clock(trk, info, "first_fix", None, 0), annotate=False)
r2 = rp.process_video(vid, fake_detect, tmp / "o2", trk, rp.make_clock(trk, info, "first_fix", None, 2.0), annotate=False)
shift = rp.haversine_km(r1["events"][0]["lat"], r1["events"][0]["lon"], r2["events"][0]["lat"], r2["events"][0]["lon"]) * 1000
print(f"\n+2 s offset moves pin by {shift:.0f} m (expected ~ {2/SECS*rp.haversine_km(LAT0,LON0,LAT1,LON1)*1000:.0f} m)")
mt = rp.manual_track(LAT0, LON0, LAT1, LON1, SECS)
r3 = rp.process_video(vid, fake_detect, tmp / "o3", mt, rp.make_clock(mt, info), annotate=False)
print("manual line:", [(e['lat'], e['lon']) for e in r3["events"]])
r4 = rp.process_video(vid, fake_detect, tmp / "o4", None, None, annotate=False)
print("no GPS:", [(e['video_time'], e['lat']) for e in r4["events"]], "->", sorted(p.name for p in (tmp / "o4").iterdir()))
print("\nALL OK" if ok else "\nSOMETHING FAILED")
