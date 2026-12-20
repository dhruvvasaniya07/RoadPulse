"""Read the GPS position that a dashcam (or the RoadPulse app) PRINTS ONTO THE VIDEO PICTURE.

Use: a dashcam clip that has no GPS file and no GPS metadata, but shows e.g.
        2026/12/11 14:03:22   N19.07601 E072.87771   37km/h
in a corner of every frame.

How it works
  1. calibrate(): looks at ~10 frames spread over the video, tries the usual stamp places (bottom / top strips,
     both polarities of text) with Tesseract, and keeps the combination that reads a position most often.
     It then shrinks the region to the lines that actually contained the stamp.
  2. read_track(): reads that small region about once per second (fast: one tiny crop per sample).
  3. Wrong digits are removed (a reading far from the straight line through its neighbours is dropped) and the
     readings become a GPS track with an honest accuracy (limited by the number of printed decimals).

Formats understood: decimal degrees with or without N/S/E/W ("19.07601, 72.87771", "N19.07601 E072.87771",
"LAT:19.0760 LON:72.8777"), degrees-minutes-seconds (19°04'33.6"N 72°52'39.8"E), degrees + decimal minutes
(N19 04.560), date+time in YYYY-MM-DD / YYYY/MM/DD / DD/MM/YYYY, and a speed in km/h.

Limits (be honest in the demo): OCR quality depends on the dashcam's font and video compression. Run
`python ocr_overlay.py clip.mp4` on a real clip first: it prints what it read so you can see if it works.
"""
from __future__ import annotations

import math
import re
import shlex
import shutil
import time
from dataclasses import dataclass
from datetime import datetime, timezone

import cv2
import numpy as np

import gpsfix
import roadpulse_core as rp

try:
    import pytesseract
except ImportError:                                  # pragma: no cover
    pytesseract = None

WHITELIST = "0123456789.,:;/-°º*'’′\"″NSEWnsewkmhKMHLATOGlatog "
MIN_READINGS = 5                                     # fewer parsed samples than this = OCR failed
MIN_FRACTION = 0.15                                  # ... or less than 15% of the samples


def available() -> bool:
    return pytesseract is not None and shutil.which("tesseract") is not None


# ------------------------------------------------------------------ parsing (pure text -> numbers)
_DEG = r"[°º*˚]"
_MIN = r"['’′`]"
_SEC = r"[\"”″]|''|’’"


def _hemi_sign(h: str) -> int:
    return -1 if h.upper() in ("S", "W") else 1


def _find_coordinates(text: str):
    """Return (lat, lon, decimals) or None."""
    t = text.replace(",", " , ")
    # 1. degrees minutes seconds with hemisphere letters
    dms = re.findall(r"(\d{1,3})\s*" + _DEG + r"\s*(\d{1,2})\s*" + _MIN + r"\s*(\d{1,2}(?:\.\d+)?)\s*(?:" + _SEC +
                     r")?\s*([NSEW])", t, flags=re.I)
    if len(dms) >= 2:
        vals = {}
        for d, m, s, h in dms:
            vals[h.upper()] = _hemi_sign(h) * (int(d) + int(m) / 60 + float(s) / 3600)
        lat = vals.get("N", vals.get("S"))
        lon = vals.get("E", vals.get("W"))
        if lat is not None and lon is not None:
            return lat, lon, 5
    # 2. degrees + decimal minutes:  N19 04.560  E072 52.663
    ddm = re.findall(r"([NSEW])\s*(\d{1,3})(?:\s*" + _DEG + r"\s*|\s+)(\d{1,2}\.\d+)", t, flags=re.I)
    if len(ddm) >= 2:
        vals = {h.upper(): _hemi_sign(h) * (int(d) + float(m) / 60) for h, d, m in ddm}
        lat, lon = vals.get("N", vals.get("S")), vals.get("E", vals.get("W"))
        if lat is not None and lon is not None:
            return lat, lon, 4
    # 3. decimal degrees with hemisphere letter before or after the number
    num = r"(-?\d{1,3}\.\d{2,8})"
    pre = re.findall(r"([NSEW])\s*[:=]?\s*" + num, t, flags=re.I)
    post = re.findall(num + r"\s*" + _DEG + r"?\s*([NSEW])\b", t, flags=re.I)
    post_pairs = [(h.upper(), v) for v, h in post]
    pre_pairs = [(h.upper(), v) for h, v in pre]
    has_both = lambda ps: any(h in "NS" for h, _ in ps) and any(h in "EW" for h, _ in ps)
    # "19.07601N 72.87771E" also looks like "N 72.87771" to the prefix pattern: a complete suffix pair wins
    pairs = post_pairs if has_both(post_pairs) else pre_pairs if has_both(pre_pairs) else post_pairs + pre_pairs
    la = next(((h, v) for h, v in pairs if h in "NS"), None)
    lo = next(((h, v) for h, v in pairs if h in "EW"), None)
    if la and lo:
        return (_hemi_sign(la[0]) * abs(float(la[1])), _hemi_sign(lo[0]) * abs(float(lo[1])),
                len(la[1].split(".")[1]))
    # 4. two plain decimals: "19.07601 , 72.87771"  (latitude first)
    m = re.search(r"(-?\d{1,2}\.\d{3,8})[\s,;/:]*[A-Za-z0]{0,3}[\s,;/:]*(-?\d{1,3}\.\d{3,8})", t)
    if m:
        return float(m.group(1)), float(m.group(2)), len(m.group(1).split(".")[1])
    return None


