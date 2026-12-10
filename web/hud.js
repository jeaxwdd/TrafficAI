// Port of HudRenderer.kt: shared HUD for preview and video. Coordinates are frame pixels.
import { t } from './i18n.js';
import { R } from './tracker.js';

const WHITE = '#fff';
const DIM = 'rgba(255,255,255,0.70)';
const RED = '#ff3b30';
const GREEN = '#34c759';
const PANEL = 'rgba(0,0,0,0.70)';
const PANEL_SOFT = 'rgba(0,0,0,0.55)';
const MONO = 'ui-monospace, Menlo, Consolas, monospace';
// Vehicle labels: Chakra Petch (web/fonts, OFL), same look as Android.
const LABEL_FONT = '"Chakra Petch", ui-monospace, monospace';
const CYAN = '#40f0ff', AMBER = '#ffb628', ID_COL = 'rgba(64,240,255,0.86)', DIST_COL = 'rgba(180,220,230,0.86)';

const p2 = (n) => String(n).padStart(2, '0');
function clockText() {
  const d = new Date();
  return `${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())}  ${p2(d.getHours())}:${p2(d.getMinutes())}:${p2(d.getSeconds())}.${String(d.getMilliseconds()).padStart(2, '0')}`;
}

/** Readable label text size for a given box width (Framing.labelTextSize). */
const labelTextSize = (boxW, d) => Math.min(13 * d, Math.max(8.5 * d, boxW * 0.062));

export class HudRenderer {
  /**
   * ctx: 2D context; d: density (Android dp counterpart).
   * opts: { tracks, objects, stats, recording, elapsedMs, map, showHost }
   */
  draw(ctx, w, h, d, { tracks = [], objects = [], stats, recording, elapsedMs = 0, map = (r) => r, showHost = true }) {
    this.c = ctx; this.d = d;
    this.bottomInset = 116 * d; // top of the bottom control strip
    ctx.save();
    ctx.lineCap = 'butt';
    this.topBar(w, h, stats, recording);
    this.mph = !!stats.mph;
    this.speed(w, h, stats.gpsKmh ?? -1, !!stats.gpsEstimated);
    for (const o of objects) this.object(w, h, o, map);
    this.placed = [];
    for (const tr of [...tracks].sort((a, b) => b.area - a.area)) this.track(w, h, tr, map);
    if (stats.fcwWarning) this.warning(w, h, t('hud_fcw_warning'));
    else if (stats.pedWarning) this.warning(w, h, t('hud_ped_warning'));
    else if (stats.animalWarning) this.warning(w, h, t('hud_animal_warning'));
    else if (stats.headwayWarning) this.warning(w, h, t('hud_headway_warning', stats.headwayS));
    if (showHost) {
      this.hostPanel(w, h, stats);
      this.recentReads(w, h, tracks);
    }
    this.bottomLine(w, h, stats, elapsedMs);
    ctx.restore();
  }

  label(size, weight) { this.c.font = `${weight} ${size.toFixed(1)}px ${LABEL_FONT}`; }
  font(size, bold = false) { this.c.font = `${bold ? 'bold ' : ''}${size.toFixed(1)}px ${MONO}`; }
  text(s, x, y, color, align = 'left') { const c = this.c; c.fillStyle = color; c.textAlign = align; c.fillText(s, x, y); }
  shadow(on) {
    const c = this.c;
    c.shadowColor = on ? 'rgba(0,0,0,0.8)' : 'transparent';
    c.shadowBlur = on ? 3 * this.d : 0;
    c.shadowOffsetY = on ? this.d : 0;
  }
  rect(l, tp, r, b, color) { this.c.fillStyle = color; this.c.fillRect(l, tp, r - l, b - tp); }
  line(x1, y1, x2, y2) { const c = this.c; c.moveTo(x1, y1); c.lineTo(x2, y2); }

