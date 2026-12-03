import { describe, expect, it } from 'vitest';
import { backlight } from './native';

describe('brightness slider → backlight', () => {
  it('spans the whole range, with Android’s perceived curve in between', () => {
    expect(backlight(0)).toBe(0);
    expect(backlight(1)).toBeCloseTo(1, 3);
    expect(backlight(0.5)).toBeCloseTo(1 / 12, 4);
    expect(backlight(0.2)).toBeLessThan(0.02);
    expect(backlight(-1)).toBe(0);
    expect(backlight(0.75)).toBeGreaterThan(backlight(0.7));
  });
});
