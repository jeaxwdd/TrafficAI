// node web/test.mjs — checks plate parsing and tracking logic.
import assert from 'node:assert/strict';
import { parsePlate, bestPlate } from './plate.js';
import { VehicleTracker } from './tracker.js';

// Shared plate cases (Android PlateRulesTest.kt reads the same file).
import { readFileSync } from 'node:fs';
for (const line of readFileSync(new URL('../testdata/plate_cases.tsv', import.meta.url), 'utf8').split(/\r?\n/)) {
  if (!line.trim() || line.startsWith('#')) continue;
  const [kind, input, want] = line.split('\t');
  const got = kind === 'parse' ? parsePlate(input) : bestPlate(new Map(input.split(',').map((kv) => { const [k, v] = kv.split('='); return [k, +v]; })));
  assert.equal(got, want === '-' ? null : want, line);
}
assert.equal(bestPlate(new Map([['34ABC123', 2], ['34ABC128', 1], ['06A1234', 1]])), '34ABC123'); // a near read supports it

// Tracking: a box moving right at constant speed keeps the same id, positive velocity, moving.
let now = 0;
const tr = new VehicleTracker({ posGain: 0.9, sizeGain: 0.45, displayTau: 40, clock: () => now });
let id = null;
for (let i = 0; i < 20; i++) {
  now = i * 66;
  const x = 100 + i * 12;
  const out = tr.update([{ box: { l: x, t: 300, r: x + 160, b: 400 }, score: 0.8, classId: 2 }], now);
  assert.equal(out.length, 1);
  id ??= out[0].id;
  assert.equal(out[0].id, id);
  tr.advance(66);
}
const t = tr.snapshot()[0];
assert.ok(t.vx > 0.1, `vx=${t.vx}`);
assert.ok(t.moving);
// A duplicate box on the same vehicle collapses into one track.
assert.equal(tr.update([
  { box: { l: 400, t: 300, r: 560, b: 400 }, score: 0.8, classId: 2 },
  { box: { l: 405, t: 302, r: 560, b: 400 }, score: 0.5, classId: 2 },
], now + 66).length, 1);
console.log('ok');

// CameraShake: a texture shifted by (+3, -2) px is measured as such.
{
  const { CameraShake } = await import('./tracker.js');
  const img = (ox, oy) => {
    const w = 72, h = 128, data = new Uint8ClampedArray(w * h * 4);
    for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
      const v = 128 + 60 * Math.sin((x - ox) * 0.37) + 50 * Math.cos((y - oy) * 0.23) + 20 * Math.sin((x - ox) * (y - oy) * 0.01);
      data.fill(v, (y * w + x) * 4, (y * w + x) * 4 + 3);
    }
    return { data, width: w, height: h };
  };
  const cs = new CameraShake();
  cs.update(img(0, 0));
  const [dx, dy] = cs.update(img(3, -2));
  assert.ok(Math.abs(dx - 3) < 0.5 && Math.abs(dy + 2) < 0.5, `shake ${dx},${dy}`);
}
// Tracker: the box follows a camera shift at once; a late detection is compensated with the cam at grab time.
{
  const { VehicleTracker } = await import('./tracker.js');
  let t = 0;
  const tr = new VehicleTracker({ clock: () => t });
  const box = { l: 100, t: 100, r: 200, b: 180 };
  tr.update([{ box, score: 0.9, classId: 2 }], 0);
  const cam = tr.cam();
  tr.shift(30, 0); // camera moved while the detection was running
  t = 66; tr.update([{ box, score: 0.9, classId: 2 }], 0 + 33, cam); // same place in the grabbed frame
  const k = tr.tracks[0];
  assert.equal(tr.tracks.length, 1);
  assert.ok(Math.abs(k.box.l - 130) < 1, `box ${k.box.l}`);
  assert.ok(Math.abs(k.vx) < 1e-6, `no fake velocity ${k.vx}`);
}
console.log('shake ok');

// Growth (collision warning): a still car whose box jumps like in the real video must stay under the 0.6 threshold,
// a car approaching at TTC 1 s (size x e^t) must pass it.
{
  const { VehicleTracker } = await import('./tracker.js');
  const run = (sizeAt) => {
    let t = 0, maxG = 0;
    const tr = new VehicleTracker({ clock: () => t });
    for (let i = 0; i < 30; i++) {
      t = i * 140; // ~7 Hz detection
      const s = sizeAt(i, t / 1000);
      tr.update([{ box: { l: 300 - s, t: 300 - s * 0.6, r: 300 + s, b: 300 + s * 0.6 }, score: 0.9, classId: 2 }], t);
      if (i >= 5) maxG = Math.max(maxG, tr.tracks[0].growth);
    }
    return maxG;
  };
  // Real box heights of a parked car from the 9 December video (71, 96, 92, 74, 82, 79, 84 px).
  const jumps = [71, 96, 92, 74, 82, 79, 84].map((h) => h / 82 - 1);
  const still = run((i) => 60 * (1 + jumps[i % jumps.length]));
  const approach = run((i, sec) => 40 * Math.exp(sec));
  assert.ok(still < 0.6, `still car growth ${still}`);
  assert.ok(approach > 0.8, `approaching car growth ${approach}`);
  console.log(`growth ok (still max ${still.toFixed(2)}, approach ${approach.toFixed(2)})`);
}
