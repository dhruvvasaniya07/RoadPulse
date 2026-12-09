"""Trip detail renderer + 'My trips' page."""
import json
from pathlib import Path

import pandas as pd
import streamlit as st
import streamlit.components.v1 as components

import db
import roadpulse_core as rp
import ui


def tz():
    return st.session_state.get("tz", 5.5)


def render_trip(trip_id: int, allow_delete: bool = False):
    user = st.session_state["user"]
    t = db.get_trip(trip_id, user)
    if t is None:
        st.error("Trip not found, or you don't have access to it.")
        return
    ps = db.trip_potholes(trip_id)
    out = Path(t["out_dir"])
    per_km = (len(ps) / t["km"]) if t["km"] and t["km"] > 0.05 else None

    s = st.columns(4)
    ui.stat(s[0], len(ps), "potholes found")
    ui.stat(s[1], f"{t['km']:.2f} km" if t["km"] else "n/a", "distance covered")
    ui.stat(s[2], f"{per_km:.1f}" if per_km else "n/a", "potholes per km")
    approved = sum(p["status"] == "approved" for p in ps)
    ui.stat(s[3], f"{approved}/{len(ps)}", "approved by admin")
    st.write("")

    tabs = st.tabs(["Map", "Potholes", "Video", "Snapshots", "Export"] + (["Delete"] if allow_delete else []))
    with tabs[0]:
        mp = out / "map.html"
        if mp.exists():
            components.html(mp.read_text(encoding="utf-8"), height=560)
        else:
            st.info("This trip has no GPS, so there is no map. The table still has every timestamp.")
    with tabs[1]:
        if ps:
            df = pd.DataFrame(ps)[["n", "video_time", "local_time", "lat", "lon", "confidence", "gps_quality", "status"]]
            st.dataframe(df, use_container_width=True, hide_index=True)
        else:
            st.info("No potholes passed the filters in this trip.")
    with tabs[2]:
        vp = out / "annotated.mp4"
        if vp.exists() and t["settings"].get("h264", False):
            st.video(str(vp))
        elif vp.exists():
            st.warning("This video was saved without ffmpeg, so it may not play in the browser. Download it to watch.")
            st.download_button("Download annotated video", vp.read_bytes(), "annotated.mp4", key=f"dlv{trip_id}")
        else:
            st.info("No annotated video was saved for this trip.")
    with tabs[3]:
        cols = st.columns(4)
        shown = 0
        for p in ps[:24]:
            f = out / (p["snapshot"] or "")
            if f.is_file():
                cols[shown % 4].image(str(f), caption=f"#{p['n']} · {p['video_time']} · {p['confidence']:.2f}")
                shown += 1
        if not shown:
            st.info("No snapshots.")
    with tabs[4]:
        d = st.columns(4)
        for col, (label, fn, mime) in zip(d, [("CSV", "potholes.csv", "text/csv"),
                                             ("GeoJSON", "potholes.geojson", "application/geo+json"),
                                             ("Map (HTML)", "map.html", "text/html")]):
            if (out / fn).exists():
                col.download_button(label, (out / fn).read_bytes(), fn, mime, key=f"dl{fn}{trip_id}")
        if out.exists():
            d[3].download_button("Everything (ZIP)", rp.zip_dir(out), f"trip_{trip_id}.zip", key=f"dlz{trip_id}")
    if allow_delete:
        with tabs[5]:
            st.write("Deleting removes this trip, its potholes (including any on the community map) and its files.")
            sure = st.checkbox("I understand this cannot be undone", key=f"sure{trip_id}")
            if st.button("Delete this trip", disabled=not sure, key=f"del{trip_id}"):
                db.delete_trip(trip_id, user)
                st.session_state.pop("last_trip", None)
                st.rerun()


def page():
    user = st.session_state["user"]
    ui.hero("Workspace", "My <em>trips</em>", "Every video you have analysed, with its map, table and snapshots.")
    trips = db.list_trips(user["id"])
    if not trips:
        st.info("You have no trips yet. Open **Analyse a video** to create your first one.")
        return
    df = pd.DataFrame([{"Trip": t["title"], "Date": rp.fmt_utc(t["created_at"], tz()), "Potholes": t["n_potholes"],
                        "km": round(t["km"] or 0, 2), "GPS": t["gps_source"],
                        "Model": Path(json.loads(t["settings"] or "{}").get("weights", "n/a")).name} for t in trips])
    st.dataframe(df, use_container_width=True, hide_index=True)
    ui.step("→", "Open a trip")
    labels = {t["id"]: f"{rp.fmt_utc(t['created_at'], tz())} · {t['title']} · {t['n_potholes']} potholes" for t in trips}
    tid = st.selectbox("Trip", list(labels), format_func=labels.get, label_visibility="collapsed")
    render_trip(tid, allow_delete=True)
