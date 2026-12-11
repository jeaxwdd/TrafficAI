// Port of MainActivity.kt (iPhone Safari / PWA). Everything runs on the device; no image goes to a server.
import { VehicleTracker, R, CameraShake, EGO_STOP, EGO_GO, speedNow, gpsAccel, deadReckon, inLane, headwayClose } from './tracker.js';
import { findCountry, mph, langFor } from './country.js';
import { HudRenderer, capacity } from './hud.js';
import { parsePlate, bestPlate, setPlateCountry, FORMATS } from './plate.js';
import { t, setLang, setAutoLang, getLang, LANGS } from './i18n.js';
import { logPlate, recentPlates, platesCsv } from './platelog.js';

// The HUD canvas uses the label font only once it is loaded (a canvas does not trigger the download itself).
document.fonts?.load('600 16px "Chakra Petch"');
document.fonts?.load('700 16px "Chakra Petch"');

const $ = (id) => document.getElementById(id);
const now = () => performance.now();
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));

const params = new URLSearchParams(location.search);
/** Test: ?gps=<m/s> pretends the GPS reports this speed (with ?src= videos). */
const TEST_GPS = params.has('gps') ? +params.get('gps') : NaN;
/** Test: ?gpscut=<s> -> the test GPS is lost after that many seconds (tunnel). */
const TEST_GPS_CUT = +(params.get('gpscut') || 0) * 1000;
// GPS speed is on by default (location is required anyway); the GPS button turns it off.
let gpsOn = localStorage.getItem('gps') !== '0', gpsWatch = null, gpsSpeed = NaN, gpsAt = 0, gpsAcc = 0, lastFix = null, gpsMoving = false; // gpsAt: fix time (epoch ms)
const UA = navigator.userAgent;
/**
 * iPhone/iPad (every iOS browser is WebKit) and desktop Safari: multithreaded WASM
 * (SharedArrayBuffer) can crash the tab on iOS; single thread, no isolation.
 */
const SAFARI = /iP(hone|ad|od)/.test(UA) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1) ||
  (/Safari\//.test(UA) && !/Chrome|Chromium|Android|Edg\//.test(UA));
const IOS = /iP(hone|ad|od)/.test(UA) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
/** Test: a video file instead of the camera (?src=sample.mp4), the counterpart of Android selftestvid. */
const TEST_SRC = params.get('src');
/** Test: how the phone is held (?orient=90 or -90, like window.orientation), with a sideways test video. */
const TEST_ORIENT = params.get('orient');
const MAX_REC_MS = 10 * 60 * 1000; // web recordings live in memory until they stop
const DET_LONG = 448; // long side of the detection input (dynamic model, multiple of 32)
const VEHICLE = new Set([2, 5, 7]);
const DET_CLASSES = [0, 1, 2, 3, 5, 7, 9, 11, 15, 16, 17, 18, 19];
const ENRICH_BUDGET_MS = 1200;
const EGO_G = 32, EGO_ON = 3.0, EGO_OFF = 2.2;
/** iPhone main camera (~26 mm equivalent): focal length / sensor width. */
const FOCAL_RATIO = 0.75;

// ---------- UI ----------
const stage = $('stage'), video = $('cam'), hudCanvas = $('hud'), hctx = hudCanvas.getContext('2d');
const btn = { rec: $('rec'), stop: $('stop'), save: $('save'), lang: $('lang'), zout: $('zout'), zin: $('zin'), toggle: $('toggle'), quality: $('quality'), gps: $('gps'), cc: $('cc'), plates: $('plates') };
const statusEl = $('status');

const hud = new HudRenderer();
// Keep up with fast vehicles: trust the measurement more, the box approaches the prediction faster.
const tracker = new VehicleTracker({ posGain: 0.9, sizeGain: 0.45, displayTau: 40 });
// Pedestrians/motorcycles/lights: separate tracking per class.
const objTracker = new VehicleTracker({ strictClass: true, posGain: 0.95, sizeGain: 0.8, displayTau: 30, maxDrawn: 24 });

let stats = { vehicles: 0, moving: 0, plates: 0, fps: 0, capacity: 1, hostConf: 0, zoom: 1, pedWarning: false, fcwWarning: false, animalWarning: false };
let frameW = 0, frameH = 0;
let recording = false, recStarting = false, recordStart = 0, saveAfterStop = false;
let controlsHidden = false;
let fpsEma = 0, detFpsEma = 0, lastDetAt = 0, frameCount = 0;
let camReady = false;

/** iOS share icon (square with an up arrow), shown in the Add to Home Screen steps. */
const SHARE_ICON = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3v12M8 7l4-4 4 4"/><path d="M6 11H5v10h14V11h-1"/></svg>';

function applyTexts() {
  btn.rec.textContent = t('btn_rec'); btn.rec.ariaLabel = t('a11y_record_start');
  btn.stop.textContent = t('btn_stop'); btn.stop.ariaLabel = t('a11y_record_stop');
  btn.save.textContent = t('btn_save'); btn.save.ariaLabel = t('a11y_save_video');
  btn.lang.textContent = getLang().toUpperCase(); btn.lang.ariaLabel = t('a11y_language');
  $('langTitle').textContent = t('lang_title');
  $('langClose').textContent = t('about_close');
  btn.zout.ariaLabel = t('a11y_zoom_out'); btn.zin.ariaLabel = t('a11y_zoom_in');
  btn.quality.ariaLabel = t('a11y_quality');
  btn.gps.ariaLabel = t(gpsOn ? 'a11y_gps_on' : 'a11y_gps_off');
  btn.toggle.ariaLabel = t(controlsHidden ? 'a11y_show_controls' : 'a11y_hide_controls');
  $('hintTitle').textContent = t('install_title');
  $('hintSub').textContent = t('install_sub');
  $('hintSteps').innerHTML = t('install_steps').replace('{share}', SHARE_ICON);
  $('hintInstall').textContent = t('install_btn');
  $('aboutText').textContent = t('about_text');
  $('aboutSource').textContent = `${t('about_source')} · github.com/jeaxwdd/TrafficAI`;
  $('aboutLicenses').textContent = t('about_licenses');
  $('aboutClose').textContent = t('about_close');
  $('ccTitle').textContent = t('cc_title');
  $('ccNote').textContent = t('cc_note');
  $('ccClose').textContent = t('about_close');
  btn.plates.textContent = t('btn_plates'); btn.plates.ariaLabel = t('a11y_plates');
  $('plTitle').textContent = t('plates_title');
  $('plCsv').textContent = t('plates_csv');
  $('plClose').textContent = t('about_close');
  btn.cc.ariaLabel = t('a11y_country', country || '--');
}

let toastTimer = 0;
function toast(msg) {
  const el = $('toast');
  el.textContent = msg;
  el.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.remove('show'), 2300);
}
function setStatus(text, onTap) {
  statusEl.textContent = text || '';
  statusEl.style.display = text ? '' : 'none';
  statusEl.classList.toggle('tap', !!onTap);
  statusEl.onclick = onTap || null;
}
function setRecordingUi(rec) {
  btn.rec.disabled = rec; btn.stop.disabled = !rec; btn.quality.disabled = rec;
  btn.rec.classList.toggle('pulse', rec);
}
function setSaveReady(on) { btn.save.disabled = !on; }

// ---------- Models (workers) ----------
class ModelWorker {
  constructor(threads) {
    this.threads = threads;
    this.w = new Worker(new URL('./detector-worker.js', import.meta.url), { type: 'module' });
    this.seq = 0;
    this.pending = new Map();
    this.w.onmessage = (e) => {
      const p = this.pending.get(e.data.id);
      if (!p) return;
      this.pending.delete(e.data.id);
      e.data.error ? p.rej(new Error(e.data.error)) : p.res(e.data);
    };
    this.w.onerror = (e) => {
      for (const p of this.pending.values()) p.rej(new Error(e.message || 'worker'));
      this.pending.clear();
    };
  }
  call(msg, transfer = []) {
    const id = ++this.seq;
    return new Promise((res, rej) => { this.pending.set(id, { res, rej }); this.w.postMessage({ ...msg, id }, transfer); });
  }
  load(key, model) { return this.call({ type: 'init', key, model, threads: this.threads }, [model.buffer]); }
  async detect(key, lb, opts) {
    const r = await this.call({ type: 'run', key, ...lb, ...opts }, [lb.buf]);
    return r.dets;
  }
}

/** Vehicle detection in its own worker; plate detector + OCR in a second worker (so detection never waits). */
let vehicleDet = null, plateWorker = null;

/**
 * Draws the source region into the input size with grey padding (letterbox). rect: input in the
 * frame's aspect ratio (256x448 in portrait), otherwise an L x L square.
 */
function letterbox(src, sx, sy, sw, sh, L, rect, ctx) {
  const shortSide = clamp(Math.trunc((L * Math.min(sw, sh)) / Math.max(sw, sh) + 31) >> 5 << 5, 32, L);
  const w = !rect ? L : sw >= sh ? L : shortSide;
  const h = !rect ? L : sw >= sh ? shortSide : L;
  const c = ctx.canvas;
  if (c.width !== w || c.height !== h) { c.width = w; c.height = h; }
  const scale = Math.min(w / sw, h / sh);
  const nw = Math.max(1, Math.trunc(sw * scale)), nh = Math.max(1, Math.trunc(sh * scale));
  const padX = (w - nw) / 2, padY = (h - nh) / 2;
  ctx.fillStyle = 'rgb(114,114,114)';
  ctx.fillRect(0, 0, w, h);
  // The whole frame straight from the video: a big canvas-to-canvas downscale is slow in WebKit.
  // Elsewhere the frame grab() already made is used (no second video read, the same frame for sure).
  if (src === video && SAFARI) drawUpright(ctx, padX, padY, nw, nh);
  else ctx.drawImage(src === video ? frameCanvas : src, sx, sy, sw, sh, padX, padY, nw, nh);
  return { buf: ctx.getImageData(0, 0, w, h).data.buffer, w, h, scale, padX, padY };
}

