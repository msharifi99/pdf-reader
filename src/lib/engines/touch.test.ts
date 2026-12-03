import { describe, expect, it, vi } from 'vitest';
import { swipeVerdict, TapResolver } from './touch';

const o = { turnDistance: 0.25, turnVelocity: 0.35 };

describe('swipeVerdict', () => {
  it('turns when dragged past the distance', () => {
    expect(swipeVerdict(-110, 0, 400, o)).toBe(-1);
    expect(swipeVerdict(110, 0, 400, o)).toBe(1);
  });
  it('springs back for a short slow drag', () => {
    expect(swipeVerdict(-60, -0.1, 400, o)).toBe(0);
  });
  it('turns on a fast fling even over a short distance', () => {
    expect(swipeVerdict(-30, -0.5, 400, o)).toBe(-1);
  });
  it('a fling back against the drag cancels it', () => {
    expect(swipeVerdict(-200, 0.6, 400, o)).toBe(0);
  });
  it('no movement, no turn', () => {
    expect(swipeVerdict(0, 0, 400, o)).toBe(0);
  });
});

describe('TapResolver', () => {
  const make = () => {
    const onDouble = vi.fn();
    return { onDouble, r: new TapResolver(() => ({ doubleTapZoom: true, doubleTapDelay: 220 }), onDouble) };
  };
  it('holds a tap for a second one by default, then fires', () => {
    vi.useFakeTimers();
    vi.stubGlobal('window', globalThis);
    const { r } = make();
    const fire = vi.fn();
    r.page('touch', 10, 10, fire);
    expect(fire).not.toHaveBeenCalled();
    vi.advanceTimersByTime(221);
    expect(fire).toHaveBeenCalledOnce();
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });
  it('fires at once when the host says the tap cannot start a double-tap', () => {
    const { r } = make();
    const fire = vi.fn();
    r.page('touch', 10, 10, fire, false);
    expect(fire).toHaveBeenCalledOnce();
  });
  it('a second tap still completes a double-tap held in the centre', () => {
    vi.useFakeTimers();
    vi.stubGlobal('window', globalThis);
    const { r, onDouble } = make();
    const fire = vi.fn();
    r.page('touch', 100, 100, fire);
    expect(r.page('touch', 104, 100, fire, false)).toBe(true);
    expect(onDouble).toHaveBeenCalledOnce();
    expect(fire).not.toHaveBeenCalled();
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });
});
