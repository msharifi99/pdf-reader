import { describe, expect, it } from 'vitest';
import { mergeLines, snapBand } from './lineSnap';

// lines 20 px tall every 30 px: 100–120, 130–150, 160–180, 190–210
const lines = [100, 130, 160, 190].map((t) => ({ top: t, bottom: t + 20 }));

describe('line guide snapping', () => {
  it('merges overlapping probe hits into one line', () => {
    expect(mergeLines([{ top: 131, bottom: 149 }, { top: 100, bottom: 120 }, { top: 130, bottom: 150 }])).toEqual([
      { top: 100, bottom: 120 },
      { top: 130, bottom: 150 },
    ]);
  });

  it('a band cutting through two lines frames the line whose middle it covers', () => {
    // band 135–175 covers the middle of 130–150 (140) and 160–180 (170)
    expect(snapBand(lines, 135, 40)).toEqual({ top: 125, height: 60 });
  });

  it('a band sitting in a gap moves onto the nearest line', () => {
    expect(snapBand(lines, 151, 8)).toEqual({ top: 125, height: 30 });
  });

  it('the first and last lines get a margin without a neighbour to bound it', () => {
    expect(snapBand(lines, 95, 30)).toEqual({ top: 94, height: 31 });
    expect(snapBand(lines, 188, 30)).toEqual({ top: 185, height: 31 });
  });

  it('no text: no snap', () => {
    expect(snapBand([], 100, 40)).toBeNull();
  });
});
