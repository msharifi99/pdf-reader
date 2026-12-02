<script lang="ts">
  // Reading (DESIGN.md §5.6): tap zones, page turns, gestures, volume keys, the screen while reading, the status line,
  // default layouts. The reader (M4) and the native layer (M9) read these from `settings.value.mobile`.
  import { SegmentedControl, Switch } from '../../../ui';
  import { settings, type MobilePrefs } from '../../../stores/settings.svelte';
  import { useSearch } from '../../../settings/search.svelte';
  import { platform } from '../../../platform';
  import Group from '../Group.svelte';
  import Row from '../Row.svelte';
  import Picker from '../Picker.svelte';
  import TapZones from '../TapZones.svelte';

  const search = useSearch();
  const s = $derived(settings.value);
  const m = $derived(s.mobile);
  const set = <K extends keyof MobilePrefs>(k: K, v: MobilePrefs[K]) => settings.update('mobile', (x) => ({ ...x, [k]: v }));
</script>

<Group title="Tap zones">
  <div data-always hidden={!search.matches('tap zones edges halves top bottom forward taps page')}>
    <TapZones value={m.tapZones} mirror={m.mirrorTapZones} onchange={(v) => set('tapZones', v)} />
  </div>
  <Row label="Mirror for left hand" description="Swap the back and next sides." keywords="tap zones left handed">
    <Switch label="Mirror for left hand" hideLabel checked={m.mirrorTapZones} onchange={(v) => set('mirrorTapZones', v)} />
  </Row>
</Group>

<Group title="Turning pages">
  <Row label="Page turn" description="Swipe always turns pages. Reduce motion makes every turn instant." keywords="animation slide fade" block>
    <SegmentedControl label="Page turn" options={[{ value: 'slide', label: 'Slide' }, { value: 'fade', label: 'Fade' }, { value: 'none', label: 'None' }]} value={m.pageTurn} onchange={(v) => set('pageTurn', v)} />
  </Row>
  <Row label="Pinch to change text size" description="In ebooks. PDFs and comics always zoom." keywords="gesture font">
    <Switch label="Pinch to change text size" hideLabel checked={m.pinchText} onchange={(v) => set('pinchText', v)} />
  </Row>
  <Row label="Double-tap to zoom pages" description="In PDFs and comics." keywords="gesture zoom">
    <Switch label="Double-tap to zoom pages" hideLabel checked={m.doubleTapZoom} onchange={(v) => set('doubleTapZoom', v)} />
  </Row>
  <Row label="Volume keys turn pages" description="While a book is open and read-aloud is off." keywords="buttons hardware">
    <Switch label="Volume keys turn pages" hideLabel checked={m.volumeKeys} onchange={(v) => set('volumeKeys', v)} />
  </Row>
</Group>

<Group title="While reading">
  <Row label="Keep the screen on" description="While a book is open, the screen doesn’t time out." keywords="sleep timeout display awake" block>
    <SegmentedControl label="Keep the screen on" options={[{ value: 'off', label: 'Off' }, { value: '10min', label: '10 min' }, { value: 'always', label: 'Always' }]} value={m.keepScreenOn} onchange={(v) => set('keepScreenOn', v)} />
  </Row>
  <Row label="Show status bar" description="Clock and battery stay visible while you read." keywords="system bar immersive time battery">
    <Switch label="Show status bar" hideLabel checked={m.showStatusBar} onchange={(v) => set('showStatusBar', v)} />
  </Row>
  <Picker
    label="Status line, left"
    description="Under the page."
    keywords="time left chapter progress footer"
    options={[
      { value: 'chapterLeft', label: 'Time left in chapter' },
      { value: 'bookLeft', label: 'Time left in book' },
      { value: 'chapter', label: 'Chapter title' },
      { value: 'clock', label: 'Clock' },
      { value: 'none', label: 'Nothing' },
    ]}
    value={m.statusLeft}
    onchange={(v) => set('statusLeft', v)}
    testid="status-left"
  />
  <Picker
    label="Status line, right"
    keywords="page number percent progress footer"
    options={[
      { value: 'page', label: 'Page' },
      { value: 'percent', label: 'Percent read' },
      { value: 'pagesLeft', label: 'Pages left in chapter' },
      { value: 'none', label: 'Nothing' },
    ]}
    value={m.statusRight}
    onchange={(v) => set('statusRight', v)}
    testid="status-right"
  />
  {#if platform.form === 'tablet'}
    <Row label="Two pages in landscape" description="Books and PDFs show a spread when the screen is wide enough." keywords="spread double columns">
      <Switch label="Two pages in landscape" hideLabel checked={m.twoPagesLandscape} onchange={(v) => set('twoPagesLandscape', v)} />
    </Row>
  {/if}
</Group>

<Group title="New books">
  <Row label="Default PDF layout" description="Each book remembers its own choice." keywords="flow scroll paginated pdf" block>
    <SegmentedControl label="Default PDF layout" options={[{ value: 'scrolled', label: 'Scroll' }, { value: 'paginated', label: 'Pages' }]} value={s.flowPdf} onchange={(v) => settings.set('flowPdf', v)} />
  </Row>
  <Row label="Comics: default direction" description="Manga reads right to left." keywords="manga rtl comic cbz cbr" block>
    <SegmentedControl label="Comics: default direction" options={[{ value: 'ltr', label: 'Left to right' }, { value: 'rtl', label: 'Right to left' }]} value={m.comicDirection} onchange={(v) => set('comicDirection', v)} />
  </Row>
  <Row label="Open the last book when Quire starts" description="Otherwise Quire opens on your library." keywords="startup launch resume restore">
    <Switch label="Open the last book when Quire starts" hideLabel checked={m.openLastBook} onchange={(v) => set('openLastBook', v)} />
  </Row>
</Group>
