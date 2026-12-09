"""Analyse a video: detect potholes, save the trip."""
import tempfile
import time
from datetime import datetime
from pathlib import Path

import pandas as pd
import streamlit as st

import db
import roadpulse_core as rp
import ui
from views.trips import render_trip, tz


@st.cache_resource(show_spinner="Loading model…")
def get_model(path: str):
    return rp.load_model(path)


def page():
    user = st.session_state["user"]
    ui.hero("Workspace", "Every pothole, <em>on the map</em>.",
            "Drop in a phone or dashcam video and its GPS track. RoadPulse finds each pothole, "
            "stamps the exact moment it was seen, and pins it to the road.")

    with st.sidebar:
        st.markdown("### Detection")
        found = sorted({str(f).replace("\\", "/") for f in [*Path("models").glob("*.pt"), *Path(".").glob("*.pt")]}, key=lambda f: ("pothole_yolov8" not in f, f))
        labels = {"models/pothole_yolov8.pt": "IPDS model (pothole_yolov8.pt)", "models/best.pt": "Our Kaggle model (best.pt)"}
        weights = st.selectbox("Model", found or ["models/best.pt"], format_func=lambda f: labels.get(f, f),
                               help="Run the same video with each model and compare in My trips.")
        with st.expander("Use another weights file"):
            other = st.text_input("Path to a YOLOv8 .pt file")
            if other.strip():
                weights = other.strip()
        conf = st.slider("Confidence threshold", 0.05, 0.90, 0.25, 0.05,
                         help="Lower finds more potholes but more false alarms. Recall is about 55%, so 0.20 to 0.30 is a good start.")
        imgsz = st.select_slider("Image size", [320, 480, 640, 800, 960], 640)
        stride = st.slider("Analyse every Nth frame", 1, 10, 2, help="2 to 3 is plenty at 30 fps.")
        st.markdown("### Event merging")
        cooldown = st.slider("Same pothole if gap under (s)", 0.3, 5.0, 1.5, 0.1)
        min_hits = st.slider("Min. detections to confirm", 1, 8, 2)
        annotate = st.checkbox("Write annotated video", True)

    ui.step("01", "Video", "phone or dashcam footage")
    video_path, info = None, None
    with st.container(border=True):
        title = st.text_input("Trip name", placeholder="e.g. Andheri to Bandra, morning commute")
        src = st.radio("Source", ["Upload", "Path on this computer"], horizontal=True, label_visibility="collapsed")
        if src == "Upload":
            up = st.file_uploader("Video file", type=["mp4", "mov", "avi", "mkv", "m4v", "ts"], label_visibility="collapsed")
            if up is not None:
                key = f"vid_{up.name}_{up.size}"
                if key not in st.session_state:
                    d = Path(tempfile.mkdtemp(prefix="roadpulse_"))
                    p = d / up.name
                    p.write_bytes(up.getbuffer())
                    st.session_state[key] = str(p)
                video_path = st.session_state[key]
        else:
            typed = st.text_input("Full path to the video file (good for very large dashcam files)")
            if typed and Path(typed).is_file():
                video_path = typed
            elif typed:
                st.error("File not found.")
        if video_path:
            try:
                info = rp.video_info(video_path)
                ct = (rp.fmt_utc(info["creation_epoch"]) + " UTC") if info["creation_epoch"] else "n/a"
                st.markdown(ui.pill(f'{info["width"]}×{info["height"]}') + ui.pill(f'{info["fps"]:.1f} fps')
                            + ui.pill(f'{info["duration"]:.0f} s') + ui.pill(f"created {ct}"), unsafe_allow_html=True)
            except Exception as ex:
                st.error(str(ex))

    ui.step("02", "Location", "where the camera was, second by second")
    track, sync_mode, manual_epoch, offset = None, "first_fix", None, 0.0
    with st.container(border=True):
        mode = st.radio("GPS source", ["GPS log file (phone app or dashcam export)", "Embedded in dashcam video",
                                       "Manual start and end points"], horizontal=True)
        if mode.startswith("GPS log"):
            gf = st.file_uploader("GPX, CSV or NMEA file", type=["gpx", "csv", "txt", "nmea", "log", "tsv"])
            if gf is not None:
                try:
                    track = rp.load_gps_file(gf.name, gf.getvalue())
                except Exception as ex:
                    st.error(f"Could not read GPS file: {ex}")
        elif mode.startswith("Embedded"):
            if video_path and st.button("Extract GPS from video"):
                with st.spinner("Running exiftool…"):
                    try:
                        st.session_state["emb"] = (video_path, rp.parse_exiftool(video_path))
                    except Exception as ex:
                        st.session_state.pop("emb", None)
                        st.error(str(ex))
            if "emb" in st.session_state and st.session_state["emb"][0] == video_path:
                track = st.session_state["emb"][1]
        else:
            c = st.columns(4)
            la0 = c[0].number_input("Start lat", value=19.0760, format="%.6f")
            lo0 = c[1].number_input("Start lon", value=72.8777, format="%.6f")
            la1 = c[2].number_input("End lat", value=19.0760, format="%.6f")
            lo1 = c[3].number_input("End lon", value=72.8777, format="%.6f")
            if info:
                track = rp.manual_track(la0, lo0, la1, lo1, info["duration"])

        if track is not None:
            st.markdown(ui.pill(track.source) + ui.pill(f"{len(track.t)} fixes") + ui.pill(f"{track.duration:.0f} s")
                        + ui.pill("absolute time" if track.absolute else "relative time"), unsafe_allow_html=True)
            if track.note:
                st.warning(track.note)
            if len(track.t) > 1:
                st.map(pd.DataFrame({"lat": track.lat, "lon": track.lon}), size=4, height=240)
            if info and track.duration and track.source != "manual line" \
                    and abs(track.duration - info["duration"]) > 0.3 * info["duration"]:
                st.warning(f"The GPS log is {track.duration:.0f} s long but the video is {info['duration']:.0f} s. "
                           "Check they cover the same trip, then use the offset to line them up.")
            st.markdown("**Sync video to GPS**")
            sc = st.columns([2, 2, 1.4])
            if track.absolute:
                opts = {"First GPS fix = video start": "first_fix", "Video file creation time": "creation_time",
                        "I know the start time (UTC)": "manual_utc"}
                sync_mode = opts[sc[0].selectbox("Alignment", list(opts))]
                if sync_mode == "manual_utc":
                    manual_epoch = rp.parse_time_value(sc[1].text_input("Start time (UTC)", rp.fmt_utc(track.t[0])))
            offset = sc[2].number_input("Fine offset (s)", value=0.0, step=0.5,
                                        help="Positive = take the position from later in the GPS log.")

    ui.step("03", "Detect", "run the model on every frame")
    model_ok = Path(weights).is_file()
    if not model_ok:
        st.error(f"Weights file '{weights}' not found. Put .pt files in the models folder.")
    if st.button("Detect potholes", type="primary", disabled=not (video_path and model_ok)):
        try:
            clock = rp.make_clock(track, info, sync_mode, manual_epoch, offset)
            det = rp.make_detect_fn(get_model(weights), conf, imgsz)
            out = db.TRIPS_DIR / f"u{user['id']}_{datetime.now().strftime('%Y%m%d_%H%M%S')}"
            bar = st.progress(0.0, text="Starting…")
            t0 = time.time()

            def cb(done, total, found):
                bar.progress(min(done / total, 1.0),
                             text=f"Frame {done}/{total}  ·  {found} potholes so far  ·  {time.time() - t0:.0f}s")

            res = rp.process_video(video_path, det, out, track, clock, stride, cooldown, min_hits, annotate, tz(),
                                   progress_cb=cb)
            bar.progress(1.0, text="Done")
            settings = dict(conf=conf, imgsz=imgsz, stride=stride, cooldown=cooldown, min_hits=min_hits,
                            h264=res["h264"], weights=weights)
            st.session_state["last_trip"] = db.save_trip(
                user["id"], title.strip() or Path(video_path).stem, Path(video_path).name, res,
                track.source if track else "none", settings)
        except Exception as ex:
            st.exception(ex)

    if st.session_state.get("last_trip"):
        ui.step("04", "Results", "saved to My trips · awaiting admin review")
        render_trip(st.session_state["last_trip"])
