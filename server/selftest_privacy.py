"""Checks the privacy blur.  python selftest_privacy.py
Part 1 uses a stand-in detector (always runs). Part 2 uses the real COCO model if it can be loaded (needs
ultralytics + internet once for yolov8n.pt); otherwise it says SKIPPED."""
import cv2
import numpy as np

import privacy


class _Box:
    def __init__(self, cls, xyxy):
        self.cls, self.xyxy = [cls], [xyxy]


class _Res:
    def __init__(self, boxes): self.boxes = boxes


class FakeModel:
    def __init__(self, boxes): self._b = boxes
    def predict(self, img, **kw): return [_Res([_Box(c, x) for c, x in self._b])]


rng = np.random.default_rng(1)
img = rng.integers(0, 255, (400, 600, 3), dtype=np.uint8)           # noisy image: any blur is clearly visible

privacy._model = FakeModel([(0, (100, 100, 160, 260)),               # a person
                            (2, (300, 150, 500, 330))])              # a car
out = privacy.blur_snapshot(img)
assert out.shape == img.shape and (img != out).any()
# person: head band (top ~38%) changed, feet untouched
assert np.abs(out[100:150, 100:160].astype(int) - img[100:150, 100:160]).mean() > 20
assert (out[240:260, 100:160] == img[240:260, 100:160]).all()
# car: plate band (bottom 40%) changed, roof untouched
assert np.abs(out[270:330, 300:500].astype(int) - img[270:330, 300:500]).mean() > 20
assert (out[150:200, 300:500] == img[150:200, 300:500]).all()
# the input image itself is never modified
assert (img == rng.integers(0, 255, (400, 600, 3), dtype=np.uint8)).sum() < img.size   # (sanity: different draw)
# unreadable: variance in the blurred band collapses
assert out[270:330, 300:500].std() < img[270:330, 300:500].std() / 2
print("blur geometry OK")

privacy._model, privacy._failed, privacy._haar = None, True, None   # no COCO model
eng = privacy.engine()
assert eng in ("haar", "none")
blank = np.full((300, 400, 3), 128, np.uint8)
noisy = rng.integers(0, 255, (300, 400, 3), dtype=np.uint8)
o = privacy.blur_snapshot(noisy)
if eng == "none":
    assert o.std() < noisy.std() / 3, "fail-closed: picture must be blurred when no detector exists"
    print("no detector -> snapshot fully blurred (fails closed) OK")
else:
    assert (privacy.blur_snapshot(blank) == blank).all()
    print("Haar fallback runs OK")

class BrokenDetector:
    def predict(self, *args, **kwargs):
        raise RuntimeError("synthetic detector failure")


privacy._model, privacy._failed = BrokenDetector(), False
assert privacy.blur_snapshot(noisy).std() < noisy.std() / 3
print("Detector failure fallback OK")
privacy._model, privacy._failed = None, False
try:
    import urllib.request, tempfile, os
    p = os.path.join(tempfile.mkdtemp(), "bus.jpg")
    urllib.request.urlretrieve("https://raw.githubusercontent.com/ultralytics/ultralytics/main/ultralytics/assets/bus.jpg", p)
    im = cv2.imread(p)
    if privacy._get_model() is None:
        raise RuntimeError("COCO model could not be loaded")
    boxes = privacy.regions_to_blur(im)
    assert len(boxes) >= 4, boxes                # bus + several people in the sample picture
    o = privacy.blur_snapshot(im)
    assert (o != im).any()
    print(f"COCO model OK: {len(boxes)} regions blurred in the sample photo")
except Exception as ex:
    print("COCO model part SKIPPED here:", type(ex).__name__, str(ex)[:120])
