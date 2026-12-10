// Port of YoloDetector.kt (ONNX Runtime Web, WASM). Separate thread: the UI stays smooth.
// Messages: {type:'init', key, model, threads}
//   | {type:'run', key, buf, w, h, scale, padX, padY, conf, iou, classFilter, maxDet}  (YOLO)
//   | {type:'ocr', key, buf, w, h}  (plate OCR: uint8 HWC RGB, output [1, slot, alphabet])
import * as ort from './vendor/ort.wasm.min.mjs';

ort.env.wasm.wasmPaths = new URL('./vendor/', import.meta.url).href;
const sessions = {};

self.onmessage = async (e) => {
  const m = e.data;
  try {
    if (m.type === 'init') {
      // Multithreading only on a cross-origin isolated page (sw.js COOP/COEP headers).
      // The thread count is set before the first session; fixed per worker.
      if (!Object.keys(sessions).length) ort.env.wasm.numThreads = self.crossOriginIsolated ? m.threads : 1;
      sessions[m.key] = await ort.InferenceSession.create(m.model, {
        executionProviders: ['wasm'],
        graphOptimizationLevel: 'all',
      });
      self.postMessage({ id: m.id, threads: ort.env.wasm.numThreads });
      return;
    }
    const session = sessions[m.key];
    if (m.type === 'ocr') {
      const input = new ort.Tensor('uint8', new Uint8Array(m.buf), [1, m.h, m.w, 3]);
      const out = await session.run({ [session.inputNames[0]]: input });
      const o = out.plate ?? out[session.outputNames[0]];
      self.postMessage({ id: m.id, probs: o.data, dims: o.dims });
      return;
    }
    const t0 = performance.now();
    const { w, h } = m;
    const px = new Uint8ClampedArray(m.buf);
    const plane = w * h;
    const f = new Float32Array(3 * plane);
    const inv = 1 / 255;
    for (let i = 0, j = 0; i < plane; i++, j += 4) {
      f[i] = px[j] * inv;
      f[plane + i] = px[j + 1] * inv;
      f[2 * plane + i] = px[j + 2] * inv;
    }
    const input = new ort.Tensor('float32', f, [1, 3, h, w]);
    const out = await session.run({ [session.inputNames[0]]: input });
    const o = out[session.outputNames[0]];
    const dets = nms(decode(o.data, o.dims, m), m.iou, m.maxDet);
    self.postMessage({ id: m.id, dets, ms: performance.now() - t0 });
  } catch (err) {
    self.postMessage({ id: m.id, error: String(err?.message || err) });
  }
};

/** Output [1, 4+C, N] or [1, N, 4+C]: the layout is read at runtime. */
function decode(buf, shape, { scale, padX, padY, conf, classFilter }) {
  const out = [];
  if (shape.length < 3) return out;
  const d1 = shape[1], d2 = shape[2];
  const transposed = d1 < d2;
  const anchors = transposed ? d2 : d1;
  const attrs = transposed ? d1 : d2;
  const classes = attrs - 4;
  if (classes <= 0) return out;
  const filter = classFilter ? new Set(classFilter) : null;
  for (let i = 0; i < anchors; i++) {
    let best = -1, bestScore = conf;
    for (let c = 0; c < classes; c++) {
      const s = buf[transposed ? (4 + c) * anchors + i : i * attrs + 4 + c];
      if (s > bestScore) { bestScore = s; best = c; }
    }
    if (best < 0 || (filter && !filter.has(best))) continue;
    const cx = buf[transposed ? i : i * attrs];
    const cy = buf[transposed ? anchors + i : i * attrs + 1];
    const bw = buf[transposed ? 2 * anchors + i : i * attrs + 2];
    const bh = buf[transposed ? 3 * anchors + i : i * attrs + 3];
    const l = (cx - bw / 2 - padX) / scale, t = (cy - bh / 2 - padY) / scale;
    const r = (cx + bw / 2 - padX) / scale, b = (cy + bh / 2 - padY) / scale;
    if (r - l < 4 || b - t < 4) continue;
    out.push({ box: { l, t, r, b }, score: bestScore, classId: best });
  }
  return out;
}

function iou(a, b) {
  const ix = Math.max(0, Math.min(a.r, b.r) - Math.max(a.l, b.l));
  const iy = Math.max(0, Math.min(a.b, b.b) - Math.max(a.t, b.t));
  const inter = ix * iy;
  const union = (a.r - a.l) * (a.b - a.t) + (b.r - b.l) * (b.b - b.t) - inter;
  return union <= 0 ? 0 : inter / union;
}

function nms(items, iouTh, maxDet) {
  const sorted = items.sort((a, b) => b.score - a.score);
  const kept = [];
  const sup = new Uint8Array(sorted.length);
  for (let i = 0; i < sorted.length; i++) {
    if (sup[i]) continue;
    kept.push(sorted[i]);
    if (kept.length >= maxDet) break;
    for (let j = i + 1; j < sorted.length; j++) if (!sup[j] && iou(sorted[i].box, sorted[j].box) > iouTh) sup[j] = 1;
  }
  return kept;
}
