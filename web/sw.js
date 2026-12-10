// Offline support + cross-origin isolation (COOP/COEP): GitHub Pages cannot add
// headers, so they are added here; multithreaded WASM needs them.
// Bump the SHELL version when code changes; models/libraries stay in a separate cache.
const SHELL = 'shell-v29';
// Safari/iOS: no isolation (multithreaded WASM can crash the tab on iOS), same rule as app.js.
const UA = self.navigator.userAgent;
const SAFARI = /iP(hone|ad|od)/.test(UA) || (/Safari\//.test(UA) && !/Chrome|Chromium|Android|Edg\//.test(UA));
const ASSETS = 'assets-v1';
const SHELL_FILES = ['./', './index.html', './app.js', './tracker.js', './hud.js', './plate.js', './i18n.js', './i18n-more.js', './country.js', './platelog.js', './countries.json',
  './detector-worker.js', './frame-worker.js', './manifest.webmanifest', './icons/icon-192.png', './icons/apple-touch-icon.png', './THIRD_PARTY_LICENSES.txt',
  './fonts/ChakraPetch-SemiBold.ttf', './fonts/ChakraPetch-Bold.ttf'];

self.addEventListener('install', (e) => {
  e.waitUntil(caches.open(SHELL).then((c) => c.addAll(SHELL_FILES.map((u) => new Request(u, { cache: 'reload' })))));
  self.skipWaiting();
});

self.addEventListener('activate', (e) => {
  e.waitUntil((async () => {
    for (const k of await caches.keys()) if (k !== SHELL && k !== ASSETS) await caches.delete(k);
    await self.clients.claim();
  })());
});

function isolate(res) {
  if (SAFARI || !res || res.status !== 200 || res.type === 'opaque') return res;
  const h = new Headers(res.headers);
  h.set('Cross-Origin-Opener-Policy', 'same-origin');
  h.set('Cross-Origin-Embedder-Policy', 'require-corp');
  h.set('Cross-Origin-Resource-Policy', 'same-origin');
  return new Response(res.body, { status: res.status, statusText: res.statusText, headers: h });
}

self.addEventListener('fetch', (e) => {
  const req = e.request;
  const url = new URL(req.url);
  if (req.method !== 'GET' || url.origin !== location.origin) return;
  // Range requests (test video etc.) are not cached.
  if (req.headers.has('range') || req.destination === 'video') { e.respondWith(fetch(req).then(isolate)); return; }
  e.respondWith((async () => {
    const isShell = req.mode === 'navigate' || !/\/(models|vendor)\//.test(url.pathname);
    const cache = await caches.open(isShell ? SHELL : ASSETS);
    const hit = await cache.match(req, { ignoreSearch: req.mode === 'navigate' });
    if (hit) return isolate(hit);
    const res = await fetch(req);
    if (res.ok) cache.put(req, res.clone());
    return isolate(res);
  })());
});
