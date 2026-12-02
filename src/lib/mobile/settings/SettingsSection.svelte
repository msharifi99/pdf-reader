<script lang="ts">
  // One settings section: a pushed screen on the phone (app bar + rows), the detail pane on a tablet
  // (title, one-line lead, rows with hairlines; max 720).
  import { back } from '../../platform';
  import { Screen } from '../ui';
  import { sectionById } from './sections';

  let { id, title, embedded = false }: { id: string; title: string; embedded?: boolean } = $props();
  const info = $derived(sectionById(id));
</script>

{#snippet body()}
  {#if info}
    {#await info.load() then m}<m.default />{/await}
  {/if}
{/snippet}

{#if embedded}
  <div class="pane" data-testid="settings-section-screen" data-section={id}>
    <header>
      <h2>{title}</h2>
      {#if info}<p class="lead">{info.lead}</p>{/if}
    </header>
    {@render body()}
  </div>
{:else}
  <Screen {title} onback={() => back.handle()} testid="settings-section-screen">
    <div class="body" data-section={id}>{@render body()}</div>
  </Screen>
{/if}

<style>
  .body { padding: 0 var(--gutter); }
  .pane { max-width: 720px; }
  header { margin-bottom: var(--space-3); }
  h2 { margin: 0; font-size: var(--text-xl); font-weight: 600; line-height: 1.25; }
  .lead { margin: var(--space-1) 0 0; font-size: var(--text-sm); color: var(--muted); }
</style>
