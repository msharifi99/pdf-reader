<script lang="ts">
  // Phone: the desktop theme editor (five colour pickers, AA nudging, live preview) as a full-screen pushed screen,
  // preview first.
  import { back } from '../../platform';
  import { Screen } from '../ui';
  import ThemeEditor from '../../settings/ThemeEditor.svelte';
  import type { AppTheme } from '../../design/themes';
  import type { CustomThemeSeed } from '../../stores/settings.svelte';

  let { base, editing }: { base: AppTheme; editing?: CustomThemeSeed } = $props();
</script>

<Screen title={editing ? `Edit “${editing.name}”` : 'New theme'} onback={() => back.handle()} testid="theme-editor-screen">
  <div class="body"><ThemeEditor {base} {editing} onclose={() => back.handle()} /></div>
</Screen>

<style>
  .body { padding: var(--space-2) var(--gutter) 0; }
  .body :global(.editor) { grid-template-columns: 1fr; gap: var(--space-6); }
  .body :global(.preview-wrap) { order: -1; position: static; }
  .body :global(.p-page) { padding: var(--space-5) var(--space-5) var(--space-4); }
  .body :global(.colour) { min-height: 56px; }
  .body :global(.c-label) { font-size: var(--text-md); }
  .body :global(.c-swatch) { width: 44px; height: 32px; }
  .body :global(.actions) { flex-wrap: wrap; }
</style>