const ctx2d = (c, read = false) => c.getContext('2d', read ? { willReadFrequently: true } : undefined);
const newCanvas = (w = 1, h = 1) => Object.assign(document.createElement('canvas'), { width: w, height: h });
const frameCanvas = newCanvas(), fctx = ctx2d(frameCanvas, true);
const detCtx = ctx2d(newCanvas(), true);
const plateCtx = ctx2d(newCanvas(), true);
const enrichCanvas = newCanvas(), ectx = ctx2d(enrichCanvas, true);
const ocrCanvas = newCanvas(), octx = ctx2d(ocrCanvas, true);

// ---------- Camera ----------
let stream = null, track = null, caps = {};
let zoomRaw = 1, zoomBase = 1, zoomQuietUntil = 0;
const prefs = JSON.parse(localStorage.getItem('camera') || '{}');
const QUALS = [
  { k: 'UHD', label: '4K', w: 3840, h: 2160 },
  { k: 'FHD', label: '1080p', w: 1920, h: 1080 },
  { k: 'HD', label: '720p', w: 1280, h: 720 },
  { k: 'SD', label: '480p', w: 640, h: 480 },
];
const zoomShown = () => zoomRaw / zoomBase;

function stopCamera() {
  stream?.getTracks().forEach((tr) => tr.stop());
  stream = null; track = null; camReady = false;
}

let camGen = 0;
async function startCamera() {
  stopCamera();
  // A newer start (e.g. the 'ended' handler) supersedes this one; stop quietly after each await.
  const gen = ++camGen;
  if (TEST_SRC) {
    video.srcObject = null;
    video.src = TEST_SRC;
    video.loop = true;
    await video.play();
    camReady = true;
    return;
  }
  const q = QUALS.find((x) => x.k === (prefs.quality || 'FHD')) || QUALS[1];
  // Like Android: 60 fps is tried by default; if unsupported, the camera gives the closest.
  const fps = prefs.fps || 60;
  const s = await navigator.mediaDevices.getUserMedia({
    audio: false,
    video: { facingMode: { ideal: 'environment' }, width: { ideal: q.w }, height: { ideal: q.h }, frameRate: { ideal: fps } },
  });
  if (gen !== camGen) { s.getTracks().forEach((tr) => tr.stop()); return; }
  stream = s;
  const mine = track = s.getVideoTracks()[0];
  track.addEventListener('ended', () => { if (track === mine && !document.hidden) openCamera(); });
  // Like Android: some cameras accept 60 but deliver 30; ask once more with a minimum, keep 30 if refused.
  if (fps >= 60 && (mine.getSettings().frameRate || 0) < 50) {
    await mine.applyConstraints({ width: { ideal: q.w }, height: { ideal: q.h }, frameRate: { min: 50, ideal: 60 } }).catch(() => {});
    // Nothing picked in the menu yet: like Android (CameraX picks a size that supports 60 fps), 60 fps
    // goes before resolution (iPhone Safari gives 1080p at 30 only). A pick from the menu is kept as is.
    if (!prefs.quality && (mine.getSettings().frameRate || 0) < 50) {
      await mine.applyConstraints({ width: { ideal: 1280 }, height: { ideal: 720 }, frameRate: { min: 50, ideal: 60 } }).catch(() => {});
    }
  }
  video.srcObject = s;
  try { await video.play(); } catch (e) { if (gen !== camGen) return; throw e; }
  if (gen !== camGen) return;
  caps = track.getCapabilities?.() || {};
  // On multi-camera iPhones zoom 1 = ultra wide; "1x" in the Camera app = 2.
  zoomBase = /triple|dual wide/i.test(track.label) ? 2 : 1;
  const z = caps.zoom;
  zoomRaw = track.getSettings().zoom || z?.min || 1;
  $('zpill').classList.toggle('hide', !(z && z.max > z.min));
  $('zlabel').textContent = `${zoomShown().toFixed(1)}x`;
  // Start at the Camera app's "1x" (wide lens), not the ultra-wide 0.5x: less distortion, farther detection.
  if (z && zoomShown() < 1) applyZoom(1);
  btn.quality.classList.remove('hide');
  updateQualityLabel();
  camReady = true;
}

function updateQualityLabel() {
  const s = track?.getSettings() || {};
  const short = Math.min(s.width || 1080, s.height || 1920);
  const label = short >= 2160 ? '4K' : short >= 1080 ? '1080p' : short >= 720 ? '720p' : `${short}p`;
  btn.quality.textContent = `${label}\n${Math.round(s.frameRate || 30)}`;
}

let zoomBusy = false, zoomWant = null;
function applyZoom(shown) {
  const z = caps.zoom;
  if (!track || !z) return;
  const raw = clamp(shown * zoomBase, z.min, z.max);
  if (Math.abs(raw - zoomRaw) < 0.001) return;
  zoomRaw = raw;
  zoomQuietUntil = now() + 1500; // zoom enlarges boxes: the collision warning stays quiet
  $('zlabel').textContent = `${zoomShown().toFixed(1)}x`;
  zoomWant = raw;
  if (zoomBusy) return;
  zoomBusy = true;
  (async () => {
    while (zoomWant != null) {
      const v = zoomWant; zoomWant = null;
      await track?.applyConstraints({ advanced: [{ zoom: v }] }).catch(() => {});
    }
    zoomBusy = false;
  })();
}

// Real camera frame rate (FPS on the HUD).
let lastVf = 0;
function onVideoFrame(ts) {
  if (lastVf && ts > lastVf) {
    const inst = 1000 / (ts - lastVf);
    fpsEma = fpsEma === 0 ? inst : fpsEma * 0.93 + inst * 0.07;
  }
  lastVf = ts;
  video.requestVideoFrameCallback(onVideoFrame);
}

// ---------- Frame orientation ----------
/**
 * iOS sometimes keeps delivering portrait camera frames after the screen turns landscape: then the
 * picture, the analysis frame and the recording are all sideways and nothing is detected. In that
 * case the frame is turned upright by -90 / +90 degrees from how the phone is held; otherwise 0.
 */
let frameRot = 0;
function updateFrameRotation() {
  const vw = video.videoWidth, vh = video.videoHeight;
  let rot = 0;
  if (vw && vh && (IOS || TEST_ORIENT != null) && vh > vw && stage.clientWidth > stage.clientHeight) {
    const o = TEST_ORIENT != null ? +TEST_ORIENT
      : typeof window.orientation === 'number' ? window.orientation : (screen.orientation?.angle === 270 ? -90 : 90);
    // Phone turned counter-clockwise (90): the scene appears turned clockwise in the frame, so turn it back.
    rot = o === -90 ? 90 : -90;
  }
  if (rot === frameRot) return;
  frameRot = rot;
  console.log(`frame rotation ${rot}`);
  applyVideoRotation();
}

/** On-screen picture: the <video> element is turned the same way (it shows the sideways frames too). */
function applyVideoRotation() {
  if (!frameRot) { video.style.cssText = ''; return; }
  const W = stage.clientWidth, H = stage.clientHeight;
  video.style.cssText = `right:auto;bottom:auto;width:${H}px;height:${W}px;left:${(W - H) / 2}px;top:${(H - W) / 2}px;transform:rotate(${frameRot}deg)`;
}

/** Upright size of the camera frame. */
const uprightSize = () => (frameRot ? [video.videoHeight, video.videoWidth] : [video.videoWidth, video.videoHeight]);

/** Draws the camera frame upright into the rectangle (x, y, w, h), w x h in upright orientation. */
function drawUpright(ctx, x, y, w, h) {
  if (!frameRot) { ctx.drawImage(video, x, y, w, h); return; }
  ctx.save();
  ctx.translate(x + w / 2, y + h / 2);
  ctx.rotate((frameRot * Math.PI) / 180);
  ctx.drawImage(video, -h / 2, -w / 2, h, w);
  ctx.restore();
}

/**
 * Chrome: drawing the <video> into a canvas that is read back blocked the page ~100 ms per frame on a
 * mid-range Android (6-7 fps, measured). There the camera frame goes to frame-worker.js as a VideoFrame
 * and comes back as upright pixels. Safari (and browsers without VideoFrame) draw the video as before.
 */
let frameWorker = SAFARI || !('VideoFrame' in self) ? null : new Worker(new URL('./frame-worker.js', import.meta.url));
const framePend = new Map();
let frameReqId = 0;
if (frameWorker) {
  frameWorker.onmessage = ({ data }) => {
    const p = framePend.get(data.id);
    framePend.delete(data.id);
    if (data.error) p?.rej(new Error(data.error)); else p?.res(data.buf);
  };
  // Worker failed to load or crashed: back to drawing the video, nothing waits forever.
  frameWorker.onerror = (e) => {
    console.warn('frame worker', e.message);
    frameWorker = null;
    for (const p of framePend.values()) p.rej(new Error('frame worker'));
    framePend.clear();
  };
}

/** Upright RGBA (w x h) of the current camera frame; box: 4x4 average per pixel. */
async function framePixels(w, h, box = false) {
  const frame = new VideoFrame(video);
  const id = ++frameReqId;
  return new Promise((res, rej) => {
    framePend.set(id, { res, rej });
    frameWorker.postMessage({ id, frame, w, h, rot: frameRot, box }, [frame]);
  });
}

/** The camera frame upright into the whole w x h canvas. */
async function drawCamera(ctx, w, h) {
  if (!frameWorker) { drawUpright(ctx, 0, 0, w, h); return; }
  ctx.putImageData(new ImageData(new Uint8ClampedArray(await framePixels(w, h)), w, h), 0, 0);
}

