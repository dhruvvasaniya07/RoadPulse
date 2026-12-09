"""Tests accounts, permissions, review and clustering.  python selftest_db.py"""
import os, tempfile
os.environ["ROADPULSE_DATA"] = tempfile.mkdtemp()
import db

db.init_db()
assert not db.has_admin()
a = db.create_user("Boss", "longpassword", "admin")
u1 = db.create_user("asha", "password123"); u2 = db.create_user("rohan", "password123")
for bad in (("x", "password123"), ("okname", "short"), ("asha", "password123")):
    try: db.create_user(*bad); raise SystemExit("should fail " + str(bad))
    except ValueError: pass
assert db.verify_login("BOSS", "longpassword")["role"] == "admin"
assert db.verify_login("boss", "wrong") is None and db.verify_login("nobody", "x") is None
db.set_active(u2, False)
try: db.verify_login("rohan", "password123"); raise SystemExit("disabled login allowed")
except ValueError: pass
db.set_active(u2, True)
for fn in (lambda: db.set_role(a, "user"), lambda: db.set_active(a, False)):
    try: fn(); raise SystemExit("last admin removed")
    except ValueError: pass

def ev(i, lat, lon, conf):
    return dict(id=i, video_time_s=i, video_time=f"00:0{i}", gps_time_utc="", local_time="", lat=lat, lon=lon,
                gps_quality="ok", confidence=conf, hits=3, duration_s=1, box_area_pct=2, snapshot=f"s{i}.jpg")
def res(evs): return dict(events=evs, out_dir=str(db.TRIPS_DIR / "x"), km=1.0, info=dict(duration=20))
t1 = db.save_trip(u1, "t1", "v.mp4", res([ev(1, 19.0, 72.8, .9), ev(2, 19.001, 72.801, .5)]), "GPX", {})
t2 = db.save_trip(u2, "t2", "v.mp4", res([ev(1, 19.00005, 72.80005, .6), ev(2, None, None, .4)]), "none", {})
A, U1, U2 = db.get_user(a), db.get_user(u1), db.get_user(u2)
assert db.get_trip(t1, U1) and db.get_trip(t1, A) and db.get_trip(t1, U2) is None
try: db.delete_trip(t1, U2); raise SystemExit("foreign delete allowed")
except PermissionError: pass
assert len(db.list_trips(u1)) == 1 and len(db.list_trips()) == 2
assert db.community_points() == []                       # nothing approved yet
rows, total = db.review_queue("pending"); assert total == 4
assert db.approve_pending_above(0.55, a) == 2            # .9 and .6
cl = db.cluster_potholes(db.community_points())
assert len(cl) == 1 and cl[0]["reports"] == 2 and cl[0]["trips"] == 2 and cl[0]["users"] == 2, cl
db.set_status([p["id"] for p in db.trip_potholes(t1)], "rejected", a)
assert db.community_points() == [] or all(p["status"] == "approved" for p in db.community_points())
s = db.stats(); assert s["potholes"] == 4 and s["users"] == 3
db.delete_trip(t2, A); assert len(db.list_trips()) == 1
print("DB OK:", s)
