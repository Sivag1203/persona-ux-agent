// Zero-dependency static server for the Pinecone Demo Shop.
// Serves ./site at /a/ (original, planted issues) and /b/ (improved). Same files; the variant is read from the path.
// POST /api/support returns a synthetic ticket reference. Nothing is stored or sent anywhere.
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { extname, join, normalize, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('./site', import.meta.url)));
const port = Number(process.env.PORT || 8081);
const types = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml', '.png': 'image/png', '.ico': 'image/x-icon', '.json': 'application/json' };

function send(res, status, body, type = 'text/plain; charset=utf-8') {
  res.writeHead(status, { 'Content-Type': type, 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' });
  res.end(body);
}

const server = createServer(async (req, res) => {
  const url = new URL(req.url, 'http://localhost');
  const path = decodeURIComponent(url.pathname);

  if (path === '/health') { return send(res, 200, JSON.stringify({ status: 'UP' }), 'application/json'); }
  if (path === '/api/support' && req.method === 'POST') {
    let size = 0;
    req.on('data', (c) => { size += c.length; if (size > 10_000) { req.destroy(); } });
    req.on('end', () => send(res, 200, JSON.stringify({ ticket: 'T-' + Math.floor(1000 + Math.random() * 9000) }), 'application/json'));
    return;
  }
  if (path === '/' ) { res.writeHead(302, { Location: '/a/' }); return res.end(); }

  const m = /^\/(a|b)(\/.*)?$/.exec(path);
  if (!m) { return send(res, 404, 'Not found'); }
  if (m[2] === undefined) { res.writeHead(302, { Location: `/${m[1]}/` }); return res.end(); }
  let rel = m[2] === '/' ? '/index.html' : m[2];
  const file = normalize(join(root, rel));
  if (!file.startsWith(root + sep)) { return send(res, 403, 'Forbidden'); }
  try {
    const body = await readFile(file);
    send(res, 200, body, types[extname(file)] || 'application/octet-stream');
  } catch {
    send(res, 404, 'Not found');
  }
});

server.listen(port, () => console.log(`Pinecone Demo Shop on http://localhost:${port}/a/ and /b/`));