// ---------- Detection loop ----------
/** Analysis frame with a 720 short side from the preview (like Android grabPreview). */
async function grab() {
  if (!video.videoWidth || !video.videoHeight || video.readyState < 2) return false;
  updateFrameRotation();
  const [vw, vh] = uprightSize();
  const s = Math.min(1, 720 / Math.min(vw, vh));
  const w = Math.round(vw * s), h = Math.round(vh * s);
  if (frameCanvas.width !== w || frameCanvas.height !== h) { frameCanvas.width = w; frameCanvas.height = h; }
  // Rotated: old boxes are in the old frame's coordinates and would sit in the wrong place.
  if (frameW && (w !== frameW || h !== frameH)) { tracker.clear(); objTracker.clear(); egoPrev = null; }
  try { await drawCamera(fctx, w, h); } catch { return false; } // frame not ready (camera switching)
  frameW = w; frameH = h;
  return true;
}

async function detectLoop() {
  for (;;) {
    const t0 = now();
    if (document.hidden || !camReady || !vehicleDet || !(await grab())) { await sleep(100); continue; }
    try {
      await runDetection(t0, tracker.cam());
    } catch (e) {
      console.warn('detect', e);
      await sleep(200);
    }
    // Battery: ~10 Hz on an empty road, ~15 Hz otherwise. Full rate while recording.
    const idle = stats.vehicles === 0 && objTracker.snapshot().length === 0;
    const wait = (idle ? 100 : 66) - (now() - t0);
    await sleep(wait > 0 && !recording ? wait : 0);
  }
}

const boxW = (d) => d.box.r - d.box.l, boxH = (d) => d.box.b - d.box.t;

async function runDetection(t0, cam = null) {
  const W = frameW, H = frameH;
  const lb = letterbox(video, 0, 0, W, H, DET_LONG, true, detCtx); // same task as grab(): same video frame
  const egoCells = egoCellsOf(lb); // before detect: the worker takes over lb.buf
  const tDet = now();
  const all = await vehicleDet.detect('det', lb, { conf: 0.2, iou: 0.45, classFilter: DET_CLASSES, maxDet: 40 });
  const detMs = now() - tDet;
  const minVeh = Math.min(W, H) * 0.03;
  const wheels = all.filter((d) => d.classId === 1 || d.classId === 3);
  const dets = all.filter((v) => VEHICLE.has(v.classId) && v.score >= 0.25 && boxW(v) >= minVeh && boxH(v) >= minVeh &&
    // From behind a car is wide; a narrow-tall "car" is a motorcycle/pedestrian.
    !(v.classId === 2 && boxH(v) > boxW(v) * 1.25) &&
    // If a motorcycle/bicycle was also found at the same spot, the car box is dropped.
    !wheels.some((w) => { const b = R.copy(w.box); return R.intersect(b, v.box.l, v.box.t, v.box.r, v.box.b) && R.w(b) * R.h(b) > boxW(w) * boxH(w) * 0.6; }));
  const persons = all.filter((d) => d.classId === 0 && d.score >= 0.3);
  const riders = new Set();
  const objs = [];
  for (const w of wheels) {
    // A rider is not a pedestrian; their box joins the vehicle: horizontally over the vehicle, feet at body level.
    const wb = w.box, b = R.copy(wb), wh = R.h(wb);
    for (const p of persons) {
      if (riders.has(p)) continue;
      const ov = Math.min(p.box.r, wb.r) - Math.max(p.box.l, wb.l);
      const onTop = ov > boxW(p) * 0.5 && p.box.b >= wb.t + wh * 0.15 && p.box.b <= wb.b - wh * 0.08 && p.box.t < wb.t;
      if (onTop) { riders.add(p); R.union(b, p.box); }
    }
    objs.push({ ...w, box: b });
  }
  // If the motorcycle was missed in this frame: the person inside the tracked motorcycle+rider box is the rider.
  const knownWheels = objTracker.snapshot().filter((o) => o.classId === 1 || o.classId === 3).map((o) => o.state);
  for (const p of persons) {
    if (riders.has(p)) continue;
    const inWheel = knownWheels.some((k) => {
      const ix = Math.max(0, Math.min(k.r, p.box.r) - Math.max(k.l, p.box.l));
      const iy = Math.max(0, Math.min(k.b, p.box.b) - Math.max(k.t, p.box.t));
      return ix * iy > boxW(p) * boxH(p) * 0.8;
    });
    objs.push(inWheel ? { ...p, classId: 3 } : p);
  }
  // Traffic light: high confidence, tall thin box, not on top of a vehicle.
  for (const l of all) {
    if (l.classId === 9 && l.score >= 0.4 && Math.max(boxW(l), boxH(l)) >= Math.min(boxW(l), boxH(l)) * 1.4 &&
      !dets.some((v) => R.contains(v.box, R.cx(l.box), R.cy(l.box)))) objs.push(l);
  }
  // Animals (cat/dog/horse/sheep/cow): single class 16.
  for (const a of all) if (a.classId >= 15 && a.classId <= 19 && a.score >= 0.4) objs.push({ ...a, classId: 16 });
  // STOP sign: high confidence, near-square box; color check below.
  for (const s of all) if (s.classId === 11 && s.score >= 0.5 && boxW(s) >= boxH(s) * 0.75 && boxW(s) <= boxH(s) * 1.33) objs.push(s);

  updateEgoMotion(egoCells, dets, objs);
  // With GPS our own motion is known: it replaces the background estimate (which mixed up
  // passing traffic with our own motion: MOVING at a stop, STOPPED while driving).
  const ego = gpsSpeedMs(imgEgo);
  if (!Number.isNaN(ego)) {
    gpsMoving = gpsMoving ? ego > EGO_STOP : ego > EGO_GO;
    egoMoving = gpsMoving;
    tracker.egoMoving = gpsMoving;
  }
  const focal = FOCAL_RATIO * Math.max(W, H);
  tracker.egoSpeed = ego;
  tracker.focalPx = focal * Math.max(1, zoomShown());
  tracker.frameCx = W / 2; tracker.frameH = H;
  const tracks = tracker.update(dets, t0, cam);
  const others = objTracker.update(objs, t0, cam);
  let pedWarn = false, animalWarn = false;
  const short = Math.min(W, H);
  for (const o of others) {
    const cx = R.cx(o.state) / W;
    if (o.classId === 9) lightState(o);
    else if (o.classId === 11) verifyStopSign(o);
    else if (o.classId === 16) {
      o.danger = o.hits >= 3 && cx >= 0.25 && cx <= 0.75 && o.state.b > H * 0.55 && R.w(o.state) > short * 0.08;
      if (o.danger) animalWarn = true;
    } else if (o.classId === 0) {
      // In our path: middle 40% lane, feet in the lower half, large enough; at least 4 hits.
      o.danger = o.hits >= 4 && cx >= 0.3 && cx <= 0.7 && o.state.b > H * 0.55 && R.h(o.state) > H * 0.12;
      if (o.danger) pedWarn = true;
    }
  }
  if (lastDetAt) {
    const inst = 1000 / Math.max(1, t0 - lastDetAt);
    detFpsEma = detFpsEma === 0 ? inst : detFpsEma * 0.9 + inst * 0.1;
  }
  lastDetAt = t0;

  if (tracks.some((tr) => tr.confirmed) && !enrichBusy && t0 - lastEnrichAt >= 250 && plateWorker) {
    lastEnrichAt = t0;
    enrichBusy = true;
    if (enrichCanvas.width !== W || enrichCanvas.height !== H) { enrichCanvas.width = W; enrichCanvas.height = H; }
    ectx.drawImage(frameCanvas, 0, 0);
    enrich(tracks.filter((tr) => tr.confirmed), now()).catch((e) => console.warn('enrich', e)).finally(() => { enrichBusy = false; });
  }

  // Collision warning: a close vehicle box in the lane straight ahead grows quickly.
  let fcw = false;
  for (const tr of tracks) {
    const cx = R.cx(tr.state) / W;
    const lane = laneCenter(); // our lane bends with the turn
    const near = tr.hits >= 5 && cx >= lane - 0.1 && cx <= lane + 0.1 && R.w(tr.state) > short * 0.2;
    tr.danger = near && tr.growth > (tr.danger ? 0.3 : 0.6) && now() > zoomQuietUntil;
    if (tr.danger) fcw = true;
  }
  for (const tr of tracks) {
    const cutV = tr.state.t <= 0.015 * H || tr.state.b >= H * 0.985; // same margin as the tracker's cut()
    const dm = distanceMeters(R.w(tr.state), R.h(tr.state), focal, zoomShown(), tr.classId, cutV);
    tr.distanceM = tr.distanceM <= 0.5 ? dm : tr.distanceM * 0.8 + dm * 0.2;
    if (!cutV) tr.distK = dm * R.h(tr.state); // distance x height: lag-free distance for MOVING / STOPPED
  }
  // Following distance: nearest vehicle in our lane (sideways offset in metres), time gap < 2 s for 2 s.
  const fz = focal * Math.max(1, zoomShown()), lanePx = laneCenter() * W;
  let lead = null;
  for (const tr of tracks) if (tr.hits >= 3 && tr.distanceM > 0.5 && inLane(R.cx(tr.state) - lanePx, tr.distanceM, fz) && (!lead || tr.distanceM < lead.distanceM)) lead = tr;
  hwClose = headwayClose(hwClose, ego, lead ? lead.distanceM : 0);
  if (!hwClose) hwSince = 0; else if (!hwSince) hwSince = t0;
  const headwayWarn = hwClose && t0 - hwSince >= 2000;
  const headwayS = lead && ego > 0.5 ? lead.distanceM / ego : NaN;
  if (frameCount++ % 30 === 0) {
    console.log(`perf cam=${fpsEma | 0}fps det=${detFpsEma | 0}fps ${detMs | 0}ms n=${dets.length} trk=${tracks.length} ${W}x${H} ego=${egoEma.toFixed(1)}/${egoMoving}`);
  }
  const shown = tracker.snapshot();
  stats = {
    vehicles: shown.length,
    moving: shown.filter((s) => s.moving).length,
    plates: shown.filter((s) => s.plate).length,
    fps: (fpsEma || track?.getSettings().frameRate || 0) | 0,
    capacity: capacity(W, H),
    hostConf: shown.reduce((m, s) => Math.max(m, s.conf), 0),
    zoom: zoomShown(),
    pedWarning: pedWarn,
    fcwWarning: fcw,
    animalWarning: animalWarn,
    gpsKmh: !gpsOn && Number.isNaN(TEST_GPS) ? -1 : ego * 3.6, // -1 off, NaN searching
    gpsEstimated, mph: mph(country), headwayWarning: headwayWarn, headwayS,
  };
  window.__trafficai = { stats, country, detMs, detFps: detFpsEma, egoMoving, tracks: shown, objects: objTracker.snapshot() };
}

