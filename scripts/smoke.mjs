// Smoke test: load the app in headless Chromium, visit every tab, fail on uncaught JS errors.
import { chromium } from 'playwright';
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';

const root = process.cwd();
const types = { '.html': 'text/html', '.js': 'text/javascript', '.json': 'application/json', '.png': 'image/png', '.svg': 'image/svg+xml', '.css': 'text/css', '.webmanifest': 'application/manifest+json' };
const server = http.createServer((req, res) => {
  let p = decodeURIComponent(req.url.split('?')[0]);
  if (p === '/') p = '/index.html';
  const f = path.join(root, p);
  if (!f.startsWith(root) || !fs.existsSync(f) || fs.statSync(f).isDirectory()) { res.writeHead(404); return res.end(); }
  let body = fs.readFileSync(f);
  if (p === '/index.html') body = Buffer.from(body.toString().replace(/__APP_VERSION__/g, 'smoke').replace(/__BUILD_ID__/g, 'smoke'));
  res.writeHead(200, { 'content-type': types[path.extname(f)] || 'application/octet-stream' });
  res.end(body);
}).listen(0);
await new Promise(r => server.once('listening', r));
const port = server.address().port;

const browser = await chromium.launch();
const ctx = await browser.newContext({ viewport: { width: 390, height: 844 }, serviceWorkers: 'block' });
await ctx.route(u => !['localhost', '127.0.0.1'].includes(new URL(u).hostname), r => r.abort());
const page = await ctx.newPage();
const errors = [];
page.on('pageerror', e => errors.push('pageerror: ' + e.message));
page.on('console', m => { if (m.type() === 'error' && /TypeError|ReferenceError|SyntaxError|RangeError/.test(m.text())) errors.push('console: ' + m.text()); });

await page.goto(`http://localhost:${port}/`);
await page.waitForTimeout(2500);
const tabs = await page.locator('.tab-btn').count();
for (let i = 0; i < tabs; i++) {
  await page.locator('.tab-btn').nth(i).click();
  await page.waitForTimeout(600);
}
const checks = await page.evaluate(() => ({
  pages: document.querySelectorAll('#page-container > .page').length,
  pose: typeof window.poseSVG === 'function' && window.poseSVG('Squat').length > 0,
}));
await browser.close();
server.close();

if (checks.pages < 4) errors.push('expected at least 4 pages, found ' + checks.pages);
if (!checks.pose) errors.push('poseSVG is missing or returned nothing');
if (errors.length) { console.error('SMOKE TEST FAILED:\n' + errors.join('\n')); process.exit(1); }
console.log(`Smoke test passed: ${tabs} tabs visited, no uncaught errors.`);
