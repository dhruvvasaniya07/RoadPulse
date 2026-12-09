"""Account page."""
import streamlit as st

import db
import ui


def page():
    user = st.session_state["user"]
    ui.hero("Workspace", "My <em>account</em>")
    mine = db.list_trips(user["id"])
    c = st.columns(3)
    ui.stat(c[0], user["username"], "signed in as")
    ui.stat(c[1], user["role"], "role")
    ui.stat(c[2], sum(t["n_potholes"] for t in mine), "potholes contributed")
    ui.step("→", "Display timezone", "used for clock times in tables")
    st.session_state["tz"] = st.number_input("UTC + hours (India = 5.5)", value=float(st.session_state.get("tz", 5.5)), step=0.5)
    ui.step("→", "Change password")
    with st.form("pw", clear_on_submit=True):
        old = st.text_input("Current password", type="password")
        new = st.text_input("New password (8+ characters)", type="password")
        if st.form_submit_button("Update password"):
            try:
                if db.verify_login(user["username"], old) is None:
                    st.error("Current password is wrong.")
                else:
                    db.set_password(user["id"], new)
                    st.success("Password updated.")
            except ValueError as ex:
                st.error(str(ex))
