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
 */
import { untrack } from 'svelte';
import { core, coreEvents } from '../core/core';
import { closeTopLayer } from '../shell/overlays.svelte';

interface Layer {
  id: string;
  close: () => void;
}

// raw: layers are compared by identity (a deep $state would hand back proxies)
let stack = $state.raw<Layer[]>([]);
let root: (() => boolean) | null = null;
const counters = $state({ exits: 0 });

export const back = {
  /** Register an open layer. `close` must close it (back pressed); the returned function only unregisters it. */
  push(id: string, close: () => void): () => void {
    const layer: Layer = { id, close };
    // untracked: layers are pushed from effects, which must not come to depend on the stack
    untrack(() => (stack = [...stack, layer]));
    return () =>
      untrack(() => {
        if (stack.includes(layer)) stack = stack.filter((l) => l !== layer);
      });
  },
  /** Close the top layer. Returns false when there was nothing to close. */
  handle(): boolean {
    if (closeTopLayer()) return true;
    const top = untrack(() => stack[stack.length - 1]);
    if (top) {
      untrack(() => (stack = stack.slice(0, -1)));
      top.close();
      return true;
    }
    return root?.() ?? false;
  },
  /** The shell's last resort before leaving (tab → Library). Return true when it handled the back. */
  setRoot(fn: (() => boolean) | null): void {
    root = fn;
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

/** Called by installPlatform. */
export function installBack(): () => void {
  let un: (() => void) | null = null;
  let gone = false;
  void coreEvents.onBackPressed(systemBack).then((u) => (gone ? u() : (un = u)));
  return () => {
    gone = true;
    un?.();
  };
}