def _find_datetime(text: str):
    """Return (naive datetime or None, (h, m, s) or None)."""
    tm = re.search(r"(?<!\d)([01]?\d|2[0-3]):([0-5]\d):([0-5]\d)(?!\d)", text)
    hms = (int(tm.group(1)), int(tm.group(2)), int(tm.group(3))) if tm else None
    d = re.search(r"(?<!\d)(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})(?!\d)", text)
    y = mo = da = None
    if d:
        y, mo, da = int(d.group(1)), int(d.group(2)), int(d.group(3))
    else:
        d = re.search(r"(?<!\d)(\d{1,2})[-/.](\d{1,2})[-/.](\d{4})(?!\d)", text)
        if d:
            a, b, y = int(d.group(1)), int(d.group(2)), int(d.group(3))
            mo, da = (b, a) if b <= 12 else (a, b)          # DD/MM/YYYY (India) unless the second field cannot be a month
            if a <= 12 and b <= 12:
                mo, da = b, a
    if hms and y and 1 <= (mo or 0) <= 12 and 1 <= (da or 0) <= 31 and 2000 <= y <= 2100:
        try:
            return datetime(y, mo, da, *hms), hms
        except ValueError:
            pass
    return None, hms


def parse_stamp(text: str) -> dict | None:
    """Text of one frame's stamp -> dict(lat, lon, decimals, local_dt, hms, speed_kmh) or None."""
    if not text:
        return None
    clean = text.replace("\n", "  ")
    clean = re.sub(r"(?i)\b(lat(itude)?|lon(g(itude)?)?|lng|gps|speed)\b", " ", clean)
    clean = clean.replace("=", " ").replace("：", ":")
    # the time (hh:mm:ss) and date contain no decimal points, so removing them cannot disturb coordinates
    dt, hms = _find_datetime(clean)
    stripped = re.sub(r"(?<!\d)\d{1,4}[-/.]\d{1,2}[-/.]\d{1,4}(?!\d)", " ", clean)
    stripped = re.sub(r"\d{1,2}:\d{2}:\d{2}", " ", stripped)
    co = _find_coordinates(stripped)
    if co is None:
        return None
    lat, lon, dec = co
    if not (-90 <= lat <= 90 and -180 <= lon <= 180) or (abs(lat) < 1e-6 and abs(lon) < 1e-6):
        return None
    sp = re.search(r"(?<![\d.])(\d{1,3})\s*(?:km\s*/?\s*h|kmh|kph)", clean, flags=re.I)
    return dict(lat=lat, lon=lon, decimals=dec, local_dt=dt, hms=hms, speed_kmh=int(sp.group(1)) if sp else None)


# ------------------------------------------------------------------ image side
@dataclass
class Region:
    x0: float          # fractions of the frame (0..1)
    y0: float
    x1: float
    y1: float
    variant: str       # preprocessing recipe name
    psm: int

    def crop(self, frame):
        h, w = frame.shape[:2]
        return frame[int(self.y0 * h):max(int(self.y1 * h), int(self.y0 * h) + 8),
                     int(self.x0 * w):max(int(self.x1 * w), int(self.x0 * w) + 8)]

    def describe(self):
        return f"x {self.x0:.2f}-{self.x1:.2f}, y {self.y0:.2f}-{self.y1:.2f}, {self.variant}, psm {self.psm}"


