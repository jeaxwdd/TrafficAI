// Local server to try the web version on a PC: node tools/serve_web.mjs
// http://localhost:8123        -> with the camera (webcam)
// http://localhost:8123/?src=_t/videoplayback.mp4  -> a video from the project root instead of the camera
// localhost counts as "secure": camera and service worker work without HTTPS.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const web = path.join(root, 'web');
const port = +(process.argv[2] || 8123);
const types = {
  '.html': 'text/html', '.js': 'text/javascript', '.mjs': 'text/javascript', '.wasm': 'application/wasm',
  '.onnx': 'application/octet-stream', '.png': 'image/png', '.webmanifest': 'application/manifest+json',
  '.mp4': 'video/mp4', '.webm': 'video/webm', '.mov': 'video/quicktime',
};

http.createServer((req, res) => {
  const p = decodeURIComponent(new URL(req.url, 'http://x').pathname);
  const isTest = p.startsWith('/_t/');
  const base = isTest ? root : web;
  const file = path.join(base, isTest ? p.slice(4) : p.endsWith('/') ? `${p}index.html` : p);
  // The project root holds the signing key: /_t/ serves only videos and cannot leave the root.
  if (!file.startsWith(base + path.sep) || (isTest && !/\.(mp4|webm|mov)$/i.test(file))) { res.writeHead(403); res.end(); return; }
  fs.stat(file, (err, st) => {
    if (err || !st.isFile()) { res.writeHead(404); res.end(); return; }
    const type = types[path.extname(file).toLowerCase()] || 'application/octet-stream';
    // Range requests for video seeking.
    const m = req.headers.range && /bytes=(\d*)-(\d*)/.exec(req.headers.range);
    if (m) {
      const start = +m[1] || 0, end = m[2] ? +m[2] : st.size - 1;
      res.writeHead(206, { 'Content-Type': type, 'Content-Range': `bytes ${start}-${end}/${st.size}`, 'Accept-Ranges': 'bytes', 'Content-Length': end - start + 1 });
      fs.createReadStream(file, { start, end }).pipe(res);
      return;
    }
    res.writeHead(200, { 'Content-Type': type, 'Content-Length': st.size, 'Accept-Ranges': 'bytes', 'Cache-Control': 'no-cache' });
    fs.createReadStream(file).pipe(res);
  });
}).listen(port, '127.0.0.1', () => console.log(`TrafficAI web: http://localhost:${port}  (video: http://localhost:${port}/?src=_t/videoplayback.mp4)`));
