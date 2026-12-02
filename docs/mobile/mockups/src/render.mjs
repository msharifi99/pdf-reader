// Renders the mobile mockups to PNG. Run from the repo root:
//   node docs/mobile/mockups/src/render.mjs            (all)
//   node docs/mobile/mockups/src/render.mjs phone-library   (names containing the filter)
// Serves the repo root over HTTP (fonts + tokens + fixture covers resolve by absolute path) and injects
// the real icon set from src/lib/ui/icons.ts as /__icons.js.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { chromium } from '@playwright/test';

const here = path.dirname(fileURLToPath(import.meta.url));
const repo = path.resolve(here, '../../../..');
const out = path.resolve(here, '..');
const { icons } = await import(pathToFileURL(path.join(repo, 'src/lib/ui/icons.ts')).href);

const PHONE = { width: 412, height: 915, dsf: 2 };
const TAB_L = { width: 1280, height: 800, dsf: 1, orient: 'landscape' };
const TAB_P = { width: 800, height: 1280, dsf: 1, orient: 'portrait' };
const THEMES = ['dark', 'solarized-light'];

// [page file (src/<name>.html), viewport, themes]
const SHOTS = [
  ['phone-library', PHONE, THEMES],
  ['phone-library-empty', PHONE, ['dark']],
  ['phone-book-sheet', PHONE, THEMES],
  ['phone-reader-epub', PHONE, THEMES],
  ['phone-reader-reading', PHONE, THEMES],
  ['phone-contents', PHONE, THEMES],
  ['phone-typography', PHONE, THEMES],
  ['phone-selection', PHONE, THEMES],
  ['phone-lookup', PHONE, THEMES],
  ['phone-highlights', PHONE, THEMES],
  ['phone-settings', PHONE, THEMES],
  ['phone-sync-pair', PHONE, THEMES],
  ['phone-sync-status', PHONE, THEMES],
  ['tablet-library', TAB_L, THEMES],
  ['tablet-library', TAB_P, ['dark']],
  ['tablet-reader-pdf', TAB_L, THEMES],
  ['tablet-reader-panel', TAB_L, THEMES],
  ['tablet-reader-epub', TAB_P, ['dark']],
  ['tablet-settings', TAB_L, THEMES],
];

const types = { '.html': 'text/html', '.css': 'text/css', '.js': 'text/javascript', '.mjs': 'text/javascript', '.woff2': 'font/woff2', '.jpg': 'image/jpeg', '.png': 'image/png', '.svg': 'image/svg+xml' };
const server = http.createServer((req, res) => {
  const url = decodeURIComponent(new URL(req.url, 'http://x').pathname);
  if (url === '/__icons.js') {
    res.writeHead(200, { 'content-type': 'text/javascript' });
    return res.end(`window.QUIRE_ICONS=${JSON.stringify(icons)};`);
  }
  const file = path.join(repo, url);
  if (!file.startsWith(repo) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) { res.writeHead(404); return res.end(); }
  res.writeHead(200, { 'content-type': types[path.extname(file)] || 'application/octet-stream' });
  fs.createReadStream(file).pipe(res);
});
await new Promise((r) => server.listen(0, '127.0.0.1', r));
const base = `http://127.0.0.1:${server.address().port}/docs/mobile/mockups/src/`;

const filter = process.argv[2];
const browser = await chromium.launch();
let n = 0;
for (const [name, vp, themes] of SHOTS) {
  if (filter && !name.includes(filter)) continue;
  if (!fs.existsSync(path.join(here, `${name}.html`))) { console.warn('skip (no page)', name); continue; }
  for (const theme of themes) {
    const ctx = await browser.newContext({ viewport: { width: vp.width, height: vp.height }, deviceScaleFactor: vp.dsf });
    const page = await ctx.newPage();
    page.on('pageerror', (e) => console.error(name, e.message));
    await page.goto(`${base}${name}.html?theme=${theme}${vp.orient ? `&orient=${vp.orient}` : ''}`);
    await page.waitForSelector('body[data-ready]');
    await page.waitForTimeout(150);
    const suffix = vp.orient ? `-${vp.orient}` : '';
    const file = path.join(out, `${name}${suffix}-${theme}.png`);
    await page.screenshot({ path: file });
    console.log('wrote', path.relative(repo, file));
    n++;
    await ctx.close();
  }
}
await browser.close();
server.close();
console.log(`${n} screenshots`);
