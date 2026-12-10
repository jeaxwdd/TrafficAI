// Port of VehicleTracker.kt: alpha-beta tracking. Boxes are {l,t,r,b} (frame pixels), time in ms.

export const R = {
  of: (l, t, r, b) => ({ l, t, r, b }),
  copy: (a) => ({ l: a.l, t: a.t, r: a.r, b: a.b }),
  w: (a) => a.r - a.l,
  h: (a) => a.b - a.t,
  cx: (a) => (a.l + a.r) / 2,
  cy: (a) => (a.t + a.b) / 2,
  contains: (a, x, y) => a.l < a.r && a.t < a.b && x >= a.l && x < a.r && y >= a.t && y < a.b,
  iou(a, b) {
    const ix = Math.max(0, Math.min(a.r, b.r) - Math.max(a.l, b.l));
    const iy = Math.max(0, Math.min(a.b, b.b) - Math.max(a.t, b.t));
    const inter = ix * iy;
    const union = R.w(a) * R.h(a) + R.w(b) * R.h(b) - inter;
    return union <= 0 ? 0 : inter / union;
  },
  containment(a, b) {
    const ix = Math.max(0, Math.min(a.r, b.r) - Math.max(a.l, b.l));
    const iy = Math.max(0, Math.min(a.b, b.b) - Math.max(a.t, b.t));
    const small = Math.min(R.w(a) * R.h(a), R.w(b) * R.h(b));
    return small <= 0 ? 0 : (ix * iy) / small;
  },
  /** android RectF.intersect: false if there is no intersection, otherwise a is clipped. */
  intersect(a, l, t, r, b) {
    if (a.l < r && l < a.r && a.t < b && t < a.b) {
      a.l = Math.max(a.l, l); a.t = Math.max(a.t, t); a.r = Math.min(a.r, r); a.b = Math.min(a.b, b);
      return true;
    }
    return false;
  },
  union(a, b) {
    a.l = Math.min(a.l, b.l); a.t = Math.min(a.t, b.t); a.r = Math.max(a.r, b.r); a.b = Math.max(a.b, b.b);
  },
};

const clampN = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
const COAST_MS = 400;
const MAX_EXTRAP = 0.4;
const VEL_GAIN = 0.4;
/** Preview + detection latency: the screen box is predicted this far ahead. */
const LEAD_MS = 70;
/** Window for the box growth slope (approach rate). */
const GROWTH_WINDOW_MS = 700;

/**
 * Growth = least-squares slope of ln(size) over the last GROWTH_WINDOW_MS of raw detections (port of
 * VehicleTracker.updateGrowth): a single ±15% box jump cannot fake an approach. Larger of width/height slope
 * (a close vehicle cut at the frame edge stops widening).
 */
function updateGrowth(t, dw, dh, frameTime) {
  const h = t.sizeHist;
  if (h.length && frameTime - h[h.length - 1][0] > 600) h.length = 0;
  if (dw < 1 || dh < 1) return;
  h.push([frameTime, Math.log(dw), Math.log(dh)]);
  while (frameTime - h[0][0] > GROWTH_WINDOW_MS) h.shift();
  if (h.length < 3 || frameTime - h[0][0] < 200) { t.growth = 0; return; }
  let sx = 0, sxx = 0, sw = 0, sxw = 0, sh = 0, sxh = 0;
  for (const [at, lw, lh] of h) {
    const x = (at - frameTime) / 1000;
    sx += x; sxx += x * x; sw += lw; sxw += x * lw; sh += lh; sxh += x * lh;
  }
  const n = h.length, den = n * sxx - sx * sx;
  if (den <= 1e-9) return;
  t.growth = clampN(Math.max((n * sxw - sx * sw) / den, (n * sxh - sx * sh) / den), -3, 3);
}

