// Minimal static server for the assembled web tree (development and small installs; Tomcat or IIS can serve web/ too).
// Binds to 127.0.0.1 by default: users reach the UI through the gateway (port 8080), which forwards / and /remotes/** here.
// Usage: node scripts/serve-web.mjs [dir] [port]   (defaults: ./web, 8090; TRE_WEB_HOST to change the bind address)
import { createReadStream, existsSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize, resolve, sep } from 'node:path';

const dir = resolve(process.argv[2] ?? join(import.meta.dirname, '..', 'web'));
const port = Number(process.argv[3] ?? process.env.TRE_WEB_PORT ?? 8090);
const host = process.env.TRE_WEB_HOST ?? '127.0.0.1';
if (!existsSync(join(dir, 'index.html'))) {
  console.error(`${dir}/index.html not found - run "npm run build:web" first.`);
  process.exit(1);
}

const TYPES = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8', '.json': 'application/json; charset=utf-8', '.svg': 'image/svg+xml', '.png': 'image/png',
  '.ico': 'image/x-icon', '.woff2': 'font/woff2', '.txt': 'text/plain; charset=utf-8', '.map': 'application/json',
};
// Hashed bundle names never change content; entry points must always be re-checked so a deploy is picked up.
const HASHED = /(-[A-Z0-9]{8}|\.[A-Za-z0-9_-]{10})\.(js|css|mjs)$/;

createServer((req, res) => {
  if (req.method !== 'GET' && req.method !== 'HEAD') {
    res.writeHead(405, { Allow: 'GET, HEAD' }).end();
    return;
  }
  let path;
  try {
    path = decodeURIComponent(new URL(req.url ?? '/', 'http://x').pathname);
  } catch {
    res.writeHead(400).end();
    return;
  }
  let file = normalize(join(dir, path));
  if (file !== dir && !file.startsWith(dir + sep)) {
    res.writeHead(403).end();
    return;
  }
  if (path.startsWith('/WEB-INF') || path.startsWith('/META-INF') || !existsSync(file) || statSync(file).isDirectory()) {
    // A missing asset under /remotes is a real 404; anything else is a client-side route served by the shell.
    if (path.startsWith('/remotes/') || extname(path)) {
      res.writeHead(404, { 'Content-Type': 'text/plain' }).end('Not found');
      return;
    }
    file = join(dir, 'index.html');
  }
  res.writeHead(200, {
    'Content-Type': TYPES[extname(file)] ?? 'application/octet-stream',
    'Cache-Control': HASHED.test(file) ? 'public, max-age=31536000, immutable' : 'no-cache',
    'X-Content-Type-Options': 'nosniff',
  });
  if (req.method === 'HEAD') {
    res.end();
    return;
  }
  createReadStream(file).pipe(res);
}).listen(port, host, () => console.log(`TRE web: ${dir} on http://${host}:${port}`));
