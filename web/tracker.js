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
/** MOVING / STOPPED uses a calmer growth: from 1/size (distance) over a longer window (box jitter averages out). */
const MOTION_WINDOW_MS = 1500;

/**
 * Growth = least-squares slope of ln(size) over the last GROWTH_WINDOW_MS of raw detections (port of
 * VehicleTracker.updateGrowth): a single ±15% box jump cannot fake an approach. Larger of width/height slope
 * (a close vehicle cut at the frame edge stops widening).
 */
/** Least-squares line y = a + b x through pts [[x, y]]: {a, b, se (std error of b)}, null with < 3 points. */
function lineFit(pts) {
  const n = pts.length;
  if (n < 3) return null;
  let sx = 0, sxx = 0, sy = 0, sxy = 0, syy = 0;
  for (const [x, y] of pts) { sx += x; sxx += x * x; sy += y; sxy += x * y; syy += y * y; }
  const den = n * sxx - sx * sx;
  if (den <= 1e-9) return null;
  const b = (n * sxy - sx * sy) / den, a = (sy - b * sx) / n;
  return { a, b, se: Math.sqrt(Math.max(0, (syy - a * sy - b * sxy) / (n - 2)) * n / den) };
}

/**
 * Per detection (port of VehicleTracker.updateGrowth), px = box centre x minus the camera shift and the frame centre,
 * cut = the box touches a frame edge (its size and centre are wrong: left out of the motion fits):
 * - growth: slope of ln(size) over the last GROWTH_WINDOW_MS (collision warning; larger of width/height slope, a close
 *   vehicle cut at the frame edge stops widening; a single ±15% box jump cannot fake an approach);
 * - for MOVING / STOPPED, over MOTION_WINDOW_MS: 1/height (~ distance: a car is ~1.5 m tall from any side, its width is
 *   not) and px/height (~ sideways metres) move linearly
 *   at a constant speed, so their line fits have no lag; their std errors say how sure the speed is.
 */
