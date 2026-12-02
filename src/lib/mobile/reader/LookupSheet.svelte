<script lang="ts">
  // Phone lookup (DESIGN.md §5.4.13, mockup phone-lookup): a half sheet with a light scrim so the passage stays
  // readable. Dictionary (offline) · Wikipedia (fetched only when its tab is opened, only the words are sent).
  // Footer: Highlight · Find in book · Copy. The state is the desktop's `lookupPopover` store.
  import { untrack } from 'svelte';
  import { BottomSheet } from '../ui';
  import { Button, Icon, Skeleton, Tabs } from '../../ui';
  import { isTauri } from '../../core/core';
  import { commands } from '../../commands';
  import { lookupPopover } from '../../lookup';
  import { settings } from '../../stores/settings.svelte';
  import type { DictResult } from '../../core/bindings';
  import type { ReaderCtx } from './state.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const s = $derived(r.session);
  let open = $state(false);
  $effect(() => {
    const want = lookupPopover.open;
    untrack(() => (open = want));
  });
  $effect(() => {
    if (!open && untrack(() => lookupPopover.open)) lookupPopover.close();
  });

  const res = $derived(lookupPopover.result);
  const dict = $derived(lookupPopover.dictionary);
  const wiki = $derived(lookupPopover.wiki);
  const term = $derived(res?.query ?? '');
  const wikiOn = $derived(!!res?.wikipedia && settings.value.mobile.wikipedia !== false);
  let tab = $state<'dict' | 'wiki'>('dict');
  $effect(() => {
    // a phrase of 2+ words starts on Wikipedia (§5.4.13); a new lookup resets
    const r0 = res;
    untrack(() => {
      tab = wiki.status !== 'idle' || (r0 && r0.words > 1 && !r0.dictionary && wikiOn) ? 'wiki' : 'dict';
      if (tab === 'wiki' && wiki.status === 'idle') void lookupPopover.askWikipedia();
    });
  });
  function onTab(v: 'dict' | 'wiki') {
    if (v === 'wiki' && wiki.status === 'idle') void lookupPopover.askWikipedia();
  }
  const again = (w: string) => void lookupPopover.show(w, { lang: lookupPopover.lang, rect: lookupPopover.anchor });
  function openWiki(url: string) {
    let u: URL;
    try {
      u = new URL(url);
    } catch {
      return;
    }
    if (u.protocol !== 'https:' || !/(^|\.)wikipedia\.org$/.test(u.hostname)) return;
    if (isTauri()) void import('@tauri-apps/plugin-opener').then((m) => m.openUrl(u.href)).catch(() => {});
    else window.open(u.href, '_blank', 'noopener,noreferrer');
  }
  const posLabel: Record<string, string> = { n: 'noun', v: 'verb', a: 'adjective', s: 'adjective', r: 'adverb' };
  const entriesOf = (d: DictResult) => d.entries.map((e) => ({ ...e, pos: posLabel[e.pos] ?? e.pos }));

  function close() {
    open = false;
  }
  function highlight() {
    close();
    const c = r.ctl?.lastColor ?? 'yellow';
    if (s.selection) void commands.execute(`annotate.highlight${c[0]!.toUpperCase()}${c.slice(1)}`);
  }
  function findInBook() {
    close();
    void commands.execute('reader.find');
  }
  async function copy() {
    await navigator.clipboard?.writeText(term).catch(() => {});
    close();
  }
</script>

