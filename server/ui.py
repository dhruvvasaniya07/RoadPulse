"""Shared look and small UI helpers."""
import streamlit as st

NAVY, TEAL, AMBER, PAPER, LINE, RED = "#1B2A41", "#2C6E63", "#C77A1E", "#FAF8F4", "#D9D3C7", "#B03A2E"


def inject_css():
    st.markdown(f"""
<style>
@import url('https://fonts.googleapis.com/css2?family=Fraunces:opsz,wght@9..144,300;9..144,400;9..144,500&family=Inter:wght@300;400;500;600&display=swap');
html, body, [class*="css"], .stApp {{ font-family: 'Inter', sans-serif; color: {NAVY}; }}
.stApp {{ background: {PAPER}; }}
#MainMenu, footer, header[data-testid="stHeader"] {{ visibility: hidden; height: 0; }}
.block-container {{ padding-top: 2rem; max-width: 1180px; }}
.eyebrow {{ font-size: .72rem; letter-spacing: .22em; text-transform: uppercase; color: {AMBER}; font-weight: 500; }}
.hero h1 {{ font-family: 'Fraunces', serif; font-weight: 300; font-size: 3.2rem; line-height: 1.05;
            letter-spacing: -.025em; margin: .35rem 0 .6rem 0; color: {NAVY}; }}
.hero h1 em {{ color: {TEAL}; font-style: italic; }}
.hero p {{ max-width: 640px; font-size: 1.02rem; font-weight: 300; line-height: 1.6; color: #4a5568; margin: 0; }}
.hairline {{ height: 1px; background: {LINE}; margin: 1.4rem 0 1.1rem; }}
.step {{ display: flex; align-items: baseline; gap: .9rem; margin: 1.5rem 0 .6rem; }}
.step .n {{ font-family: 'Fraunces', serif; font-size: 1.05rem; color: {AMBER}; font-style: italic; }}
.step .t {{ font-family: 'Fraunces', serif; font-size: 1.6rem; font-weight: 400; letter-spacing: -.01em; }}
.step .s {{ font-size: .88rem; color: #6b7280; font-weight: 300; }}
.step .rule {{ flex: 1; height: 1px; background: {LINE}; align-self: center; }}
div[data-testid="stVerticalBlockBorderWrapper"] {{ border: 1px solid {LINE}; border-radius: 20px; background: #fff; }}
section[data-testid="stSidebar"] {{ background: #F1EDE4; border-right: 1px solid {LINE}; }}
section[data-testid="stSidebar"] h2, section[data-testid="stSidebar"] h3 {{ font-family: 'Fraunces', serif; font-weight: 400; }}
.stButton > button, .stDownloadButton > button, .stFormSubmitButton > button {{ border-radius: 999px; border: 1px solid {NAVY};
   background: transparent; color: {NAVY}; padding: .5rem 1.4rem; font-weight: 500; letter-spacing: .02em; transition: all .15s; }}
.stButton > button:hover, .stDownloadButton > button:hover, .stFormSubmitButton > button:hover {{ background: {NAVY}; color: #fff; border-color: {NAVY}; }}
.stButton > button[kind="primary"], .stFormSubmitButton > button[kind="primary"] {{ background: {TEAL}; border-color: {TEAL}; color: #fff; padding: .65rem 2rem; }}
.stButton > button[kind="primary"]:hover, .stFormSubmitButton > button[kind="primary"]:hover {{ background: #235a51; border-color: #235a51; }}
div[data-testid="stFileUploaderDropzone"] {{ border: 1px dashed #b9b2a3; border-radius: 16px; background: {PAPER}; }}
.stTabs [data-baseweb="tab-list"] {{ gap: 1.6rem; border-bottom: 1px solid {LINE}; }}
.stTabs [data-baseweb="tab"] {{ font-weight: 500; letter-spacing: .04em; padding-left: 0; padding-right: 0; }}
.stTabs [aria-selected="true"] {{ color: {TEAL}; }}
div[data-testid="stDataFrame"] {{ border: 1px solid {LINE}; border-radius: 14px; overflow: hidden; }}
iframe {{ border-radius: 16px; }} video {{ border-radius: 16px; }} img {{ border-radius: 12px; }}
.stat {{ border: 1px solid {LINE}; border-radius: 18px; padding: 1.1rem 1.3rem; background: #fff; }}
.stat .v {{ font-family: 'Fraunces', serif; font-size: 2.2rem; font-weight: 300; line-height: 1.1; color: {NAVY}; }}
.stat .l {{ font-size: .7rem; letter-spacing: .18em; text-transform: uppercase; color: #6b7280; margin-top: .3rem; }}
.pill {{ display: inline-block; border: 1px solid {LINE}; border-radius: 999px; padding: .2rem .75rem;
         font-size: .76rem; color: #4a5568; margin: 0 .35rem .3rem 0; background: {PAPER}; }}
.pill.pending {{ color: {AMBER}; border-color: {AMBER}; }} .pill.approved {{ color: {TEAL}; border-color: {TEAL}; }}
.pill.rejected {{ color: {RED}; border-color: {RED}; }}
.chip {{ display: flex; align-items: center; gap: .6rem; padding: .7rem .2rem; font-size: .9rem; }}
.chip .dot {{ width: 34px; height: 34px; border-radius: 50%; background: {NAVY}; color: #fff; display: flex;
              align-items: center; justify-content: center; font-family: 'Fraunces', serif; }}
.chip small {{ display: block; color: #6b7280; letter-spacing: .12em; text-transform: uppercase; font-size: .62rem; }}
</style>""", unsafe_allow_html=True)


def hero(eyebrow, title_html, sub=""):
    st.markdown(f'<div class="hero"><div class="eyebrow">{eyebrow}</div><h1>{title_html}</h1>'
                f'{"<p>" + sub + "</p>" if sub else ""}</div><div class="hairline"></div>', unsafe_allow_html=True)


def step(n, title, sub=""):
    st.markdown(f'<div class="step"><span class="n">{n}</span><span class="t">{title}</span>'
                f'<span class="s">{sub}</span><span class="rule"></span></div>', unsafe_allow_html=True)


def stat(col, value, label):
    col.markdown(f'<div class="stat"><div class="v">{value}</div><div class="l">{label}</div></div>',
                 unsafe_allow_html=True)


def pill(text, cls=""):
    return f'<span class="pill {cls}">{text}</span>'
