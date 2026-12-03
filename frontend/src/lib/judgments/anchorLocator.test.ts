import { describe, expect, it } from 'vitest';
import { locateAnchorInPages, type AnchorPage } from './anchorLocator';

const samplePages: AnchorPage[] = [
  {
    pageNumber: 1,
    pageMarkdown:
      'IN THE SUPREME COURT OF INDIA\n' +
      '12. The power to grant bail is governed by the rule\n' +
      'oflaw and judicial discretion cannot be curtailed.\n',
  },
  {
    pageNumber: 2,
    pageMarkdown:
      'Final Conclusions (12): Directions in Salauddin Abdulsamad Shaikh\n' +
      'limiting the grant of anticipatory bail, to a period of\n' +
      'time are hereby overruled.\n\n' +
      'Para 78(j) Notice including K.L. Verma which state that such restrictive conditions.\n',
  },
];

const numberedParaPages: AnchorPage[] = [
  {
    pageNumber: 137,
    pageMarkdown:
      '78. The High Court should ordinarily consider all statutory factors before refusing pre-arrest bail.\n\n' +
      '79. Another unrelated paragraph starts here.\n',
  },
  {
    pageNumber: 140,
    pageMarkdown:
      'Certain decisions (including K.L. Verma,Nirmal Jeet Kaur) which state that such restrictive conditions apply must be read accordingly.\n',
  },
];

describe('locateAnchorInPages', () => {
  it('matches across glued OCR tokens', () => {
    const hit = locateAnchorInPages(
      samplePages,
      'governed by the rule of law and judicial discretion',
      null,
    );
    expect(hit).not.toBeNull();
    expect(hit?.pageNumber).toBe(1);
    expect(hit?.matchedBy).toBe('ANCHOR');
    expect(samplePages[0]!.pageMarkdown.slice(hit!.startOffset, hit!.endOffset)).toContain('oflaw');
  });

  it('matches across line breaks', () => {
    const hit = locateAnchorInPages(
      samplePages,
      'limiting the grant of anticipatory bail, to a period of time are hereby overruled',
      null,
    );
    expect(hit?.pageNumber).toBe(2);
    expect(hit?.matchedBy).toBe('ANCHOR');
  });

  it('falls back to a prefix window when the tail differs', () => {
    const hit = locateAnchorInPages(
      samplePages,
      'limiting the grant of anticipatory bail to a period of time are hereby overruled and further directions on page three',
      null,
    );
    expect(hit?.pageNumber).toBe(2);
    expect(hit?.matchedBy).toBe('ANCHOR');
  });

  it('falls back to paraRef and highlights a readable passage', () => {
    const hit = locateAnchorInPages(
      samplePages,
      'quote not present anywhere in document',
      'Para 78(j)',
    );
    expect(hit?.pageNumber).toBe(2);
    expect(hit?.matchedBy).toBe('PARA_REF');
    expect(hit!.endOffset - hit!.startOffset).toBeGreaterThan(25);
  });

  it('expands a numbered paragraph match past the bare marker', () => {
    const hit = locateAnchorInPages(
      numberedParaPages,
      'quote not present anywhere in document',
      'Para 78(j)',
    );
    expect(hit?.pageNumber).toBe(137);
    expect(hit?.matchedBy).toBe('PARA_REF');
    expect(hit!.endOffset - hit!.startOffset).toBeGreaterThan(25);
  });

  it('prefers a short anchor window over an earlier paraRef match', () => {
    const hit = locateAnchorInPages(
      numberedParaPages,
      'including K.L. Verma) which state that such restrictive conditions',
      'Para 78(j)',
    );
    expect(hit?.pageNumber).toBe(140);
    expect(hit?.matchedBy).toBe('ANCHOR');
  });

  it('returns null when nothing matches', () => {
    expect(locateAnchorInPages(samplePages, 'completely nonexistent text', 'Para 999')).toBeNull();
  });

  it('returns null for empty input', () => {
    expect(locateAnchorInPages([], 'anything at all', null)).toBeNull();
    expect(locateAnchorInPages(null, 'anything at all', null)).toBeNull();
  });
});