BANDS = [(0.0, 0.84, 1.0, 1.0), (0.0, 0.0, 1.0, 0.16), (0.0, 0.76, 1.0, 1.0), (0.0, 0.0, 1.0, 0.24),
         (0.0, 0.0, 0.6, 0.2), (0.4, 0.0, 1.0, 0.2), (0.0, 0.8, 0.6, 1.0), (0.4, 0.8, 1.0, 1.0)]
VARIANTS = ("otsu", "otsu_inv", "bright", "clahe")


def _scale_for(img) -> float:
    h = img.shape[0]
    return float(min(4.0, max(1.0, 90.0 / max(h, 1)))) if h < 90 else 2.0 if h < 160 else 1.0


def preprocess(crop, variant: str):
    """Return a black-text-on-white image, upscaled, that Tesseract reads well."""
    g = cv2.cvtColor(crop, cv2.COLOR_BGR2GRAY) if crop.ndim == 3 else crop
    s = max(2.0, _scale_for(g)) if g.shape[0] < 120 else 1.5
    g = cv2.resize(g, None, fx=s, fy=s, interpolation=cv2.INTER_CUBIC)
    if variant == "otsu":
        _, b = cv2.threshold(cv2.GaussianBlur(g, (3, 3), 0), 0, 255, cv2.THRESH_BINARY + cv2.THRESH_OTSU)
    elif variant == "otsu_inv":
        _, b = cv2.threshold(cv2.GaussianBlur(g, (3, 3), 0), 0, 255, cv2.THRESH_BINARY_INV + cv2.THRESH_OTSU)
    elif variant == "bright":                          # light text (white/yellow) over a busy picture
        thr = max(170, int(np.percentile(g, 97)) - 10)
        _, b = cv2.threshold(g, thr, 255, cv2.THRESH_BINARY_INV)
    else:                                              # clahe
        c = cv2.createCLAHE(clipLimit=3.0, tileGridSize=(4, 4)).apply(g)
        b = cv2.adaptiveThreshold(c, 255, cv2.ADAPTIVE_THRESH_GAUSSIAN_C, cv2.THRESH_BINARY, 31, 15)
    # Tesseract wants dark text on a light page: if the page came out mostly dark, flip it
    if np.mean(b) < 110:
        b = 255 - b
    return cv2.copyMakeBorder(b, 12, 12, 12, 12, cv2.BORDER_CONSTANT, value=255)


def _cfg(psm: int) -> str:
    return f"--oem 3 --psm {psm} -c " + shlex.quote("tessedit_char_whitelist=" + WHITELIST)


def _ocr(img, psm: int) -> str:
    return pytesseract.image_to_string(img, config=_cfg(psm))


def read_region(frame, reg: Region) -> dict | None:
    """Read GPS coordinates and recover missing timestamps separately."""

    raw = _ocr(
        preprocess(reg.crop(frame), reg.variant),
        reg.psm
    )

    reading = parse_stamp(raw)

    if reading is None:
        return None

    if reading.get("local_dt") is not None:
        return reading

    width = reg.x1 - reg.x0
    height = reg.y1 - reg.y0

    clock_region = Region(
        max(0.0, reg.x0 - max(0.13, width * 0.30)),
        max(0.0, reg.y0 - height * 0.20),
        min(1.0, reg.x1 + width * 0.15),
        min(1.0, reg.y1 + height * 0.20),
        "bright",
        7
    )

    clock_raw = _ocr(
        preprocess(clock_region.crop(frame), "bright"),
        7
    )

    dt, hms = _find_datetime(clock_raw)

    if dt is not None:
        primary_hms = reading.get("hms")

        if primary_hms is not None and primary_hms == hms:
            reading["local_dt"] = dt

    return reading


# ------------------------------------------------------------------ calibration
def _sample_frames(video_path, n: int, start_frac=0.05, end_frac=0.95):
    cap = cv2.VideoCapture(str(video_path))
    total = int(cap.get(cv2.CAP_PROP_FRAME_COUNT) or 0)
    frames = []
    for k in range(n):
        idx = int(total * (start_frac + (end_frac - start_frac) * k / max(n - 1, 1)))
        cap.set(cv2.CAP_PROP_POS_FRAMES, idx)
        ok, f = cap.read()
        if ok:
            frames.append(f)
    cap.release()
    return frames