function updateGrowth(t, dw, dh, frameTime, px, cut) {
  const h = t.sizeHist;
  if (h.length && frameTime - h[h.length - 1][0] > 600) h.length = 0;
  if (dw < 1 || dh < 1) return;
  const inv = 1 / dh;
  h.push([frameTime, Math.log(dw), Math.log(dh), cut ? NaN : inv, px * inv]);
  while (frameTime - h[0][0] > MOTION_WINDOW_MS) h.shift();
  const sec = (at) => (at - frameTime) / 1000;
  const recent = h.filter((e) => frameTime - e[0] <= GROWTH_WINDOW_MS);
  const gw = frameTime - recent[0][0] >= 200 ? lineFit(recent.map((e) => [sec(e[0]), e[1]])) : null;
  const gh = gw && lineFit(recent.map((e) => [sec(e[0]), e[2]]));
  t.growth = gw && gh ? clampN(Math.max(gw.b, gh.b), -3, 3) : 0;
  const mh = h.filter((e) => !Number.isNaN(e[3]));
  const span = mh.length && frameTime - mh[0][0] >= 200;
  const fi = span ? lineFit(mh.map((e) => [sec(e[0]), e[3]])) : null; // 1/height now (a) and its slope (b)
  const fq = span ? lineFit(mh.map((e) => [sec(e[0]), e[4]])) : null; // sideways position / height
  const ok = fi && fi.a > 0;
  t.motionN = ok ? mh.length : 0;
  t.motionInv = ok ? fi.a : 0;
  t.motionGrowth = ok ? clampN(-fi.b / fi.a, -10, 10) : 0;
  t.motionSe = ok ? fi.se / fi.a : Infinity; // std error of motionGrowth (1/s)
  t.latSlope = ok && fq ? fq.b : 0; // x metres per second = latSlope x distance factor / focal (see motion())
  t.latSe = ok && fq ? fq.se : Infinity;
  // Box shape change (ln width/height per s): a car coming out from behind another, entering the frame or turning
  // changes shape; a car that only comes closer keeps it, so its size change is real motion.
  const fa = span ? lineFit(mh.map((e) => [sec(e[0]), e[1] - e[2]])) : null;
  t.aspectSlope = ok && fa ? fa.b : 0;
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
 * No GPS while we move: parked cars all close in at our speed (growth x distance), so our speed is the closing speed
 * most tracks agree on (ties: the faster, a car ahead of us closes slower than a parked one).
 * prev NaN = not measured yet. Port of MotionRules.imageEgoSpeed.
 */
export function imageEgoSpeed(prev, closings) {
  // Once measured, a track closing at under half our speed is a car ahead (braking moves the estimate step by step).
  const lo = Number.isNaN(prev) ? EGO_MIN_MS : Math.max(EGO_MIN_MS, prev * 0.5);
  const mode = (min) => {
    const c = closings.filter((v) => v >= min && v <= 40);
    let best = NaN, bestN = 0;
    for (const a of c) {
      const n = c.filter((b) => Math.abs(b - a) <= 0.2 * a + 1).length;
      if (n > bestN || (n === bestN && a > best)) { best = a; bestN = n; }
    }
    return [best, bestN];
  };
  let [best, bestN] = mode(lo);
  // Nothing near the old value any more (we slowed down a lot, or it was wrong): start again when three cars agree.
  if (Number.isNaN(best) && !Number.isNaN(prev)) { [best, bestN] = mode(EGO_MIN_MS); return bestN >= 3 ? best : prev; }
  // A first value or a jump to more than double needs two cars that agree: one alone may be a slower car ahead or noise.
  if (Number.isNaN(best) || (bestN < 2 && (Number.isNaN(prev) || best > prev * 2))) return prev;
  // More than double: the old value came from a car ahead (no parked car seen yet), take the new one at once.
  return Number.isNaN(prev) || best > prev * 2 ? best : prev * 0.7 + best * 0.3;
}
export const EGO_MIN_MS = 1; // slower closing is a car ahead of us, not a parked one

/** MOVING / STOPPED shows after KNOW_MS of history and changes only after the raw decision disagreed for SWITCH_MS (port of MotionRules). */
export const KNOW_MS = 400, SWITCH_MS = 700;
/** Box shape change (|ln(w/h)| per s) above which size changes are not taken as motion. */
export const ASPECT_MAX = 0.25;
/** Hand-held, MOVING shows only after a sure MOVING decision held this long (see VehicleTracker.motion). */
export const MOVING_HOLD_MS = 1000;
export const pendingSince = (shown, raw, since, now) => (raw === shown ? 0 : since === 0 ? now : since);
export const shouldSwitch = (since, now) => since !== 0 && now - since >= SWITCH_MS;

/** Own speed (m/s) above which a vehicle is MOVING; 1.5 m/s: a car crawling in a jam is MOVING. Port of MotionRules. */
export const movingThreshold = (wasMoving, egoMs) => Math.max(1.5, 0.35 * egoMs) * (wasMoving ? 0.7 : 1);
/**
 * MOVING / STOPPED from a vehicle's measured motion relative to the camera (m/s: closing in, sideways; std errors from
 * n detections) and `still`, the motion a still object shows ([closing, sideways]: our own speed seen from the camera,
 * also when the phone is turned away from the way we go; null = unknown). Port of MotionRules.decide.
 * sure: the vehicle's own speed is clear of the threshold by k std errors (k larger with few detections).
 */
export const WALK_MS = 3; // below: walking / crawling, see decideMotion
export function decideMotion(wasMoving, still, closingMs, closingSe, latMs, latSe, n, gps = true) {
  if (!still) return { moving: wasMoving, sure: false };
  // Walking pace without GPS our speed comes from the image and lags (we stop, it still says 2 m/s): a car showing
  // less motion than a parked one would may be parked while we stand. Only a clearly faster one is decided.
  if (!gps && Math.hypot(still[0], still[1]) < WALK_MS && Math.hypot(closingMs, latMs) < Math.hypot(still[0], still[1])) return { moving: wasMoving, sure: false };
  const k = 2 + 4 / Math.max(1, n - 2);
  // At walking speed parked cars are all around us (beside, behind, the phone turned): each shows our speed in a
  // different direction, only its size is the same. Faster, they are in a narrow cone ahead and the direction counts
  // too (a car ahead going twice our speed recedes as fast as a parked one closes in).
  const ss = Math.hypot(still[0], still[1]), thr = movingThreshold(wasMoving, ss);
  const own = ss < WALK_MS ? Math.abs(Math.hypot(closingMs, latMs) - ss) : Math.hypot(closingMs - still[0], latMs - still[1]);
  // Error floor: walking sway, perspective and boxes bumping into each other are not in the fit's std error.
  const margin = k * Math.hypot(closingSe, latSe) + 0.2 + 0.05 * Math.hypot(closingMs, latMs);
  // A measurement whose error is large next to itself (a car coming into view, boxes merging) decides nothing.
  const se = Math.hypot(closingSe, latSe);
  return { moving: own > thr, sure: n >= 6 && Math.abs(own - thr) >= margin && se <= 1 + 0.2 * Math.hypot(closingMs, latMs) };
}

/**
 * The motion a still object shows ([closing, sideways] m/s, null unknown) from clearly measured tracks' [closing,
 * sideways] samples: parked cars all share it. With GPS its size is our speed (cars driving with us do not count),
 * its direction the parked cars' (straight ahead until two agree); without GPS the size is imageEgoSpeed.
 * Port of MotionRules.stillMotion.
 */
export function stillMotion(prev, samples, gpsMs) {
  const speed = (v) => Math.hypot(v[0], v[1]);
  const prevSpeed = prev ? speed(prev) : NaN;
  const size = Number.isNaN(gpsMs) ? imageEgoSpeed(prevSpeed, samples.filter((v) => v[0] > 0).map(speed)) : gpsMs;
  if (Number.isNaN(size)) return prev;
  if (size < 0.5) return [0, 0];
  const pool = samples.filter((v) => v[0] > 0 && Math.abs(speed(v) - size) <= Math.max(1, 0.2 * size + 1));
  let dir;
  if (pool.length >= 2) {
    const c = pool.reduce((a, v) => a + v[0] / speed(v), 0), l = pool.reduce((a, v) => a + v[1] / speed(v), 0);
    dir = [c / Math.hypot(c, l), l / Math.hypot(c, l)];
  } else dir = prev && prevSpeed > 0 ? [prev[0] / prevSpeed, prev[1] / prevSpeed] : [1, 0];
  const next = [dir[0] * size, dir[1] * size];
  if (!prev || pool.length < 2) return next;
  return [prev[0] * 0.7 + next[0] * 0.3, prev[1] * 0.7 + next[1] * 0.3];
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
    // moving: shown (steadied); rawMoving: this frame's decision; motionKnown: KNOW_MS of history.
    this.rawMoving = false; this.motionKnown = false; this.motionSince = 0; this.born = 0; this.redecide = false;
    this.moving = false; this.distanceM = 0; this.speedMs = NaN; // speedMs: own speed from our GPS speed
    // distK = distance x size (set by the app; constant per car), motionInv = fitted 1/size now (tracker).
    this.distK = 0; this.motionInv = 0; this.motionSe = Infinity; this.motionN = 0; this.latSlope = 0; this.latSe = Infinity; this.aspectSlope = 0; this.surelyMovingSince = 0;
    this.bestScore = 0; this.bestAt = 0;
    this.danger = false; this.growth = 0; this.motionGrowth = 0;
    this.sizeHist = []; // [time, ln w, ln h] of the last GROWTH_WINDOW_MS: growth is their slope
    this.verifyHits = 0;
  }
  get area() { return R.w(this.box) * R.h(this.box); }
  /** Two hits, or one very confident detection. */
  /** Distance now for MOVING / STOPPED: the shown distanceM is smoothed and lags a car closing fast. */
  get motionDist() { return this.distK > 0 && this.motionInv > 0 ? this.distK * this.motionInv : this.distanceM; }
  get confirmed() { return this.hits >= 2 || this.conf >= 0.45; }
}

