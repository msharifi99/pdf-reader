// @vitest-environment happy-dom
import { describe, expect, it } from 'vitest';
import { back } from './back.svelte';
import { windowClass } from './platform.svelte';

describe('back stack', () => {
  it('closes one layer at a time, top first, then the root handler, then reports nothing left', () => {
    const closed: string[] = [];
    back.push('screen', () => closed.push('screen'));
    const removeSheet = back.push('sheet', () => closed.push('sheet'));
    back.push('popover', () => closed.push('popover'));
    let tab = 'search';
    back.setRoot(() => (tab !== 'library' ? ((tab = 'library'), true) : false));

    expect(back.layers).toEqual(['screen', 'sheet', 'popover']);
    expect(back.handle()).toBe(true);
    expect(closed).toEqual(['popover']);
    removeSheet(); // the sheet closed by itself (scrim tap)
    removeSheet(); // idempotent
    expect(back.layers).toEqual(['screen']);
    expect(back.handle()).toBe(true);
    expect(closed).toEqual(['popover', 'screen']);
    expect(back.handle()).toBe(true);
    expect(tab).toBe('library');
    expect(back.handle()).toBe(false);
    expect(back.depth).toBe(0);
    back.setRoot(null);
  });
});

describe('window class', () => {
  it('follows the window width on tablets and stays compact on phones', () => {
    expect(windowClass('tablet', 1280)).toBe('expanded');
    expect(windowClass('tablet', 840)).toBe('expanded');
    expect(windowClass('tablet', 800)).toBe('medium');
    expect(windowClass('tablet', 600)).toBe('medium');
    expect(windowClass('tablet', 420)).toBe('compact');
    expect(windowClass('phone', 915)).toBe('compact');
  });
});
