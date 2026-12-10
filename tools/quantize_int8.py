import sys, glob, numpy as np, cv2, onnx, onnxruntime as ort
from onnxruntime.quantization import quantize_static, CalibrationDataReader, QuantFormat, QuantType
from onnxruntime.quantization.shape_inference import quant_pre_process
SRC, SP = sys.argv[1], sys.argv[2]
S = 320
def lb(img):
    h, w = img.shape[:2]; s = min(S/w, S/h); nw, nh = int(w*s), int(h*s)
    out = np.full((S, S, 3), 114, np.uint8); px, py = (S-nw)//2, (S-nh)//2
    out[py:py+nh, px:px+nw] = cv2.resize(img, (nw, nh), interpolation=cv2.INTER_AREA)
    return (out[:, :, ::-1].transpose(2, 0, 1)[None].astype(np.float32) / 255.0)
cap = cv2.VideoCapture('videoplayback.mp4'); frames = []
for i in range(0, 50000, 400):
    cap.set(1, i); ok, f = cap.read()
    if ok: frames.append(f)
for p in glob.glob('tools/calib/*.jpg') + ['app/src/main/assets/selftest.jpg']:
    frames.append(cv2.imread(p))
calib, val = frames[::2], frames[1::2]
print('frames', len(calib), len(val))
class R(CalibrationDataReader):
    def __init__(s): s.it = iter([{'images': lb(f)} for f in calib])
    def get_next(s): return next(s.it, None)
pre = SP + '/pre.onnx'; out = SP + '/yolov8n_int8.onnx'
quant_pre_process(SRC, pre)
m = onnx.load(pre)
excl = [n.name for n in m.graph.node if n.name.startswith('/model.22/') and not n.name.split('/')[2].startswith(('cv2', 'cv3'))]
excl += [n.name for n in m.graph.node if n.name.startswith('/model.22/cv') and n.name.endswith(('.2/Conv'))]
quant_pre = quantize_static(pre, out, R(), quant_format=QuantFormat.QDQ, per_channel=True,
    activation_type=QuantType.QUInt8, weight_type=QuantType.QInt8, nodes_to_exclude=excl,
    extra_options={'ActivationSymmetric': False})
a = ort.InferenceSession(SRC); b = ort.InferenceSession(out)
def dets(sess, x):
    o = sess.run(None, {'images': x})[0][0]  # 84 x N
    sc = o[4:][[2,3,5,7]].max(0); k = sc > 0.25
    return o[:4, k].T, sc[k]
def iou(p, q):
    p = np.c_[p[:,0]-p[:,2]/2, p[:,1]-p[:,3]/2, p[:,0]+p[:,2]/2, p[:,1]+p[:,3]/2]
    q = np.c_[q[:,0]-q[:,2]/2, q[:,1]-q[:,3]/2, q[:,0]+q[:,2]/2, q[:,1]+q[:,3]/2]
    ix = np.clip(np.minimum(p[:,None,2], q[None,:,2]) - np.maximum(p[:,None,0], q[None,:,0]), 0, None)
    iy = np.clip(np.minimum(p[:,None,3], q[None,:,3]) - np.maximum(p[:,None,1], q[None,:,1]), 0, None)
    i = ix*iy; ar = lambda r: (r[:,2]-r[:,0])*(r[:,3]-r[:,1])
    return i / (ar(p)[:,None] + ar(q)[None,:] - i)
na = nb = hit = 0
for f in val:
    x = lb(f); pa, sa = dets(a, x); pb, sb = dets(b, x)
    # NMS-free comparison: count fp32 high-conf anchors covered by int8 anchors
    na += (sa > 0.4).sum(); nb += (sb > 0.4).sum()
    if len(pa) and len(pb):
        hit += (iou(pa[sa > 0.4], pb).max(1) > 0.7).sum() if (sa > 0.4).any() else 0
print('fp32 anchors>0.4', na, 'int8', nb, 'fp32 covered by int8', hit)
import os; print('size', os.path.getsize(out)//1024, 'KB')