/** Distance: focalPx * realWidth / boxWidth (side view ~4.4 m, front/back ~1.8 m). */
/**
 * Distance from the box height (port of MainActivity.distanceMeters): a car is ~1.5 m tall from any side, while its
 * width is 1.8 m from behind and 4.5 m from the side. A box cut at the top / bottom edge (cutV) falls back to the width.
 */
function distanceMeters(bw, bh, focalPx, zoom, classId = 2, cutV = false) {
  if (bw <= 4 || bh <= 4 || focalPx <= 0) return 0;
  const big = classId === 5 || classId === 7; // bus / truck
  const f = focalPx * Math.max(1, zoom);
  if (!cutV) return clamp((f * (big ? 3.0 : 1.5)) / bh, 0, 250);
  const realWidth = bw / bh > 2.2 ? 4.4 : big ? 2.5 : 1.8;
  return clamp((f * realWidth) / bw, 0, 250);
}

function clampRect(b, w, h) {
  const l = clamp(Math.trunc(b.l), 0, w - 1);
  const tp = clamp(Math.trunc(b.t), 0, h - 1);
  const r = clamp(Math.trunc(b.r), l + 1, w);
  const bo = clamp(Math.trunc(b.b), tp + 1, h);
  if (r - l < 16 || bo - tp < 8) return null;
  return { l, t: tp, r, b: bo, w: r - l, h: bo - tp };
}

// ---------- Our own vehicle's motion: frame-to-frame change of the background outside objects ----------
let egoPrev = null, egoEma = 0, egoSeeded = false, egoMoving = false, imgEgo = false;
/** Cell-average luminance from the detector's letterbox pixels (no extra canvas readback: slow on iOS). */
function egoCellsOf(lb) {
  const px = new Uint8ClampedArray(lb.buf);
  const ox = Math.round(lb.padX), oy = Math.round(lb.padY);
  const ew = Math.max(EGO_G, lb.w - 2 * ox), eh = Math.max(EGO_G, lb.h - 2 * oy);
  const cur = new Float32Array(EGO_G * EGO_G), cnt = new Uint32Array(EGO_G * EGO_G);
  for (let y = 0; y < eh; y++) {
    const base = Math.trunc((y * EGO_G) / eh) * EGO_G;
    for (let x = 0, i = ((y + oy) * lb.w + ox) * 4; x < ew; x++, i += 4) {
      const k = base + Math.trunc((x * EGO_G) / ew);
      cur[k] += px[i] * 0.3 + px[i + 1] * 0.59 + px[i + 2] * 0.11;
      cnt[k]++;
    }
  }
  for (let i = 0; i < cur.length; i++) if (cnt[i]) cur[i] /= cnt[i];
  return cur;
}

function updateEgoMotion(cur, dets, objs) {
  const prev = egoPrev;
  egoPrev = cur;
  if (!prev) return;
  const sx = frameW / EGO_G, sy = frameH / EGO_G;
  // Objects (expanded boxes) and tracked vehicles are not counted: background only.
  const mask = [...dets.map((d) => d.box), ...objs.map((o) => o.box), ...tracker.snapshot().map((s) => s.state)].map((b) => {
    const iw = R.w(b) * 0.25, ih = R.h(b) * 0.25;
    return R.of(b.l - iw, b.t - ih, b.r + iw, b.b + ih);
  });
  let sum = 0, n = 0;
  for (let i = 0; i < cur.length; i++) {
    const x = ((i % EGO_G) + 0.5) * sx, y = (Math.trunc(i / EGO_G) + 0.5) * sy;
    if (mask.some((m) => R.contains(m, x, y))) continue;
    sum += Math.abs(cur[i] - prev[i]); n++;
  }
  if (n < 60) return;
  egoEma = egoSeeded ? egoEma * 0.85 + (sum / n) * 0.15 : sum / n; // first value seeds it: no 3 s warm-up
  egoSeeded = true;
  imgEgo = imgEgo ? egoEma > EGO_OFF : egoEma > EGO_ON; // background estimate, kept apart from the GPS override
  egoMoving = imgEgo;
  tracker.egoMoving = egoMoving;
}

/** Walks the pixels of a region with a step: fn(r, g, b). */
function samplePixels(r, maxSamples, fn) {
  const px = fctx.getImageData(r.l, r.t, r.w, r.h).data;
  const n = r.w * r.h;
  const step = Math.max(1, Math.trunc(n / maxSamples));
  let count = 0;
  for (let i = 0; i < n; i += step, count++) fn(px[i * 4], px[i * 4 + 1], px[i * 4 + 2]);
  return count;
}

/** STOP sign: >=35% of the interior saturated red and >=3% white text; 3 frames in a row. */
function verifyStopSign(o) {
  const s = o.state, iw = R.w(s) * 0.12, ih = R.h(s) * 0.12;
  const r = clampRect(R.of(s.l + iw, s.t + ih, s.r - iw, s.b - ih), frameW, frameH);
  if (!r || r.w < 8 || r.h < 8) return;
  let red = 0, white = 0;
  const n = samplePixels(r, 800, (rr, gg, bb) => {
    if (rr > 90 && rr > gg * 1.8 && rr > bb * 1.6) red++;
    else if (Math.min(rr, gg, bb) > 165 && Math.max(rr, gg, bb) - Math.min(rr, gg, bb) < 40) white++;
  });
  const ok = red >= n * 0.35 && white >= n * 0.03;
  o.verifyHits = ok ? Math.min(o.verifyHits + 1, 6) : Math.max(o.verifyHits - 2, 0);
  if (o.verifyHits >= 3) o.colorName = 'STOP';
  else if (o.verifyHits === 0) o.colorName = null;
}

/** Traffic light: bright, saturated pixels counted by hue; 2 votes in a row. */
function lightState(o) {
  const r = clampRect(o.state, frameW, frameH);
  if (!r || r.w < 4 || r.h < 8) return;
  let red = 0, yel = 0, grn = 0;
  samplePixels(r, 1500, (rr, gg, bb) => {
    const mx = Math.max(rr, gg, bb), mn = Math.min(rr, gg, bb);
    if (mx < 150 || mx - mn < 60) return;
    if (rr >= gg && rr >= bb) gg > rr * 0.62 ? yel++ : red++;
    else if (gg >= rr && gg >= bb) rr > gg * 0.75 ? yel++ : grn++;
    else if (gg > rr * 1.2) grn++; // blue-green LED
  });
  const best = Math.max(red, yel, grn);
  if (best < 3) return;
  const key = best === red ? 'RED' : best === grn ? 'GREEN' : 'YELLOW';
  for (const k of [...o.colorVotes.keys()]) if (k !== key) o.colorVotes.delete(k);
  o.colorVotes.set(key, (o.colorVotes.get(key) ?? 0) + 1);
  if (o.colorVotes.get(key) >= 2) o.colorName = key;
}

// ---------- Plate reading ----------
let enrichBusy = false, lastEnrichAt = 0;

async function enrich(list, tNow) {
  // At most 2 vehicles per round; once the time budget is used up the rest wait for the next round.
  let plateBudget = 2;
  const deadline = now() + ENRICH_BUDGET_MS;
  const W = enrichCanvas.width, H = enrichCanvas.height;
  for (const tr of list.sort((a, b) => b.area - a.area)) {
    const rect = clampRect(tr.state, W, H);
    if (!rect || rect.w < 24 || rect.h < 24) continue;
    updateBestCrop(rect, tr);
    if (plateBudget <= 0 || now() > deadline) continue;
    // Final: the best read has 3 votes and at least 2 more than the runner-up.
    const sorted = [...tr.plateVotes.values()].sort((a, b) => b - a);
    const settled = (sorted[0] ?? 0) >= 3 && (sorted[0] ?? 0) - (sorted[1] ?? 0) >= 2;
    if (settled || tNow - tr.lastPlateAt < 500) continue;
    if (rect.w < Math.min(W, H) * 0.12) continue;
    tr.lastPlateAt = tNow;
    tr.plateAttempts++;
    plateBudget--;
    await readPlate(rect, tr, deadline);
  }
}

/** The vehicle's largest/sharpest crop; for the thumbnail (recent reads). */
function updateBestCrop(r, tr) {
  const score = r.w * r.h * sharpness(r);
  if (score <= tr.bestScore * 1.15) return;
  tr.bestScore = score;
  tr.bestAt = now();
  if (r.w >= 120 && tr.bestScore > tr.thumbScore * 1.4) {
    const c = tr.thumb || newCanvas(160, 100);
    c.getContext('2d').drawImage(enrichCanvas, r.l, r.t, r.w, r.h, 0, 0, 160, 100);
    tr.thumb = c;
    tr.thumbScore = tr.bestScore;
  }
}

