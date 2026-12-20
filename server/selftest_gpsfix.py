"""Weak-GPS test: a simulated drive with noise, bad-accuracy fixes, spikes and a 25 s tunnel.   python selftest_gpsfix.py"""
import math
import numpy as np
import gpsfix
import roadpulse_core as rp

rng = np.random.default_rng(7)
LAT0, LON0, K = 19.0, 72.8, 111_320.0
T0 = 1_796_000_000.0


def truth(t):                                   # 15 m/s east for 60 s, then a 90-degree left turn north
    if t <= 60:
        return 15.0 * t, 0.0
    return 900.0, 15.0 * (t - 60)


def ll(x, y):
    return LAT0 + y / K, LON0 + x / (K * math.cos(math.radians(LAT0)))


rows, bad_inject = [], 0
for s in range(0, 121):
    if 40 <= s <= 64:                           # tunnel: nothing at all
        continue
    x, y = truth(s)
    acc = 5.0 + rng.random() * 3
    nx, ny = x + rng.normal(0, acc / 1.5), y + rng.normal(0, acc / 1.5)
    if s in (20, 85):                           # a wild fix that claims to be accurate: must be caught as a spike
        nx += 400; ny += 300; bad_inject += 1
    if s in (30, 31, 90):                       # reported as poor accuracy: must be dropped by the filter
        nx += 120; ny -= 90; acc = 120.0; bad_inject += 1
    la, lo = ll(nx, ny)
    rows.append((T0 + s, la, lo, 5.0, acc))
csv_text = "time,lat,lon,speed,accuracy\n" + "".join(f"{int((t) * 1000)},{la},{lo},{sp},{a}\n" for t, la, lo, sp, a in rows)

trk = gpsfix.load_and_refine("trip.csv", csv_text.encode())
print("stats:", trk.stats)
assert trk.stats["low_accuracy"] == 3, trk.stats
assert trk.stats["spike"] + trk.stats["jump"] >= 2, trk.stats

# naive baseline = what V4 did: straight interpolation of every raw fix
raw = rp.GPSTrack.from_points([(r[0], r[1], r[2]) for r in rows], "raw")


def err(track_locate, t):
    loc = track_locate(t)
    x, y = truth(t - T0)
    lx, ly = (loc["lon"] - LON0) * K * math.cos(math.radians(LAT0)), (loc["lat"] - LAT0) * K
    return math.hypot(lx - x, ly - y), loc


cfx = gpsfix.clean(gpsfix.read_fixes("t.csv", csv_text.encode()))
filt = rp.GPSTrack.from_points(list(zip(cfx.t, cfx.lat, cfx.lon)), "filtered-only")
filt_err_out = []
sm_err, raw_err, in_gap, outside = [], [], [], []
for s in range(2, 119):
    t = T0 + s + 0.5
    e1, loc = err(trk.locate, t)
    e2 = err(lambda q: raw.locate(q, 100.0), t)[0]
    (in_gap if 41 <= s <= 63 else outside).append((e1, e2, loc))
    if not 41 <= s <= 63:
        filt_err_out.append(err(lambda q: filt.locate(q, 100.0), t)[0])
    sm_err.append(e1); raw_err.append(e2)

rms = lambda v: math.sqrt(sum(x * x for x in v) / len(v))
print(f"outside the tunnel : smoothed RMS {rms([a for a,_,_ in outside]):.1f} m | raw-interpolation RMS {rms([b for _,b,_ in outside]):.1f} m")
print(f"inside the tunnel  : smoothed RMS {rms([a for a,_,_ in in_gap]):.1f} m | raw-interpolation RMS {rms([b for _,b,_ in in_gap]):.1f} m")
print(f"outside the tunnel : filter-only (drop bad fixes, no smoothing) RMS {rms(filt_err_out):.1f} m")
assert rms([a for a, _, _ in outside]) < rms([b for _, b, _ in outside]), "smoothing must beat raw interpolation"
assert rms([a for a, _, _ in outside]) < 8.0

# honesty check: reported radius must cover the true error most of the time (it is a ~95% radius)
cover = sum(1 for e, _, loc in outside + in_gap if e <= loc["radius_m"]) / len(outside + in_gap)
print(f"true error inside the reported radius: {cover * 100:.0f}% of points")
assert cover >= 0.9

classes = {}
for _, _, loc in outside + in_gap:
    classes[loc["loc_class"]] = classes.get(loc["loc_class"], 0) + 1
print("classes:", classes)
mid_tunnel = trk.locate(T0 + 52)
print("middle of the 25 s tunnel:", mid_tunnel["loc_class"], f"radius {mid_tunnel['radius_m']} m")
assert mid_tunnel["loc_class"] in ("estimated", "approximate")
assert trk.locate(T0 + 10)["loc_class"] == "good"

# dead-reckoned fixes from the app (src=dr): modelled with REAL drift (error grows with distance and time), not truth
dr_rows, drng = [], np.random.default_rng(3)
for s in range(41, 64, 2):
    dist, dts = 15.0 * (s - 40), s - 40
    acc = 5.0 + 3.0 + 0.5 * dts + 15.0 * 0.0105 * dts ** 2 / 2   # the same accuracy the app (DeadReckoner.kt) reports
    x, y = truth(s)
    la, lo = ll(x + drng.normal(0, acc / 2), y + drng.normal(0, acc / 2))
    dr_rows.append(f"{int((T0 + s) * 1000)},{la},{lo},15,{acc:.1f},dr")
lines = csv_text.replace("accuracy\n", "accuracy,src\n", 1).strip().split("\n")
out = [lines[0]] + [l + ",gps" for l in lines[1:]] + dr_rows
trk2 = gpsfix.load_and_refine("trip.csv", ("\n".join(out) + "\n").encode())
print("with dead-reckoned fixes:", trk2.stats)
assert trk2.stats["dead_reckoned"] > 0
e_dr = [err(trk2.locate, T0 + s + 0.5)[0] for s in range(42, 62)]
print(f"tunnel RMS with (modelled, drifting) dead reckoning: {rms(e_dr):.1f} m (without: {rms([a for a,_,_ in in_gap]):.1f} m)")
assert trk2.locate(T0 + 52)["real_gap_s"] > 3, "dead reckoning must never count as a satellite fix"

# weighted-merge helper used by db.cluster_potholes
import db
pts = [dict(id=1, lat=19.0, lon=72.8, confidence=.9, loc_radius_m=10, loc_class="good", trip_id=1, user_id=1, created_at=1, status="approved", snapshot="", out_dir="", local_time=""),
       dict(id=2, lat=19.0001, lon=72.8, confidence=.5, loc_radius_m=80, loc_class="approximate", trip_id=2, user_id=2, created_at=2, status="approved", snapshot="", out_dir="", local_time="")]
cl = db.cluster_potholes(pts)
print("merged:", [(c["reports"], round((c["lat"] - 19.0) * K, 1), c["radius_m"], c["loc_class"], c["confirmed"]) for c in cl])
assert len(cl) == 1 and abs((cl[0]["lat"] - 19.0) * K) < 3.0, "the accurate report must dominate the merged position"
print("ALL OK")
