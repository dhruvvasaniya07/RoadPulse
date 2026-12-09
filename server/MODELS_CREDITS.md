# Models

## models/pothole_yolov8.pt  (IPDS)
From https://github.com/SanTiwari07/PotHoleDetection (release v1.0), MIT licence, (c) 2026 Sanskar Tiwari,
Swarali Bansod, Eshwari Kognole, Shruti Shinde (PICT, Pune). Paper: https://zenodo.org/records/20760578
Please cite them (CITATION.cff in their repo) wherever you show results from this model.
What the file itself says (checked by reading its metadata): Ultralytics 8.4.5, ONE class "pothole", architecture
YOLOv8s (small), trained from yolov8s.pt, max 60 epochs with early stopping (22 epochs recorded), image size 640.
Metrics stored inside the file: precision 0.752, recall 0.758, mAP50 0.800, mAP50-95 0.524.
Their README says YOLOv8m, 100 epochs and mAP50 81.68%, which does not match the file. Trust the file's numbers.

## models/best.pt  (ours)
Trained on Kaggle: YOLOv8n, 1 class, 50 epochs. Stored metrics: precision 0.73, recall 0.55, mAP50 0.60.

Both are Ultralytics models (AGPL-3.0 software licence). Fine for a student project; read the licence before
offering the app publicly as a service.