/** Port of MotionRules.kt: GPS own-speed hysteresis (m/s) and MOVING from our GPS speed. */
export const EGO_STOP = 1.0, EGO_GO = 2.0;
/** GPS speed brought to "now" (fix age <= 1.5 s made up for with acceleration); below 0.5 m/s = 0. */
export function speedNow(speedMs, accel, ageS) {
  const v = speedMs + accel * Math.min(1.5, Math.max(0, ageS));
  return v < 0.5 ? 0 : v;
}
/** Tunnel / lost GPS: last speed kept while the image says we move, falls to 0 (3 s) when it says we stopped. */
export function deadReckon(heldMs, imageMoving, dtS) {
  return imageMoving ? heldMs : heldMs * Math.exp(-Math.min(5, Math.max(0, dtS)) / 3);
}
/** In our lane: sideways offset from our lane center under 1.5 m. */
export const inLane = (offsetPx, distM, focalPx) => focalPx > 0 && Math.abs((offsetPx * distM) / focalPx) < 1.5;
/** Following too close: time gap under 2 s (off above 2.5 s), only above 30 km/h. */
export function headwayClose(wasClose, egoMs, distM) {
  if (Number.isNaN(egoMs) || egoMs < 8.3 || distM <= 0.5) return false;
  const gap = distM / egoMs;
  return wasClose ? gap < 2.5 : gap < 2;
}
/** Acceleration between two GPS speeds (m/s^2), smoothed and capped. */
export function gpsAccel(prevAccel, prevSpeed, speed, dtS) {
  if (dtS <= 0.05 || dtS > 3 || Number.isNaN(prevSpeed)) return 0;
  const a = Math.min(5, Math.max(-8, (speed - prevSpeed) / dtS));
  return prevAccel * 0.5 + a * 0.5;
}
/**
 * A still object expands around the frame center at v_ego / Z: along our heading its own speed is
 * ego - growth*Z, across it (vx - offset*growth)*Z/focal. vx is camera-shift compensated (px/ms).
 */
export function ownSpeed(egoMs, growth, distM, vxPxPerMs, offsetPx, focalPx) {
  const along = egoMs - growth * distM;
  const across = ((vxPxPerMs * 1000 - offsetPx * growth) * distM) / focalPx;
  return Math.hypot(along, across);
}

/** No GPS while we move: the fastest closing track (a parked car) closes in at our speed. Port of MotionRules.imageEgoSpeed. */
export const imageEgoSpeed = (prev, maxClosingMs) => prev * 0.8 + clampN(maxClosingMs, 3, 20) * 0.2;

export function movingByGps(wasMoving, egoMs, growth, distM, vxPxPerMs, offsetPx, focalPx) {
  const own = ownSpeed(egoMs, growth, distM, vxPxPerMs, offsetPx, focalPx);
  const on = Math.max(2.5, 0.35 * egoMs);
  return wasMoving ? own > on * 0.7 : own > on;
}

export class Track {
  constructor(id) {
    this.id = id;
    this.box = R.of(0, 0, 0, 0); // drawn on screen, approaches the prediction smoothly
    this.state = R.of(0, 0, 0, 0); // filter state
    this.vx = 0; this.vy = 0; // px/ms
    this.camX = 0; this.camY = 0; // camera shift the state's frame was taken at
    this.missed = 0; this.hits = 0; this.lastSeen = 0; this.conf = 0;
    this.classId = 2; this.classVotes = new Map();
    this.plate = null; this.plateVotes = new Map(); this.plateAttempts = 0; this.lastPlateAt = 0;
    this.colorName = null; this.colorVotes = new Map();
    this.thumb = null; this.thumbScore = 0;
    this.moving = false; this.distanceM = 0; this.speedMs = NaN; // speedMs: own speed from our GPS speed
    this.bestScore = 0; this.bestAt = 0;
    this.danger = false; this.growth = 0;
    this.sizeHist = []; // [time, ln w, ln h] of the last GROWTH_WINDOW_MS: growth is their slope
    this.verifyHits = 0;
  }
  get area() { return R.w(this.box) * R.h(this.box); }
  /** Two hits, or one very confident detection. */
  get confirmed() { return this.hits >= 2 || this.conf >= 0.45; }
}

export class VehicleTracker {
  constructor({ maxMissed = 6, strictClass = false, posGain = 0.55, sizeGain = 0.3, displayTau = 70, maxDrawn = 8, clock = () => performance.now() } = {}) {
    Object.assign(this, { maxMissed, strictClass, posGain, sizeGain, displayTau, maxDrawn, clock });
    this.egoMoving = false;
    this.imgEgoSpeed = 3; // our speed from the image while moving without GPS (m/s)
    this.egoSpeed = NaN; this.focalPx = 0; this.frameCx = 0; // GPS: own speed m/s, focal (with zoom), frame center x
    this.tracks = [];
    this.nextId = 1;
    this.camX = 0; this.camY = 0; // cumulative camera (hand shake) shift, frame px
  }

  /** Camera moved by (dx, dy) frame px (preview rate): boxes follow it at once, no lag/swing. */
  shift(dx, dy) {
    this.camX += dx; this.camY += dy;
    for (const t of this.tracks) { t.box.l += dx; t.box.r += dx; t.box.t += dy; t.box.b += dy; }
  }

