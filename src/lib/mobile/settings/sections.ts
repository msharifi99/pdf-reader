/** The settings sections (DESIGN.md §5.6), in order. Each body lives in ./sections/<Name>.svelte. */
import type { Component } from 'svelte';
import type { IconName } from '../../ui/icons';

export interface SectionInfo {
  id: string;
  label: string;
  icon: IconName;
  /** the tablet detail pane's one-line lead */
  lead: string;
  /** only listed once a hardware keyboard has been used */
  keyboardOnly?: boolean;
  load: () => Promise<{ default: Component<any> }>; // eslint-disable-line @typescript-eslint/no-explicit-any
}

export const SECTIONS: SectionInfo[] = [
  { id: 'appearance', label: 'Appearance', icon: 'theme', lead: 'Themes, the system’s dark mode, page tint and motion.', load: () => import('./sections/Appearance.svelte') },
  { id: 'reading', label: 'Reading', icon: 'book-open', lead: 'Turning pages, tap zones and what stays on screen.', load: () => import('./sections/Reading.svelte') },
  { id: 'text', label: 'Text', icon: 'text-size', lead: 'How new books are set. Each book can still change its own.', load: () => import('./sections/Text.svelte') },
  { id: 'speech', label: 'Read aloud & lookup', icon: 'speaker', lead: 'The voice that reads to you, and looking words up.', load: () => import('./sections/Speech.svelte') },
  { id: 'keyboard', label: 'Keyboard', icon: 'keyboard', lead: 'Shortcuts for a hardware keyboard.', keyboardOnly: true, load: () => import('./sections/Keyboard.svelte') },
  { id: 'library', label: 'Library & storage', icon: 'folder', lead: 'Where your books come from, and the space they take.', load: () => import('./sections/Library.svelte') },
  { id: 'sync', label: 'Sync', icon: 'sync', lead: 'One library on every device.', load: () => import('../sync/SyncPanel.svelte') },
  { id: 'data', label: 'Data & backup', icon: 'export', lead: 'Your highlights and your whole library, in one file.', load: () => import('./sections/Data.svelte') },
  { id: 'about', label: 'About', icon: 'info', lead: 'Quire for Android.', load: () => import('./sections/About.svelte') },
];

export const sectionById = (id: string | null | undefined): SectionInfo | undefined => SECTIONS.find((s) => s.id === id);
