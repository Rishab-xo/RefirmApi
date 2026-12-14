import { describe, expect, it } from 'vitest';
import { countVisibleToolbarGroups } from '../lib/toolbarOverflow';

// History, inline marks, headings, lists, alignment, table (desktop button sizes).
const GROUPS = [66, 145, 111, 111, 145, 53];

describe('countVisibleToolbarGroups', () => {
  it('keeps every group when the bar is wide enough', () => {
    expect(countVisibleToolbarGroups(1000, GROUPS)).toBe(6);
    expect(countVisibleToolbarGroups(631, GROUPS)).toBe(6);
  });

  it('moves groups into the overflow menu from the right', () => {
    expect(countVisibleToolbarGroups(630, GROUPS)).toBe(5);
    expect(countVisibleToolbarGroups(334, GROUPS)).toBe(3);
  });

  it('never hides the first minVisible groups', () => {
    expect(countVisibleToolbarGroups(120, GROUPS, 2)).toBe(2);
    expect(countVisibleToolbarGroups(10, GROUPS, 9)).toBe(6);
  });

  it('shows everything until the bar has been measured', () => {
    expect(countVisibleToolbarGroups(0, GROUPS)).toBe(6);
    expect(countVisibleToolbarGroups(Number.NaN, GROUPS)).toBe(6);
  });

  it('treats unmeasured groups as fitting', () => {
    expect(countVisibleToolbarGroups(100, [66, 0, 0])).toBe(3);
  });
});
