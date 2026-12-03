import { describe, expect, it } from 'vitest';
import { lead, tail } from './snippet';

describe('search snippet context', () => {
  it('drops a cut first word and marks the cut', () => {
    expect(lead('g a neighbourhood, this truth is so well fixed in ')).toBe('…a neighbourhood, this truth is so well fixed in ');
  });
  it('keeps a short context whole (the start of the text)', () => {
    expect(lead('It is a ')).toBe('It is a ');
    expect(tail(' acknowledged.')).toBe(' acknowledged.');
  });
  it('drops a cut last word and marks the cut', () => {
    expect(tail(' feelings or views of such a man may be on his fir')).toBe(' feelings or views of such a man may be on his…');
  });
  it('respects an ellipsis the engine already put there', () => {
    expect(lead('…short ')).toBe('…short ');
    expect(tail(' end…')).toBe(' end…');
  });
});
