import { describe, expect, it } from 'vitest';
import { tapAction } from './zones';

describe('tapAction', () => {
  it('the centre box always toggles the chrome', () => {
    for (const z of ['edges', 'halves', 'topBottom', 'forward'] as const) expect(tapAction(0.5, 0.5, z)).toBe('chrome');
    expect(tapAction(0.29, 0.5, 'edges')).toBe('back');
    expect(tapAction(0.5, 0.3, 'edges')).toBe('next');
  });
  it('edges: left 30 % goes back, the rest forward', () => {
    expect(tapAction(0.1, 0.9, 'edges')).toBe('back');
    expect(tapAction(0.35, 0.9, 'edges')).toBe('next');
    expect(tapAction(0.95, 0.1, 'edges')).toBe('next');
  });
  it('halves, top/bottom, forward only', () => {
    expect(tapAction(0.45, 0.1, 'halves')).toBe('back');
    expect(tapAction(0.55, 0.1, 'halves')).toBe('next');
    expect(tapAction(0.1, 0.2, 'topBottom')).toBe('back');
    expect(tapAction(0.1, 0.8, 'topBottom')).toBe('next');
    expect(tapAction(0.05, 0.9, 'forward')).toBe('next');
  });
  it('mirror and right-to-left swap sides; both together cancel', () => {
    expect(tapAction(0.1, 0.9, 'edges', true)).toBe('next');
    expect(tapAction(0.9, 0.9, 'edges', true)).toBe('back');
    expect(tapAction(0.9, 0.9, 'edges', false, true)).toBe('back');
    expect(tapAction(0.1, 0.9, 'edges', true, true)).toBe('back');
    expect(tapAction(0.1, 0.1, 'topBottom', true, true)).toBe('back');
  });
});