  /** Current camera shift: take it when the detection frame is grabbed, pass it to update(). */
  cam() { return [this.camX, this.camY]; }

  snapshot() {
    return this.tracks.filter((t) => t.confirmed && t.missed <= 2).sort((a, b) => b.area - a.area).slice(0, this.maxDrawn);
  }

  /** Prediction at time `at` in the frame of camera shift (cx, cy); the state is in the frame of (t.camX, t.camY). */
  predict(t, at, cx = this.camX, cy = this.camY) {
    const out = R.copy(t.state);
    out.l += cx - t.camX; out.r += cx - t.camX; out.t += cy - t.camY; out.b += cy - t.camY;
    const dt = clampN(at - t.lastSeen, 0, COAST_MS + LEAD_MS);
    const dx = clampN(t.vx * dt, -R.w(t.state) * MAX_EXTRAP, R.w(t.state) * MAX_EXTRAP);
    const dy = clampN(t.vy * dt, -R.h(t.state) * MAX_EXTRAP, R.h(t.state) * MAX_EXTRAP);
    out.l += dx; out.r += dx; out.t += dy; out.b += dy;
    return out;
  }

  /** dets: [{box:{l,t,r,b}, score, classId}]; frameTime: time of the detection frame. */
  update(detections, frameTime, cam = null) {
    const [fx, fy] = cam ?? [this.camX, this.camY];
    const dets = this.dedupe(detections);
    let closing = 0;
    for (const t of this.tracks) if (t.hits >= 4 && t.distanceM >= 2 && t.distanceM <= 40) closing = Math.max(closing, t.growth * t.distanceM);
    this.imgEgoSpeed = this.egoMoving && Number.isNaN(this.egoSpeed) ? imageEgoSpeed(this.imgEgoSpeed, closing) : 3;
    for (const t of this.tracks) t.missed++;
    const pairs = [];
    this.tracks.forEach((tr, ti) => {
      const pred = this.predict(tr, frameTime, fx, fy);
      dets.forEach((d, di) => {
        if (this.strictClass && d.classId !== tr.classId) return;
        const s = matchScore(pred, d.box);
        if (s > 0) pairs.push([ti, di, s]);
      });
    });
    pairs.sort((a, b) => b[2] - a[2]);
    const usedT = new Array(this.tracks.length).fill(false);
    const usedD = new Array(dets.length).fill(false);
    for (const [ti, di] of pairs) {
      if (usedT[ti] || usedD[di]) continue;
      usedT[ti] = usedD[di] = true;
      this.correct(this.tracks[ti], dets[di], frameTime, fx, fy);
    }
    dets.forEach((d, i) => {
      if (usedD[i]) return;
      const t = new Track(this.nextId++);
      t.state = R.copy(d.box); t.camX = fx; t.camY = fy;
      t.box = R.copy(d.box);
      t.box.l += this.camX - fx; t.box.r += this.camX - fx; t.box.t += this.camY - fy; t.box.b += this.camY - fy;
      t.conf = d.score; t.hits = 1; t.lastSeen = frameTime;
      t.classId = d.classId; t.classVotes.set(d.classId, d.score);
      updateGrowth(t, d.box.r - d.box.l, d.box.b - d.box.t, frameTime); // the first detection counts too
      this.tracks.push(t);
    });
    // Unmatched track: velocity decays.
    for (let i = 0; i < usedT.length; i++) if (!usedT[i]) { this.tracks[i].vx *= 0.4; this.tracks[i].vy *= 0.4; }
    this.mergeDuplicates();
    this.tracks = this.tracks.filter((t) => t.missed <= this.maxMissed);
    return this.tracks.filter((t) => t.missed === 0);
  }

