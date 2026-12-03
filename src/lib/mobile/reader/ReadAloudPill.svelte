<script lang="ts">
  // Read-aloud mini player (DESIGN.md §5.4.17): a floating pill above the status line while speech runs: previous
  // sentence · play/pause · next · speed (tap cycles) · close. Its body opens the player sheet: voice, speed,
  // "Stop after", word highlighting. The controller is the shared `speech` (native TTS on Android).
  import { untrack } from 'svelte';
  import { BottomSheet, ListRow } from '../ui';
  import IconButton from '../ui/IconButton.svelte';
  import { Icon, SegmentedControl, Slider, Switch } from '../../ui';
  import { setSleepTimer, speech } from '../../speech';
  import type { ReaderCtx } from './state.svelte';

  let { r }: { r: ReaderCtx } = $props();
  const s = $derived(r.session);
  const SPEEDS = [0.8, 1, 1.1, 1.25, 1.5, 2];
  const playing = $derived(speech.state === 'speaking');
  const nextSpeed = () => {
    const i = SPEEDS.findIndex((v) => v > speech.rate + 0.01);
    speech.setRate(SPEEDS[i < 0 ? 0 : i]!);
  };
  let sheet = $state(false);
  let stopAfter = $state<'off' | 'chapter' | '15' | '30' | '60'>('off');
  function setStop(v: typeof stopAfter) {
    stopAfter = v;
    setSleepTimer(v === 'off' || v === 'chapter' ? null : Number(v));
  }
  // "End of chapter" is the reader's: stop when the spoken page leaves the chapter it started in
  let chapterAt: number | undefined;
  $effect(() => {
    const ch = s.location?.progress.chapter?.index;
    untrack(() => {
      if (stopAfter !== 'chapter' || speech.state === 'idle') return void (chapterAt = ch);
      if (chapterAt === undefined) chapterAt = ch;
      else if (ch !== chapterAt) {
        speech.stop();
        stopAfter = 'off';
      }
    });
  });
  $effect(() => {
    if (speech.state === 'idle') untrack(() => {
      sheet = false;
      if (stopAfter !== 'off') setStop('off');
    });
  });
  const voices = $derived(speech.voicesFor(s.handle?.metadata.language));
</script>

{#if speech.state !== 'idle'}
  <div class="pill" role="group" aria-label="Read aloud" data-testid="read-aloud-pill">
    <IconButton icon="skip-back" label="Previous sentence" strong onclick={() => speech.prevSentence()} />
    <button class="play" aria-label={playing ? 'Pause' : 'Play'} onclick={() => (playing ? speech.pause() : speech.resume())} data-testid="read-aloud-play">
      <Icon name={playing ? 'pause' : 'play'} size={20} />
    </button>
    <IconButton icon="skip-forward" label="Next sentence" strong onclick={() => speech.nextSentence()} />
    <button class="speed" aria-label="Speed {speech.rate.toFixed(2)}" onclick={nextSpeed}>{+speech.rate.toFixed(2)}×</button>
    <button class="body" aria-label="Read-aloud settings" onclick={() => (sheet = true)} data-testid="read-aloud-open"><Icon name="chevron-up" size={20} /></button>
    <IconButton icon="close" label="Stop reading aloud" onclick={() => speech.stop()} />
  </div>
{/if}

<BottomSheet bind:open={sheet} detents={['half', 'full']} title="Read aloud" testid="player-sheet">
  <div class="rows">
    <Slider label="Speed" min={0.5} max={3} step={0.05} value={speech.rate} format={(v) => `${v.toFixed(2)}×`} onchange={(v) => speech.setRate(v)} />
    <div class="row">
      <span>Stop after</span>
      <SegmentedControl
        label="Stop after"
        options={[{ value: 'off', label: 'Off' }, { value: 'chapter', label: 'Chapter' }, { value: '15', label: '15' }, { value: '30', label: '30' }, { value: '60', label: '60' }]}
        value={stopAfter}
        onchange={setStop}
      />
    </div>
    <div class="row"><Switch label="Highlight words" checked={speech.highlight} onchange={(v) => speech.setHighlight(v)} /></div>
  </div>
  {#if voices.length}
    <h3>Voice</h3>
    {#each voices.slice(0, 12) as v (v.uri)}
      <ListRow label={v.name} description={v.lang} selected={(speech.voice ?? voices[0]?.uri) === v.uri} onclick={() => speech.setVoice(v.uri)} />
    {/each}
  {/if}
</BottomSheet>

<style>
  .pill {
    position: absolute;
    left: 50%;
    bottom: calc(var(--status-h) + 16px);
    translate: -50% 0;
    z-index: var(--z-chrome);
    display: flex;
    align-items: center;
    height: 56px;
    padding: 0 4px;
    background: var(--flyout-bg); /* opaque: it floats over text, which must not ghost through (§5.4.17) */
    border: 1px solid var(--border);
    border-radius: var(--radius-full);
    box-shadow: var(--shadow-3);
    animation: in 160ms var(--ease-out);
  }
  @keyframes in {
    from { opacity: 0; translate: -50% 6px; }
  }
  .play {
    width: 40px;
    height: 40px;
    margin: 0 2px;
    display: grid;
    place-items: center;
    border-radius: 50%;
    background: var(--accent);
    color: var(--accent-fg, var(--bg));
  }
  .speed { min-width: 48px; height: 48px; font-size: var(--text-sm); font-weight: 600; font-variant-numeric: tabular-nums; }
  .body { width: 32px; height: 48px; display: grid; place-items: center; color: var(--muted); }
  .rows { display: grid; gap: 8px; padding: 0 var(--gutter) 8px; }
  .row { min-height: 56px; display: flex; align-items: center; justify-content: space-between; gap: 16px; font-size: var(--text-md); }
  .row > :global(*:first-child) { flex: 1; }
  h3 {
    margin: 8px 0 0;
    padding: 0 var(--gutter);
    font-size: var(--text-2xs);
    font-weight: 600;
    letter-spacing: var(--tracking-caps, 0.06em);
    text-transform: uppercase;
    color: var(--muted);
  }
</style>
