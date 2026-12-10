// Confirmed plates, on this device only (localStorage), like Android's PlateLogger: time, plate, video offset while
// recording and a small photo. The same plate is not written again within REPEAT_MS; rows older than KEEP_MS are
// dropped on every read and write, so nothing is kept 24 h.
const KEY = 'plates', REPEAT_MS = 60e3, MAX = 150;
export const KEEP_MS = 23 * 3600e3;

function load() {
  try { return JSON.parse(localStorage.getItem(KEY) || '[]'); } catch { return []; }
}
function store(rows) {
  try { localStorage.setItem(KEY, JSON.stringify(rows)); return; } catch { /* quota: keep the text, drop the photos */ }
  try { localStorage.setItem(KEY, JSON.stringify(rows.map((r) => ({ ...r, img: '' })))); } catch { /* storage off */ }
}

/** Rows newest first: {t: epoch ms, p: plate, v: video offset ms or null, img: JPEG data URL or ''}. */
export function recentPlates(nowMs = Date.now()) {
  return load().filter((r) => nowMs - r.t < KEEP_MS);
}

/** thumb: a canvas with the vehicle (or null). */
export function logPlate(plate, thumb, recOffsetMs = null, nowMs = Date.now()) {
  const rows = recentPlates(nowMs);
  if (rows.some((r) => r.p === plate && nowMs - r.t < REPEAT_MS)) return false;
  let img = '';
  try { if (thumb) img = thumb.toDataURL('image/jpeg', 0.7); } catch { /* no photo */ }
  rows.unshift({ t: nowMs, p: plate, v: recOffsetMs, img });
  store(rows.slice(0, MAX));
  console.log(`PLATELOG ${plate}`);
  return true;
}

export function clearPlates() { localStorage.removeItem(KEY); }

/** Same columns as Android's plakalar.csv (UTF-8 with BOM for Excel). */
export function platesCsv(rows = recentPlates()) {
  const p2 = (n) => String(n).padStart(2, '0');
  const time = (ms) => { const d = new Date(ms); return `${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())} ${p2(d.getHours())}:${p2(d.getMinutes())}:${p2(d.getSeconds())}`; };
  const off = (ms) => (ms == null ? '' : `${p2(Math.floor(ms / 60000))}:${p2(Math.floor(ms / 1000) % 60)}`);
  return '﻿zaman;plaka;video_suresi\n' + rows.slice().reverse().map((r) => `${time(r.t)};${r.p};${off(r.v)}\n`).join('');
}
