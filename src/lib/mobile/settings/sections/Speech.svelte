<script lang="ts">
  // Read aloud & lookup (DESIGN.md §5.6): voice, speed, word highlight (the speech controller's own settings, as on
  // the desktop), turn pages automatically, the offline dictionary and Wikipedia lookups.
  import { Slider, Switch } from '../../../ui';
  import { settings, type MobilePrefs } from '../../../stores/settings.svelte';
  import { speech, RATE_MAX, RATE_MIN, pickVoice } from '../../../speech';
  import VoicePicker, { voiceParts, languageName } from '../../../speech/ui/VoicePicker.svelte';
  import { BottomSheet } from '../../ui';
  import Group from '../Group.svelte';
  import Row from '../Row.svelte';

  const m = $derived(settings.value.mobile);
  const set = <K extends keyof MobilePrefs>(k: K, v: MobilePrefs[K]) => settings.update('mobile', (x) => ({ ...x, [k]: v }));

  let voices = $state(false);
  // svelte-ignore state_referenced_locally (local slider value; written back on input)
  let rate = $state(speech.rate);
  $effect(() => {
    rate = speech.rate;
  });
  const chosen = $derived(speech.voices.find((v) => v.uri === speech.voice) ?? null);
  const auto = $derived(pickVoice(speech.voices, null, navigator.language));
  const voiceLabel = $derived(chosen ? `${voiceParts(chosen).name} · ${languageName(chosen.lang)}` : auto ? `Automatic · ${voiceParts(auto).name}` : 'Automatic');
</script>

<Group title="Read aloud">
  {#if !speech.available}
    <Row label="Read aloud" description="No speech engine is installed, so Quire can’t read aloud here." keywords="speech voice tts" value="Unavailable" />
  {:else}
    <Row label="Voice" description="Automatic picks a voice in each book’s language." keywords="speech voice tts narrator language" value={voiceLabel} onclick={() => (voices = true)} testid="settings-voice" />
    <Row label="Speed" description="You can change it while listening, too." keywords="speech rate speed tts" block>
      <Slider label="Read-aloud speed" hideLabel min={RATE_MIN} max={RATE_MAX} step={0.05} bind:value={rate} format={(v) => `${Number(v.toFixed(2))}×`} showValue oninput={(v) => speech.setRate(v)} />
    </Row>
    <Row label="Highlight words" description="Underline the word being spoken. Off: only the sentence is tinted." keywords="speech highlight follow word tts">
      <Switch label="Highlight words" hideLabel checked={speech.highlight} onchange={(v) => speech.setHighlight(v)} />
    </Row>
    <Row label="Turn pages automatically" description="The page follows the voice." keywords="speech page turn follow tts">
      <Switch label="Turn pages automatically" hideLabel checked={m.readAloudTurnPages} onchange={(v) => set('readAloudTurnPages', v)} />
    </Row>
  {/if}
</Group>

<Group title="Lookup">
  <Row label="Dictionary" description="Offline: works without a connection." keywords="define definition wordnet lookup" value="English" />
  <Row label="Wikipedia lookups" description="Only the selected words are sent, and only when you open the tab." keywords="wiki lookup privacy network">
    <Switch label="Wikipedia lookups" hideLabel checked={m.wikipedia} onchange={(v) => set('wikipedia', v)} />
  </Row>
</Group>

<BottomSheet bind:open={voices} title="Voice" detents={['half', 'full']} testid="voice-sheet">
  <div class="voices"><VoicePicker onpick={() => (voices = false)} /></div>
</BottomSheet>

<style>
  .voices { padding: 0 var(--gutter) var(--space-4); }
</style>
