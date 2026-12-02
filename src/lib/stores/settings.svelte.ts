/**
 * App settings: typed, defaulted, persisted. One setting key per top-level field, so the core's
 * `get_setting(key)` / `set_setting(key, value)` map 1:1.
 *
 *   import { settings } from '../stores/settings.svelte';
 *   settings.value.theme                 // reactive read
 *   settings.set('theme', 'sepia')       // write + debounced persist
 *   settings.update('typography', (t) => ({ ...t, fontSize: 20 }))
 *   await settings.ready                 // after boot load
 *
 * Adapter: the core (`getAllSettings` / `setSetting`) when the bindings have it, else localStorage.
 * `settings.adapterKind` says which one is active.
 */
import type { Flow, TypographyProfile } from '../engines/types';
import type { KeymapDiff } from '../commands';
import type { ThemeSeed } from '../design/themes';
import { defaultTypography } from '../design/fonts';
import { core, coreEvents, type Unlisten } from '../core/core';
import { onFlush } from '../core/flush';
import { detectForm } from '../platform/form';

export type PageTint = 'smart' | 'invert' | 'original';
export type ComicMode = 'single' | 'double' | 'webtoon';

export interface NamedTypography {
  id: string;
  name: string;
  profile: TypographyProfile;
}

export interface CustomThemeSeed extends ThemeSeed {
  id: string;
}

export interface Settings {
  /** theme id used when not following Windows */
  theme: string;
  followSystem: boolean;
  lightTheme: string;
  darkTheme: string;
  customThemes: CustomThemeSeed[];
  /** forces reduced motion on; off = follow Windows */
  reduceMotion: boolean;
  pageTint: PageTint;
  flowPdf: Flow;
  flowReflow: Flow;
  comicMode: ComicMode;
  pageAnimations: boolean;
  /** ms of idle before the reader chrome fades */
  chromeHideDelay: number;
  /** the global Typography Profile (what reflowable books use unless overridden per book) */
  typography: TypographyProfile;
  typographyProfiles: NamedTypography[];
  /** id of the named profile `typography` mirrors; null = unnamed "Default" */
  activeTypographyProfile: string | null;
  /** user keymap diff (KeymapDiff); null = shipped defaults */
  keymap: KeymapDiff | null;
  /** library home: cover grid or compact list, and the sort order (T7) */
  library: { view: 'grid' | 'list'; sort: 'recent' | 'added' | 'title' | 'author' | 'progress'; reverse: boolean };
  /** reader conveniences (T8): progress line, sidebar, ruler, auto-scroll */
  reader: ReaderPrefs;
  /** Android only (phone and tablet): docs/mobile/DESIGN.md §5.6. The desktop never reads it. */
  mobile: MobilePrefs;
}

/** Android settings with no desktop counterpart. Defaults are DESIGN.md §5.6's bold values. */
export interface MobilePrefs {
  /** reader tap zones: back/next at the edges, the left/right half, top/bottom half, or every tap goes forward */
  tapZones: 'edges' | 'halves' | 'topBottom' | 'forward';
  /** swap the back and next sides */
  mirrorTapZones: boolean;
  pageTurn: 'slide' | 'fade' | 'none';
  /** pinch changes the text size in reflowable books */
  pinchText: boolean;
  /** double-tap zooms fixed-layout pages */
  doubleTapZoom: boolean;
  /** volume keys turn pages while a book is open and read-aloud is off */
  volumeKeys: boolean;
  /** keep the screen on while reading: off, until 10 min without a touch, or always */
  keepScreenOn: 'off' | '10min' | 'always';
  /** keep the system status bar (clock, battery) while reading */
  showStatusBar: boolean;
  statusLeft: 'chapterLeft' | 'bookLeft' | 'chapter' | 'clock' | 'none';
  statusRight: 'page' | 'percent' | 'pagesLeft' | 'none';
  /** tablet: a two-page spread in landscape when the window is wide enough */
  twoPagesLandscape: boolean;
  comicDirection: 'ltr' | 'rtl';
  openLastBook: boolean;
  /** reader brightness 0..1, null = follow the system */
  brightness: number | null;
  /** read-aloud turns pages as it goes */
  readAloudTurnPages: boolean;
  /** the Wikipedia tab in lookups (only the selected words are sent, and only when the tab is opened) */
  wikipedia: boolean;
  showContinueReading: boolean;
  /** full-text indexing in the background */
  indexing: boolean;
  indexOnlyWhileCharging: boolean;
  /** WorkManager job (every 6 h, network required, battery not low) that syncs while Quire is closed */
  backgroundSync: boolean;
  /** the Quire Server address last typed, to prefill pairing */
  lastServer: string;
}