export class VehicleTracker {
  constructor({ maxMissed = 6, strictClass = false, posGain = 0.55, sizeGain = 0.3, displayTau = 70, maxDrawn = 8, clock = () => performance.now() } = {}) {
    Object.assign(this, { maxMissed, strictClass, posGain, sizeGain, displayTau, maxDrawn, clock });
    this.egoMoving = false; this.lastBasis = '';
    this.still = null; // [closing, sideways] m/s a still object shows (see stillMotion), null unknown
    this.camRate = 0; this.moveStill = null; // the estimate while moving (kept while we stand)
    this.egoSpeed = NaN; this.focalPx = 0; this.frameCx = 0; this.frameH = 0; // GPS: own speed m/s, focal (with zoom), frame center x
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
    // What a still object looks like from the camera: GPS, still background = nothing moves, else from parked cars.
    // Phone turned faster than the shake compensation follows: every still object slides sideways at the same angle
    // per second. With 3+ measured tracks their median angular rate is taken as the camera's (a crossing car is the odd
    // one out); used at walking pace / standing (a hand-held phone), see measure().
    const rates = [];
    for (const t of this.tracks) {
      const m = t.hits >= 6 ? this.measure(t, true) : null;
      if (m && m.latSe < Math.max(1, 0.3 * Math.abs(m.lat))) rates.push(m.lat / t.motionDist);
    }
    rates.sort((a, b) => a - b);
    this.camRate = rates.length >= 3 ? rates[rates.length >> 1] : 0;
    const samples = [];
    for (const t of this.tracks) {
      const m = t.hits >= 6 && t.motionDist >= 2 && t.motionDist <= 40 ? this.measure(t) : null;
      // Only clearly measured tracks (absolute: a noisy fast value must not pass as our speed).
      if (m && Math.hypot(m.closingSe, m.latSe) < 1) samples.push([m.closing, m.lat]);
    }
    // Moving: its own estimate (kept while we stand, for when we go on); the standstill [0, 0] must not leak into it:
    // with no estimate yet nothing is decided.
    if (!Number.isNaN(this.egoSpeed) || this.egoMoving) this.still = this.moveStill = stillMotion(this.moveStill, samples, this.egoSpeed);
    else this.still = [0, 0];
    // The decision basis changed (we started / stopped, GPS came / went, still motion measured or changed x1.5): the old labels were
    // made on the other basis, every track takes its next sure decision at once instead of waiting SWITCH_MS.
    const basis = `${this.egoMoving}${Number.isNaN(this.egoSpeed)}${this.still ? Math.round(Math.log(Math.hypot(...this.still)) / Math.log(1.5)) : '-'}`;
    if (basis !== this.lastBasis) { this.lastBasis = basis; for (const t of this.tracks) t.redecide = true; }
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
      t.conf = d.score; t.hits = 1; t.lastSeen = frameTime; t.born = frameTime;
      t.classId = d.classId; t.classVotes.set(d.classId, d.score);
      updateGrowth(t, d.box.r - d.box.l, d.box.b - d.box.t, frameTime, R.cx(d.box) - fx - this.frameCx, this.cut(d.box)); // the first detection counts too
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
    updateGrowth(t, dw, dh, frameTime, R.cx(d.box) - fx - this.frameCx, this.cut(d.box));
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
    this.motion(t, frameTime);
  }