  topBar(w, h, s, recording) {
    const L = Math.max(w, h);
    if (w > h) {
      // In landscape: transparent background, white text with a shadow.
      const y1 = h * 0.065, y2 = y1 + L * 0.0135;
      this.shadow(true);
      this.font(L * 0.0105, true);
      this.text(t('hud_unit'), w * 0.018, y1, WHITE);
      this.text(t(recording ? 'hud_rec_live' : 'hud_rec_idle'), w * 0.982, y1, recording ? RED : WHITE, 'right');
      this.font(L * 0.0085);
      this.text(clockText(), w * 0.018, y2, WHITE);
      this.text(t('hud_counts', s.vehicles, s.moving, s.plates), w * 0.982, y2, WHITE, 'right');
      this.shadow(false);
      return;
    }
    const barH = h * 0.072;
    this.rect(0, 0, w, barH, PANEL);
    this.rect(0, barH - 1.2 * this.d, w, barH, RED);
    this.font(h * 0.0165, true);
    this.text(t('hud_unit'), w * 0.022, barH * 0.44, WHITE);
    this.text(t(recording ? 'hud_rec_live' : 'hud_rec_idle'), w * 0.978, barH * 0.44, recording ? RED : DIM, 'right');
    this.font(h * 0.0122);
    this.text(clockText(), w * 0.022, barH * 0.8, DIM);
    this.text(t('hud_counts', s.vehicles, s.moving, s.plates), w * 0.978, barH * 0.8, DIM, 'right');
  }

  /** GPS speed at the top left, under the top bar (also burned into the video). */
  speedText(kmh) { return Math.round(this.mph ? kmh / 1.609344 : kmh); }
  unit() { return t(this.mph ? 'hud_mph' : 'hud_kmh'); }

  speed(w, h, kmh, estimated = false) {
    if (kmh < 0) return;
    const L = Math.max(w, h);
    const top = w > h ? h * 0.065 + L * 0.0135 + L * 0.012 : h * 0.072 + L * 0.008;
    const x = w * 0.022;
    this.shadow(true);
    if (Number.isNaN(kmh)) {
      this.font(L * 0.012, true);
      this.text(t('hud_gps_wait'), x, top + L * 0.014, DIM);
    } else {
      // Tunnel: estimated speed, dimmed with "~" and a "no GPS" note under it.
      const num = (estimated ? '~' : '') + this.speedText(kmh);
      this.font(L * 0.034, true);
      this.text(num, x, top + L * 0.03, estimated ? DIM : WHITE);
      const nx = x + this.c.measureText(num).width + L * 0.006;
      this.font(L * 0.011);
      this.text(this.unit(), nx, top + L * 0.03, DIM);
      if (estimated) this.text(t('hud_gps_lost'), x, top + L * 0.046, DIM);
    }
    this.shadow(false);
  }

  corners(b, len, color, width) {
    const c = this.c;
    c.strokeStyle = color; c.lineWidth = width;
    c.beginPath();
    this.line(b.l, b.t, b.l + len, b.t); this.line(b.l, b.t, b.l, b.t + len);
    this.line(b.r, b.t, b.r - len, b.t); this.line(b.r, b.t, b.r, b.t + len);
    this.line(b.l, b.b, b.l + len, b.b); this.line(b.l, b.b, b.l, b.b - len);
    this.line(b.r, b.b, b.r - len, b.b); this.line(b.r, b.b, b.r, b.b - len);
    c.stroke();
  }

