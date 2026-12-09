"""Admin pages: overview, review queue, all trips, users."""
from pathlib import Path

import pandas as pd
import streamlit as st

import db
import roadpulse_core as rp
import ui
from views.trips import render_trip, tz


def _admin_only():
    if st.session_state["user"]["role"] != "admin":
        st.error("Admins only.")
        st.stop()


def overview():
    _admin_only()
    ui.hero("Administration", "City <em>overview</em>", "Contributions, review progress and the roads that need attention first.")
    s = db.stats()
    r = st.columns(4)
    ui.stat(r[0], s["users"], "users")
    ui.stat(r[1], s["trips"], "trips analysed")
    ui.stat(r[2], f"{s['km']:.1f} km", "road covered")
    ui.stat(r[3], s["potholes"], "potholes detected")
    st.write("")
    r = st.columns(4)
    ui.stat(r[0], s["pending"], "awaiting review")
    ui.stat(r[1], s["approved"], "approved")
    ui.stat(r[2], s["rejected"], "rejected")
    ui.stat(r[3], f"{s['potholes'] / s['km']:.1f}" if s["km"] > 0.05 else "n/a", "potholes per km (all)")

    trips = db.list_trips()
    if trips:
        ui.step("→", "Activity")
        c = st.columns(2)
        df = pd.DataFrame(trips)
        df["day"] = pd.to_datetime(df["created_at"], unit="s").dt.strftime("%d %b")
        c[0].caption("Potholes detected per day")
        c[0].bar_chart(df.groupby("day")["n_potholes"].sum(), color="#2C6E63")
        c[1].caption("Potholes detected per contributor")
        c[1].bar_chart(df.groupby("username")["n_potholes"].sum(), color="#C77A1E")

    ui.step("→", "Hotspots", "most-reported approved potholes")
    cl = sorted(db.cluster_potholes(db.community_points(("approved",))), key=lambda k: (-k["reports"], -k["confidence"]))[:10]
    if cl:
        hot = pd.DataFrame([{"Reports": k["reports"], "Confidence": round(k["confidence"], 2),
                             "Location": f"https://www.google.com/maps?q={k['lat']},{k['lon']}"} for k in cl])
        st.dataframe(hot, use_container_width=True, hide_index=True,
                     column_config={"Location": st.column_config.LinkColumn("Open in Maps", display_text="open")})
    else:
        st.info("No approved potholes yet.")


def review():
    _admin_only()
    admin_id = st.session_state["user"]["id"]
    ui.hero("Administration", "Review <em>queue</em>", "Check each snapshot, then approve it onto the community map or reject it.")
    f = st.columns([2, 2, 1])
    status = f[0].selectbox("Show", ["pending", "approved", "rejected", "all"])
    min_conf = f[1].slider("Minimum confidence", 0.0, 0.95, 0.0, 0.05)
    per_page = 9
    rows, total = db.review_queue(status, min_conf, per_page, 0)
    pages = max(1, -(-total // per_page))
    page_no = f[2].number_input("Page", 1, pages, 1)
    rows, total = db.review_queue(status, min_conf, per_page, (page_no - 1) * per_page)
    st.caption(f"{total} potholes match")

    with st.expander("Bulk approve"):
        thr = st.slider("Approve every pending pothole with confidence at least", 0.3, 0.95, 0.7, 0.05)
        n = len(db._q("SELECT id FROM potholes WHERE status='pending' AND confidence>=?", (thr,)))
        st.write(f"This would approve **{n}** potholes.")
        if st.button("Approve them", disabled=n == 0):
            db.approve_pending_above(thr, admin_id)
            st.rerun()

    cols = st.columns(3)
    for i, p in enumerate(rows):
        with cols[i % 3].container(border=True):
            f_ = Path(p["out_dir"]) / (p["snapshot"] or "")
            if f_.is_file():
                st.image(str(f_))
            st.markdown(ui.pill(p["status"], p["status"]) + ui.pill(f"conf {p['confidence']:.2f}"), unsafe_allow_html=True)
            st.caption(f"{p['title']} · {p['username']} · video {p['video_time']}"
                       + (f" · {p['lat']:.5f}, {p['lon']:.5f}" if p["lat"] is not None else " · no GPS"))
            b = st.columns(2)
            b[0].button("Approve", key=f"a{p['id']}", on_click=db.set_status, args=([p["id"]], "approved", admin_id),
                        disabled=p["status"] == "approved", use_container_width=True)
            b[1].button("Reject", key=f"r{p['id']}", on_click=db.set_status, args=([p["id"]], "rejected", admin_id),
                        disabled=p["status"] == "rejected", use_container_width=True)


def all_trips():
    _admin_only()
    ui.hero("Administration", "All <em>trips</em>", "Every upload from every user.")
    trips = db.list_trips()
    if not trips:
        st.info("No trips yet.")
        return
    st.dataframe(pd.DataFrame([{"User": t["username"], "Trip": t["title"], "Date": rp.fmt_utc(t["created_at"], tz()),
                                "Potholes": t["n_potholes"], "km": round(t["km"] or 0, 2), "GPS": t["gps_source"]}
                               for t in trips]), use_container_width=True, hide_index=True)
    labels = {t["id"]: f"{t['username']} · {t['title']} · {rp.fmt_utc(t['created_at'], tz())}" for t in trips}
    tid = st.selectbox("Open a trip", list(labels), format_func=labels.get)
    render_trip(tid, allow_delete=True)


def users():
    _admin_only()
    me = st.session_state["user"]
    ui.hero("Administration", "<em>Users</em>", "Promote, disable or reset the password of any account.")
    us = db.list_users()
    st.dataframe(pd.DataFrame([{"Username": u["username"], "Role": u["role"], "Active": bool(u["active"]),
                                "Trips": u["trips"], "Potholes": u["potholes"],
                                "Joined": rp.fmt_utc(u["created_at"], tz())} for u in us]),
                 use_container_width=True, hide_index=True)
    with st.container(border=True):
        names = {u["id"]: u["username"] for u in us}
        uid = st.selectbox("Select a user", list(names), format_func=names.get)
        u = next(x for x in us if x["id"] == uid)
        c = st.columns(3)
        new_role = c[0].selectbox("Role", ["user", "admin"], index=["user", "admin"].index(u["role"]))
        if c[0].button("Save role", disabled=new_role == u["role"]):
            try:
                db.set_role(uid, new_role)
                st.rerun()
            except ValueError as ex:
                st.error(str(ex))
        if c[1].button("Disable account" if u["active"] else "Enable account"):
            try:
                db.set_active(uid, not u["active"])
                st.rerun()
            except ValueError as ex:
                st.error(str(ex))
        tmp = c[2].text_input("New password", type="password", key="adm_newpw")
        if c[2].button("Reset password"):
            try:
                db.set_password(uid, tmp)
                st.success("Password changed. Tell the user privately.")
            except ValueError as ex:
                st.error(str(ex))
    with st.expander("Create an account"):
        with st.form("adm_create"):
            nu = st.text_input("Username")
            npw = st.text_input("Password", type="password")
            nr = st.selectbox("Role", ["user", "admin"])
            if st.form_submit_button("Create"):
                try:
                    db.create_user(nu, npw, nr)
                    st.success("Account created.")
                except ValueError as ex:
                    st.error(str(ex))
