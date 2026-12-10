// Camera frame (VideoFrame) -> upright RGBA of w x h, off the main thread. Chrome only (app.js framePixels):
// drawing the <video> into a canvas that is read back blocked the page ~100 ms per frame on a mid-range
// Android (6-7 fps, measured); the raw I420 copy takes ~7 ms. Safari keeps drawing the video (unchanged).
// rot: as app.js drawUpright (0, 90, -90). box: average 4x4 samples per pixel (small shake frame), else nearest.

const PLANAR = new Set(['I420', 'I420A', 'NV12', 'RGBA', 'RGBX', 'BGRA', 'BGRX']);

self.onmessage = async ({ data: { id, frame, w, h, rot, box } }) => {
  try {
    const out = await convert(frame, w, h, rot, box);
    self.postMessage({ id, buf: out.buffer }, [out.buffer]);
  } catch (e) {
    self.postMessage({ id, error: String(e?.message || e) });
  } finally {
    frame.close();
  }
};

async function convert(frame, w, h, rot, box) {
  const fw = frame.visibleRect.width, fh = frame.visibleRect.height;
  const opt = PLANAR.has(frame.format) ? {} : { format: 'RGBA' };
  const fmt = opt.format || frame.format;
  const src = new Uint8Array(frame.allocationSize(opt));
  const pl = await frame.copyTo(src, opt);
  const rgb = fmt[0] === 'R' || fmt[0] === 'B';
  const bgr = fmt[0] === 'B';
  // YUV -> RGB with the frame's own matrix and range (canvas does the same).
  const cs = frame.colorSpace || {};
  const kr = cs.matrix === 'bt709' ? 0.2126 : 0.299, kb = cs.matrix === 'bt709' ? 0.0722 : 0.114;
  const full = cs.fullRange ?? false;
  const ys = full ? 1 : 255 / 219, cs2 = full ? 1 : 255 / 224, y0 = full ? 0 : 16;
  const rv = 2 * (1 - kr) * cs2, bu = 2 * (1 - kb) * cs2, kg = 1 - kr - kb;
  const nv12 = fmt === 'NV12';

  /** Source pixel (sx, sy) -> [r, g, b] into px. */
  const px = [0, 0, 0];
  const read = (sx, sy) => {
    if (rgb) {
      const i = pl[0].offset + sy * pl[0].stride + sx * 4;
      px[0] = src[i + (bgr ? 2 : 0)]; px[1] = src[i + 1]; px[2] = src[i + (bgr ? 0 : 2)];
      return;
    }
    const y = (src[pl[0].offset + sy * pl[0].stride + sx] - y0) * ys;
    const cx = sx >> 1, cy = sy >> 1;
    let u, v;
    if (nv12) { const i = pl[1].offset + cy * pl[1].stride + cx * 2; u = src[i] - 128; v = src[i + 1] - 128; }
    else { u = src[pl[1].offset + cy * pl[1].stride + cx] - 128; v = src[pl[2].offset + cy * pl[2].stride + cx] - 128; }
    const r = y + rv * v, b = y + bu * u;
    px[0] = r; px[1] = (y - kr * r - kb * b) / kg; px[2] = b;
  };

  const out = new Uint8ClampedArray(w * h * 4);
  const sub = box ? 4 : 1;
  const inv = 1 / (sub * sub);
  for (let Y = 0; Y < h; Y++) {
    for (let X = 0; X < w; X++) {
      let r = 0, g = 0, b = 0;
      for (let j = 0; j < sub; j++) {
        for (let i = 0; i < sub; i++) {
          const ox = (X + (i + 0.5) / sub) / w, oy = (Y + (j + 0.5) / sub) / h; // 0..1 in the upright output
          // Upright -> source (the inverse of drawUpright's rotation).
          const u = rot === 90 ? oy : rot === -90 ? 1 - oy : ox;
          const v = rot === 90 ? 1 - ox : rot === -90 ? ox : oy;
          read(Math.min(fw - 1, (u * fw) | 0), Math.min(fh - 1, (v * fh) | 0));
          r += px[0]; g += px[1]; b += px[2];
        }
      }
      const o = (Y * w + X) * 4;
      out[o] = r * inv; out[o + 1] = g * inv; out[o + 2] = b * inv; out[o + 3] = 255;
    }
  }
  return out;
}
