import { describe, expect, it } from 'vitest';
import { computeFitZoom, MIN_CANVAS_ZOOM } from '../hooks/useFitToWidthZoom';

describe('computeFitZoom', () => {
  it('keeps the page at 100% when the column is wide enough', () => {
    expect(computeFitZoom(1200, 794)).toBe(1);
    expect(computeFitZoom(794, 794)).toBe(1);
  });

  it('scales an A4 page down to fit a narrow column, rounded down to whole percent', () => {
    // 656px column (editor between chat and Fields panel at 1366px) / 794px A4 page
    expect(computeFitZoom(656, 794)).toBe(0.82);
  });

  it('never scales below the readable minimum', () => {
    expect(computeFitZoom(200, 794)).toBe(MIN_CANVAS_ZOOM);
  });

  it('falls back to 100% when either width is unknown', () => {
    expect(computeFitZoom(0, 794)).toBe(1);
    expect(computeFitZoom(656, 0)).toBe(1);
    expect(computeFitZoom(Number.NaN, 794)).toBe(1);
  });
});
