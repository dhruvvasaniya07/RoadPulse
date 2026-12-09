@echo off
rem Starts RoadPulse so phones on the same Wi-Fi can open it.
streamlit run app.py --server.address 0.0.0.0 --server.port 8501
pause
