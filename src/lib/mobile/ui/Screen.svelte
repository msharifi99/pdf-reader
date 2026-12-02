<script lang="ts">
  // A full-height scrolling screen with an AppBar: settings sections, Sync, any pushed screen.
  import type { Snippet } from 'svelte';
  import AppBar from './AppBar.svelte';

  interface Props {
    title: string;
    subtitle?: string;
    large?: boolean;
    onback?: () => void;
    actions?: Snippet;
    largeTitle?: Snippet;
    children: Snippet;
    testid?: string;
  }
  let { title, subtitle, large = false, onback, actions, largeTitle, children, testid = 'screen' }: Props = $props();
</script>

<section class="screen" data-testid={testid} aria-label={title}>
  <AppBar {title} {subtitle} {large} {onback} {actions} {largeTitle} />
  <div class="content">{@render children()}</div>
</section>

<style>
  .screen {
    height: 100%;
    overflow-y: auto;
    overscroll-behavior: contain;
    background: var(--bg);
    color: var(--text);
  }
  .content {
    padding: 0 var(--inset-right) calc(var(--space-6) + var(--content-bottom, 0px)) var(--inset-left);
  }
</style>
