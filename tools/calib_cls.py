"""Crop preprocessing experiment for tr_cars.onnx.

Goal: measure classifier confidence on real traffic crops and pick the
best preprocessing (plain stretch / center crop / letterbox / flip TTA)
by the numbers. Output: top-3 and confidence for each variant.
"""
import sys
import numpy as np
import onnxruntime as ort
from PIL import Image

MODEL = "app/src/main/assets/tr_cars.onnx"
LABELS = "app/src/main/assets/tr_cars_labels.txt"
MEAN = np.array([0.485, 0.456, 0.406], dtype=np.float32)
STD = np.array([0.229, 0.224, 0.225], dtype=np.float32)

sess = ort.InferenceSession(MODEL, providers=["CPUExecutionProvider"])
labels = [l.strip() for l in open(LABELS, encoding="utf-8") if l.strip()]


def softmax(x):
    e = np.exp(x - x.max())
    return e / e.sum()


def prep(img, mode):
    if mode == "stretch":
        return img.resize((224, 224), Image.BILINEAR)
    if mode.startswith("center"):
        keep = float(mode.split("_")[1])
        w, h = img.size
        cw, ch = int(w * keep), int(h * keep)
        x0, y0 = (w - cw) // 2, (h - ch) // 2
        return img.crop((x0, y0, x0 + cw, y0 + ch)).resize((224, 224), Image.BILINEAR)
    if mode == "letterbox":
        w, h = img.size
        s = 224.0 / max(w, h)
        nw, nh = max(1, int(w * s)), max(1, int(h * s))
        canvas = Image.new("RGB", (224, 224), (0, 0, 0))
        canvas.paste(img.resize((nw, nh), Image.BILINEAR), ((224 - nw) // 2, (224 - nh) // 2))
        return canvas
    raise ValueError(mode)


def run(img, mode, flip=False):
    im = prep(img, mode)
    if flip:
        im = im.transpose(Image.FLIP_LEFT_RIGHT)
    a = np.asarray(im, dtype=np.float32) / 255.0
    a = (a - MEAN) / STD
    a = np.transpose(a, (2, 0, 1))[None].astype(np.float32)
    out = sess.run(None, {"input": a})[0][0]
    return softmax(out)


def report(name, img, modes):
    print(f"\n== {name}  crop={img.size}")
    for mode in modes:
        p = run(img, mode)
        pf = run(img, mode, flip=True)
        avg = (p + pf) / 2
        for tag, pr in (("plain", p), ("flipTTA", avg)):
            idx = np.argsort(-pr)[:3]
            top = ", ".join(f"{labels[i]} {pr[i]:.2f}" for i in idx)
            print(f"  {mode:12s} {tag:8s} {top}")


if __name__ == "__main__":
    modes = ["stretch", "center_0.92", "center_0.85", "center_0.75", "letterbox"]
    for spec in sys.argv[1:]:
        path, box = spec.split("@")
        l, t, r, b = [int(v) for v in box.split(",")]
        img = Image.open(path).convert("RGB").crop((l, t, r, b))
        report(path.split("/")[-1], img, modes)
