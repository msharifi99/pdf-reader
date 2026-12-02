import { describe, expect, it } from 'vitest';
import { swipeVerdict } from './touch';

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
