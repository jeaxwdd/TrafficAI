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

/** Country from the location (ISO code); null = unknown (Turkish rules). */
let plateCountry = null;
export const setPlateCountry = (c) => { plateCountry = c; };

/** Outside Turkey: 4-10 letters/digits with at least one of each; the 2-read vote filters misreads. */
export function parseGeneric(raw) {
  const s = raw.toUpperCase().replace(/[^A-Z0-9]/g, '');
  if (s.length < 4 || s.length > 10 || !/[0-9]/.test(s) || !/[A-Z]/.test(s)) return null;
  return s;
}

/** Valid plate from raw text (TR format in Turkey, the country's formats in Europe); null otherwise. */
export function parsePlate(raw, country = plateCountry) {
  if (country == null || country === 'TR') return parseTr(raw);
  return FORMATS[country] ? parseFormat(raw, country) : parseGeneric(raw);
}

/**
 * Port of PlateRules.FORMATS: current plate formats per European country (letters/digits only).
 * L = letter, D = digit, X = either, [..] = one of these letters; {n} / {n,m} / ? = how many.
 */
export const FORMATS = {
  DE: ['L{2,5}D{1,4}[EH]?'],
  AT: ['L{1,2}D{1,5}L{1,3}', 'L{2,7}D{1,3}', 'L{2}D{4,5}'],
  CH: ['L{2}D{1,6}'],
  LI: ['L{2}D{1,5}'],
  FR: ['L{2}D{3}L{2}', 'D{1,4}L{1,3}D{2}'],
  IT: ['L{2}D{3}L{2}'],
  SM: ['LD{4}', 'L{2}D{3}'],
  ES: ['D{4}[BCDFGHJKLMNPRSTVWXYZ]{3}'],
  PT: ['L{2}D{2}L{2}', 'D{2}L{2}D{2}', 'D{4}L{2}', 'L{2}D{4}'],
  NL: ['L{2}D{4}', 'D{4}L{2}', 'D{2}L{2}D{2}', 'L{2}D{2}L{2}', 'L{4}D{2}', 'D{2}L{4}',
    'D{2}L{3}D', 'DL{3}D{2}', 'L{2}D{3}L', 'LD{3}L{2}', 'L{3}D{2}L', 'DL{2}D{3}', 'D{3}L{2}D'],
  BE: ['DL{3}D{3}', '[O]L{3}D{3}', 'L{3}D{3}'],
  LU: ['L{2}D{4}'],
  GB: ['L{2}D{2}L{3}', 'LD{1,3}L{3}', 'L{3}D{1,3}L', 'L{3}D{1,4}'],
  IE: ['D{2,3}L{1,2}D{1,6}'],
  DK: ['L{2}D{5}'],
  NO: ['L{2}D{4,5}'],
  SE: ['L{3}D{2}X'],
  FI: ['L{2,3}D{1,3}'],
  IS: ['L{2}XD{2}'],
  PL: ['L{2,3}X{4,5}'],
  CZ: ['DLXD{4}'],
  SK: ['L{2}D{3}L{2}'],
  HU: ['L{3}D{3}', 'L{4}D{3}', 'L{2}D{4}'],
  SI: ['L{2}X{4,5}'],
  HR: ['L{2}D{3,4}L{1,2}'],
  RO: ['L{1,2}D{2,3}L{3}'],
  BG: ['L{1,2}D{4}L{1,2}'],
  GR: ['L{3}D{4}'],
  CY: ['L{3}D{3}'],
  MT: ['L{3}D{3}'],
  EE: ['D{3}L{3}'],
  LV: ['L{2}D{1,4}'],
  LT: ['L{3}D{3}'],
  RS: ['L{2}D{3,5}L{2}'],
  BA: ['LD{2}LD{3}'],
  ME: ['L{4}D{3}'],
  MK: ['L{2}D{4}L{2}'],
  AL: ['L{2}D{3}L{2}'],
  XK: ['D{5}L{2}'],
  MD: ['L{3}D{3}'],
  UA: ['L{2}D{4}L{2}'],
  BY: ['D{4}L{2}D'],
};

