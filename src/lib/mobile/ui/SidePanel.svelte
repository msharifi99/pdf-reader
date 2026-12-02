<script lang="ts">
  // Tablet side panel (DESIGN.md §3.3, §4): docked in an expanded window (the content makes room), a floating side
  // sheet with a scrim in a medium one. Rotating keeps it open and switches between the two. Back closes it.
  import type { Snippet } from 'svelte';
  import { back, platform } from '../../platform';
  import { contextStack } from '../../commands';
  import { fade, slide } from '../../design/motion';
  import IconButton from './IconButton.svelte';

  interface Props {
    open?: boolean;
    side?: 'left' | 'right';
    title: string;
    /** Default: docked when the window is expanded. */
    docked?: boolean;
    /** Trailing header actions (before the close button). */
    actions?: Snippet;
    children: Snippet;
    onclose?: () => void;
    testid?: string;
  }
  let { open = $bindable(false), side = 'right', title, docked, actions, children, onclose, testid = 'side-panel' }: Props = $props();

  const isDocked = $derived(docked ?? platform.window === 'expanded');

  export function close() {
    if (!open) return;
    open = false;
    onclose?.();
  }

  // Predictive back (§3.5 #4–5): slides toward its edge with the gesture (docked 24 dp, floating 25 % of its width)
  let peek = $state(0);
  let settling = $state(false);
  function predictive(phase: 'progress' | 'cancel', p: number) {
    settling = phase === 'cancel';
    peek = phase === 'cancel' ? 0 : p;
  }
  const shift = $derived((side === 'right' ? 1 : -1) * peek * (isDocked ? 24 : 90));

  $effect(() => {
    if (!open) return;
    peek = 0;
    return back.push(`panel:${title}`, () => close(), { gesture: predictive });
  });
  // a floating sheet is modal for the keymap; a docked panel is part of the page
  $effect(() => {
    if (open && !isDocked) return contextStack.push('dialog');
  });
</script>

{#snippet panel()}
  <header>
    <h2>{title}</h2>
    {#if actions}{@render actions()}{/if}
    <IconButton icon="close" label="Close" onclick={() => close()} />
  </header>
  <div class="body">{@render children()}</div>
{/snippet}

{#if open}
  {#if isDocked}
    <aside class="panel docked {side}" class:settling style:translate="{shift}px 0" aria-label={title} data-testid={testid} data-docked="" transition:slide={{ side }}>
      {@render panel()}
    </aside>
  {:else}
    <div class="layer">
      <div class="scrim" onclick={() => close()} aria-hidden="true" transition:fade></div>
      <div class="panel floating {side}" class:settling style:translate="{shift}px 0" role="dialog" aria-modal="true" aria-label={title} data-testid={testid} transition:slide={{ side }}>
        {@render panel()}
      </div>
    </div>
  {/if}
{/if}

<style>
  .panel {
    width: var(--panel-w);
    max-width: 100%;
    display: flex;
    flex-direction: column;
    min-height: 0;
    background: var(--surface);
    color: var(--text);
  }
  .docked { flex: none; height: 100%; padding-top: var(--inset-top); }
  .settling { transition: translate 160ms var(--ease-out); }
  .docked.right { border-left: 1px solid var(--border); }
  .docked.left { border-right: 1px solid var(--border); }
  .layer { position: fixed; inset: 0; z-index: var(--z-modal); }
  .scrim { position: absolute; inset: 0; background: var(--scrim); }
  .floating {
    position: absolute;
    top: 0;
    bottom: 0;
    box-shadow: var(--shadow-4);
    padding-top: var(--inset-top);
    padding-bottom: var(--inset-bottom);
  }
  .floating.right { right: 0; border-left: 1px solid var(--border); padding-right: var(--inset-right); }
  .floating.left { left: 0; border-right: 1px solid var(--border); padding-left: var(--inset-left); }
  header {
    flex: none;
    height: var(--appbar-h);
    display: flex;
    align-items: center;
    gap: 0;
    padding: 0 4px 0 var(--gutter);
  }
  h2 {
    flex: 1;
    min-width: 0;
    margin: 0;
    font-size: var(--text-lg);
    font-weight: 600;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .body { flex: 1; min-height: 0; overflow-y: auto; overscroll-behavior: contain; }
</style>
