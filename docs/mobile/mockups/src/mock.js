// Mockup runtime: applies a theme (values copied from src/lib/design/themes.ts), swaps <i data-i="name">
// for the real Quire icons (served by render.mjs from src/lib/ui/icons.ts) and draws the Android system bars.
// Open a page with ?theme=dark|solarized-light|sepia&orient=landscape|portrait.
const THEMES = {
  dark: { dark: true, bg: '#1b1c1f', surface: '#222327', surface2: '#2a2b30', border: '#34353b', text: '#e8e4dc', muted: '#a19d95', accent: '#e2a85e', onAccent: '#1b1c1f', link: '#8fb8e8', selection: '#3a4b66', shadow: '#000000', danger: '#ef8a80', success: '#8cc79b', hl: ['#5f4c1c', '#2c4f36', '#284563', '#5c2f47'], blend: 'screen' },
  'solarized-light': { dark: false, bg: '#fdf6e3', surface: '#f6efda', surface2: '#eee8d5', border: '#e2dbc5', text: '#657b83', muted: '#7a8c92', accent: '#cb4b16', onAccent: '#fdf6e3', link: '#268bd2', selection: '#e4dcc3', shadow: '#586e75', danger: '#dc322f', success: '#859900', hl: ['#f6e3a1', '#dbe8b9', '#cfe2ef', '#f6d3d9'], blend: 'multiply' },
  sepia: { dark: false, bg: '#f3ead6', surface: '#ece2cc', surface2: '#e4d9c0', border: '#dccfb3', text: '#3f3121', muted: '#715f4a', accent: '#9a4a1c', onAccent: '#fbf5e8', link: '#2e5a86', selection: '#e0cfa6', shadow: '#3f3121', danger: '#a1301f', success: '#4f6f1f', hl: ['#f0d98a', '#d3dfae', '#cbd9e0', '#efcbc6'], blend: 'multiply' },
};

// Mobile-only icons, drawn on the same 20 grid / 1.5 stroke (proposed additions to icons.ts, DESIGN.md §2.8).
const EXTRA = {
  share: '<path d="M10 12.25V3M6.75 6.25 10 3l3.25 3.25"/><path d="M6.5 9H5.25A1.5 1.5 0 0 0 3.75 10.5v5.25a1.5 1.5 0 0 0 1.5 1.5h9.5a1.5 1.5 0 0 0 1.5-1.5V10.5A1.5 1.5 0 0 0 14.75 9H13.5"/>',
  'cloud-check': '<path d="M6 15.5a3.75 3.75 0 0 1-.6-7.45 4.75 4.75 0 0 1 9.2 1.2A3.15 3.15 0 0 1 14.25 15.5z"/><path d="m7.6 11.9 1.7 1.6 3.1-3.3"/>',
  brightness: '<circle cx="10" cy="10" r="3.25"/><path d="M10 2.75v1.5M10 15.75v1.5M2.75 10h1.5M15.75 10h1.5M4.9 4.9l1.05 1.05M14.05 14.05l1.05 1.05M4.9 15.1l1.05-1.05M14.05 5.95l1.05-1.05"/>',
  gesture: '<path d="M7.25 10.5V4.25a1.25 1.25 0 0 1 2.5 0V9.5"/><path d="M9.75 9V7.75a1.25 1.25 0 0 1 2.5 0V9.5M12.25 8.75a1.25 1.25 0 0 1 2.5 0v3.5a5 5 0 0 1-5 5h-.5a4.6 4.6 0 0 1-3.8-2L3.6 12.6a1.2 1.2 0 0 1 1.9-1.45l1.75 1.85"/>',
  storage: '<rect x="3" y="3.75" width="14" height="5" rx="1.25"/><rect x="3" y="11.25" width="14" height="5" rx="1.25"/><path d="M6 6.25h.01M6 13.75h.01"/>',
  qr: '<rect x="3" y="3" width="5.25" height="5.25" rx="1"/><rect x="11.75" y="3" width="5.25" height="5.25" rx="1"/><rect x="3" y="11.75" width="5.25" height="5.25" rx="1"/><path d="M11.75 11.75h2.5v2.5M17 11.75v.01M11.75 17h.01M14.25 17H17v-2.5"/>',
  'rotate-lock': '<rect x="6.25" y="2.75" width="7.5" height="14.5" rx="1.5"/><path d="M9 14.75h2"/><path d="M2.75 8.5a7.4 7.4 0 0 1 2-4M17.25 11.5a7.4 7.4 0 0 1-2 4"/>',
  devices: '<rect x="2.75" y="4.25" width="10.5" height="7.5" rx="1.25"/><path d="M5.5 15.25h5"/><rect x="14.25" y="6.75" width="3.5" height="8.5" rx="1"/>',
  phone: '<rect x="5.75" y="2.5" width="8.5" height="15" rx="1.75"/><path d="M9 14.75h2"/>',
};