/** Country letters on the blue EU strip: OCR sometimes reads them in front of the plate. */
const BAND = { DE: 'D', AT: 'A', CH: 'CH', FR: 'F', IT: 'I', ES: 'E', PT: 'P', NL: 'NL', BE: 'B', LU: 'L', GB: 'UK',
  IE: 'IRL', DK: 'DK', NO: 'N', SE: 'S', FI: 'FIN', PL: 'PL', CZ: 'CZ', SK: 'SK', HU: 'H', SI: 'SLO', HR: 'HR', RO: 'RO',
  BG: 'BG', GR: 'GR', CY: 'CY', MT: 'M', EE: 'EST', LV: 'LV', LT: 'LT', RS: 'SRB', BA: 'BIH', ME: 'MNE', MK: 'NMK',
  AL: 'AL', MD: 'MD', UA: 'UA', BY: 'BY', IS: 'IS', XK: 'RKS' };

const compiled = new Map();
function compile(p) {
  if (compiled.has(p)) return compiled.get(p);
  const out = [];
  for (let i = 0; i < p.length;) {
    let kind, set = null;
    if (p[i] === '[') { const e = p.indexOf(']', i); set = p.slice(i + 1, e); kind = 'L'; i = e + 1; } else kind = p[i++];
    let min = 1, max = 1;
    if (p[i] === '?') { min = 0; i++; } else if (p[i] === '{') {
      const e = p.indexOf('}', i), parts = p.slice(i + 1, e).split(',');
      min = +parts[0]; max = +(parts[1] ?? parts[0]); i = e + 1;
    }
    out.push({ kind, set, min, max });
  }
  compiled.set(p, out);
  return out;
}
const accepts = (tok, c) => tok.kind === 'D' ? isDigit(c) : tok.kind === 'L' ? isLetter(c) && (!tok.set || tok.set.includes(c)) : isDigit(c) || isLetter(c);

/** Best match to a format, fixing letter/digit mix-ups where the format says which belongs (cost 1 each). */
function match(s, toks) {
  const rec = (i, t) => {
    if (t === toks.length) return i === s.length ? ['', 0] : null;
    const tok = toks[t];
    let best = null, sb = '', cost = 0;
    for (let k = 0; ; k++) {
      if (k >= tok.min) {
        const r = rec(i + k, t + 1);
        if (r && (!best || cost + r[1] < best[1])) best = [sb + r[0], cost + r[1]];
      }
      if (k === tok.max || i + k >= s.length) break;
      const ch = s[i + k];
      let fixed = accepts(tok, ch) ? ch : tok.kind === 'D' ? TO_DIGIT[ch] : tok.kind === 'L' ? TO_LETTER[ch] : undefined;
      if (fixed === undefined || !accepts(tok, fixed)) break;
      if (fixed !== ch) cost++;
      sb += fixed;
    }
    return best;
  };
  return rec(0, 0);
}

/** The plate in one of the country's formats: no fix under 6 characters, 1 from 6, 2 from 8. */
export function parseFormat(raw, country) {
  const formats = FORMATS[country];
  if (!formats) return parseGeneric(raw);
  const s = raw.toUpperCase().replace(/[^A-Z0-9]/g, '');
  if (s.length < 4) return null;
  const cands = [s];
  const b = BAND[country];
  if (b && s.startsWith(b) && s.length - b.length >= 4) cands.push(s.slice(b.length));
  let best = null;
  for (const c of cands) {
    for (const f of formats) {
      const m = match(c, compile(f));
      if (!m || m[1] > (m[0].length >= 8 ? 2 : m[0].length >= 6 ? 1 : 0)) continue; // more fixes made random text fit
      if (!/[0-9]/.test(m[0]) || !/[A-Z]/.test(m[0])) continue;
      if (!best || m[1] < best[1]) best = m;
    }
    if (best && best[1] === 0) break; // exact fit without dropping the strip letters wins
  }
  return best ? best[0] : null;
}

function parseTr(raw) {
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