def _tighten(frame, reg: Region) -> Region:
    """Shrink the band to the text lines that hold the stamp (date/time/position/speed)."""
    crop = reg.crop(frame)
    img = preprocess(crop, reg.variant)
    d = pytesseract.image_to_data(img, config=_cfg(reg.psm),
                                  output_type=pytesseract.Output.DICT)
    lines = {}
    for i, txt in enumerate(d["text"]):
        if txt.strip() and float(d["conf"][i]) >= 0:
            lines.setdefault((d["block_num"][i], d["par_num"][i], d["line_num"][i]), []).append(i)
    keep = []
    for ids in lines.values():
        s = " ".join(d["text"][i] for i in ids)
        if parse_stamp(s) or re.search(r"\d{1,2}:\d{2}:\d{2}", s) or _find_coordinates(s.replace(",", " , ")):
            keep += ids
    if not keep:
        return reg
    H, W = img.shape[:2]
    x0 = min(d["left"][i] for i in keep); x1 = max(d["left"][i] + d["width"][i] for i in keep)
    y0 = min(d["top"][i] for i in keep); y1 = max(d["top"][i] + d["height"][i] for i in keep)
    mx, my = 0.04 * W + 10, 0.25 * (y1 - y0) + 8                      # margin around the stamp
    x0, x1, y0, y1 = max(0, x0 - mx), min(W, x1 + mx), max(0, y0 - my), min(H, y1 + my)
    # image coordinates include the 12 px border and the upscale: map back to fractions of the band, then the frame
    fh, fw = crop.shape[:2]
    sx, sy = (W - 24) / fw, (H - 24) / fh
    bx0, bx1 = max(0.0, (x0 - 12) / sx / fw), min(1.0, (x1 - 12) / sx / fw)
    by0, by1 = max(0.0, (y0 - 12) / sy / fh), min(1.0, (y1 - 12) / sy / fh)
    return Region(reg.x0 + bx0 * (reg.x1 - reg.x0), reg.y0 + by0 * (reg.y1 - reg.y0),
                  reg.x0 + bx1 * (reg.x1 - reg.x0), reg.y0 + by1 * (reg.y1 - reg.y0), reg.variant,
                  7 if len(lines) == 1 else 6)


def calibrate(video_path, extra_regions=None, n_frames: int = 10, budget_s: float = 40.0):
    """Pick the region + preprocessing that reads the stamp most reliably. Returns (Region or None, report)."""
    frames = _sample_frames(video_path, n_frames)
    if not frames:
        return None, "could not read frames"
    cands = [Region(*b, v, 6) for b in BANDS for v in VARIANTS]
    if extra_regions:
        cands = list(extra_regions) + cands
    best, best_score, tried = None, 0, 0
    best_clocks = 0
    best_hits = 0
    t_start = time.time()
    for reg in cands:
        if time.time() - t_start > budget_s:
            break
        hits = 0
        clocks = 0
        for k, f in enumerate(frames):
            tried += 1
            reading = read_region(f, reg)
            if reading:
                hits += 1
                clocks += int(reading.get('local_dt') is not None)
            if hits == 0 and k >= 2:                          # nothing in 3 frames: give up on this recipe early
                break
        score = hits * 2 + clocks * 3
        if hits >= 2 and score > best_score:
            best, best_score = reg, score
            best_hits, best_clocks = hits, clocks
        if best_hits >= max(5, int(0.8 * len(frames))) and best_clocks >= max(5, int(0.8 * len(frames))):      # good enough, stop searching
            break
    if best is None or best_hits < 2:
        return None, f"no stamp text found in {tried} attempts"
    frame_ok = next((f for f in frames if read_region(f, best)), frames[0])
    tight = _tighten(frame_ok, best)
    readings = [read_region(f, tight) for f in frames]
    tight_hits = sum(r is not None for r in readings)
    tight_clocks = sum(bool(r and r.get('local_dt')) for r in readings)
    if tight_hits < max(2, best_hits - 2) or tight_clocks < best_clocks:      # tightening hurt: keep the band
        tight = best
    return tight, f"region {tight.describe()}; read {best_hits}/{len(frames)} calibration frames"


# ------------------------------------------------------------------ full pass
@dataclass
class Reading:
    vt: float
    lat: float
    lon: float
    decimals: int
    local_dt: datetime | None
    speed_kmh: int | None