function sharpness(r) {
  const px = ectx.getImageData(r.l, r.t, r.w, r.h).data;
  let sum = 0;
  for (let row = 0; row < 16; row++) {
    const y = Math.trunc((r.h * row) / 16);
    let prev = -1;
    for (let col = 0; col < 16; col++) {
      const i = (y * r.w + Math.trunc((r.w * col) / 16)) * 4;
      const lum = (px[i] * 77 + px[i + 1] * 150 + px[i + 2] * 29) >> 8;
      if (prev >= 0) sum += Math.abs(lum - prev);
      prev = lum;
    }
  }
  return sum / 256;
}

/** The plate is searched in the lower 70% of the vehicle; the best two candidates go to OCR, reads are voted on. */
async function readPlate(car, tr, deadline) {
  const W = enrichCanvas.width, H = enrichCanvas.height;
  const top = car.t + Math.trunc(car.h * 0.3);
  const rh = car.b - top;
  if (rh < 16) return;
  const lb = letterbox(enrichCanvas, car.l, top, car.w, rh, 640, false, plateCtx);
  const found = await plateWorker.detect('plate', lb, { conf: 0.1, iou: 0.4, classFilter: null, maxDet: 3 });
  const carCx = (car.l + car.r) / 2;
  for (const p of found.sort((a, b) => b.score - a.score).slice(0, 2)) {
    if (now() > deadline) return;
    const b = R.of(p.box.l + car.l, p.box.t + top, p.box.r + car.l, p.box.b + top);
    if (R.w(b) < 20) continue;
    // With vehicles side by side, do not read the neighbour's plate.
    if (Math.abs(R.cx(b) - carCx) > car.w * 0.3) continue;
    const padX = R.w(b) * 0.08, padY = R.h(b) * 0.2;
    const pr = clampRect(R.of(b.l - padX, b.t - padY, b.r + padX, b.b + padY), W, H);
    if (!pr) continue;
    const read = await ocrRead(pr);
    console.log(`PLATE score=${p.score.toFixed(2)} ${pr.w}x${pr.h} read=${read}`);
    if (read) {
      tr.plateVotes.set(read, (tr.plateVotes.get(read) ?? 0) + 1);
      const before = tr.plate;
      tr.plate = bestPlate(tr.plateVotes);
      // Confirmed (or corrected) plate: kept on this device with its time and photo (see platelog.js).
      if (tr.plate && tr.plate !== before) logPlate(tr.plate, tr.thumb, recording ? elapsed() : null);
      return;
    }
  }
}

/**
 * Plate OCR (instead of ML Kit): a small ONNX model trained for plates (fast-plate-ocr,
 * cct_s_v2_global; includes Turkey). Input 128x64 RGB, output 10 character slots.
 * Low-confidence reads are dropped; a valid TR pattern + voting filters out a single wrong read.
 */
const OCR_W = 128, OCR_H = 64, OCR_ALPHABET = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ_', OCR_MIN_CONF = 0.4;
async function ocrRead(r) {
  if (r.w < 16 || r.h < 8) return null;
  ocrCanvas.width = OCR_W; ocrCanvas.height = OCR_H;
  octx.drawImage(enrichCanvas, r.l, r.t, r.w, r.h, 0, 0, OCR_W, OCR_H);
  const px = octx.getImageData(0, 0, OCR_W, OCR_H).data;
  const rgb = new Uint8Array(OCR_W * OCR_H * 3);
  for (let i = 0, j = 0; j < rgb.length; i += 4, j += 3) { rgb[j] = px[i]; rgb[j + 1] = px[i + 1]; rgb[j + 2] = px[i + 2]; }
  const { probs, dims } = await plateWorker.call({ type: 'ocr', key: 'ocr', buf: rgb.buffer, w: OCR_W, h: OCR_H }, [rgb.buffer]);
  const slots = dims[1], n = dims[2];
  let text = '', minConf = 1;
  for (let s = 0; s < slots; s++) {
    let best = 0;
    for (let k = 1; k < n; k++) if (probs[s * n + k] > probs[s * n + best]) best = k;
    const ch = OCR_ALPHABET[best];
    if (ch === '_') continue;
    text += ch;
    minConf = Math.min(minConf, probs[s * n + best]);
  }
  return minConf >= OCR_MIN_CONF ? parsePlate(text) : null;
}

// ---------- Drawing (every screen frame) ----------
let lastRaf = 0;
// Hand shake: a small frame every camera frame; boxes move with the image between detections.
const shake = new CameraShake();
const shakeCanvas = document.createElement('canvas');
const shakeCtx = shakeCanvas.getContext('2d', { willReadFrequently: true });
let lastShake = 0;
// Smoothed horizontal image flow (frame widths/s, ~0.5 s EMA): the turn rate while driving (port of updateYaw).
let yawFlow = 0;
function updateYaw(dxFrame, dtMs) {
  if (!frameW || dtMs <= 0) return;
  yawFlow += (dxFrame / frameW / (dtMs / 1000) - yawFlow) * (dtMs / (dtMs + 500));
}
/** Lane center (0..1): the point reached in 1.5 s is seen at half the heading change. */
const laneCenter = () => (egoMoving ? clamp(0.5 - 0.75 * yawFlow, 0.3, 0.7) : 0.5);

let shakeBusy = false;
function sampleShake(ts) {
  if (shakeBusy || !frameW || !camReady || ts - lastShake < 28 || !video.videoWidth || video.readyState < 2) return;
  const dtMs = lastShake ? Math.min(200, ts - lastShake) : 0;
  lastShake = ts;
  const k = Math.max(frameW, frameH) / 128;
  const w = Math.round(frameW / k), h = Math.round(frameH / k);
  if (shakeCanvas.width !== w || shakeCanvas.height !== h) { shakeCanvas.width = w; shakeCanvas.height = h; shake.reset(); }
  if (!frameWorker) { drawUpright(shakeCtx, 0, 0, w, h); applyShake(shakeCtx.getImageData(0, 0, w, h), k, dtMs); return; }
  // Chrome: the pixels arrive a few ms later from frame-worker.js (see framePixels); applied then.
  shakeBusy = true;
  framePixels(w, h, true)
    .then((buf) => { if (shakeCanvas.width === w && shakeCanvas.height === h) applyShake({ data: new Uint8Array(buf), width: w, height: h }, k, dtMs); }, () => {})
    .finally(() => { shakeBusy = false; });
}

function applyShake(img, k, dtMs) {
  const [dx, dy] = shake.update(img);
  updateYaw(dx * k, dtMs);
  if (dx || dy) { tracker.shift(dx * k, dy * k); objTracker.shift(dx * k, dy * k); }
}

function renderFrame(ts) {
  const dt = lastRaf ? ts - lastRaf : 16;
  lastRaf = ts;
  sampleShake(ts);
  tracker.advance(dt);
  objTracker.advance(dt);
  drawOverlay();
  if (recording) {
    drawRecordFrame();
    // The recording is kept in memory until it stops; past this length Safari may kill the tab and lose it.
    if (elapsed() > MAX_REC_MS) { stopRecording(); toast(t('toast_rec_limit')); }
  }
  requestAnimationFrame(renderFrame);
}

function drawOverlay() {
  const dpr = Math.min(2, window.devicePixelRatio || 1); // 3x HUD canvas costs fill rate on iPhone, 2x looks the same
  const cw = Math.round(stage.clientWidth * dpr), ch = Math.round(stage.clientHeight * dpr);
  if (hudCanvas.width !== cw || hudCanvas.height !== ch) { hudCanvas.width = cw; hudCanvas.height = ch; }
  hctx.clearRect(0, 0, cw, ch);
  const opts = { stats, recording, elapsedMs: elapsed(), showHost: !controlsHidden };
  if (frameW && frameH) {
    // Same mapping as object-fit: cover (Android FILL_CENTER).
    const s = Math.max(cw / frameW, ch / frameH);
    const ox = (cw - frameW * s) / 2, oy = (ch - frameH * s) / 2;
    opts.map = (r) => R.of(ox + r.l * s, oy + r.t * s, ox + r.r * s, oy + r.b * s);
    opts.tracks = tracker.snapshot();
    opts.objects = objTracker.snapshot();
  }
  hud.draw(hctx, cw, ch, dpr, opts);
}

const elapsed = () => (recording && recordStart ? now() - recordStart : 0);

// ---------- Recording: video frame + HUD on one canvas, with MediaRecorder ----------
const recCanvas = newCanvas(), rctx = recCanvas.getContext('2d');
let recorder = null, recChunks = [], micStream = null, recStream = null, lastBlob = null, recFps = 60;

function drawRecordFrame() {
  const W = recCanvas.width, H = recCanvas.height;
  const [vw, vh] = uprightSize();
  if (!vw || !vh) return;
  // Cover-fit like the screen (object-fit: cover): the video follows the screen orientation
  // even when the camera frames keep the other orientation (iPhone turned during/before recording).
  const k = Math.max(W / vw, H / vh);
  drawUpright(rctx, (W - vw * k) / 2, (H - vh * k) / 2, vw * k, vh * k);
  if (!frameW) return;
  // The HUD should look like the on-screen proportions: density from the short side.
  const d = Math.min(W, H) / Math.max(1, Math.min(stage.clientWidth, stage.clientHeight));
  const s = Math.max(W / frameW, H / frameH);
  const ox = (W - frameW * s) / 2, oy = (H - frameH * s) / 2;
  hud.draw(rctx, W, H, d, {
    tracks: tracker.snapshot(), objects: objTracker.snapshot(), stats, recording: true, elapsedMs: elapsed(),
    map: (r) => R.of(ox + r.l * s, oy + r.t * s, ox + r.r * s, oy + r.b * s),
  });
}

/** Recording size: the camera's long x short side, oriented like the screen when recording starts. */
function recordSize(vw, vh, landscape) {
  const s = Math.min(1, 1920 / Math.max(vw, vh));
  const L = Math.round((Math.max(vw, vh) * s) / 2) * 2, S = Math.round((Math.min(vw, vh) * s) / 2) * 2;
  return landscape ? [L, S] : [S, L];
}