  /** MOVING / STOPPED for one track after its detection (port of VehicleTracker.motion). */
  motion(t, frameTime) {
    const m = this.measure(t);
    let raw = t.rawMoving, sure = false;
    if (m) {
      // The vehicle's own speed: its motion minus the one a still object shows.
      ({ moving: raw, sure } = decideMotion(t.rawMoving, this.still, m.closing, m.closingSe, m.lat, m.latSe, t.motionN, !Number.isNaN(this.egoSpeed)));
      t.speedMs = Number.isNaN(this.egoSpeed) || !this.still ? NaN : Math.hypot(m.closing - this.still[0], m.lat - this.still[1]); // shown with GPS
      // Driving: beyond 40 m the box is too small to measure growth, no tag rather than a guess.
      if (this.egoMoving && t.motionDist > 40) sure = false;
      // Box changing shape: its size change is not motion (see updateGrowth): no label until it is measured again.
      if (Math.abs(t.aspectSlope) > ASPECT_MAX) { t.motionKnown = false; t.motionSince = 0; return; }
    } else if (!this.egoMoving && this.focalPx <= 0) {
      // No distance / focal yet: image motion relative to the box size, standing still only.
      const speed = Math.hypot(t.vx, t.vy) * 1000, ref = Math.max(R.w(t.state), 40);
      raw = t.rawMoving ? speed > ref * 0.07 : speed > ref * 0.15;
      sure = t.sizeHist.length >= 4;
      t.speedMs = NaN;
    }
    t.rawMoving = raw;
    // Hand-held (walking / standing): turning the phone and cars coming into view fake motion for up to ~1 s, a
    // moving car keeps moving. MOVING needs a sure decision that held MOVING_HOLD_MS; STOPPED shows at once.
    t.surelyMovingSince = sure && raw ? t.surelyMovingSince || frameTime : 0;
    const handHeld = !this.still || Math.hypot(this.still[0], this.still[1]) < WALK_MS;
    const movingOk = !raw || !handHeld || (t.surelyMovingSince > 0 && frameTime - t.surelyMovingSince >= MOVING_HOLD_MS);
    // Shown label: the first sure decision; then a change once the raw decision has disagreed for SWITCH_MS (a wrong
    // first label must be able to go away even when the measurement never gets sure enough).
    if (!t.motionKnown) {
      if (!sure || !movingOk) return;
      t.moving = raw;
      t.motionKnown = frameTime - t.born >= KNOW_MS;
    } else {
      t.motionSince = pendingSince(t.moving, raw, t.motionSince, frameTime);
      if (movingOk && ((t.redecide && sure) || shouldSwitch(t.motionSince, frameTime))) { t.moving = raw; t.motionSince = 0; t.redecide = false; }
    }
  }

  /** The box touches a frame edge (frameH 0: top / bottom not checked). */
  cut(b) {
    // The detector's box stops a few px short of the frame edge: 1.5% of the frame counts as touching it.
    const mx = Math.max(2, 0.03 * this.frameCx), my = Math.max(2, 0.015 * this.frameH);
    return b.l <= mx || b.r >= 2 * this.frameCx - mx || (this.frameH > 0 && (b.t <= my || b.b >= this.frameH - my));
  }

  /** Closing / sideways speed of a track in m/s with std errors, null without distance, focal or enough detections. */
  measure(t, raw = false) {
    if (this.focalPx <= 0 || t.motionN < 3 || t.motionInv <= 0 || t.motionDist <= 0.5) return null;
    const k = t.motionDist / t.motionInv / this.focalPx; // metres per (px/size)
    const handHeld = !this.still || Math.hypot(this.still[0], this.still[1]) < WALK_MS;
    const turn = raw || !handHeld ? 0 : this.camRate * t.motionDist; // the camera's turn seen at this distance
    return { closing: t.motionGrowth * t.motionDist, closingSe: t.motionSe * t.motionDist, lat: t.latSlope * k - turn, latSe: t.latSe * k };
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