export const MOBILE_DEFAULTS: Readonly<MobilePrefs> = Object.freeze({
  tapZones: 'edges' as const,
  mirrorTapZones: false,
  pageTurn: 'slide' as const,
  pinchText: true,
  doubleTapZoom: true,
  volumeKeys: false,
  keepScreenOn: '10min' as const,
  showStatusBar: false,
  statusLeft: 'chapterLeft' as const,
  statusRight: 'page' as const,
  twoPagesLandscape: true,
  comicDirection: 'ltr' as const,
  openLastBook: false,
  brightness: null,
  readAloudTurnPages: true,
  wikipedia: true,
  showContinueReading: true,
  indexing: true,
  indexOnlyWhileCharging: false,
  backgroundSync: true,
  lastServer: '',
});

export interface ReaderPrefs {
  /** keep the 2px progress line visible while the chrome is hidden */
  progressLine: boolean;
  sidebarWidth: number;
  sidebarTab: 'toc' | 'pages';
  /** reading ruler band height, px */
  rulerHeight: number;
  /** auto-scroll speed in scrolled flows, px/s */
  autoScrollSpeed: number;
  /** auto page-turn interval in paginated flows, s */
  autoTurnSeconds: number;
}

const FORM = (() => {
  try {
    return detectForm();
  } catch {
    return null; // no window (unit tests)
  }
})();

/** Where Android's defaults differ from the desktop's (DESIGN.md §2.1 reading defaults, §5.6). */
const FORM_DEFAULTS: Partial<Settings> = FORM
  ? {
      followSystem: true,
      pageTint: 'smart',
      typography: { ...defaultTypography, fontSize: FORM === 'phone' ? 17 : 20, paragraphSpacing: 0, textIndent: 1.4 },
    }
  : {};

export const SETTINGS_DEFAULTS: Readonly<Settings> = Object.freeze({
  theme: 'dark',
  followSystem: false,
  lightTheme: 'solarized-light',
  darkTheme: 'dark',
  customThemes: [],
  reduceMotion: false,
  pageTint: 'original',
  flowPdf: 'scrolled',
  flowReflow: 'paginated',
  comicMode: 'single',
  pageAnimations: true,
  chromeHideDelay: 2000,
  typography: defaultTypography,
  typographyProfiles: [],
  activeTypographyProfile: null,
  keymap: null,
  library: { view: 'grid' as const, sort: 'recent' as const, reverse: false },
  reader: { progressLine: true, sidebarWidth: 300, sidebarTab: 'toc' as const, rulerHeight: 84, autoScrollSpeed: 40, autoTurnSeconds: 20 },
  mobile: { ...MOBILE_DEFAULTS },
  ...FORM_DEFAULTS,
});

export type SettingKey = keyof Settings;

export interface SettingsAdapter {
  readonly kind: 'core' | 'localStorage' | 'memory';
  loadAll(): Promise<Record<string, unknown>>;
  save(key: string, value: unknown): Promise<void>;
}

