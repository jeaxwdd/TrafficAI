"""YOLOv8n (dynamic input) -> INT8. Calibrated with portrait (448x256) and landscape (256x448) frames.
Usage: python tools/quantize_rect.py <yolov8n_dynamic.onnx> <output_dir>"""
import sys, glob, os, numpy as np, cv2, onnx, onnxruntime as ort
from onnxruntime.quantization import quantize_static, CalibrationDataReader, QuantFormat, QuantType
from onnxruntime.quantization.shape_inference import quant_pre_process
SRC, SP = sys.argv[1], sys.argv[2]

def lb(img, W, H):
    h, w = img.shape[:2]; s = min(W / w, H / h); nw, nh = int(w * s), int(h * s)
    out = np.full((H, W, 3), 114, np.uint8); px, py = (W - nw) // 2, (H - nh) // 2
    out[py:py + nh, px:px + nw] = cv2.resize(img, (nw, nh), interpolation=cv2.INTER_AREA)
    return out[:, :, ::-1].transpose(2, 0, 1)[None].astype(np.float32) / 255.0

def size_for(img):  # input in the frame ratio (multiple of 32)
    h, w = img.shape[:2]
    return (256, 448) if h > w else (448, 256)

cap = cv2.VideoCapture('videoplayback.mp4'); frames = []
for i in range(0, 50000, 400):
    cap.set(1, i); ok, f = cap.read()
    if ok: frames.append(f)
for p in glob.glob('tools/calib/*.jpg') + ['app/src/main/assets/selftest.jpg']:
    frames.append(cv2.imread(p))
# Also teach portrait frames: the center slice of landscape frames
frames += [f[:, f.shape[1] // 2 - f.shape[0] * 9 // 32: f.shape[1] // 2 + f.shape[0] * 9 // 32] for f in frames[::3] if f.shape[1] > f.shape[0]]
calib, val = frames[::2], frames[1::2]
print('frames', len(calib), len(val))

class R(CalibrationDataReader):
    def __init__(s): s.it = iter([{'images': lb(f, *size_for(f))} for f in calib])
    def get_next(s): return next(s.it, None)

pre = SP + '/pre.onnx'; out = SP + '/yolov8n_int8.onnx'
quant_pre_process(SRC, pre, skip_symbolic_shape=True)
m = onnx.load(pre)
excl = [n.name for n in m.graph.node if n.name.startswith('/model.22/') and not n.name.split('/')[2].startswith(('cv2', 'cv3'))]
excl += [n.name for n in m.graph.node if n.name.startswith('/model.22/cv') and n.name.endswith('.2/Conv')]
quantize_static(pre, out, R(), quant_format=QuantFormat.QDQ, per_channel=True,
    activation_type=QuantType.QUInt8, weight_type=QuantType.QInt8, nodes_to_exclude=excl,
    extra_options={'ActivationSymmetric': False})

a = ort.InferenceSession(SRC); b = ort.InferenceSession(out)
na = nb = 0
for f in val:
    x = lb(f, *size_for(f))
    for sess, k in ((a, 'a'), (b, 'b')):
        o = sess.run(None, {'images': x})[0][0]
        n = int((o[4:].max(0) > 0.4).sum())
        if k == 'a': na += n
        else: nb += n
print('fp32 anchors>0.4', na, 'int8', nb, 'size', os.path.getsize(out) // 1024, 'KB')
