"""RoadPulse v2 – accounts, admin review and a shared community map.   Run:  streamlit run app.py"""
import streamlit as st

st.set_page_config(page_title="RoadPulse", page_icon="🛣️", layout="wide")

import db
import ui
from views import account, admin, analyse, community, trips

ui.inject_css()
db.init_db()


def sign_out():
    for k in ("user", "last_trip", "emb"):
        st.session_state.pop(k, None)


def login_screen():
    ui.hero("RoadPulse &nbsp;·&nbsp; Road-health telemetry", "Every vehicle, <em>a sensor</em> for the road.",
            "Sign in to analyse road video, keep your trips, and add to the shared pothole map.")
    left, mid, right = st.columns([1, 2, 1])
    with mid, st.container(border=True):
        t_in, t_new = st.tabs(["Sign in", "Create account"])
        with t_in, st.form("login"):
            u = st.text_input("Username")
            p = st.text_input("Password", type="password")
            if st.form_submit_button("Sign in", type="primary"):
                if st.session_state.get("fails", 0) >= 5:
                    st.error("Too many attempts. Reload the page to try again.")
                else:
                    try:
                        user = db.verify_login(u, p)
                    except ValueError as ex:
                        st.error(str(ex))
                        user = None
                    else:
                        if user is None:
                            st.session_state["fails"] = st.session_state.get("fails", 0) + 1
                            st.error("Wrong username or password.")
                    if user:
                        st.session_state["user"] = user
                        st.session_state["fails"] = 0
                        st.rerun()
        with t_new, st.form("signup"):
            u = st.text_input("Choose a username")
            p = st.text_input("Choose a password (8+ characters)", type="password")
            p2 = st.text_input("Repeat password", type="password")
            if st.form_submit_button("Create account", type="primary"):
                if p != p2:
                    st.error("The passwords do not match.")
                else:
                    try:
                        db.create_user(u, p)
                        st.success("Account created. Switch to the Sign in tab.")
                    except ValueError as ex:
                        st.error(str(ex))


def setup_screen():
    ui.hero("First-time setup", "Create the <em>admin</em> account",
            "This account can review detections, manage users and see all trips. You only do this once.")
    left, mid, right = st.columns([1, 2, 1])
    with mid, st.container(border=True), st.form("setup"):
        u = st.text_input("Admin username")
        p = st.text_input("Password (8+ characters)", type="password")
        p2 = st.text_input("Repeat password", type="password")
        if st.form_submit_button("Create admin", type="primary"):
            if p != p2:
                st.error("The passwords do not match.")
            else:
                try:
                    db.create_user(u, p, "admin")
                    st.session_state["user"] = db.verify_login(u, p)
                    st.rerun()
                except ValueError as ex:
                    st.error(str(ex))


if not db.has_admin():
    setup_screen()
    st.stop()
if "user" not in st.session_state:
    login_screen()
    st.stop()

user = st.session_state["user"]
fresh = db.get_user(user["id"])           # pick up role changes / disabled accounts
if fresh is None or not fresh["active"]:
    sign_out()
    st.rerun()
st.session_state["user"] = user = fresh

pages = {"Workspace": [
    st.Page(analyse.page, title="Analyse a video", icon=":material/videocam:", url_path="analyse", default=True),
    st.Page(trips.page, title="My trips", icon=":material/history:", url_path="trips"),
    st.Page(community.page, title="Community map", icon=":material/map:", url_path="community"),
    st.Page(account.page, title="Account", icon=":material/person:", url_path="account")]}
if user["role"] == "admin":
    pages["Administration"] = [
        st.Page(admin.overview, title="Overview", icon=":material/dashboard:", url_path="overview"),
        st.Page(admin.review, title="Review queue", icon=":material/fact_check:", url_path="review"),
        st.Page(admin.all_trips, title="All trips", icon=":material/route:", url_path="all-trips"),
        st.Page(admin.users, title="Users", icon=":material/group:", url_path="users")]
nav = st.navigation(pages)
with st.sidebar:
    st.markdown(f'<div class="chip"><div class="dot">{user["username"][0].upper()}</div>'
                f'<div><small>{user["role"]}</small>{user["username"]}</div></div>', unsafe_allow_html=True)
    st.button("Sign out", on_click=sign_out)
    st.divider()
nav.run()