/** tauri-specta returns `{status, data|error}` for fallible commands; accept both shapes. */
function unwrap<T>(r: unknown): T {
  if (r && typeof r === 'object' && 'status' in r) {
    const o = r as { status: string; data?: T; error?: unknown };
    if (o.status === 'error') throw o.error;
    return o.data as T;
  }
  return r as T;
}

type LooseCore = Record<string, ((...a: unknown[]) => Promise<unknown>) | undefined>;

export function coreAdapter(): SettingsAdapter | null {
  const c = core as unknown as LooseCore;
  const getAll = c.getAllSettings;
  const set = c.setSetting;
  if (typeof getAll !== 'function' || typeof set !== 'function') return null;
  return {
    kind: 'core',
    loadAll: async () => unwrap<Record<string, unknown>>(await getAll()) ?? {},
    save: async (key, value) => void unwrap(await set(key, value)),
  };
}

export function localStorageAdapter(prefix = 'quire.setting.'): SettingsAdapter {
  return {
    kind: 'localStorage',
    loadAll: async () => {
      const out: Record<string, unknown> = {};
      try {
        for (let i = 0; i < localStorage.length; i++) {
          const k = localStorage.key(i);
          if (!k?.startsWith(prefix)) continue;
          try {
            out[k.slice(prefix.length)] = JSON.parse(localStorage.getItem(k)!);
          } catch {
            /* one corrupt key never blocks the rest */
          }
        }
      } catch {
        /* storage unavailable */
      }
      return out;
    },
    save: async (key, value) => {
      localStorage.setItem(prefix + key, JSON.stringify(value));
    },
  };
}

export function memoryAdapter(initial: Record<string, unknown> = {}): SettingsAdapter {
  const data = { ...initial };
  return { kind: 'memory', loadAll: async () => ({ ...data }), save: async (k, v) => void (data[k] = v) };
}

/** Keep only stored values whose shape matches the default (storage is a trust boundary). */
export function sanitize(raw: Record<string, unknown>): Partial<Settings> {
  const out: Record<string, unknown> = {};
  for (const key of Object.keys(SETTINGS_DEFAULTS) as SettingKey[]) {
    const def = SETTINGS_DEFAULTS[key] as unknown;
    const v = raw[key];
    if (v === undefined) continue;
    if (key === 'keymap' || key === 'activeTypographyProfile') {
      if (v === null || typeof v === (key === 'keymap' ? 'object' : 'string')) out[key] = v;
    } else if (Array.isArray(def)) {
      if (Array.isArray(v)) out[key] = v.filter((x) => x && typeof x === 'object' && typeof (x as { id?: unknown }).id === 'string');
    } else if (def && typeof def === 'object') {
      if (v && typeof v === 'object' && !Array.isArray(v)) out[key] = { ...(def as object), ...(v as object) };
    } else if (typeof v === typeof def) out[key] = v;
  }
  return out as Partial<Settings>;
}

const clone = <T>(v: T): T => structuredClone(v);

class SettingsStore {
  value = $state<Settings>(clone(SETTINGS_DEFAULTS) as Settings);
  adapterKind = $state<SettingsAdapter['kind']>('memory');
  ready: Promise<void>;
  #adapter: SettingsAdapter = memoryAdapter();
  #timers = new Map<string, ReturnType<typeof setTimeout>>();
  #resolve!: () => void;
  #remote = new Set<(key: SettingKey | null) => void>();
  #unlisten: Unlisten[] = [];
  #offFlush: (() => void) | undefined;

