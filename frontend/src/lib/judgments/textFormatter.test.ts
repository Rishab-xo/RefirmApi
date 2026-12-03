import { describe, expect, it } from 'vitest';
import { locateAnchorInPages } from './anchorLocator';
import { buildFormattedPageBlocks } from './textFormatter';

const sampleRaw =
  '# MANEKA GANDHI\n\nv.\n\n# UNION OF INDIA\n\nB\n\nc\n\nE\n\nF\n\nG\n\nH\n\n## A\n\n' +
  '### Final Conclusions\n\n' +
  '2. Section 10(3)(c) is violative of fundamental rights guaranteed under Articles 14, 19(1)(a) and 21.\n';

const pages = [{ pageNumber: 1, pageMarkdown: sampleRaw }];

describe('buildFormattedPageBlocks', () => {
  it('strips heading markers, blank lines and margin letters', () => {
    const blocks = buildFormattedPageBlocks(sampleRaw);
    expect(blocks.slice(0, 4).map((b) => [b.type, b.text])).toEqual([
      ['h1', 'MANEKA GANDHI'],
      ['p', 'v.'],
      ['h1', 'UNION OF INDIA'],
      ['h3', 'Final Conclusions'],
    ]);
    expect(blocks.some((b) => /^[A-Ha-h]$/.test(b.text))).toBe(false);
  });

  it('keeps locator highlight offsets aligned with the visible text', () => {
    const match = locateAnchorInPages(
      pages,
      'Section 10(3)(c) is violative of fundamental rights',
      null,
    );
    expect(match).not.toBeNull();
    const marked = buildFormattedPageBlocks(sampleRaw, match).find((b) => b.hlStart !== null);
    expect(marked?.text.slice(marked.hlStart!, marked.hlEnd!)).toBe(
      'Section 10(3)(c) is violative of fundamental rights',
    );
  });

  it('keeps the exact highlighted slice after stripping a heading prefix', () => {
    const match = locateAnchorInPages(pages, 'UNION OF INDIA', null);
    const heading = buildFormattedPageBlocks(sampleRaw, match).find((b) => b.hlStart !== null);
    expect(heading?.type).toBe('h1');
    expect(heading?.text.slice(heading.hlStart!, heading.hlEnd!)).toBe('UNION OF INDIA');
  });

  it('returns no blocks for empty input', () => {
    expect(buildFormattedPageBlocks('')).toEqual([]);
    expect(buildFormattedPageBlocks(null)).toEqual([]);
  });
});
