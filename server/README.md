# RoadPulse v2

Accounts (fleet users and admins), review queue, shared community map.
Quick start:  pip install -r requirements.txt  then  streamlit run app.py
Phones on the same Wi-Fi:  run_for_phones.bat (Windows) or ./run_for_phones.sh
Full beginner steps: DEPLOY_GUIDE.md

Files: app.py (entry), views/ (pages), db.py (users/trips/potholes), roadpulse_core.py (video + GPS + model),
seed_demo.py (SAMPLE data), selftest.py and selftest_db.py (tests that need no model), Dockerfile.
Model files live in models/ (see MODELS_CREDITS.md). Pick one in the sidebar.
