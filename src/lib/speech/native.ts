/**
 * Android read-aloud backend. WebView has no usable `speechSynthesis`, so this is a small stand-in with the same shape
 * (`speak/cancel/pause/resume/getVoices/speaking/pending`, utterances with `onstart/onboundary/onend/onerror`) over the
 * native TextToSpeech queue (foreground service + MediaSession). The speech controller does not know the difference.
 *
 * Native pause stops the engine and keeps the unfinished utterances (see Tts.kt), so `pending` stays true while paused.
 */
import { core, coreEvents, coreMode, isTauri, type Unlisten } from '../core/core';
import type { TtsEvent, TtsVoice } from '../core/bindings';

/** How many utterances the controller keeps queued natively (speech must survive a throttled webview). */
export const NATIVE_AHEAD = 6;

export const isAndroidApp = (): boolean => isTauri() && typeof navigator !== 'undefined' && /Android/i.test(navigator.userAgent);

interface NativeVoice {
  voiceURI: string;
  name: string;
  lang: string;
  localService: boolean;
  default: boolean;
}

type Handler = ((e: Record<string, unknown>) => void) | null;

class NativeUtterance {
  lang = '';
  voice: NativeVoice | null = null;
  rate = 1;
  pitch = 1;
  volume = 1;
  onstart: Handler = null;
  onend: Handler = null;
  onerror: Handler = null;
  onboundary: Handler = null;
  constructor(public text = '') {}
}

export class NativeSynth {
  #voices: NativeVoice[] = [];
  #utts = new Map<string, { u: NativeUtterance; started: boolean }>();
  #ids = new WeakMap<NativeUtterance, string>();
  #seq = 0;
  #booted: Promise<void> | null = null;
  #unlisten: Unlisten[] = [];
  #listeners = new Set<() => void>();

  get speaking(): boolean {
    return [...this.#utts.values()].some((x) => x.started);
  }
  get pending(): boolean {
    return [...this.#utts.values()].some((x) => !x.started);
  }

  addEventListener(type: string, cb: () => void): void {
    if (type === 'voiceschanged') this.#listeners.add(cb);
  }
  removeEventListener(type: string, cb: () => void): void {
    if (type === 'voiceschanged') this.#listeners.delete(cb);
  }

  getVoices(): NativeVoice[] {
    return this.#voices;
  }

  /** Subscribe to native events and load the voices. Needs the core: call after `initCore()`. Safe to call repeatedly. */
  ready(): Promise<void> {
    return (this.#booted ??= this.#boot().catch(() => void (this.#booted = null)));
  }

  async #boot(): Promise<void> {
    coreMode(); // throws until the core exists
    this.#unlisten.push(await coreEvents.onTtsEvent((e) => this.#onEvent(e)));
    const info = await core.androidTtsInfo();
    this.#voices = info.voices.map(toVoice);
    this.#listeners.forEach((cb) => cb());
  }

  speak(u: NativeUtterance): void {
    const id = `u${++this.#seq}`;
    this.#ids.set(u, id);
    this.#utts.set(id, { u, started: false });
    const run = () =>
      core.androidTtsSpeak({ id, text: u.text, voice: u.voice?.voiceURI ?? null, lang: u.lang || u.voice?.lang || null, rate: u.rate, pitch: u.pitch }).catch(() => {
        if (this.#utts.delete(id)) u.onerror?.({ error: 'synthesis-failed' });
      });
    void this.ready().then(run);
  }

  cancel(): void {
    this.#utts.clear();
    void core.androidTtsCancel().catch(() => {});
  }
  pause(): void {
    void core.androidTtsPause().catch(() => {});
  }
  resume(): void {
    void core.androidTtsResume().catch(() => {});
  }

  #onEvent(e: TtsEvent): void {
    const x = this.#utts.get(e.id);
    if (!x) return; // cancelled meanwhile
    switch (e.event) {
      case 'start':
        x.started = true;
        x.u.onstart?.({});
        break;
      case 'range':
        x.u.onboundary?.({ name: 'word', charIndex: e.start, charLength: Math.max(1, e.end - e.start) });
        break;
      case 'end':
        this.#utts.delete(e.id);
        x.u.onend?.({});
        break;
      case 'error':
        this.#utts.delete(e.id);
        x.u.onerror?.({ error: e.error || 'synthesis-failed' });
        break;
    }
  }

  dispose(): void {
    this.#unlisten.forEach((f) => f());
    this.#unlisten = [];
  }
}

const toVoice = (v: TtsVoice): NativeVoice => ({ voiceURI: v.uri, name: v.name, lang: v.lang, localService: v.local, default: v.isDefault });

export function createNativeSpeech() {
  const synth = new NativeSynth();
  return {
    synth: synth as unknown as SpeechSynthesis,
    Utterance: NativeUtterance as unknown as typeof SpeechSynthesisUtterance,
    ready: () => synth.ready(),
    ahead: NATIVE_AHEAD,
    /** Lock screen / notification / headset / audio focus / sleep timer: the controller mirrors them. */
    remote: (cb: (r: { action: string; reason?: string | null }) => void): (() => void) => {
      let off: Unlisten | null = null;
      let gone = false;
      void coreEvents.onTtsRemote(cb).then((u) => (gone ? u() : (off = u)));
      return () => {
        gone = true;
        off?.();
      };
    },
  };
}
