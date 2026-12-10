"""Python port of ColorNamer.kt: for measuring thresholds on real crops."""
import sys
import colorsys
import numpy as np
from PIL import Image

SAT_MIN = 0.22
VAL_MIN = 0.20
SHARE_MIN = 0.50
MIN_SAT_SAMPLES = 4
BG_TOL = 0.06
WARM_SAT_MIN = 0.10
WARM_VAL_MIN = 0.45
HUE_KEYS = ["RED", "ORANGE", "YELLOW", "GREEN", "GREEN", "GREEN",
            "BLUE", "BLUE", "BLUE", "PURPLE", "PURPLE", "RED"]


def ring_bg(a, l, t, r, b):
    h, w = a.shape[:2]
    band_x = max(2, int((r - l) * 0.05))
    band_y = max(2, int((b - t) * 0.05))
    step_x = max(1, (r - l) // 20)
    step_y = max(1, (b - t) // 20)
    pts = []
    for x in range(l, r, step_x):
        for y in (t + band_y // 2, b - band_y // 2):
            if 0 <= y < h and 0 <= x < w:
                pts.append(a[y, x])
    for y in range(t, b, step_y):
        for x in (l + band_x // 2, r - band_x // 2):
            if 0 <= y < h and 0 <= x < w:
                pts.append(a[y, x])
    if not pts:
        return None
    return np.median(np.array(pts, dtype=np.float32), axis=0)


def name(img, box, sat_frac_min=0.35):
    l, t, r, b = box
    w, h = r - l, b - t
    if w < 12 or h < 12:
        return None, {}
    a = np.asarray(img.convert("RGB"), dtype=np.float32)
    bg = ring_bg(a, l, t, r, b)
    x0, x1 = l + int(w * 0.10), l + int(w * 0.90)
    y0, y1 = t + int(h * 0.32), t + int(h * 0.90)
    hues = [0] * 12
    vals = []
    sat = tot = warm = 0
    for rr in range(14):
        y = y0 + (y1 - y0) * rr // 13
        for cc in range(16):
            x = x0 + (x1 - x0) * cc // 15
            px = a[min(max(y, 0), a.shape[0] - 1), min(max(x, 0), a.shape[1] - 1)]
            if bg is not None and np.max(np.abs(px - bg)) < BG_TOL * 255:
                continue
            hh, ss, vv = colorsys.rgb_to_hsv(*(px / 255.0))
            tot += 1
            vals.append(vv)
            if ss >= SAT_MIN and vv >= VAL_MIN:
                sat += 1
                hues[min(int(hh * 360 / 30), 11)] += 1
            elif ss >= WARM_SAT_MIN and vv >= WARM_VAL_MIN and 25 <= hh * 360 <= 65:
                warm += 1
    if tot == 0:
        return None, {}
    vals.sort()
    med = vals[len(vals) // 2]
    best = max(range(12), key=lambda i: hues[i])
    share = hues[best] / sat if sat else 0.0
    info = dict(total=tot, sat=sat, satFrac=round(sat / tot, 2), share=round(share, 2),
                med=round(med, 2), hue=best * 30)
    if med < 0.20 and share < SHARE_MIN:
        return "BLACK", info
    if sat / tot >= sat_frac_min and sat >= MIN_SAT_SAMPLES and share >= SHARE_MIN:
        return HUE_KEYS[best], info
    if warm >= tot * 0.30 and med >= 0.45:
        return "BEIGE", info
    if med < 0.20:
        return "BLACK", info
    if med < 0.45:
        return "GRAY", info
    if med < 0.78:
        return "SILVER", info
    return "WHITE", info


if __name__ == "__main__":
    for spec in sys.argv[1:]:
        path, box = spec.split("@")
        l, t, r, b = [int(v) for v in box.split(",")]
        img = Image.open(path)
        for sf in (0.35, 0.50, 0.65):
            n, info = name(img, (l, t, r, b), sf)
            print(f"{path.split('/')[-1]:12s} sf={sf} -> {n:7s} {info}")