  correct(t, d, frameTime, fx, fy) {
    const dtMs = Math.max(1, frameTime - t.lastSeen);
    const pred = this.predict(t, frameTime, fx, fy);
    const rx = R.cx(d.box) - R.cx(pred);
    const ry = R.cy(d.box) - R.cy(pred);
    const size = Math.max(R.w(pred), R.h(pred), 1);
    // The detection box jitters a few pixels every frame: this band does not turn into velocity.
    const noise = size * 0.03;
    const dzx = Math.sign(rx) * Math.max(0, Math.abs(rx) - noise);
    const dzy = Math.sign(ry) * Math.max(0, Math.abs(ry) - noise);
    const dw = R.w(d.box), dh = R.h(d.box);
    if (dtMs < 600) {
      const g = Math.max(33, dtMs);
      if (t.hits === 1) { t.vx = dzx / g; t.vy = dzy / g; }
      else { t.vx += (VEL_GAIN * dzx) / g; t.vy += (VEL_GAIN * dzy) / g; }
      const maxV = Math.max(dw, dh) / 250;
      t.vx = clampN(t.vx, -maxV, maxV);
      t.vy = clampN(t.vy, -maxV, maxV);
      // Velocities as small as hand shake are zeroed.
      const still = (dw * 0.12) / 1000;
      if (Math.abs(t.vx) < still) t.vx = 0;
      if (Math.abs(t.vy) < still) t.vy = 0;
    } else { t.vx = 0; t.vy = 0; }
    updateGrowth(t, dw, dh, frameTime);
    // Adaptive gain: soft at noise level, fast catch-up on large differences.
    const e = Math.hypot(rx, ry) / size;
    const k = clampN((e - 0.03) / 0.12, 0, 1);
    const pg = 0.3 + (this.posGain - 0.3) * k;
    const sg = 0.2 + (this.sizeGain - 0.2) * k;
    const cx = R.cx(pred) + rx * pg;
    const cy = R.cy(pred) + ry * pg;
    const w = R.w(pred) + (dw - R.w(pred)) * sg;
    const h = R.h(pred) + (dh - R.h(pred)) * sg;
    t.state = R.of(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
    t.camX = fx; t.camY = fy;

    t.conf = t.conf * 0.6 + d.score * 0.4;
    t.classVotes.set(d.classId, (t.classVotes.get(d.classId) ?? 0) + d.score);
    if (!this.strictClass) {
      let bk = t.classId, bv = -1;
      for (const [k2, v] of t.classVotes) if (v > bv) { bv = v; bk = k2; }
      t.classId = bk;
    }
    t.hits++;
    t.missed = 0;
    t.lastSeen = frameTime;
    const speed = Math.hypot(t.vx, t.vy) * 1000; // px/s
    const ref = Math.max(R.w(t.state), 40);
    // GPS: the vehicle's own speed (also at a standstill: then it is just its image motion in metres).
    if (Number.isNaN(this.egoSpeed) || this.focalPx <= 0 || t.sizeHist.length < 3 || t.distanceM <= 0.5) t.speedMs = NaN;
    else {
      const v = ownSpeed(this.egoSpeed, t.growth, t.distanceM, t.vx, R.cx(t.state) - this.frameCx, this.focalPx);
      t.speedMs = Number.isNaN(t.speedMs) ? v : t.speedMs * 0.7 + v * 0.3;
    }
    if (this.egoMoving && !Number.isNaN(this.egoSpeed) && this.focalPx > 0) {
      // GPS knows our speed: each vehicle's own speed from its expansion and distance.
      if (t.sizeHist.length >= 3 && t.distanceM > 0.5) {
        t.moving = movingByGps(t.moving, this.egoSpeed, t.growth, t.distanceM, t.vx, R.cx(t.state) - this.frameCx, this.focalPx);
      }
    } else if (this.egoMoving) {
      // No GPS while we move: the same rule with our speed estimated from the image (imageEgoSpeed).
      if (t.sizeHist.length >= 3 && t.distanceM > 0.5 && this.focalPx > 0) {
        t.moving = movingByGps(t.moving, this.imgEgoSpeed, t.growth, t.distanceM, t.vx, R.cx(t.state) - this.frameCx, this.focalPx);
      }
    } else {
      const approach = Math.abs(t.growth);
      t.moving = t.moving ? speed > ref * 0.07 || approach > 0.08 : speed > ref * 0.15 || approach > 0.18;
    }
  }

  /** At display refresh rate: the screen box approaches the prediction exponentially. */
  advance(dtMs) {
    const now = this.clock();
    const a = 1 - Math.exp(-clampN(dtMs, 0, 100) / this.displayTau);
    for (const t of this.tracks) {
      const p = this.predict(t, now + LEAD_MS);
      const b = t.box;
      b.l += (p.l - b.l) * a; b.t += (p.t - b.t) * a; b.r += (p.r - b.r) * a; b.b += (p.b - b.b) * a;
    }
  }

  clear() { this.tracks = []; }

  dedupe(dets) {
    if (dets.length < 2) return dets;
    const kept = [];
    for (const d of [...dets].sort((a, b) => b.score - a.score)) {
      if (!kept.some((k) => (!this.strictClass || k.classId === d.classId) && sameVehicle(k.box, d.box))) kept.push(d);
    }
    return kept;
  }

  mergeDuplicates() {
    const tr = this.tracks;
    if (tr.length < 2) return;
    const drop = new Set();
    for (let i = 0; i < tr.length; i++) {
      const a = tr[i];
      if (drop.has(a)) continue;
      for (let j = i + 1; j < tr.length; j++) {
        const b = tr[j];
        if (drop.has(b) || !sameVehicle(a.state, b.state)) continue;
        if (this.strictClass && a.classId !== b.classId) continue;
        const keep = a.hits >= b.hits ? a : b;
        const lose = keep === a ? b : a;
        keep.plate ??= lose.plate;
        keep.colorName ??= lose.colorName;
        if (!keep.thumb) { keep.thumb = lose.thumb; keep.thumbScore = lose.thumbScore; }
        if (lose.bestScore > keep.bestScore) { keep.bestScore = lose.bestScore; keep.bestAt = lose.bestAt; }
        for (const [k, v] of lose.plateVotes) keep.plateVotes.set(k, (keep.plateVotes.get(k) ?? 0) + v);
        for (const [k, v] of lose.colorVotes) keep.colorVotes.set(k, (keep.colorVotes.get(k) ?? 0) + v);
        keep.hits = Math.max(keep.hits, lose.hits);
        keep.missed = Math.min(keep.missed, lose.missed);
        drop.add(lose);
        if (lose === a) break;
      }
    }
    if (drop.size) this.tracks = tr.filter((t) => !drop.has(t));
  }
}

/** Whether two boxes show the same vehicle (duplicate box / nested part box). */
function sameVehicle(a, b) {
  if (R.iou(a, b) >= 0.5) return true;
  if (R.containment(a, b) >= 0.85) {
    // A small far vehicle can fall inside a close one's box: only similar sizes.
    return Math.min(R.w(a), R.w(b)) / Math.max(R.w(a), R.w(b), 1) > 0.6;
  }
  return false;
}

function matchScore(a, b) {
  const i = R.iou(a, b);
  if (i >= 0.15) return 2 + i;
  const dx = (R.cx(a) - R.cx(b)) / Math.max(R.w(a), R.w(b), 1);
  const dy = (R.cy(a) - R.cy(b)) / Math.max(R.h(a), R.h(b), 1);
  const dist = Math.hypot(dx, dy);
  const ratio = Math.min(R.w(a), R.w(b)) / Math.max(R.w(a), R.w(b), 1);
  return dist < 0.6 && ratio > 0.6 ? 1 - dist : 0;
}

/**
 * Frame-to-frame camera translation (hand shake) from the row/column brightness profiles
 * of a small frame (port of CameraShake.kt). ponytail: translation only, no roll/zoom.
 */
export class CameraShake {
  constructor(range = 12) { this.range = range; this.prevCol = null; this.prevRow = null; }
  reset() { this.prevCol = this.prevRow = null; }
  /** ImageData -> [dx, dy] content shift since the previous call, in its pixels; 0 when unsure. */
  update({ data, width: w, height: h }) {
    const col = new Float32Array(w), row = new Float32Array(h);
    for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
      const i = (y * w + x) * 4, g = data[i] + data[i + 1] * 2 + data[i + 2];
      col[x] += g; row[y] += g;
    }
    const out = [this.prevCol ? this.shift(this.prevCol, col) : 0, this.prevRow ? this.shift(this.prevRow, row) : 0];
    this.prevCol = col; this.prevRow = row;
    return out;
  }
  /** s where b[i] ≈ a[i - s] (mean removed); sub-pixel by parabola fit. */
  shift(a, b) {
    const r = Math.min(this.range, a.length >> 2);
    const mean = (v) => v.reduce((x, y) => x + y, 0) / v.length;
    const ma = mean(a), mb = mean(b);
    const cost = [];
    for (let s = -r; s <= r; s++) {
      let sum = 0, n = 0;
      for (let i = Math.max(0, s); i < Math.min(b.length, a.length + s); i++) { sum += Math.abs(b[i] - mb - a[i - s] + ma); n++; }
      cost.push(sum / n);
    }
    let k = 0;
    for (let i = 1; i < cost.length; i++) if (cost[i] < cost[k]) k = i;
    if (k === 0 || k === cost.length - 1) return 0; // too large/unclear: do not move the boxes
    const den = cost[k - 1] - 2 * cost[k] + cost[k + 1];
    const sub = den > 0 ? (0.5 * (cost[k - 1] - cost[k + 1])) / den : 0;
    return k - r + clampN(sub, -0.5, 0.5);
  }
}
