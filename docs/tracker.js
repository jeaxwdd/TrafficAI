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

export class Track {
  constructor(id) {
    this.id = id;
    this.box = R.of(0, 0, 0, 0); // drawn on screen, approaches the prediction smoothly
    this.state = R.of(0, 0, 0, 0); // filter state
    this.vx = 0; this.vy = 0; // px/ms
    this.missed = 0; this.hits = 0; this.lastSeen = 0; this.conf = 0;
    this.classId = 2; this.classVotes = new Map();
    this.plate = null; this.plateVotes = new Map(); this.plateAttempts = 0; this.lastPlateAt = 0;
    this.colorName = null; this.colorVotes = new Map();
    this.thumb = null; this.thumbScore = 0;
    this.moving = false; this.distanceM = 0;
    this.bestScore = 0; this.bestAt = 0;
    this.danger = false; this.growth = 0;
    this.detH = 0; this.detW = 0; this.detAt = 0;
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
    this.tracks = [];
    this.nextId = 1;
  }

  snapshot() {
    return this.tracks.filter((t) => t.confirmed && t.missed <= 2).sort((a, b) => b.area - a.area).slice(0, this.maxDrawn);
  }

  predict(t, at) {
    const out = R.copy(t.state);
    const dt = clampN(at - t.lastSeen, 0, COAST_MS + LEAD_MS);
    const dx = clampN(t.vx * dt, -R.w(t.state) * MAX_EXTRAP, R.w(t.state) * MAX_EXTRAP);
    const dy = clampN(t.vy * dt, -R.h(t.state) * MAX_EXTRAP, R.h(t.state) * MAX_EXTRAP);
    out.l += dx; out.r += dx; out.t += dy; out.b += dy;
    return out;
  }

  /** dets: [{box:{l,t,r,b}, score, classId}]; frameTime: time of the detection frame. */
  update(detections, frameTime) {
    const dets = this.dedupe(detections);
    for (const t of this.tracks) t.missed++;
    const pairs = [];
    this.tracks.forEach((tr, ti) => {
      const pred = this.predict(tr, frameTime);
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
      this.correct(this.tracks[ti], dets[di], frameTime);
    }
    dets.forEach((d, i) => {
      if (usedD[i]) return;
      const t = new Track(this.nextId++);
      t.state = R.copy(d.box); t.box = R.copy(d.box);
      t.conf = d.score; t.hits = 1; t.lastSeen = frameTime;
      t.classId = d.classId; t.classVotes.set(d.classId, d.score);
      this.tracks.push(t);
    });
    // Unmatched track: velocity decays.
    for (let i = 0; i < usedT.length; i++) if (!usedT[i]) { this.tracks[i].vx *= 0.4; this.tracks[i].vy *= 0.4; }
    this.mergeDuplicates();
    this.tracks = this.tracks.filter((t) => t.missed <= this.maxMissed);
    return this.tracks.filter((t) => t.missed === 0);
  }

  correct(t, d, frameTime) {
    const dtMs = Math.max(1, frameTime - t.lastSeen);
    const pred = this.predict(t, frameTime);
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
    const gdt = frameTime - t.detAt;
    if (t.detH > 1 && t.detW > 1 && gdt >= 1 && gdt <= 600) {
      // A close vehicle is cut at the edge: the size growing more is used.
      const ratio = Math.max(dh / t.detH, dw / t.detW);
      const g = ((ratio - 1) * 1000) / Math.max(33, gdt);
      const k = gdt / (gdt + 300); // ~0.3 s EMA
      t.growth = t.growth * (1 - k) + clampN(g, -3, 3) * k;
    }
    t.detH = dh; t.detW = dw; t.detAt = frameTime;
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
    if (this.egoMoving) {
      // While we move: a vehicle moving with us stays in place, a parked vehicle grows fast.
      t.moving = t.moving ? t.growth < 0.35 : t.growth < 0.2;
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
