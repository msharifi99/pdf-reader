/** The reader's More menu (DESIGN.md §5.4.4), phone action sheet and tablet menu. Every item runs a Command. */
import { commands } from '../../commands';
import type { MenuItem } from '../../ui/menu';
import { share } from './native';
import type { ReaderCtx } from './state.svelte';

const run = (id: string) => () => void commands.execute(id);

export function moreItems(r: ReaderCtx): MenuItem[] {
  const s = r.session;
  const path = s.book.path;
  const items: MenuItem[] = [
    { id: 'goto', label: 'Go to page…', icon: 'hash', onselect: run('reader.goTo') },
    { id: 'focus', label: 'Focus mode', icon: 'focus', checked: r.tools.focus, onselect: run('reader.toggleFocus') },
    { id: 'guide', label: 'Line guide', icon: 'ruler', checked: r.tools.ruler, onselect: run('reader.lineGuide') },
  ];
  if (s.flow === 'scrolled') items.push({ id: 'auto', label: 'Auto-scroll', icon: 'auto-scroll', checked: r.tools.auto !== 'off', onselect: run('reader.toggleAutoScroll') });
  items.push({ id: 'rotation', label: 'Lock rotation', icon: 'rotate-lock', checked: r.rotationLocked, onselect: run('reader.lockRotation') });
  if (path) items.push({ id: 'share', label: 'Share book', icon: 'share', onselect: () => void share({ path, title: r.title }) });
  if (r.ctl?.store.items.length) items.push({ id: 'export', label: 'Export highlights', icon: 'export', onselect: run('annotate.exportMarkdown') });
  items.push({ id: 'settings', label: 'Settings', icon: 'settings', onselect: run('app.settings') });
  return items;
}