const q = new URLSearchParams(location.search);
const t = THEMES[q.get('theme') || 'dark'];
const root = document.documentElement;
const vars = { bg: t.bg, surface: t.surface, 'surface-2': t.surface2, border: t.border, text: t.text, muted: t.muted, accent: t.accent, 'on-accent': t.onAccent, link: t.link, selection: t.selection, shadow: t.shadow, danger: t.danger, success: t.success, 'hl-yellow': t.hl[0], 'hl-green': t.hl[1], 'hl-blue': t.hl[2], 'hl-pink': t.hl[3], 'hl-blend': t.blend };
for (const [k, v] of Object.entries(vars)) root.style.setProperty(`--${k}`, v);
root.style.setProperty('color-scheme', t.dark ? 'dark' : 'light');
root.dataset.themeKind = t.dark ? 'dark' : 'light';
root.dataset.theme = q.get('theme') || 'dark';
if (q.get('orient')) root.dataset.orientation = q.get('orient');

function paintIcons(scope = document) {
  const all = { ...(window.QUIRE_ICONS || {}), ...EXTRA };
  for (const el of scope.querySelectorAll('i[data-i]')) {
    const name = el.dataset.i;
    const size = el.dataset.s || 24;
    const body = all[name];
    if (!body) { el.outerHTML = `<b style="color:red">?${name}</b>`; continue; }
    el.outerHTML = `<svg class="ic ${el.className}" width="${size}" height="${size}" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${body}</svg>`;
  }
}

// Android status bar (32dp) and gesture-navigation handle (24dp). data-sys="hidden" on <body> for immersive.
function systemBars() {
  for (const el of document.querySelectorAll('[data-statusbar]')) {
    el.classList.add('statusbar');
    el.innerHTML = `<span class="tabular">9:41</span><span class="sb-icons">
      <svg width="16" height="16" viewBox="0 0 16 16" fill="currentColor"><path d="M8 13.5 1 6.2a10 10 0 0 1 14 0z" opacity=".95"/></svg>
      <svg width="16" height="16" viewBox="0 0 16 16" fill="currentColor"><path d="M2 14h2.2V11H2zM5.3 14h2.2V8.5H5.3zM8.6 14h2.2V5.5H8.6zM11.9 14h2.2V2.5h-2.2z"/></svg>
      <svg width="24" height="16" viewBox="0 0 24 16" fill="none" stroke="currentColor"><rect x="1.5" y="3.5" width="18" height="9" rx="2.5"/><rect x="3.5" y="5.5" width="11" height="5" rx="1" fill="currentColor" stroke="none"/><path d="M21.5 6.5v3" stroke-linecap="round"/></svg>
    </span>`;
  }
  for (const el of document.querySelectorAll('[data-navbar]')) {
    el.classList.add('navbar');
    el.innerHTML = '<span class="nav-handle"></span>';
  }
}

function boot() {
  paintIcons();
  systemBars();
  document.fonts.ready.then(() => { document.body.dataset.ready = '1'; });
}
if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot);
else boot();