async function startRecording() {
  if (recording || recStarting) return;
  recStarting = true;
  try {
    const vw = video.videoWidth, vh = video.videoHeight;
    if (!vw || !vh) throw new Error('video');
    [recCanvas.width, recCanvas.height] = recordSize(vw, vh, stage.clientWidth > stage.clientHeight);
    drawRecordFrame();
    // The fps picked in the quality menu (30 or 60); the canvas is redrawn every display frame and the
    // stream takes at most this many frames per second.
    const fps = recFps = (prefs.fps || 60) >= 60 ? 60 : 30;
    recStream = recCanvas.captureStream(fps);
    try {
      micStream = await navigator.mediaDevices.getUserMedia({ audio: true });
      micStream.getAudioTracks().forEach((a) => recStream.addTrack(a));
    } catch { micStream = null; } // silent recording without microphone permission
    const mime = ['video/mp4;codecs=avc1', 'video/mp4', 'video/webm;codecs=vp9,opus', 'video/webm'].find((m) => MediaRecorder.isTypeSupported(m)) || '';
    // ponytail: 6 Mbps cap + MAX_REC_MS keep the in-memory recording under ~500 MB; write chunks to IndexedDB if longer recordings are needed.
    const bits = clamp(recCanvas.width * recCanvas.height * fps * 0.12, 2e6, 6e6);
    recorder = new MediaRecorder(recStream, { ...(mime && { mimeType: mime }), videoBitsPerSecond: bits, audioBitsPerSecond: 128000 });
    recChunks = [];
    const rec = recorder;
    rec.ondataavailable = (e) => { if (e.data.size) recChunks.push(e.data); };
    rec.onstop = () => onRecordFinalized(new Blob(recChunks, { type: rec.mimeType || mime || 'video/mp4' }));
    rec.start(1000);
    recording = true;
    recordStart = now();
    setRecordingUi(true);
    setSaveReady(true);
    toast(t('toast_rec_started'));
  } catch (e) {
    console.error('rec', e);
    releaseRecordStreams();
    toast(`${t('toast_rec_failed')}: ${e.message}`);
  } finally {
    recStarting = false;
  }
}

function releaseRecordStreams() {
  micStream?.getTracks().forEach((tr) => tr.stop());
  recStream?.getTracks().forEach((tr) => tr.stop());
  micStream = recStream = null;
}

function stopRecording() {
  if (!recording) return;
  recording = false;
  setRecordingUi(false);
  try { recorder?.stop(); } catch {}
  recorder = null;
  releaseRecordStreams();
}

function onRecordFinalized(blob) {
  console.log(`record done ${blob.size}B ${blob.type} ${recCanvas.width}x${recCanvas.height} fps=${recFps}`);
  if (blob.size > 1024) {
    lastBlob = blob;
    // Keep the recording even if the page closes (Android: unsaved file in the cache).
    idb('readwrite', (s) => s.put(blob, 'last')).catch(() => {});
    if (saveAfterStop) { saveAfterStop = false; saveVideo(); return; }
    setSaveReady(true);
    toast(t('toast_rec_done'));
  } else {
    saveAfterStop = false;
    setSaveReady(!!lastBlob);
    toast(t('toast_rec_empty'));
  }
}

/** iOS: share sheet -> "Save Video" into Photos. Others: download. */
async function saveVideo() {
  if (recording) { saveAfterStop = true; setSaveReady(false); stopRecording(); return; }
  const blob = lastBlob;
  if (!blob) return;
  setSaveReady(false); // a double tap must not open two copies
  const d = new Date(), p = (n) => String(n).padStart(2, '0');
  const name = `TrafficAI_${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}_${p(d.getHours())}${p(d.getMinutes())}${p(d.getSeconds())}.${blob.type.includes('webm') ? 'webm' : 'mp4'}`;
  const file = new File([blob], name, { type: blob.type || 'video/mp4' });
  try {
    if (navigator.canShare?.({ files: [file] })) {
      toast(t('toast_share_hint'));
      await navigator.share({ files: [file] });
    } else {
      const a = Object.assign(document.createElement('a'), { href: URL.createObjectURL(file), download: name });
      a.click();
      setTimeout(() => URL.revokeObjectURL(a.href), 60000);
    }
    if (lastBlob === blob) lastBlob = null;
    idb('readwrite', (s) => s.delete('last')).catch(() => {});
    btn.save.classList.remove('flash'); void btn.save.offsetWidth; btn.save.classList.add('flash');
    toast(t('toast_saved'));
  } catch (e) {
    setSaveReady(!!lastBlob);
    // If the recording was stopped and auto-share was tried, the tap may have expired.
    if (e.name === 'NotAllowedError') toast(t('toast_save_again'));
    else if (e.name !== 'AbortError') toast(t('toast_save_failed'));
  }
}

function idb(mode, fn) {
  return new Promise((res, rej) => {
    const open = indexedDB.open('trafficai', 1);
    open.onupgradeneeded = () => open.result.createObjectStore('rec');
    open.onerror = () => rej(open.error);
    open.onsuccess = () => {
      const db = open.result;
      const tx = db.transaction('rec', mode);
      const q = fn(tx.objectStore('rec'));
      tx.oncomplete = () => { db.close(); res(q.result); };
      tx.onerror = () => { db.close(); rej(tx.error); };
    };
  });
}

// ---------- Quality / FPS menu ----------
function showQualityMenu() {
  if (recording || !track) return;
  const menu = $('menu');
  if (menu.classList.contains('open')) { menu.classList.remove('open'); return; }
  const maxLong = Math.max(caps.width?.max || 1920, caps.height?.max || 1080);
  const quals = QUALS.filter((q) => q.w <= maxLong);
  const fpsList = [60, 30].filter((f) => f === 30 || f <= (caps.frameRate?.max || 30));
  const s = track.getSettings();
  const short = Math.min(s.width || 1080, s.height || 1920);
  const curQ = prefs.quality || (short >= 2160 ? 'UHD' : short >= 1080 ? 'FHD' : short >= 720 ? 'HD' : 'SD'), curF = Math.round(s.frameRate || 30) >= 45 ? 60 : 30;
  menu.innerHTML = `<div class="t">${t('menu_title')}</div>`;
  for (const q of quals) for (const f of fpsList) {
    const b = document.createElement('button');
    b.textContent = `${q.label} · ${f} FPS`;
    b.className = q.k === curQ && f === curF ? 'on' : '';
    b.onclick = () => {
      menu.classList.remove('open');
      prefs.quality = q.k; prefs.fps = f;
      localStorage.setItem('camera', JSON.stringify(prefs));
      startCamera().then(() => {
        // The pick is kept, but say so when the camera cannot do it (iPhone Safari: 1080p and 4K at 30 only).
        if (f >= 60 && track && (track.getSettings().frameRate || 0) < 50) toast(t('toast_fps_fallback', q.label));
      }).catch((e) => toast(`${t('toast_camera_failed')}: ${e.message}`));
    };
    menu.append(b);
  }
  const about = document.createElement('button');
  about.textContent = t('menu_about');
  about.className = 'sep';
  about.onclick = () => { menu.classList.remove('open'); $('about').classList.add('open'); };
  menu.append(about);
  menu.classList.add('open');
}

// ---------- GPS: own speed (HUD + MOVING / STOPPED) ----------

let tunnelSpeed = NaN, gpsLostAt = 0, lastEgoAt = 0, gpsEstimated = false, hwClose = false, hwSince = 0;
const bootAt = now();
/**
 * Own speed (m/s); NaN when the GPS is off or has had no fix for 2 min. When the fix is lost
 * (tunnel) the speed is estimated from the last one and the image motion (gpsEstimated).
 */
function gpsSpeedMs(imageMoving) {
  const tn = now();
  const dt = lastEgoAt ? (tn - lastEgoAt) / 1000 : 0;
  lastEgoAt = tn;
  let fresh = NaN;
  if (!Number.isNaN(TEST_GPS)) fresh = TEST_GPS_CUT && tn - bootAt > TEST_GPS_CUT ? NaN : TEST_GPS;
  else {
    // Standing still the phone sends fixes rarely (iOS: none at all): 0 holds up to 10 min (driving, fixes come every second).
    const age = Date.now() - gpsAt;
    if (gpsOn && age < (gpsSpeed < 1 ? 600000 : 3000)) fresh = speedNow(gpsSpeed, gpsAcc, age / 1000);
  }
  if (!Number.isNaN(fresh)) { tunnelSpeed = fresh; gpsLostAt = 0; gpsEstimated = false; return fresh; }
  if ((gpsOn || !Number.isNaN(TEST_GPS)) && !Number.isNaN(tunnelSpeed)) {
    if (!gpsLostAt) gpsLostAt = tn;
    if (tn - gpsLostAt < 120000) { tunnelSpeed = deadReckon(tunnelSpeed, imageMoving, dt); gpsEstimated = true; return tunnelSpeed; }
  }
  tunnelSpeed = NaN; gpsEstimated = false;
  return NaN;
}

// ---------- Country (each launch, from the location; only the code is kept) ----------
let country = null;
// Country picked by hand with the country button: wins until the app is closed (sessionStorage).
let autoCountry = null, manualCountry = sessionStorage.getItem('cc_manual');
function applyCountry(found, fromLocation) {
  if (found) autoCountry = found;
  const code = manualCountry || found;
  country = code;
  setPlateCountry(code);
  btn.cc.textContent = code || '--';
  btn.cc.classList.toggle('manual', !!manualCountry);
  btn.cc.ariaLabel = t('a11y_country', code || '--');
  // The language follows the location's country (not the hand-picked one), only while the user has not picked a language.
  if (fromLocation && setAutoLang(langFor(found))) applyTexts();
}