<BottomSheet bind:open detents={['half', 'full']} scrim="light" label={term ? `Look up “${term}”` : 'Look up'} testid="lookup-sheet">
  {#snippet header()}
    {#if wikiOn}
      <div class="tabs"><Tabs label="Look up in" tabs={[{ id: 'dict', label: 'Dictionary' }, { id: 'wiki', label: 'Wikipedia' }]} bind:value={tab} onchange={onTab} /></div>
    {/if}
  {/snippet}
  {#if lookupPopover.status === 'loading' && !res}
    <div class="pad"><Skeleton width="40%" height="24px" /><Skeleton lines={3} height="12px" /></div>
  {:else if res && !res.wikipedia && !dict}
    <p class="calm pad">That’s a bit long to look up. Select a word or a short phrase.</p>
  {:else if tab === 'dict'}
    <div class="pad" data-testid="lookup-dictionary">
      {#if dict}
        {#each entriesOf(dict) as e, ei (ei)}
          <header class="head">
            {#if ei === 0}<h2 class="word">{dict.lemma}</h2>{/if}
            <span class="pos">{e.pos}</span>
          </header>
          <ol class="defs">
            {#each e.definitions.slice(0, 4) as d, di (di)}
              <li>
                <p class="def">{d.text}</p>
                {#each d.examples.slice(0, 1) as ex, xi (xi)}<p class="ex">“{ex}”</p>{/each}
              </li>
            {/each}
          </ol>
          {#if e.synonyms.length}
            <p class="similar">Similar {#each e.synonyms.slice(0, 6) as w, wi (w)}<button onclick={() => again(w)}>{w}</button>{wi < Math.min(6, e.synonyms.length) - 1 ? ', ' : ''}{/each}</p>
          {/if}
        {/each}
      {:else if res?.dictionaryError}
        <p class="calm">The dictionary isn’t available right now.</p>
      {:else}
        <div class="state" data-testid="lookup-not-found">
          <p class="calm">No entry for ‘{term}’</p>
          {#if res?.suggestions.length}
            <p class="sub">Did you mean {#each res.suggestions as w, wi (w)}<button class="inline" onclick={() => again(w)}>{w}</button>{wi < res.suggestions.length - 1 ? ', ' : ''}{/each}</p>
          {/if}
          {#if wikiOn}<Button variant="subtle" icon="globe" onclick={() => ((tab = 'wiki'), onTab('wiki'))}>Try Wikipedia</Button>{/if}
        </div>
      {/if}
    </div>
  {:else}
    <div class="pad" data-testid="lookup-wikipedia" data-status={wiki.status}>
      {#if wiki.status === 'loading' || wiki.status === 'idle'}
        <div class="loading" role="status" aria-label="Asking Wikipedia"><Skeleton lines={3} height="12px" /></div>
      {:else if wiki.status === 'error'}
        <div class="state" data-code={wiki.code}>
          <Icon name={wiki.code === 'offline' ? 'cloud-off' : 'info'} size={24} />
          <p class="calm">{wiki.code === 'offline' ? 'You’re offline. The dictionary still works.' : wiki.message}</p>
          {#if wiki.code !== 'not-found'}<Button variant="subtle" onclick={() => lookupPopover.askWikipedia(wiki.term)}>Try again</Button>{/if}
        </div>
      {:else if wiki.result.kind === 'summary'}
        {@const w = wiki.result.summary}
        <article>
          <h2 class="word small">{w.title}</h2>
          {#if w.description}<p class="pos">{w.description}</p>{/if}
          <p class="extract">{w.extract}</p>
          <button class="link" onclick={() => openWiki(w.url)}>Read on Wikipedia <Icon name="link" size={16} /></button>
        </article>
      {:else}
        {@const c = wiki.result}
        <p class="sub">{c.reason === 'disambiguation' ? `“${c.title}” can mean several things:` : `No page named “${c.title}”. Closest matches:`}</p>
        <ul class="choices">
          {#each c.choices as ch (ch.title)}
            <li><button onclick={() => lookupPopover.askWikipedia(ch.title)}><strong>{ch.title}</strong>{#if ch.description}<span>{ch.description}</span>{/if}</button></li>
          {/each}
        </ul>
      {/if}
    </div>
  {/if}
  {#snippet footer()}
    <div class="actions">
      <Button variant="subtle" icon="highlight" onclick={highlight} disabled={!s.selection || !r.ctl}>Highlight</Button>
      <Button variant="subtle" icon="search" onclick={findInBook}>Find in book</Button>
      <Button variant="subtle" icon="copy" onclick={copy}>Copy</Button>
    </div>
  {/snippet}
</BottomSheet>

<style>
  .tabs { padding: 0 var(--gutter); border-bottom: 1px solid var(--border-soft); }
  .pad { padding: 16px var(--gutter) 8px; display: grid; gap: 8px; }
  .head { display: flex; align-items: baseline; gap: 12px; flex-wrap: wrap; }
  .word { margin: 0; font-family: var(--font-serif, 'Literata Variable', serif); font-size: 28px; font-weight: 600; line-height: 1.2; }
  .word.small { font-size: 22px; }
  .pos { font-family: var(--font-serif, 'Literata Variable', serif); font-style: italic; font-size: 14px; color: var(--muted); margin: 0; }
  .defs { margin: 0; padding-left: 22px; display: grid; gap: 8px; }
  .defs li::marker { color: var(--muted); font-size: var(--text-sm); }
  .def { margin: 0; font-size: var(--text-md); line-height: 1.5; }
  .ex { margin: 2px 0 0; font-family: var(--font-serif, 'Literata Variable', serif); font-style: italic; font-size: 15px; color: var(--muted); }
  .similar { margin: 4px 0 8px; font-size: var(--text-sm); color: var(--muted); }
  .similar button, .inline { color: var(--text); font-weight: 500; }
  .extract { margin: 0; font-size: var(--text-md); line-height: 1.5; }
  .link { display: inline-flex; align-items: center; gap: 6px; height: 40px; color: var(--accent); font-weight: 600; }
  .state { display: grid; justify-items: center; gap: 8px; padding: 16px 0; text-align: center; color: var(--muted); }
  .calm { margin: 0; color: var(--text); font-size: var(--text-md); }
  .sub { margin: 0; color: var(--muted); font-size: var(--text-sm); }
  .choices { list-style: none; margin: 0; padding: 0; }
  .choices button { width: 100%; min-height: 56px; display: grid; text-align: left; padding: 8px 0; }
  .choices span { font-size: var(--text-sm); color: var(--muted); }
  .actions { display: grid; grid-template-columns: 1fr 1fr 1fr; gap: 8px; padding: 12px var(--gutter); border-top: 1px solid var(--border-soft); }
  .actions :global(button) { width: 100%; justify-content: center; }
</style>