def read_readings(video_path, region: Region, step_s: float = 1.0, max_samples: int = 900, progress_cb=None):
    cap = cv2.VideoCapture(str(video_path))
    fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
    total = int(cap.get(cv2.CAP_PROP_FRAME_COUNT) or 0)
    dur = total / fps if fps else 0.0
    step_s = max(step_s, dur / max_samples) if dur else step_s
    step = max(int(round(step_s * fps)), 1)
    out, idx, n_try = [], 0, 0
    while True:
        if not cap.grab():
            break
        if idx % step == 0:
            ok, f = cap.retrieve()
            if ok:
                n_try += 1
                r = read_region(f, region)
                if r:
                    out.append(Reading(idx / fps, r["lat"], r["lon"], r["decimals"], r["local_dt"], r["speed_kmh"]))
                if progress_cb and n_try % 20 == 0:
                    progress_cb(idx, total)
        idx += 1
    cap.release()
    return out, n_try


def track_from_video(video_path, tz_hours: float = 5.5, region: Region | None = None):
    """Whole OCR pipeline. Returns (GPSTrack, start_epoch_utc or None, report dict). Raises ValueError with a
    plain-language reason if no position can be read."""
    if not available():
        raise ValueError("OCR is not installed on the server (needs the 'tesseract-ocr' program and pytesseract).")
    report = {}
    if region is None:
        region, why = calibrate(video_path)
        report["calibration"] = why
        if region is None:
            raise ValueError("Could not find a printed GPS position in the video picture (" + why + ").")
    rd, n_try = read_readings(video_path, region)
    report.update(samples=n_try, parsed=len(rd), region=region.describe())
    if len(rd) < max(MIN_READINGS, int(MIN_FRACTION * n_try)):
        raise ValueError(f"OCR read a position in only {len(rd)} of {n_try} samples: too few to build a track.")
    vt = np.array([r.vt for r in rd]); lat = np.array([r.lat for r in rd]); lon = np.array([r.lon for r in rd])
    keep = gpsfix.reject_outliers(vt, lat, lon)
    rd = [r for r, k in zip(rd, keep) if k]
    report["kept_after_outlier_check"] = len(rd)
    if len(rd) < MIN_READINGS:
        raise ValueError("OCR readings were inconsistent (digits misread): not trusted.")
    vt = np.array([r.vt for r in rd]); lat = np.array([r.lat for r in rd]); lon = np.array([r.lon for r in rd])
    # accuracy: printed decimals limit it (4 decimals = 11 m grid), and OCR can still be off by a digit in the last place
    res_m = np.array([111_320.0 * 10.0 ** (-r.decimals) for r in rd])
    sigma = np.maximum(6.0, res_m * 0.6)
    start_epoch = None
    dts = [(r.vt, r.local_dt) for r in rd if r.local_dt is not None]
    if len(dts) >= max(MIN_READINGS, int(0.6 * len(rd))):
        # the stamp's clock minus the video time must be constant: take the median, ignore misread seconds
        offs = np.array([(d.replace(tzinfo=timezone.utc).timestamp() - v) for v, d in dts])
        med = float(np.median(offs))
        if np.mean(np.abs(offs - med) <= 3.0) >= 0.7:
            start_epoch = med - tz_hours * 3600.0           # dashcam clocks show local time
    if start_epoch is not None:
        t = start_epoch + vt
    else:
        t = vt
    trk = gpsfix.build_track(gpsfix.Fixes(t, lat, lon, sigma, np.zeros(len(t), bool), absolute=start_epoch is not None,
                                          source="OCR of the printed stamp"), source="OCR of the printed stamp",
                             note="Position read from text printed on the video; accuracy depends on the printed decimals.")
    report["has_clock"] = start_epoch is not None
    return trk, start_epoch, report


if __name__ == "__main__":                              # python ocr_overlay.py clip.mp4  -> what would be read?
    import sys
    if len(sys.argv) < 2:
        raise SystemExit("usage: python ocr_overlay.py clip.mp4")
    if not available():
        raise SystemExit("Install Tesseract first (Windows: https://github.com/UB-Mannheim/tesseract/wiki ; Linux: apt install tesseract-ocr), then: pip install pytesseract")
    reg, why = calibrate(sys.argv[1])
    print("calibration:", why)
    if reg is None:
        raise SystemExit("No stamp found. Send me one full-size frame of this video (PNG) and I will tune the reader for it.")
    for f in _sample_frames(sys.argv[1], 6):
        txt = _ocr(preprocess(reg.crop(f), reg.variant), reg.psm).strip().replace("\n", " | ")
        print(" raw text:", txt, "->", parse_stamp(txt))
    try:
        trk, start, rep = track_from_video(sys.argv[1], region=reg)
        print("OK:", rep, "| fixes:", len(trk.t), "| first:", float(trk.lat[0]), float(trk.lon[0]))
    except ValueError as e:
        print("FAILED:", e)