/** Country button: the location's country (automatic) or any country by hand. */
function showCountryPicker() {
  const names = new Intl.DisplayNames([getLang()], { type: 'region' });
  const name = (c) => { try { return names.of(c) || c; } catch { return c; } };
  const label = (c) => `${name(c)} · ${c}`;
  const sel = $('ccSel');
  const fill = (codes) => {
    sel.innerHTML = '';
    sel.add(new Option(t('cc_auto', autoCountry ? label(autoCountry) : '--'), ''));
    for (const c of codes) sel.add(new Option(label(c), c));
    sel.value = manualCountry || '';
  };
  // Only countries whose plates the app knows (Turkey + the European formats).
  fill(['TR', ...Object.keys(FORMATS)].sort((a, b) => name(a).localeCompare(name(b), getLang())));
  $('ccPanel').classList.add('open');
}
$('ccSel').onchange = (e) => {
  manualCountry = e.target.value || null;
  if (manualCountry) sessionStorage.setItem('cc_manual', manualCountry); else sessionStorage.removeItem('cc_manual');
  applyCountry(autoCountry, false);
  $('ccPanel').classList.remove('open');
  let n = country || '--'; try { n = new Intl.DisplayNames([getLang()], { type: 'region' }).of(country) || n; } catch {}
  toast(t('toast_country', n));
};
$('ccClose').onclick = () => $('ccPanel').classList.remove('open');

/** Saved plates: newest first, with time and photo; where they are kept is said on top. */
function openPlates() {
  const rows = recentPlates();
  const p2 = (n) => String(n).padStart(2, '0');
  $('plWhere').textContent = t('plates_where', rows.length);
  const list = $('plList');
  list.textContent = '';
  if (!rows.length) list.append(Object.assign(document.createElement('div'), { className: 'empty', textContent: t('plates_empty') }));
  for (const r of rows) {
    const d = new Date(r.t);
    const row = Object.assign(document.createElement('div'), { className: 'row' });
    row.append(r.img ? Object.assign(document.createElement('img'), { src: r.img, alt: '' }) : Object.assign(document.createElement('div'), { className: 'noimg' }));
    const tx = document.createElement('div');
    const when = `${p2(d.getDate())}.${p2(d.getMonth() + 1)} ${p2(d.getHours())}:${p2(d.getMinutes())}:${p2(d.getSeconds())}`;
    const rec = r.v == null ? '' : ` · ${t('plates_rec', `${p2(Math.floor(r.v / 60000))}:${p2(Math.floor(r.v / 1000) % 60)}`)}`;
    tx.append(Object.assign(document.createElement('div'), { className: 'p', textContent: r.p }),
      Object.assign(document.createElement('div'), { className: 'tm', textContent: when + rec }));
    row.append(tx);
    list.append(row);
  }
  $('plCsv').disabled = !rows.length;
  $('plPanel').classList.add('open');
}
btn.plates.onclick = () => { if (!controlsHidden) openPlates(); };
$('plClose').onclick = () => $('plPanel').classList.remove('open');
$('plPanel').onclick = (e) => { if (e.target === $('plPanel')) $('plPanel').classList.remove('open'); };
$('plCsv').onclick = async () => {
  const file = new File([platesCsv()], 'plakalar.csv', { type: 'text/csv' });
  // iPhone: the share sheet (Save to Files); elsewhere a download.
  if (navigator.canShare?.({ files: [file] })) { try { await navigator.share({ files: [file] }); return; } catch (e) { if (e.name === 'AbortError') return; } }
  const a = Object.assign(document.createElement('a'), { href: URL.createObjectURL(file), download: file.name });
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 5000);
};
$('ccPanel').onclick = (e) => { if (e.target === $('ccPanel')) $('ccPanel').classList.remove('open'); };

/**
 * Location is required: resolves once it is granted (and the country found, or given up after 10 s);
 * while it is refused the screen asks for it and the app does not open.
 */
function requireLocation() {
  localStorage.removeItem('country'); // each launch the old country is deleted and found again
  applyCountry((navigator.language.split('-')[1] || '').toUpperCase() || null, false);
  return new Promise((resolve) => {
    const ask = () => {
      if (!navigator.geolocation) { setStatus(t('loc_gate'), ask); return; }
      navigator.geolocation.getCurrentPosition(async (p) => {
        setStatus('');
        try {
          const map = await (await fetch('countries.json')).json();
          const code = findCountry(map, p.coords.latitude, p.coords.longitude);
          if (code) { localStorage.setItem('country', code); applyCountry(code, true); console.log(`COUNTRY ${code}`); }
        } catch (e) { console.warn('country', e); }
        resolve();
      }, (e) => {
        if (e.code === 1) setStatus(t('loc_gate'), ask); // denied: blocked until allowed
        else resolve(); // allowed but no fix yet (indoors): open, country from the language for now
      }, { enableHighAccuracy: false, maximumAge: 30 * 60000, timeout: 10000 });
    };
    ask();
  });
}

function onFix(p) {
  const c = p.coords, prev = lastFix;
  lastFix = { lat: c.latitude, lon: c.longitude, at: p.timestamp, acc: c.accuracy };
  let v = c.speed; // Doppler speed from the chip (iOS: CoreLocation), the most accurate
  if (v == null || v < 0 || Number.isNaN(v)) {
    // No Doppler speed: from two fixes, only if they are precise enough.
    // Without them (indoors): standing still if the image says so, otherwise unknown
    // (it used to stay on GPS SEARCHING for good).
    if (!prev || p.timestamp <= prev.at || c.accuracy > 25) { if (imgEgo) return; v = 0; }
    else {
      const rad = Math.PI / 180, dLat = (c.latitude - prev.lat) * rad, dLon = (c.longitude - prev.lon) * rad;
      const a = Math.sin(dLat / 2) ** 2 + Math.cos(prev.lat * rad) * Math.cos(c.latitude * rad) * Math.sin(dLon / 2) ** 2;
      const d = 12742000 * Math.asin(Math.sqrt(a));
      // A jump within the two fixes' uncertainty is not motion (indoors the position wanders ~20 m).
      v = d <= c.accuracy + prev.acc ? 0 : d / ((p.timestamp - prev.at) / 1000);
    }
  }
  // A poor fix (indoors: position ±40-50 m) gives a false speed of up to ~3 m/s at rest
  // (iOS has no speed accuracy, so the position accuracy stands in for it).
  const poor = !(c.accuracy <= 30);
  if (poor && v < 3) v = 0;
  // Fix time (not arrival), so its age is made up for in gpsSpeedMs; only from good fixes.
  gpsAcc = poor ? 0 : gpsAccel(gpsAcc, gpsSpeed, v, (p.timestamp - gpsAt) / 1000);
  gpsSpeed = v; gpsAt = p.timestamp;
}

function startGps() {
  if (!gpsOn || gpsWatch != null) return;
  if (!navigator.geolocation) { toast(t('toast_gps_disabled')); setGps(false, true); return; }
  gpsWatch = navigator.geolocation.watchPosition(onFix, (e) => {
    if (e.code === 3) return; // timeout: just no new fix yet (standing still / indoors), not "GPS off"
    toast(t(e.code === 1 ? 'toast_gps_denied' : 'toast_gps_disabled'));
    if (e.code === 1) setGps(false, true);
  }, { enableHighAccuracy: true, maximumAge: 0, timeout: 15000 });
}

function stopGps() {
  if (gpsWatch != null) navigator.geolocation.clearWatch(gpsWatch);
  gpsWatch = null; gpsSpeed = NaN; lastFix = null;
}

function setGps(on, quiet = false) {
  gpsOn = on;
  localStorage.setItem('gps', on ? '1' : '0');
  btn.gps.classList.toggle('on', on);
  btn.gps.ariaLabel = t(on ? 'a11y_gps_on' : 'a11y_gps_off');
  if (on) startGps(); else stopGps();
  if (!quiet) toast(t(on ? 'toast_gps_on' : 'toast_gps_off'));
}
btn.gps.classList.toggle('on', gpsOn);
// Battery: no GPS while the page is hidden. Not before the location gate: coming back from Settings
// with the permission still pending, a refused watch turned GPS off for good.
let locReady = false;
document.addEventListener('visibilitychange', () => { if (document.hidden) stopGps(); else if (locReady) startGps(); });

// ---------- Events ----------
btn.rec.onclick = () => { keepAwake(); startRecording(); };
btn.stop.onclick = () => stopRecording();
btn.save.onclick = () => saveVideo();
btn.quality.onclick = (e) => { e.stopPropagation(); showQualityMenu(); };
btn.gps.onclick = () => setGps(!gpsOn);
btn.cc.onclick = () => showCountryPicker();
btn.zout.onclick = () => applyZoom(zoomShown() - 0.5);
btn.zin.onclick = () => applyZoom(zoomShown() + 0.5);
btn.lang.onclick = () => {
  // The language cannot change while recording.
  if (recording) { toast(t('toast_lang_rec')); return; }
  // A small list of the languages by their own names.
  const list = $('langList');
  list.textContent = '';
  for (const [code, name] of Object.entries(LANGS)) {
    const b = Object.assign(document.createElement('button'), { textContent: name, lang: code });
    if (code === getLang()) b.className = 'on';
    b.onclick = () => {
      $('langPanel').classList.remove('open');
      if (code === getLang() || recording) return;
      setLang(code);
      applyTexts();
    };
    list.append(b);
  }
  $('langPanel').classList.add('open');
};
$('langClose').onclick = () => $('langPanel').classList.remove('open');
$('langPanel').onclick = (e) => { if (e.target === $('langPanel')) $('langPanel').classList.remove('open'); };
btn.toggle.onclick = () => {
  controlsHidden = !controlsHidden;
  $('row').classList.toggle('hidden', controlsHidden);
  btn.toggle.classList.toggle('up', controlsHidden);
  btn.quality.style.visibility = controlsHidden ? 'hidden' : '';
  btn.gps.style.visibility = btn.quality.style.visibility;
  btn.cc.style.visibility = btn.quality.style.visibility;
  btn.plates.style.visibility = btn.quality.style.visibility;
  $('menu').classList.remove('open');
  applyTexts();
};
document.addEventListener('click', (e) => { if (!$('menu').contains(e.target)) $('menu').classList.remove('open'); });
$('aboutClose').onclick = () => $('about').classList.remove('open');
$('about').onclick = (e) => { if (e.target === $('about')) $('about').classList.remove('open'); };

