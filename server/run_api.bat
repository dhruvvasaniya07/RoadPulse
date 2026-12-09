@echo off
REM Starts the RoadPulse mobile API on port 8000 (phones reach it at http://YOUR-PC-IP:8000)
python -m uvicorn api:app --host 0.0.0.0 --port 8000
