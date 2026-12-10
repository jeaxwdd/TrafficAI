// Port of util/Country.kt: offline country lookup and per-country settings.
// countries.json: Natural Earth 1:50m borders (public domain), made by tools/make_countries.py.
// Only the country code is kept, never the position.

const MPH = new Set(['US', 'GB', 'LR', 'PR', 'VI', 'GU', 'AS', 'MP', 'IM', 'JE', 'GG']);
export const mph = (code) => MPH.has(code);
export const trPlates = (code) => code == null || code === 'TR';
export const langFor = (code) => (code == null || code === 'TR' ? 'tr' : 'en');

function inRing(r, x, y) {
  let c = false;
  for (let i = 0, j = r.length - 2; i < r.length; j = i, i += 2) {
    const xi = r[i], yi = r[i + 1], xj = r[j], yj = r[j + 1];
    if ((yi > y) !== (yj > y) && x < ((xj - xi) * (y - yi)) / (yj - yi) + xi) c = !c;
  }
  return c;
}

/** Country code at (lat, lon) or null at sea; just off a coast/border: nearest border point within ~30 km. */
export function findCountry(map, lat, lon) {
  const x = lon * 100, y = lat * 100;
  for (const code in map) {
    let inside = false;
    for (const r of map[code]) if (inRing(r, x, y)) inside = !inside;
    if (inside) return code;
  }
  const k = Math.cos((lat * Math.PI) / 180);
  let best = null, bestD = 30 * 30;
  for (const code in map) for (const r of map[code]) for (let i = 0; i < r.length; i += 2) {
    const dx = (r[i] - x) * k, dy = r[i + 1] - y, d = dx * dx + dy * dy;
    if (d < bestD) { bestD = d; best = code; }
  }
  return best;
}
