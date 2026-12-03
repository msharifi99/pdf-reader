/**
 * The back stack (docs/mobile/DESIGN.md §3.5). Android back (button or gesture), Esc on a hardware keyboard, and
 * every in-app Back button go through `back.handle()`, which closes exactly ONE layer, top first. The app never
 * closes itself: with nothing left it goes to the background (`core.androidExitToHome()`).
 *
 *   const remove = back.push('sheet:sort', () => (open = false));   // when a layer opens
 *   remove();                                                       // when it closed by itself (idempotent)
 *   back.handle()                                                   // close the top layer; false = nothing to close
 *
 * Order of what `handle()` closes:
 *   1. light-dismiss popovers/menus and foreign <dialog>s (src/lib/ui), then shell overlays (shell/overlays)
 *   2. the most recently pushed layer here (text selection, sheet, side panel, reader, pushed screen... whoever pushed last)
 *   3. the shell's root handler (a non-Library tab switches to Library)
 *   4. nothing left: Android goes home (Esc does nothing)
 * Layers push in the order they open, so a sheet opened over the reader closes before the reader does.
 *
 * Predictive back (Android 13+): pass `{ gesture }` to animate while the finger is still down. It gets
 * ('progress', 0..1, edge) as the swipe moves and ('cancel', 0, edge) when the swipe is abandoned (restore). A commit
 * then arrives as a normal back: `close` runs and should animate on from where the gesture left the layer.
 * With nothing at all to close (Library, no layer), the system handles back itself (its back-to-home animation).
 */
import { untrack } from 'svelte';
import { core, coreEvents } from '../core/core';
import { closeTopLayer, overlays } from '../shell/overlays.svelte';
import type { BackGesture } from '../core/bindings';

export type GestureHandler = (phase: 'progress' | 'cancel', progress: number, edge: 'left' | 'right') => void;
interface Layer {
  id: string;
  close: () => void;
  gesture?: GestureHandler;
}

// raw: layers are compared by identity (a deep $state would hand back proxies)
let stack = $state.raw<Layer[]>([]);
// The truth for push/remove/handle. Reading `stack` from an effect teardown can see the value from before the current
// batch, so a layer pushed in the same tick (a menu item that opens Settings) was lost when the menu's layer was removed.
let items: Layer[] = [];
const set = (next: Layer[]) => untrack(() => (stack = items = next)); // untracked: layers are pushed from effects
let root: (() => boolean) | null = null;
let rootActive = $state<() => boolean>(() => false);
const counters = $state({ exits: 0 });

export const back = {
  /** Register an open layer. `close` must close it (back pressed); the returned function only unregisters it. */
  push(id: string, close: () => void, opts: { gesture?: GestureHandler } = {}): () => void {
    const layer: Layer = { id, close, gesture: opts.gesture };
    set([...items, layer]);
    return () => {
      if (items.includes(layer)) set(items.filter((l) => l !== layer));
    };
  },
  /** Close the top layer. Returns false when there was nothing to close. */
  handle(): boolean {
    if (closeTopLayer()) return true;
    const top = items[items.length - 1];
    if (top) {
      set(items.slice(0, -1));
      top.close();
      return true;
    }
    return root?.() ?? false;
  },
  /** The shell's last resort before leaving (tab → Library). `fn` returns true when it handled the back;
   *  `active` says (reactively) whether it would. */
  setRoot(fn: (() => boolean) | null, active: () => boolean = () => false): void {
    root = fn;
    rootActive = fn ? active : () => false;
  },
  /** Ids of the open layers, bottom first (reactive). */
  get layers(): readonly string[] {
    return stack.map((l) => l.id);
  },
  get depth(): number {
    return stack.length;
  },
  /** How many times back left the app (tests). */
  get exits(): number {
    return counters.exits;
  },
};

/** System back: one layer, or to the background when nothing is left (never finishes the activity). */
export function systemBack(): void {
  if (back.handle()) return;
  counters.exits++;
  void core.androidExitToHome().catch(() => {});
}

/** Predictive back: route the gesture to the layer a commit would close (not to light-dismiss popovers). */
let target: Layer | null = null;
export function onBackGesture(g: BackGesture): void {
  const edge = g.edge === 'right' ? 'right' : 'left';
  if (g.phase === 'start') target = domLayerOpen() || overlays.any ? null : (items[items.length - 1] ?? null);
  else if (g.phase === 'progress') target?.gesture?.('progress', Math.max(0, Math.min(1, g.progress ?? 0)), edge);
  else if (g.phase === 'cancel') {
    target?.gesture?.('cancel', 0, edge);
    target = null;
  } else target = null; // commit: onBackPressed follows and closes it
}

const domLayerOpen = () =>
  typeof document !== 'undefined' && !!document.querySelector('[popover]:popover-open:not([role=tooltip]), dialog[open]');

/** Called by installPlatform. */
export function installBack(): () => void {
  const offs: (() => void)[] = [];
  let gone = false;
  const keep = (p: Promise<() => void>) => void p.then((u) => (gone ? u() : offs.push(u)));
  keep(coreEvents.onBackPressed(systemBack));
  keep(coreEvents.onBackGesture(onBackGesture));

  // Intercept back only while something can take it; otherwise the system plays its back-to-home animation (§3.5 #11).
  // Popovers and <dialog>s are not reactive: re-check after anything that can open one.
  const dom = $state({ tick: 0 });
  const bump = () => dom.tick++;
  for (const ev of ['toggle', 'close', 'focusin', 'pointerup', 'keyup']) {
    document.addEventListener(ev, bump, true);
    offs.push(() => document.removeEventListener(ev, bump, true));
  }
  offs.push(
    $effect.root(() => {
      let last: boolean | null = null;
      $effect(() => {
        void dom.tick;
        const on = stack.length > 0 || rootActive() || overlays.any || domLayerOpen();
        if (on === last) return;
        last = on;
        void core.androidBackIntercept(on).catch(() => {});
      });
    }),
  );
  return () => {
    gone = true;
    offs.forEach((f) => f());
  };
}
