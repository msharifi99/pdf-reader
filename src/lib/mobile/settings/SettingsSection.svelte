<script lang="ts">
  // PLACEHOLDER (M2). Owner: M5. One settings section: a pushed screen on the phone, the detail pane on a tablet.
  import { back } from '../../platform';
  import { Screen } from '../ui';

  let { id, title, embedded = false }: { id: string; title: string; embedded?: boolean } = $props();
</script>

<Screen {title} onback={embedded ? undefined : () => back.handle()} testid="settings-section-screen">
  <p class="lead" data-section={id}>{title}</p>
</Screen>

<style>
  .lead { padding: 0 var(--gutter); color: var(--muted); font-size: var(--text-md); }
</style>
