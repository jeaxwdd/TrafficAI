// node web/test.mjs — checks plate parsing and tracking logic.
import assert from 'node:assert/strict';
import { parsePlate, bestPlate } from './plate.js';
import { VehicleTracker } from './tracker.js';

// Android SELFTEST parse samples.
assert.equal(parsePlate('TR 34 ABC 123'), '34ABC123');
assert.equal(parsePlate('06 A 1234'), '06A1234');
assert.equal(parsePlate('35AB4O7'), '35AB407'); // O -> 0
assert.equal(parsePlate('34-XY-123'), null); // X/Y? X is not allowed
assert.equal(parsePlate('99 AB 123'), null); // province code > 81
assert.equal(parsePlate('TR34KL5678'), '34KL5678');
assert.equal(parsePlate('3S AB 123'), '35AB123'); // first two characters are digits

assert.equal(bestPlate(new Map([['34ABC123', 1]])), null); // a single read is not shown
assert.equal(bestPlate(new Map([['34ABC123', 2]])), '34ABC123');
assert.equal(bestPlate(new Map([['34ABC123', 1], ['34ABC128', 1]])), null); // 1 + 0.5 < 2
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
