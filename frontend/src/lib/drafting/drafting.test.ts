import { describe, expect, it } from 'vitest';
import { countOccurrences, safeFileName } from './text';

describe('countOccurrences', () => {
  it('counts case-insensitively', () => {
    expect(countOccurrences('Anil Mehta and anil mehta', 'ANIL MEHTA')).toBe(2);
  });

  it('treats regex characters literally', () => {
    expect(countOccurrences('Section 138 (NI Act) (NI Act)', '(NI Act)')).toBe(2);
    expect(countOccurrences('anything', '(')).toBe(0);
  });

  it('returns 0 for empty needles', () => {
    expect(countOccurrences('text', '   ')).toBe(0);
  });
});

describe('safeFileName', () => {
  it('strips unsafe characters', () => {
    expect(safeFileName('Bail / Application: "Sharma" <v>', 3, 'pdf')).toBe(
      'Bail_Application_Sharma_v_v3.pdf',
    );
  });

  it('falls back when nothing is left', () => {
    expect(safeFileName('///', 1, 'md')).toBe('Draft_v1.md');
  });
});