  track(w, h, tr, map) {
    const d = this.d, c = this.c;
    // A very close vehicle's box is clipped to the visible area.
    const b = R.copy(map(tr.box));
    const m = 3 * d;
    const topLimit = w > h ? m : h * 0.075;
    if (!R.intersect(b, m, topLimit, w - m, h - m)) return;
    const bw = R.w(b), bh = R.h(b);
    if (bw < 10 * d || bh < 10 * d) return;
    this.corners(b, Math.min(bw, bh) * 0.2, tr.danger ? RED : WHITE, 2 * d);

    // The label is INSIDE the box, top left, without a background: #id (cyan), plate (white, glowing), distance.
    const s = labelTextSize(bw, d) * 0.98, small = s * 0.82, gap = s * 0.55, pad = 4 * d;
    const parts = [[`#${String(tr.id).padStart(3, '0')}`, small, 600, ID_COL]];
    if (tr.plate) parts.push([tr.plate, s, 700, WHITE]);
    if (tr.distanceM > 0.5) parts.push([`~${Math.trunc(tr.distanceM)}m`, small, 600, DIST_COL]);
    const width = (ps) => ps.reduce((a, [txt, px, wt]) => { this.label(px, wt); return a + c.measureText(txt).width; }, 0) + gap * (ps.length - 1);
    while (parts.length > 1 && width(parts) > bw - pad * 2) parts.pop();
    const tw = width(parts);
    if (tw > bw - pad * 2 || bh < s * 2.5) return;
    const lx = b.l + pad, ly = b.t + pad + s;
    const r = R.of(lx, ly - s, lx + tw, ly + 2 * d);
    if (this.placed.some((p) => p.l < r.r && r.l < p.r && p.t < r.b && r.t < p.b)) return;
    this.placed.push(r);
    c.textAlign = 'left'; c.shadowOffsetX = 0; c.shadowOffsetY = 0;
    let x = lx;
    for (const [txt, px, wt, col] of parts) {
      this.label(px, wt);
      const plate = txt === tr.plate;
      c.shadowColor = plate ? 'rgba(64,240,255,0.6)' : 'rgba(0,0,0,0.7)';
      c.shadowBlur = (plate ? 6 : 3) * d;
      c.fillStyle = col;
      c.fillText(txt, x, ly);
      x += c.measureText(txt).width + gap;
    }
    // 2nd line: MOVING (cyan) / STOPPED (amber) tag with a clipped corner; none until the track has enough history.
    if (tr.motionKnown && bh > s * 4.2) {
      const ts = s * 0.78, col = tr.moving ? CYAN : AMBER;
      let state = t(tr.moving ? 'hud_moving' : 'hud_stopped');
      // GPS: its own speed, rounded to 5 km/h (the distance estimate is only ~±25%).
      if (tr.moving && tr.speedMs >= 0) state += `  ~${Math.round(this.speedText(tr.speedMs * 3.6) / 5) * 5} ${this.unit()}`;
      this.label(ts, 600);
      const y = ly + ts * 0.45, th = ts * 1.35, tp = ts * 0.45, dot = ts * 0.3, cut = ts * 0.35;
      const tw2 = tp + dot * 2 + ts * 0.4 + c.measureText(state).width + tp;
      c.beginPath();
      c.moveTo(lx + cut, y); c.lineTo(lx + tw2, y); c.lineTo(lx + tw2, y + th - cut);
      c.lineTo(lx + tw2 - cut, y + th); c.lineTo(lx, y + th); c.lineTo(lx, y + cut); c.closePath();
      c.shadowBlur = 0;
      c.fillStyle = 'rgba(6,12,18,0.6)'; c.fill();
      c.shadowColor = col; c.shadowBlur = 5 * d;
      c.strokeStyle = col; c.lineWidth = Math.max(1, ts * 0.08); c.stroke();
      const dx = lx + tp + dot, dy = y + th / 2;
      c.beginPath(); c.arc(dx, dy, dot, 0, Math.PI * 2); c.fillStyle = col; c.fill();
      c.shadowBlur = 2 * d;
      c.textBaseline = 'middle';
      c.fillText(state, dx + dot + ts * 0.4, dy);
      c.textBaseline = 'alphabetic';
      r.b = y + th;
    }
    c.shadowColor = 'transparent'; c.shadowBlur = 0;
  }

