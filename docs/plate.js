// Port of PlateOcr.kt + MainActivity.bestPlate: TR plate pattern validation and voting.

const TO_DIGIT = { O: '0', Q: '0', D: '0', U: '0', I: '1', L: '1', Z: '2', S: '5', B: '8', G: '6', T: '7' };
const TO_LETTER = { 0: 'O', 1: 'I', 2: 'Z', 5: 'S', 8: 'B', 6: 'G' };
const isDigit = (c) => c >= '0' && c <= '9';
const isLetter = (c) => c >= 'A' && c <= 'Z';

function valid(p) {
  const city = +p.slice(0, 2);
  if (!(city >= 1 && city <= 81)) return false;
  let letters = '';
  for (const c of p.slice(2)) { if (!isLetter(c)) break; letters += c; }
  const digits = p.length - 2 - letters.length;
  if (/[QWX]/.test(letters)) return false;
  switch (letters.length) {
    case 1: return digits === 4;
    case 2: return digits === 3 || digits === 4;
    case 3: return digits === 2 || digits === 3;
    default: return false;
  }
}

/** Positions where OCR mixes up letters/digits: the first two and everything after the last letter are digits. */
function fixConfusions(s) {
  const ch = s.split('');
  for (let i = 0; i < Math.min(2, ch.length); i++) ch[i] = TO_DIGIT[ch[i]] ?? ch[i];
  let firstDigitAfter = -1;
  for (let i = 2; i < ch.length; i++) {
    if (isDigit(ch[i]) && i > 2) { firstDigitAfter = i; break; }
    ch[i] = TO_LETTER[ch[i]] ?? ch[i];
  }
  if (firstDigitAfter > 0) for (let i = firstDigitAfter; i < ch.length; i++) ch[i] = TO_DIGIT[ch[i]] ?? ch[i];
  return ch.join('');
}

/** Valid TR plate from raw text; null otherwise. */
export function parsePlate(raw) {
  let s = raw.toUpperCase().replace(/[^A-Z0-9]/g, '');
  // The "TR" on the blue strip sometimes sticks to the start of the plate.
  if (s.startsWith('TR')) s = s.slice(2);
  if (s.length < 5) return null;
  // Whole match only: a plate-looking substring inside other text is a false positive.
  for (const cand of [s, fixConfusions(s)]) if (/^\d{2}[A-Z]{1,3}\d{2,4}$/.test(cand) && valid(cand)) return cand;
  return null;
}

const CONFUSIONS = new Set(['0O', '1I', '1L', '5S', '8B', '2Z', '6G']);
/** Reads that differ by one OCR-confusable character support each other with half a vote; at least 2 consistent reads are needed. */
export function bestPlate(votes) {
  const near = (a, b) => {
    if (a.length !== b.length) return false;
    const d = [...a].map((c, i) => [c, b[i]]).filter(([x, y]) => x !== y);
    return d.length === 1 && (CONFUSIONS.has(d[0].join('')) || CONFUSIONS.has(d[0][1] + d[0][0]));
  };
  let best = null, bestS = -1, bestV = -1;
  for (const [k, v] of votes) {
    let s = v;
    for (const [k2, v2] of votes) if (near(k2, k)) s += 0.5 * v2;
    if (s > bestS || (s === bestS && v > bestV)) { best = k; bestS = s; bestV = v; }
  }
  return bestS >= 2 ? best : null;
}
