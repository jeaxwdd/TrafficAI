// node web/test.mjs — checks plate parsing and tracking logic.
import assert from 'node:assert/strict';
import { parsePlate, bestPlate } from './plate.js';
import { findCountry, mph, trPlates, langFor } from './country.js';
import { VehicleTracker, movingByGps, imageEgoSpeed, ownSpeed, speedNow, gpsAccel, deadReckon, inLane, headwayClose } from './tracker.js';

// Shared plate cases (Android PlateRulesTest.kt reads the same file).
import { readFileSync } from 'node:fs';
for (const line of readFileSync(new URL('../testdata/plate_cases.tsv', import.meta.url), 'utf8').split(/\r?\n/)) {
  if (!line.trim() || line.startsWith('#')) continue;
  const [kind, input, want] = line.split('\t');
  const got = kind === 'parse' ? parsePlate(input, 'TR') : kind === 'parseG' ? parsePlate(input, 'US') : kind.startsWith('parse.') ? parsePlate(input, kind.slice(6)) : bestPlate(new Map(input.split(',').map((kv) => { const [k, v] = kv.split('='); return [k, +v]; })));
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

// GPS MOVING / STOPPED (same cases as MotionRulesTest.kt; focal 1000 px).
{
  const m = (was, ego, g, dist, vx = 0, off = 0) => movingByGps(was, ego, g, dist, vx, off, 1000);
  assert.equal(m(false, 15, 0.75, 20), false, 'parked ahead');
  assert.equal(m(false, 15, 0.75, 24), false, 'parked, distance off by 20%');
  assert.equal(m(false, 15, 0, 20), true, 'driving with us');
  assert.equal(m(false, 15, 0.4, 20), true, 'slower car ahead');
  assert.equal(m(false, 15, 15 / 30, 30), false, 'parked 30 m');
  assert.equal(m(false, 15, 25 / 30, 30), true, 'oncoming');
  assert.equal(m(false, 15, 0.75, 20, 0.225, 300), false, 'parked at the curb');
  assert.equal(m(false, 15, 0.75, 20, 0.4, 0), true, 'crossing');
  assert.equal(m(true, 15, 0.55, 20), true, 'hysteresis keeps MOVING');
  assert.ok(Math.abs(imageEgoSpeed(3, 5) - 3.4) < 0.01, 'image ego follows closing');
  assert.ok(Math.abs(imageEgoSpeed(3, 0) - 3) < 0.01, 'image ego floor');
  assert.equal(m(false, 4, 0.7 / 9, 9), true, 'slightly slower car, no GPS');
  assert.equal(m(false, 4, 4 / 9, 9), false, 'parked car, no GPS');
  const near = (a, b, msg) => assert.ok(Math.abs(a - b) < 0.01, `${msg}: ${a}`);
  near(ownSpeed(15, 0, 20, 0, 0, 1000), 15, 'speed of a car with us');
  near(ownSpeed(15, 0.75, 20, 0.225, 300, 1000), 0, 'speed of a parked car');
  near(ownSpeed(15, 25 / 30, 30, 0, 0, 1000), 10, 'speed of an oncoming car');
  near(speedNow(10, 2, 1), 12, 'fix age made up for');
  near(speedNow(10, 2, 5), 13, 'age capped');
  near(speedNow(0.3, 0, 0.5), 0, 'standing still is 0');
  near(speedNow(2, -8, 1), 0, 'never negative');
  near(gpsAccel(0, 10, 12, 1), 1, 'accel smoothed');
  near(gpsAccel(1, 10, 20, 5), 0, 'accel reset after a gap');
  console.log('gps motion rules ok');
}

// Country lookup (same cases as CountryTest.kt) and per-country settings.
{
  const map = JSON.parse(readFileSync(new URL('./countries.json', import.meta.url), 'utf8'));
  for (const line of readFileSync(new URL('../testdata/country_cases.tsv', import.meta.url), 'utf8').split(/\r?\n/)) {
    if (!line.trim() || line.startsWith('#')) continue;
    const [lat, lon, want] = line.split('\t');
    assert.equal(findCountry(map, +lat, +lon), want === '-' ? null : want, line);
  }
  assert.ok(mph('US') && !mph('TR') && trPlates(null) && !trPlates('DE') && langFor('DE') === 'en' && langFor('TR') === 'tr');
  console.log('country ok');
}

// Tunnel and following distance (same cases as MotionRulesTest.kt).
{
  const near = (a, b, msg) => assert.ok(Math.abs(a - b) < 0.01, `${msg}: ${a}`);
  near(deadReckon(20, true, 1), 20, 'tunnel holds speed');
  near(deadReckon(20, false, 3), 20 * Math.exp(-1), 'tunnel speed falls when stopped');
  assert.equal(inLane(30, 20, 1000), true);
  assert.equal(inLane(175, 20, 1000), false);
  assert.equal(headwayClose(false, 20, 30), true);
  assert.equal(headwayClose(false, 20, 45), false);
  assert.equal(headwayClose(true, 20, 45), true);
  assert.equal(headwayClose(false, 5, 3), false);
  console.log('tunnel / headway ok');
}