  /** Non-vehicle objects: no text, thinner marks. */
  object(w, h, o, map) {
    const d = this.d, c = this.c;
    const b = R.copy(map(o.box));
    if (!R.intersect(b, 2, 2, w - 2, h - 2)) return;
    const bw = R.w(b), bh = R.h(b);
    if (bw < 4 * d || bh < 4 * d) return;
    const len = Math.min(bw, bh) * 0.25;
    const cx = (b.l + b.r) / 2, cy = (b.t + b.b) / 2;
    switch (o.classId) {
      case 0: { // pedestrian: thin corners + down arrow above the head
        const col = o.danger ? RED : 'rgba(255,255,255,0.9)';
        this.corners(b, Math.min(bw, bh) * 0.22, col, (o.danger ? 2 : 1.2) * d);
        const s = Math.min(7 * d, Math.max(3 * d, bw * 0.16));
        const ty = b.t - 3 * d;
        c.beginPath(); c.moveTo(cx - s, ty - s * 1.2); c.lineTo(cx + s, ty - s * 1.2); c.lineTo(cx, ty); c.closePath();
        c.fillStyle = col; c.fill();
        break;
      }
      case 16: // animal: thin ellipse
        c.strokeStyle = o.danger ? RED : 'rgba(255,255,255,0.9)';
        c.lineWidth = (o.danger ? 2 : 1.3) * d;
        c.beginPath(); c.ellipse(cx, cy, bw / 2, bh / 2, 0, 0, Math.PI * 2); c.stroke();
        break;
      case 1: case 3: { // motorcycle/bicycle (+rider): thin corners, red line at the bottom
        this.corners(b, len * 0.7, 'rgba(255,255,255,0.85)', 1.4 * d);
        const q = bw * 0.25;
        this.rect(b.l + q, b.b - d, b.r - q, b.b + d, RED);
        break;
      }
      case 11: { // STOP sign: only if it passed the color check
        if (o.colorName !== 'STOP') return;
        const rr = Math.max(bw, bh) * 0.62;
        c.beginPath();
        for (let k = 0; k < 8; k++) {
          const a = ((22.5 + 45 * k) * Math.PI) / 180;
          const x = cx + rr * Math.cos(a), y = cy + rr * Math.sin(a);
          k ? c.lineTo(x, y) : c.moveTo(x, y);
        }
        c.closePath();
        c.strokeStyle = RED; c.lineWidth = 1.8 * d; c.stroke();
        break;
      }
      case 9: { // traffic light: only when a lit lamp is found
        if (!o.colorName) return;
        c.strokeStyle = WHITE; c.lineWidth = 1.2 * d;
        c.beginPath(); roundRect(c, b.l, b.t, bw, bh, 3 * d); c.stroke();
        const lc = { RED, YELLOW: '#ffcc00', GREEN }[o.colorName] ?? 'rgba(255,255,255,0.6)';
        const dotR = Math.min(6 * d, Math.max(2.5 * d, Math.min(bw, bh) * 0.22));
        const x = b.r + dotR + 3 * d, y = b.t + dotR;
        c.beginPath(); c.arc(x, y, dotR, 0, Math.PI * 2);
        c.fillStyle = lc; c.fill();
        c.strokeStyle = WHITE; c.lineWidth = d; c.stroke();
        break;
      }
    }
  }

  /** Blinking red warning banner in the middle of the screen. */
  warning(w, h, text) {
    if (Math.floor(Date.now() / 350) % 2 === 1) return;
    const d = this.d, c = this.c;
    const L = Math.max(w, h);
    const size = L * 0.016;
    this.font(size, true);
    const tw = c.measureText(text).width;
    const bh = size * 2;
    const top = w > h ? h * 0.14 : h * 0.1;
    c.fillStyle = 'rgba(255,59,48,0.85)';
    c.beginPath(); roundRect(c, w / 2 - tw / 2 - 14 * d, top, tw + 28 * d, bh, 4 * d); c.fill();
    this.text(text, w / 2, top + bh * 0.68, WHITE, 'center');
  }

