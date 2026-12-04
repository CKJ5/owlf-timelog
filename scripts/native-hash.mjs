// Fingerprint of everything that only a new APK can change (native Java/resources/manifest, plugins, icons).
// The APK carries it; the release notes carry it too. Same hash = web-only change = silent hot-update.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

const root = process.cwd();
const h = crypto.createHash('sha256');

function walk(dir, out = []) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true }).sort((a, b) => a.name.localeCompare(b.name))) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) walk(p, out); else out.push(p);
  }
  return out;
}
const files = [
  ...walk(path.join(root, 'native')).filter(f => !f.endsWith('README.md')),
  path.join(root, 'capacitor.config.json'),
  ...['icon-192.png', 'icon-512.png', 'favicon.png', 'badge-72.png'].map(f => path.join(root, f)),
].filter(f => fs.existsSync(f));
for (const f of files) {
  h.update(path.relative(root, f).split(path.sep).join('/') + '\0');
  h.update(fs.readFileSync(f));
  h.update('\0');
}
const pkg = JSON.parse(fs.readFileSync(path.join(root, 'package.json'), 'utf8'));
h.update(JSON.stringify(pkg.dependencies || {}));
process.stdout.write(h.digest('hex').slice(0, 12));
