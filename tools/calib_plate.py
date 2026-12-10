"""Threshold sweep for plate.onnx: how many candidates show up on real frames?"""
import sys
import numpy as np
import onnxruntime as ort
from PIL import Image

MODEL = "app/src/main/assets/plate.onnx"
sess = ort.InferenceSession(MODEL, providers=["CPUExecutionProvider"])
inp = sess.get_inputs()[0]
print("IN", inp.name, inp.shape)
S = int(inp.shape[2])


def letterbox(img):
    w, h = img.size
    s = S / max(w, h)
    nw, nh = max(1, int(w * s)), max(1, int(h * s))
    canvas = Image.new("RGB", (S, S), (114, 114, 114))
    ox, oy = (S - nw) // 2, (S - nh) // 2
    canvas.paste(img.resize((nw, nh), Image.BILINEAR), (ox, oy))
    return canvas, s, ox, oy


def detect(path, conf=0.05):
    img = Image.open(path).convert("RGB")
    lb, s, ox, oy = letterbox(img)
    a = np.asarray(lb, dtype=np.float32) / 255.0
    a = np.transpose(a, (2, 0, 1))[None].astype(np.float32)
    out = sess.run(None, {inp.name: a})[0]
    o = np.squeeze(out)
    if o.shape[0] < o.shape[1]:
        o = o.T
    boxes = o[:, :4]
    scores = o[:, 4:].max(axis=1)
    keep = scores >= conf
    res = []
    for b, sc in zip(boxes[keep], scores[keep]):
        cx, cy, bw, bh = b
        res.append((float(sc), (cx - bw / 2 - ox) / s, (cy - bh / 2 - oy) / s,
                    (cx + bw / 2 - ox) / s, (cy + bh / 2 - oy) / s))
    res.sort(reverse=True)
    return res


if __name__ == "__main__":
    for p in sys.argv[1:]:
        r = detect(p)
        print(f"\n== {p.split('/')[-1]} n={len(r)}")
        for sc, x0, y0, x1, y1 in r[:6]:
            print(f"   {sc:.2f}  ({x0:.0f},{y0:.0f})-({x1:.0f},{y1:.0f})  w={x1-x0:.0f}")