  hostPanel(w, h, s) {
    const d = this.d, c = this.c;
    const L = Math.max(w, h);
    const pw = Math.min(w, h) * 0.3, ph = L * 0.062;
    const px = w * 0.022, py = h - ph - this.bottomInset;
    this.rect(px, py, px + pw, py + ph, PANEL_SOFT);
    c.strokeStyle = 'rgba(255,255,255,0.4)'; c.lineWidth = d;
    c.strokeRect(px, py, pw, ph);
    this.font(L * 0.0105, true);
    this.text(t('hud_host_vehicle'), px + 5 * d, py + ph * 0.38, WHITE);
    this.font(L * 0.0105);
    this.text(t('hud_match_conf', s.hostConf), px + 5 * d, py + ph * 0.78, DIM);
    const barW = pw - 10 * d;
    this.rect(px + 5 * d, py + ph * 0.86, px + 5 * d + barW, py + ph * 0.92, 'rgba(255,255,255,0.2)');
    this.rect(px + 5 * d, py + ph * 0.86, px + 5 * d + barW * Math.min(1, Math.max(0, s.hostConf)), py + ph * 0.92, RED);
  }

  recentReads(w, h, tracks) {
    const withThumb = tracks.filter((tr) => tr.thumb).slice(-4);
    if (!withThumb.length) return;
    const d = this.d, c = this.c;
    const L = Math.max(w, h);
    const cell = Math.min(w, h) * 0.115, gap = 4 * d;
    const totalW = 2 * cell + gap, totalH = 2 * cell * 0.62 + gap;
    const ox = w - totalW - w * 0.022;
    const oy = h - L * 0.062 - this.bottomInset - totalH - 6 * d;
    this.font(L * 0.0095);
    this.text(t('hud_recent_reads'), ox, oy - 3 * d, DIM);
    withThumb.forEach((tr, i) => {
      const x = ox + (i % 2) * (cell + gap), y = oy + Math.floor(i / 2) * (cell * 0.62 + gap);
      this.rect(x, y, x + cell, y + cell * 0.62, PANEL_SOFT);
      c.drawImage(tr.thumb, x, y, cell, cell * 0.62);
      c.strokeStyle = 'rgba(255,255,255,0.33)'; c.lineWidth = d;
      c.strokeRect(x, y, cell, cell * 0.62);
    });
  }

  bottomLine(w, h, s, elapsedMs) {
    const y = h * 0.985;
    this.font(Math.max(w, h) * 0.0098);
    this.shadow(true);
    this.text(t('hud_bottom', s.vehicles, s.moving, s.plates, s.capacity, s.fps, s.zoom), w * 0.022, y, DIM);
    const secs = Math.floor(elapsedMs / 1000), frames = Math.floor((elapsedMs % 1000) / 33);
    this.text(`PRL // ${p2(Math.floor(secs / 60))}:${p2(secs % 60)}:${p2(frames)}`, w * 0.978, y, DIM, 'right');
    this.shadow(false);
  }
}

function roundRect(c, x, y, w, h, r) {
  if (c.roundRect) { c.roundRect(x, y, w, h, r); return; }
  c.moveTo(x + r, y); c.arcTo(x + w, y, x + w, y + h, r); c.arcTo(x + w, y + h, x, y + h, r);
  c.arcTo(x, y + h, x, y, r); c.arcTo(x, y, x + w, y, r); c.closePath();
}

/** Framing.capacity: how many vehicles fit readably in a portrait 9:16 frame. */
export function capacity(width, height) {
  if (width <= 0 || height <= 0) return 1;
  const w = Math.min(width, height), h = Math.max(width, height);
  const boxW = w * 0.44, boxH = boxW / 1.55;
  const cellH = (boxH + boxH * 0.34) * 1.14;
  const cols = Math.max(1, Math.trunc(w / (boxW * 1.14)));
  const rows = Math.max(1, Math.trunc(h / cellH));
  return Math.min(12, Math.max(1, cols * rows));
}
