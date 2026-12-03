import { describe, expect, it } from 'vitest';
import {
  MAX_QUERY_LENGTH,
  judgmentHref,
  parseLibraryFilters,
  serializeLibraryFilters,
} from './library';

const parse = (qs: string) => parseLibraryFilters(new URLSearchParams(qs));

describe('parseLibraryFilters', () => {
  it('returns defaults for an empty query string', () => {
    expect(parse('')).toEqual({ court: 'SC', domain: 'ALL', topic: '', issue: 'all', q: '' });
  });

  it('accepts known courts, domains and well-formed slugs', () => {
    expect(parse('court=DEL_HC&domain=CRIMINAL&topic=bail-law&issue=default_bail&q=438')).toEqual({
      court: 'DEL_HC',
      domain: 'CRIMINAL',
      topic: 'bail-law',
      issue: 'default_bail',
      q: '438',
    });
  });

  it('rejects unknown or malicious values', () => {
    const filters = parse(
      'court=EVIL&domain=<script>&topic=../../admin&issue=a%20b&q=' + 'x'.repeat(500),
    );
    expect(filters.court).toBe('SC');
    expect(filters.domain).toBe('ALL');
    expect(filters.topic).toBe('');
    expect(filters.issue).toBe('all');
    expect(filters.q).toHaveLength(MAX_QUERY_LENGTH);
  });

  it('collapses whitespace in the query', () => {
    expect(parse('q=%20%20section%20%20%20438%20').q).toBe('section 438');
  });
});

describe('serializeLibraryFilters', () => {
  it('omits default values', () => {
    expect(serializeLibraryFilters(parse(''))).toBe('');
  });

  it('round-trips non-default filters', () => {
    const qs = '?court=DEL_HC&domain=CRIMINAL&topic=bail-law&q=bail+after+chargesheet';
    expect(serializeLibraryFilters(parse(qs))).toBe(qs);
  });
});

describe('judgmentHref', () => {
  it('encodes the authority id so it stays a single path segment', () => {
    expect(judgmentHref('a/b?c')).toBe('/judgments/a%2Fb%3Fc');
  });

  it('adds passage anchors as query parameters', () => {
    expect(
      judgmentHref('puttaswamy_2017', { anchorQuote: 'right to privacy', paraRef: '78' }),
    ).toBe('/judgments/puttaswamy_2017?quote=right+to+privacy&para=78');
  });
});
