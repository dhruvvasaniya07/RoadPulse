"""Additional clock recovery for bright lower-right overlays. Preserve the calibrated engine."""
import numpy as np
import ocr_overlay
from roadpulse_core import haversine_km


def track_from_video(video_path, tz_hours=5.5):
    original = ocr_overlay.track_from_video(video_path, tz_hours=tz_hours)
    track, epoch, report = original
    if epoch is not None:
        return original

    # A wider crop can read coordinates but mistake adjacent road markings for date digits.
    # Limit the additional pass to clips with matching positions and several readable clocks.
    region = ocr_overlay.Region(0.45, 0.91, 1.0, 1.0, "bright", 7)
    try:
        sample = ocr_overlay._sample_frames(video_path, 8)
        hits = [ocr_overlay.read_region(frame, region) for frame in sample]
        if sum(bool(h and h.get("local_dt")) for h in hits) < 5:
            return original
        candidate, start, details = ocr_overlay.track_from_video(video_path, tz_hours=tz_hours, region=region)
    except ValueError:
        return original
    if start is None or details["kept_after_outlier_check"] < 0.8 * report["kept_after_outlier_check"]:
        return original
    relative = candidate.t - start
    valid = (relative >= track.t[0]) & (relative <= track.t[-1])
    if valid.sum() < 5:
        return original
    errors = [haversine_km(lat, lon, np.interp(t, track.t, track.lat), np.interp(t, track.t, track.lon))
              for t, lat, lon in zip(relative[valid], candidate.lat[valid], candidate.lon[valid])]
    if not np.isfinite(errors).all() or np.percentile(errors, 90) > 0.025:
        return original
    details["clock_recovery"] = "bright lower-right overlay"
    return candidate, start, details