  constructor() {
    this.ready = new Promise((r) => (this.#resolve = r));
  }

  /** Load once at boot. Falls back to localStorage if the core adapter fails. */
  async init(adapter?: SettingsAdapter): Promise<void> {
    const chosen = adapter ?? coreAdapter() ?? localStorageAdapter();
    let raw: Record<string, unknown> = {};
    try {
      raw = await chosen.loadAll();
      this.#adapter = chosen;
    } catch (err) {
      console.warn('[settings] core load failed, using localStorage', err);
      this.#adapter = localStorageAdapter();
      raw = await this.#adapter.loadAll();
    }
    this.adapterKind = this.#adapter.kind;
    Object.assign(this.value, sanitize(raw));
    this.#resolve();
    if (this.#adapter.kind === 'core') this.#listen();
    this.#offFlush ??= onFlush(() => this.flush());
  }

  /**
   * Load everything again and replace every value (keys missing from storage fall back to the default).
   * After a backup restore, which swaps the whole settings table under us.
   */
  async reload(): Promise<void> {
    let raw: Record<string, unknown>;
    try {
      raw = await this.#adapter.loadAll();
    } catch (err) {
      console.warn('[settings] reload failed', err);
      return;
    }
    for (const t of this.#timers.values()) clearTimeout(t);
    this.#timers.clear();
    Object.assign(this.value, clone(SETTINGS_DEFAULTS), sanitize(raw));
    for (const f of [...this.#remote]) f(null);
  }

  /** Called when a value changed because another window wrote it, or everything was reloaded (`null`). */
  onRemote(cb: (key: SettingKey | null) => void): () => void {
    this.#remote.add(cb);
    return () => this.#remote.delete(cb);
  }

  #listen() {
    this.#unlisten.forEach((f) => f());
    this.#unlisten = [];
    try {
      void coreEvents.onSettingsChanged((k, v) => this.#applyRemote(k, v)).then((f) => this.#unlisten.push(f), () => {});
      void coreEvents.onBackupRestored(() => void this.reload()).then((f) => this.#unlisten.push(f), () => {});
    } catch {
      /* no event channel (unit tests): this window just doesn't hear the others */
    }
  }

  #applyRemote(key: string, value: unknown) {
    if (!(key in SETTINGS_DEFAULTS)) return;
    const k = key as SettingKey;
    if (this.#timers.has(k)) return; // a newer edit here is waiting to be written: it wins
    const next = value === null ? clone(SETTINGS_DEFAULTS[k]) : sanitize({ [k]: value })[k];
    if (next === undefined || JSON.stringify($state.snapshot(this.value[k])) === JSON.stringify(next)) return;
    this.value[k] = next as never;
    for (const f of [...this.#remote]) f(k);
  }

  get<K extends SettingKey>(key: K): Settings[K] {
    return this.value[key];
  }

  set<K extends SettingKey>(key: K, v: Settings[K]): void {
    this.value[key] = v;
    this.#schedule(key);
  }

  update<K extends SettingKey>(key: K, fn: (v: Settings[K]) => Settings[K]): void {
    this.set(key, fn($state.snapshot(this.value[key]) as Settings[K]));
  }

  reset(key: SettingKey): void {
    this.set(key, clone(SETTINGS_DEFAULTS[key]) as never);
  }

  /** Persist everything pending now (page hide, tests). */
  async flush(): Promise<void> {
    const keys = [...this.#timers.keys()];
    for (const k of keys) clearTimeout(this.#timers.get(k));
    this.#timers.clear();
    await Promise.all(keys.map((k) => this.#persist(k as SettingKey)));
  }

  #schedule(key: SettingKey) {
    clearTimeout(this.#timers.get(key));
    // sliders fire continuously; one write per pause
    this.#timers.set(
      key,
      setTimeout(() => {
        this.#timers.delete(key);
        void this.#persist(key);
      }, 150),
    );
  }

  async #persist(key: SettingKey, retry = true) {
    try {
      await this.#adapter.save(key, $state.snapshot(this.value[key]));
    } catch (err) {
      console.error(`[settings] could not save "${key}"`, err);
      // a busy database is the usual reason: one more try shortly, unless a newer edit already queued its own write
      if (retry) setTimeout(() => !this.#timers.has(key) && void this.#persist(key, false), 1000);
    }
  }
}

export const settings = new SettingsStore();
