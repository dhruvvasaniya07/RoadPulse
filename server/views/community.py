"""Community map: approved potholes from every user, merged where they overlap."""
import json
from pathlib import Path

import streamlit as st
import streamlit.components.v1 as components

import db
import roadpulse_core as rp
import ui
from views.trips import tz


def build_map(clusters, is_admin, heat):
    import folium
    from folium.plugins import HeatMap
    if clusters:
        center = (sum(c["lat"] for c in clusters) / len(clusters), sum(c["lon"] for c in clusters) / len(clusters))
    else:
        center = (19.0760, 72.8777)
    m = folium.Map(location=center, zoom_start=14, tiles="OpenStreetMap", control_scale=True)
    fg = folium.FeatureGroup("Potholes", show=True)
    status_col = {"approved": "#2C6E63", "pending": "#C77A1E", "rejected": "#B03A2E"}
    n_img = 0
    for c in clusters[:2000]:
        if is_admin:
            color = status_col.get(c["status"], "#555")
        else:
            color = "#B03A2E" if c["reports"] >= 3 else "#E67E22" if c["reports"] == 2 else "#F1C40F"
        img = ""
        if is_admin and n_img < 150:  # photos only for admins (faces and number plates may be visible)
            b64 = rp._thumb_b64(Path(c["out_dir"]) / (c["snapshot"] or ""))
            if b64:
                img = f'<img src="data:image/jpeg;base64,{b64}" style="width:100%;border-radius:6px"><br>'
                n_img += 1
        html = (f"{img}<b>Pothole</b><br>Reports: {c['reports']} (from {c['trips']} trip(s))<br>"
                f"Best confidence: {c['confidence']:.2f}<br>Position: {c['lat']:.6f}, {c['lon']:.6f}"
                + (f"<br>Status: {c['status']}" if is_admin else ""))
        folium.CircleMarker((c["lat"], c["lon"]), radius=6 + min(c["reports"], 5), color="#222", weight=1.2,
                            fill=True, fill_color=color, fill_opacity=0.9, popup=folium.Popup(html, max_width=320),
                            tooltip=f"{c['reports']} report(s) · conf {c['confidence']:.2f}").add_to(fg)
    fg.add_to(m)
    if heat and clusters:
        HeatMap([[c["lat"], c["lon"], min(1.0, 0.3 + 0.25 * c["reports"])] for c in clusters],
                radius=24, blur=18, name="Heatmap").add_to(m)
    folium.LayerControl(collapsed=True).add_to(m)
    if len(clusters) > 1:
        m.fit_bounds([[min(c["lat"] for c in clusters), min(c["lon"] for c in clusters)],
                      [max(c["lat"] for c in clusters), max(c["lon"] for c in clusters)]])
    return m.get_root().render()


def page():
    user = st.session_state["user"]
    is_admin = user["role"] == "admin"
    ui.hero("Shared data", "The <em>community</em> map",
            "Every pothole approved by the admin, from every contributor. Reports within 15 m are merged into one pin.")
    c = st.columns([2, 2, 2])
    min_conf = c[0].slider("Minimum confidence", 0.0, 0.95, 0.0, 0.05)
    heat = c[1].toggle("Heatmap layer", value=False)
    statuses = ["approved"]
    if is_admin:
        statuses = c[2].multiselect("Status (admin)", ["approved", "pending", "rejected"], default=["approved", "pending"])
    pts = db.community_points(tuple(statuses) or ("approved",), min_conf) if statuses else []
    clusters = db.cluster_potholes(pts)
    s = st.columns(3)
    ui.stat(s[0], len(clusters), "distinct potholes")
    ui.stat(s[1], len(pts), "reports merged")
    ui.stat(s[2], len({p["user_id"] for p in pts}), "contributors")
    st.write("")
    if not clusters:
        st.info("Nothing to show yet. Potholes appear here once an admin approves them.")
    components.html(build_map(clusters, is_admin, heat), height=620)
    if clusters:
        feats = [{"type": "Feature", "geometry": {"type": "Point", "coordinates": [k["lon"], k["lat"]]},
                  "properties": {"reports": k["reports"], "confidence": k["confidence"]}} for k in clusters]
        st.download_button("Download GeoJSON", json.dumps({"type": "FeatureCollection", "features": feats}),
                           "community_potholes.geojson", "application/geo+json")
