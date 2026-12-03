/**
 * OCR-resilient anchor locator for judgment `DrawerPage[]` text.
 *
 * Matches are found on an alphanumeric-only, lower-cased copy of each page
 * (so OCR glitches like "oflaw", line wraps and punctuation don't break them)
 * and mapped back to character offsets in the raw `pageMarkdown`.
 */

export interface AnchorPage {
  pageNumber: number;
  pageMarkdown: string;
}

export type AnchorMatchSource = 'ANCHOR' | 'PARA_REF';

export interface AnchorMatch {
  pageNumber: number;
  startOffset: number;
  endOffset: number;
  matchedBy: AnchorMatchSource;
}

interface IndexedPage {
  pageNumber: number;
  normalized: string;
  rawIndices: number[];
}

/** Lower-cases to [a-z0-9] and records each kept character's raw index. */
function buildNormalizedIndex(rawText: string | null | undefined) {
  if (!rawText) return { normalized: '', rawIndices: [] as number[] };

  let normalized = '';
  const rawIndices: number[] = [];
  for (let i = 0; i < rawText.length; i += 1) {
    const lower = rawText.charAt(i).toLowerCase();
    const code = lower.charCodeAt(0);
    const isAlnum = (code >= 97 && code <= 122) || (code >= 48 && code <= 57);
    if (isAlnum) {
      normalized += lower;
      rawIndices.push(i);
    }
  }
  return { normalized, rawIndices };
}

function normalizeQuery(text: string | null | undefined): string {
  return buildNormalizedIndex(text).normalized;
}

function findNormalizedNeedle(
  pages: IndexedPage[],
  needle: string,
  matchedBy: AnchorMatchSource,
): AnchorMatch | null {
  if (needle.length < 4) return null;

  for (const page of pages) {
    const hit = page.normalized.indexOf(needle);
    if (hit === -1) continue;
    const startOffset = page.rawIndices[hit];
    const lastRawIndex = page.rawIndices[hit + needle.length - 1];
    if (startOffset === undefined || lastRawIndex === undefined) continue;
    return { pageNumber: page.pageNumber, startOffset, endOffset: lastRawIndex + 1, matchedBy };
  }
  return null;
}

function escapeRegex(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/** Extends a short paragraph-marker match to cover a readable passage (up to the next paragraph). */
function expandParaSpanEnd(
  rawText: string | undefined,
  startOffset: number,
  initialEndOffset: number,
  maxChars = 220,
): number {
  if (!rawText) return initialEndOffset;

  const safeStart = Math.max(0, startOffset);
  const safeMinEnd = Math.max(safeStart, initialEndOffset);
  const hardCap = Math.min(rawText.length, safeStart + maxChars);
  if (safeMinEnd >= hardCap) return safeMinEnd;

  let limit = hardCap;
  const lookahead = rawText.slice(safeMinEnd, hardCap);
  const paraBreak = /\r?\n\s*(?:\r?\n|\[\d+\]|\d+\s*[.):-])/.exec(lookahead);
  if (paraBreak) limit = safeMinEnd + paraBreak.index;

  // Snap to a word boundary when capped mid-paragraph.
  if (limit === hardCap && hardCap < rawText.length && !/\s/.test(rawText.charAt(hardCap))) {
    const lastSpace = rawText.slice(safeMinEnd, limit).search(/\s+\S*$/);
    if (lastSpace > 24) limit = safeMinEnd + lastSpace;
  }

  while (limit > safeMinEnd && /\s/.test(rawText.charAt(limit - 1))) limit -= 1;
  return Math.max(safeMinEnd, limit);
}

function findParaRef(
  pages: readonly AnchorPage[],
  indexedPages: IndexedPage[],
  paraRef: string | null | undefined,
): AnchorMatch | null {
  const trimmed = paraRef?.trim();
  if (!trimmed) return null;

  // 1. Direct normalized text match, e.g. "Final Conclusions (12)".
  const normalizedPara = normalizeQuery(trimmed);
  if (normalizedPara.length >= 6) {
    const direct = findNormalizedNeedle(indexedPages, normalizedPara, 'PARA_REF');
    if (direct) {
      const page = pages.find((p) => p.pageNumber === direct.pageNumber);
      return {
        ...direct,
        endOffset: expandParaSpanEnd(page?.pageMarkdown, direct.startOffset, direct.endOffset),
      };
    }
  }

  // 2. Paragraph number fallback, e.g. "Para 78(j)", "Paragraph 12", "78".
  const numberMatch = trimmed.match(/(\d+)(?:\s*\(\s*([a-z0-9]+)\s*\))?/i);
  const num = numberMatch?.[1];
  if (!num) return null;
  const sub = numberMatch[2];

  const patterns: RegExp[] = [];
  if (sub) {
    patterns.push(
      new RegExp(
        `\\b(?:para(?:graph)?\\.?\\s*)?${escapeRegex(num)}\\s*\\(\\s*${escapeRegex(sub)}\\s*\\)`,
        'i',
      ),
    );
  }
  patterns.push(new RegExp(`\\bpara(?:graph)?\\.?\\s*${escapeRegex(num)}\\b`, 'i'));
  patterns.push(new RegExp(`(?:^|\\n)\\s*(?:\\[)?${escapeRegex(num)}(?:\\])?\\s*[.):-]`, 'm'));

  for (const regex of patterns) {
    for (const page of pages) {
      const text = page.pageMarkdown || '';
      const match = regex.exec(text);
      if (!match) continue;
      const leadingNewline = match[0].startsWith('\n') ? 1 : 0;
      const startOffset = match.index + leadingNewline;
      return {
        pageNumber: page.pageNumber,
        startOffset,
        endOffset: expandParaSpanEnd(text, startOffset, match.index + match[0].length),
        matchedBy: 'PARA_REF',
      };
    }
  }
  return null;
}

/** Locates an anchor quote (preferred) or paragraph reference inside the judgment pages. */
export function locateAnchorInPages(
  pages: readonly AnchorPage[] | null | undefined,
  anchorQuote: string | null | undefined,
  paraRef: string | null | undefined,
): AnchorMatch | null {
  if (!pages || pages.length === 0) return null;

  const indexedPages: IndexedPage[] = pages.map((page) => ({
    pageNumber: page.pageNumber,
    ...buildNormalizedIndex(typeof page.pageMarkdown === 'string' ? page.pageMarkdown : ''),
  }));

  const normalizedAnchor = normalizeQuery(anchorQuote);
  if (normalizedAnchor.length >= 6) {
    const exact = findNormalizedNeedle(indexedPages, normalizedAnchor, 'ANCHOR');
    if (exact) return exact;

    // Fallback windows for long quotes, page breaks or edited parentheticals.
    const windows: string[] = [];
    const len = normalizedAnchor.length;
    if (len > 24) windows.push(normalizedAnchor.slice(0, Math.min(48, len)));
    if (len > 48) windows.push(normalizedAnchor.slice(len - 48));
    if (len > 36) {
      windows.push(normalizedAnchor.slice(len - 28));
      windows.push(normalizedAnchor.slice(0, 28));
    }
    for (const needle of windows) {
      if (needle.length < 24) continue;
      const hit = findNormalizedNeedle(indexedPages, needle, 'ANCHOR');
      if (hit) return hit;
    }
  }

  return findParaRef(pages, indexedPages, paraRef);
}
