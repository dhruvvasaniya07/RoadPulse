"""Privacy blur for the pothole snapshots the server keeps.

The server never keeps the uploaded video. The only pictures that survive are one snapshot per detected
pothole, and those can contain bystanders and number plates. Before a snapshot is saved we pixelate:
  * the head area of every person (riders and pedestrians),
  * the lower band of every vehicle (where number plates are).
Detection uses a small general-purpose COCO model (yolov8n.pt, downloaded once by ultralytics). If that model
cannot be loaded we fall back to OpenCV's built-in Haar cascades (weaker: faces + a plate cascade that was made
for Russian plates). This is best-effort anonymisation, not a guarantee: say so in your presentation.
"""
from __future__ import annotations

import os
import threading

import cv2
import numpy as np

PERSON = 0
VEHICLES = {1, 2, 3, 5, 7}          # bicycle, car, motorcycle, bus, truck (COCO ids)
CONF = float(os.environ.get("ROADPULSE_PRIVACY_CONF", "0.25"))
WEIGHTS = os.environ.get("ROADPULSE_PRIVACY_WEIGHTS", "yolov8n.pt")

_lock = threading.Lock()
_model = None
_failed = False
_haar = None


def _get_model():
    global _model, _failed
    with _lock:
        if _model is None and not _failed:
            try:
                from ultralytics import YOLO
                _model = YOLO(WEIGHTS)
            except Exception as ex:                       # offline server, missing file, ...
                print("privacy: COCO model unavailable, using Haar fallback:", ex)
                _failed = True
        return _model


def _pixelate(img, x1, y1, x2, y2, blocks=8):
    h, w = img.shape[:2]
    x1, y1, x2, y2 = max(0, int(x1)), max(0, int(y1)), min(w, int(x2)), min(h, int(y2))
    if x2 - x1 < 4 or y2 - y1 < 4:
        return
    roi = img[y1:y2, x1:x2]
    small = cv2.resize(roi, (max(2, (x2 - x1) // max(1, (x2 - x1) // blocks)), max(2, (y2 - y1) // max(1, (y2 - y1) // blocks))),
                       interpolation=cv2.INTER_AREA)
    img[y1:y2, x1:x2] = cv2.resize(small, (x2 - x1, y2 - y1), interpolation=cv2.INTER_NEAREST)
    # a light blur on top so the block edges do not look like a mosaic puzzle
    img[y1:y2, x1:x2] = cv2.GaussianBlur(img[y1:y2, x1:x2], (0, 0), max(2, (x2 - x1) / 40))


def _haar_cascades():
    global _haar
    if _haar is None:
        if not hasattr(cv2, "CascadeClassifier"):
            _haar = []
        else:
            base = getattr(cv2.data, "haarcascades", "") if hasattr(cv2, "data") else ""
            names = ("haarcascade_frontalface_default.xml", "haarcascade_russian_plate_number.xml")
            _haar = [cc for cc in (cv2.CascadeClassifier(base + n) for n in names) if not cc.empty()]
    return _haar


def engine() -> str:
    """'coco' (best), 'haar' (weak fallback) or 'none' (nothing works: snapshots are then fully blurred)."""
    if _get_model() is not None:
        return "coco"
    return "haar" if _haar_cascades() else "none"


def _haar_boxes(img):
    gray = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
    boxes = []
    for cc in _haar_cascades():
        for (x, y, w, h) in cc.detectMultiScale(gray, 1.1, 4, minSize=(24, 24)):
            boxes.append((x, y, x + w, y + h))
    return boxes


def regions_to_blur(img) -> list[tuple[int, int, int, int]]:
    model = _get_model()
    if model is None:
        return _haar_boxes(img)
    res = model.predict(img, conf=CONF, imgsz=960, verbose=False)[0]
    out = []
    if res.boxes is None:
        return out
    for b in res.boxes:
        cls = int(b.cls[0])
        x1, y1, x2, y2 = [float(v) for v in b.xyxy[0]]
        w, h = x2 - x1, y2 - y1
        if cls == PERSON:                                  # head and shoulders
            out.append((x1 - 0.1 * w, y1 - 0.05 * h, x2 + 0.1 * w, y1 + 0.38 * h))
        elif cls in VEHICLES:                              # plate band: lower 40% of the vehicle
            out.append((x1, y1 + 0.60 * h, x2, y2))
    return out


def blur_snapshot(img: np.ndarray) -> np.ndarray:
    """Return a copy of the BGR image with people's heads and vehicle plate bands pixelated.
    Fails closed: if no detector can run at all, the whole picture is blurred instead of being saved readable."""
    if engine() == "none":
        print("privacy: no detector available - snapshot fully blurred")
        return cv2.GaussianBlur(img, (0, 0), max(img.shape[:2]) / 40.0)
    out = img.copy()
    for (x1, y1, x2, y2) in regions_to_blur(img):
        _pixelate(out, x1, y1, x2, y2)
    return out