// Two-finger zoom.
let pinchDist = 0, pinchZoom = 1;
const touchDist = (e) => Math.hypot(e.touches[0].clientX - e.touches[1].clientX, e.touches[0].clientY - e.touches[1].clientY);
stage.addEventListener('touchstart', (e) => { if (e.touches.length === 2) { pinchDist = touchDist(e); pinchZoom = zoomShown(); } }, { passive: true });
stage.addEventListener('touchmove', (e) => {
  if (e.touches.length === 2 && pinchDist) applyZoom(pinchZoom * (touchDist(e) / pinchDist));
  if (e.touches.length > 1) e.preventDefault();
}, { passive: false });
stage.addEventListener('touchend', (e) => { if (e.touches.length < 2) pinchDist = 0; }, { passive: true });
document.addEventListener('gesturestart', (e) => e.preventDefault());

// Keep the screen on (Android FLAG_KEEP_SCREEN_ON).
let wakeLock = null;
async function keepAwake() {
  if (wakeLock && !wakeLock.released) return;
  try { wakeLock = await navigator.wakeLock?.request('screen'); } catch {}
}

document.addEventListener('visibilitychange', () => {
  if (document.hidden) {
    // When going to the background, the recording is finished cleanly (bound to SAVE).
    stopRecording();
    return;
  }
  keepAwake();
  if (TEST_SRC || !camReady) return;
  if (!track || track.readyState === 'ended') { openCamera(); return; }
  // iOS may leave the camera video paused, or the track muted, after coming back: resume or reopen.
  video.play().catch(() => {});
  if (track.muted) setTimeout(() => { if (track?.muted && !document.hidden) openCamera(); }, 1500);
});

// iPhone turned: if the camera frames keep the old orientation, reopen the camera once for the new one.
let orientTimer = 0, orientFixed = null;
addEventListener('resize', () => {
  updateFrameRotation();
  applyVideoRotation();
  clearTimeout(orientTimer);
  orientTimer = setTimeout(() => {
    if (TEST_SRC || recording || !camReady || !video.videoWidth) return;
    const land = stage.clientWidth > stage.clientHeight;
    if (land !== video.videoWidth > video.videoHeight && orientFixed !== land) { orientFixed = land; openCamera(); }
  }, 1200);
});

// ---------- Setup ----------
/** sw.js adds COOP/COEP headers: the page reloads once for multithreaded WASM. */
async function ensureIsolation() {
  if (!('serviceWorker' in navigator)) return;
  try { await navigator.serviceWorker.register('./sw.js'); } catch { return; }
  // Safari: offline cache only; no reload/isolation.
  if (SAFARI || self.crossOriginIsolated || sessionStorage.getItem('coi-reload')) return;
  await navigator.serviceWorker.ready;
  if (!navigator.serviceWorker.controller) {
    await new Promise((r) => { navigator.serviceWorker.addEventListener('controllerchange', r, { once: true }); setTimeout(r, 3000); });
  }
  if (navigator.serviceWorker.controller) {
    sessionStorage.setItem('coi-reload', '1');
    location.reload();
    await new Promise(() => {});
  }
}

/** Download progress is shown on first launch; later launches use the cache. */
async function fetchWithProgress(urls, onProgress) {
  const sizes = urls.map(() => 0), got = urls.map(() => 0);
  const report = () => {
    const total = sizes.reduce((a, b) => a + b, 0);
    if (total) onProgress(Math.min(99, Math.round((100 * got.reduce((a, b) => a + b, 0)) / total)));
  };
  return Promise.all(urls.map(async (u, i) => {
    const res = await fetch(u);
    if (!res.ok) throw new Error(`${u}: ${res.status}`);
    sizes[i] = +res.headers.get('content-length') || 4e6;
    const reader = res.body.getReader(), parts = [];
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      parts.push(value);
      got[i] = Math.min(sizes[i], got[i] + value.length);
      report();
    }
    const out = new Uint8Array(parts.reduce((a, p) => a + p.length, 0));
    let o = 0;
    for (const p of parts) { out.set(p, o); o += p.length; }
    return out;
  }));
}

// Add to Home Screen card: iOS shows the Share steps, Chrome/Android gets an Install button.
let installEvt = null;
window.addEventListener('beforeinstallprompt', (e) => { e.preventDefault(); installEvt = e; showInstallHint(); });
window.addEventListener('appinstalled', () => $('hint').classList.remove('show'));

function showInstallHint() {
  const ios = /iphone|ipad|ipod/i.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
  const installed = navigator.standalone || matchMedia('(display-mode: standalone)').matches;
  const closedAt = +localStorage.getItem('hint-closed') || 0;
  if (installed || Date.now() - closedAt < 7 * 864e5 || !(ios || installEvt)) return; // shown again a week after closing
  const hint = $('hint');
  hint.classList.toggle('prompt', !ios && !!installEvt);
  hint.classList.add('show');
  $('hintClose').onclick = () => { hint.classList.remove('show'); localStorage.setItem('hint-closed', String(Date.now())); };
  $('hintInstall').onclick = async () => {
    hint.classList.remove('show');
    installEvt?.prompt();
    if ((await installEvt?.userChoice)?.outcome !== 'accepted') localStorage.setItem('hint-closed', String(Date.now()));
    installEvt = null;
  };
  clearTimeout(showInstallHint.timer);
  showInstallHint.timer = setTimeout(() => hint.classList.remove('show'), 20000);
}

async function openCamera() {
  try {
    await startCamera();
    setStatus('');
  } catch (e) {
    console.error('camera', e);
    if (e.name === 'NotAllowedError' && !stream) setStatus(t('toast_camera_required'), () => openCamera());
    else if (e.name === 'NotAllowedError') setStatus(t('status_tap'), () => openCamera()); // playback needs a tap
    else setStatus(`${t('toast_camera_failed')}\n${e.message}`, () => openCamera());
  }
}

/** WebAssembly SIMD support (same probe as wasm-feature-detect). */
function wasmSimd() {
  try {
    return WebAssembly.validate(new Uint8Array([0, 97, 115, 109, 1, 0, 0, 0, 1, 5, 1, 96, 0, 1, 123, 3, 2, 1, 0, 10, 10, 1, 8, 0, 65, 0, 253, 15, 253, 98, 11]));
  } catch { return false; }
}

async function boot() {
  applyTexts();
  // Show unexpected errors on screen (no console on a phone; can be reported with a screenshot).
  addEventListener('error', (e) => toast(`ERR ${e.message}`));
  addEventListener('unhandledrejection', (e) => toast(`ERR ${e.reason?.message || e.reason}`));
  if (!TEST_SRC && (!window.isSecureContext || !navigator.mediaDevices?.getUserMedia)) {
    // Safari opens the camera only on an https:// page (no camera when opened via http://IP).
    // In-app browsers (WhatsApp, Instagram...) may have no camera API even over https.
    setStatus(t(window.isSecureContext ? 'status_nocam' : 'status_https'));
    return;
  }
  // The ONNX Runtime build needs WebAssembly SIMD (iOS 16.4+); older iPhones get a clear message instead of a failed load.
  if (!wasmSimd()) { setStatus(t('status_old_ios')); return; }
  setRecordingUi(false);
  setSaveReady(false);
  showInstallHint();
  keepAwake();
  requestAnimationFrame(renderFrame);
  if ('requestVideoFrameCallback' in HTMLVideoElement.prototype) video.requestVideoFrameCallback(onVideoFrame);
  idb('readonly', (s) => s.get('last')).then((b) => { if (b && b.size > 1024 && !lastBlob) { lastBlob = b; setSaveReady(true); } }).catch(() => {});

  await ensureIsolation();
  await requireLocation();
  locReady = true;
  startGps();
  setStatus(t('status_loading'));
  let models;
  try {
    // The camera does not open while the models load: so the first frames are not wasted.
    models = await fetchWithProgress(['models/yolov8n_int8.onnx', 'models/plate_int8.onnx', 'models/plate_ocr.onnx', 'vendor/ort-wasm-simd-threaded.wasm'],
      (p) => setStatus(`${t('status_loading')}\n${p}%`));
    const threads = SAFARI ? 1 : clamp((navigator.hardwareConcurrency || 2) - 1, 1, 4);
    const detModel = models[0].slice(); // second copy in case the first attempt fails
    let first = null;
    try {
      first = new ModelWorker(threads);
      await first.load('det', models[0]);
      vehicleDet = first;
    } catch (e) {
      // Multithreaded WASM cannot allocate memory on some devices: retry with a single thread.
      console.warn('det threads', e);
      first?.w.terminate();
      const vw = new ModelWorker(1);
      await vw.load('det', detModel);
      vehicleDet = vw;
    }
  } catch (e) {
    console.error('model load', e);
    // Usually a dropped connection: tap reloads and continues from what is already cached.
    setStatus(`${t('status_model_failed')}\n${t('status_retry')}`, () => location.reload());
    toast(`${t('toast_model_failed')}: ${e.message}`);
    return;
  }
  setStatus(t('status_camera')); // until the permission prompt is answered
  await openCamera();
  detectLoop();
  // Plate detector + OCR on a single thread: no fighting with detection for the cores.
  try {
    const pw = new ModelWorker(1);
    await pw.load('plate', models[1]);
    await pw.load('ocr', models[2]);
    plateWorker = pw;
    console.log('plate/ocr ready');
  } catch (e) {
    console.warn('plate/ocr', e);
  }
}

boot();
