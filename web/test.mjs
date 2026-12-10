// node web/test.mjs — checks plate parsing and tracking logic.
import assert from 'node:assert/strict';
import { parsePlate, bestPlate } from './plate.js';
import { findCountry, mph, trPlates, langFor } from './country.js';
import { R, VehicleTracker, decideMotion, stillMotion, movingThreshold, imageEgoSpeed, pendingSince, shouldSwitch, speedNow, gpsAccel, deadReckon, inLane, headwayClose } from './tracker.js';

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

// MOVING / STOPPED rule (same cases as MotionRulesTest.kt): our speed (camera looking ahead), a car's closing and
// sideways speed (m/s).
{
  const m = (was, ego, closing, lat = 0) => decideMotion(was, [ego, 0], closing, 0.2, lat, 0.2, 10).moving;
  const sure = (was, ego, closing, lat, se, n) => decideMotion(was, Number.isNaN(ego) ? null : [ego, 0], closing, se, lat, se, n).sure;
  assert.equal(m(false, 15, 15), false, 'parked ahead');
  assert.equal(m(false, 15, 18), false, 'parked, distance off by 20%');
  assert.equal(m(false, 15, 0), true, 'driving with us');
  assert.equal(m(false, 15, 8), true, 'slower car ahead');
  assert.equal(m(false, 15, 25), true, 'oncoming');
  assert.equal(m(false, 15, 15, 8), true, 'crossing');
  assert.equal(m(true, 15, 11), true, 'hysteresis keeps MOVING');
  assert.equal(m(false, 1.4, 1.4), false, 'walking past a parked car');
  assert.equal(m(false, 0, 0), false, 'standing still, parked car');
  assert.equal(m(false, 0, -6), true, 'standing still, car driving away');
  assert.equal(m(false, 0, 0, 1), false, 'standing still, box drifting 1 m/s sideways');
  assert.equal(sure(false, NaN, 0, 8, 0.3, 10), false, 'still motion unknown: never sure');
  assert.equal(decideMotion(false, [1.07, -0.9], 1.1, 0.2, -0.85, 0.2, 10).moving, false, 'phone turned 40 deg while walking: parked car');
  assert.equal(decideMotion(false, [1.4, 0], -1.4, 0.2, 0, 0.2, 10).moving, false, 'walking: parked car beside / behind recedes');
  assert.equal(decideMotion(false, [1.4, 0], 0.3, 0.2, 1.35, 0.2, 10).moving, false, 'walking: parked car at the side passes sideways');
  assert.equal(decideMotion(false, [1.4, 0], 1, 0.2, 8, 0.2, 10).moving, true, 'walking: car crossing at 8 m/s');
  assert.equal(decideMotion(false, [1.4, 0], -7, 0.2, 0, 0.2, 10).moving, true, 'walking: car driving away');
  assert.equal(decideMotion(false, [2.2, 0], 0.1, 0.2, 0.1, 0.2, 20, false).sure, false, 'walking, no GPS: a car showing less than parked motion is not decided (we may have stopped)');
  const v = (a, b, msg) => assert.ok(Math.hypot(a[0] - b[0], a[1] - b[1]) < 0.3, `${msg}: ${a}`);
  v(stillMotion(null, [[15, 0], [14.8, 0.5], [0, 0]], 15), [15, 0.25], 'GPS: parked cars give the direction, traffic with us does not count');
  v(stillMotion(null, [[1.07, -0.9], [1.1, -0.88]], 1.4), [1.08, -0.89], 'GPS walking, phone turned: direction from parked cars');
  v(stillMotion(null, [], 15), [15, 0], 'GPS, no parked car yet: straight ahead');
  v(stillMotion(null, [[3, 0], [3, 0]], 0.2), [0, 0], 'GPS standing still');
  v(stillMotion(null, [[12, 0], [12.2, 0.3], [0.5, 0]], NaN), [12.1, 0.15], 'no GPS: parked cars agree');
  assert.equal(stillMotion(null, [[25, 0]], NaN), null, 'no GPS: one car alone is not a measurement');
  assert.equal(movingThreshold(false, 20), 7, 'threshold 0.35 x our speed');
  assert.equal(sure(false, 20, 14, 0, 0.4, 10), false, 'own 6 vs 7: too close to call');
  assert.equal(sure(false, 20, 18, 0, 0.4, 10), true, 'own 2 vs 7: clearly STOPPED');
  assert.equal(sure(false, 20, 18, 0, 0.4, 5), false, 'five detections are never sure');
  assert.ok(Number.isNaN(imageEgoSpeed(NaN, [25])), 'image ego: one car alone is not a measurement');
  assert.equal(imageEgoSpeed(NaN, [12, 12, 24]), 12, 'image ego: two parked cars outvote an oncoming one');
  assert.equal(imageEgoSpeed(NaN, [25, 25.5, 5, 5.5]), 25.5, 'image ego: tie goes to the faster (car ahead closes slower)');
  assert.equal(imageEgoSpeed(20, [1.5, 1.4, 1.6]), 1.6, 'image ego: a wrong high value is dropped once three cars agree lower');
  assert.equal(imageEgoSpeed(1.4, [9]), 1.4, 'image ego: one noisy fast car does not make us fast');
  assert.equal(imageEgoSpeed(20, [5, 5.2]), 20, 'image ego: two slow cars (traffic ahead) do not reset it');
  assert.ok(Number.isNaN(imageEgoSpeed(NaN, [0.5, 0.8])), 'image ego: only cars ahead, not measured');
  assert.ok(Math.abs(imageEgoSpeed(10, [20]) - 13) < 0.01, 'image ego smoothed');
  assert.equal(imageEgoSpeed(30, [2]), 30, 'image ego: a slower car ahead does not pull it down');
  assert.equal(imageEgoSpeed(2, [30, 29.5]), 30, 'image ego: two parked cars after a car ahead are taken at once');
  assert.equal(m(false, imageEgoSpeed(NaN, [2, 2.1, 0.3]), 2), false, 'crawling 2 m/s: parked car closing at 2 is STOPPED');
  assert.equal(pendingSince(true, false, 0, 5000), 5000, 'pending starts');
  assert.equal(pendingSince(true, false, 5000, 5400), 5000, 'pending keeps start');
  assert.equal(pendingSince(true, true, 5000, 5400), 0, 'pending clears');
  assert.equal(shouldSwitch(5000, 5300), false, 'blip does not switch');
  assert.equal(shouldSwitch(5000, 6000), true, 'held disagreement switches');
  const near = (a, b, msg) => assert.ok(Math.abs(a - b) < 0.01, `${msg}: ${a}`);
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
  assert.ok(mph('US') && !mph('TR') && trPlates(null) && !trPlates('DE') && langFor('DE') === 'de' && langFor('US') === 'en' && langFor('MX') === 'es' && langFor('TR') === 'tr');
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

// MOVING / STOPPED end to end, GPS on and off: synthetic cars seen by a 1000 px focal camera at 10 Hz for 4 s.
// After the label is known it must be right on every frame (S = STOPPED, M = MOVING); no tag beyond 40 m while driving.
{
  const scene = ({ ego, gps, cars, jitter = 0 }) => {
    let now = 0, seed = 7;
    const rnd = () => (seed = (seed * 16807) % 2147483647) / 2147483647 - 0.5; // seeded: box size / position jitter
    const tr = new VehicleTracker({ clock: () => now });
    tr.focalPx = 1000; tr.frameCx = 640; tr.egoMoving = ego > 0; tr.egoSpeed = gps ? ego : NaN;
    const out = cars.map(() => '');
    for (let i = 0; i <= 40; i++) {
      now = i * 100;
      const dets = cars.map((c, k) => {
        const z = c.z + (c.vz - ego) * now / 1000, x = c.x + c.vx * now / 1000, cx = 640 + 1000 * x / z + rnd() * 6 * Math.sign(jitter);
        const j = 1 + rnd() * jitter;
        return { k, z, box: { l: cx - 900 * j / z, t: 360 - 500 * j / z, r: cx + 900 * j / z, b: 360 + 1000 * j / z }, score: 0.9, classId: 2 };
      }).filter((d) => d.z > 4);
      tr.update(dets, now);
      for (const t of tr.tracks) {
        t.car ??= dets.reduce((a, d) => (Math.abs(d.box.l - t.state.l) < Math.abs(a.box.l - t.state.l) ? d : a)).k;
        const d = dets.find((e) => e.k === t.car);
        if (!d) continue;
        // As the app: distance from the box, smoothed for display; distK makes the motion distance lag-free.
        const bh = R.h(t.state), dm = 1500 / bh;
        t.distanceM = t.distanceM <= 0.5 ? dm : t.distanceM * 0.8 + dm * 0.2;
        t.distK = dm * bh;
        if (t.motionKnown) out[t.car] += t.moving ? 'M' : 'S';
      }
    }
    return out;
  };
  const parked = (z, x) => ({ z, x, vz: 0, vx: 0 });
  const cases = [
    ['stopped: parked / crossing / leaving', 0, [parked(15, -3), { z: 20, x: -6, vz: 0, vx: 8 }, { z: 12, x: 2, vz: 6, vx: 0 }], 'SMM'],
    ['driving 12: parked L / parked R / same speed ahead / oncoming', 12, [parked(45, -3), parked(40, 3.5), { z: 15, x: 0, vz: 12, vx: 0 }, { z: 60, x: -6, vz: -12, vx: 0 }], 'SSMM'],
    ['crawling 2: car ahead / parked x2', 2, [{ z: 8, x: 0, vz: 2, vx: 0 }, parked(20, 3.5), parked(26, -3.5)], 'MSS'],
    ['highway 30: slower ahead / overtaking / parked shoulder x2', 30, [{ z: 25, x: 0, vz: 28, vx: 0 }, { z: 15, x: -3.5, vz: 33, vx: 0 }, parked(58, 4), parked(50, -6)], 'MMSS'],
  ];
  // GPS on must also hold with box jitter like the real detector (±10% box size, ±3 px position): no wrong tag.
  for (const [gps, jitter] of [[true, 0], [false, 0], [true, 0.2]]) {
    for (const [name, ego, cars, want] of cases) {
      const got = scene({ ego, gps, cars, jitter });
      got.forEach((labels, k) => {
        // With jitter a far car may stay without a tag (too close to call), never with a wrong one.
        // Without GPS at walking / crawling pace a car slower than a parked one stays untagged (our image speed lags).
        const mayMiss = jitter || (!gps && ego > 0 && ego < 3 && cars[k].vz > 0);
        if (!mayMiss) assert.ok(labels.length > 0, `${name} (gps ${gps} jitter ${jitter}) car ${k}: no label`);
        assert.equal(labels, want[k].repeat(labels.length), `${name} (gps ${gps} jitter ${jitter}) car ${k}`);
      });
    }
  }
  console.log('moving / stopped scenes ok');
}
