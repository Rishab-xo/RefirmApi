/**
 * Offset-safe formatter for raw judgment `pageMarkdown` (OCR output).
 *
 * Removes blank lines, literal Markdown "#" heading markers and standalone
 * e-S.C.R. margin letters (A–H), while keeping highlight offsets produced by
 * `locateAnchorInPages` aligned with the visible text.
 *
 * Output is plain text only — it is rendered as React text nodes, never as HTML.
 */

const SCR_MARGIN_LETTER_RE = /^(?:#{1,3}\s*)?[A-Ha-h]$/;
const HEADING_PREFIX_RE = /^(\s*(#{1,3})\s+)(.+)$/;

export type PageBlockType = 'h1' | 'h2' | 'h3' | 'p';

export interface PageBlock {
  key: string;
  type: PageBlockType;
  text: string;
  /** Highlight range relative to `text`, or null when the block has no highlight. */
  hlStart: number | null;
  hlEnd: number | null;
}

export interface MatchRange {
  startOffset: number;
  endOffset: number;
}

export function buildFormattedPageBlocks(
  rawText: string | null | undefined,
  matchRange: MatchRange | null = null,
): PageBlock[] {
  if (!rawText) return [];

  const lines = rawText.split('\n');
  const blocks: PageBlock[] = [];
  let cursor = 0;

  lines.forEach((rawLine, i) => {
    const lineStart = cursor;
    const lineEnd = cursor + rawLine.length;
    cursor = lineEnd + 1; // the '\n' removed by split

    const lineBody = rawLine.endsWith('\r') ? rawLine.slice(0, -1) : rawLine;
    const trimmed = lineBody.trim();
    if (!trimmed) return;

    const overlapsHighlight =
      matchRange !== null && matchRange.startOffset < lineEnd && matchRange.endOffset > lineStart;

    if (!overlapsHighlight && SCR_MARGIN_LETTER_RE.test(trimmed)) return;

    let type: PageBlockType = 'p';
    let leadOffset: number;
    let displayText: string;

    const heading = HEADING_PREFIX_RE.exec(lineBody);
    const headingPrefix = heading?.[1];
    const canStripHeading =
      heading !== null &&
      headingPrefix !== undefined &&
      (!overlapsHighlight || matchRange.startOffset >= lineStart + headingPrefix.length);

    if (canStripHeading && heading && headingPrefix !== undefined) {
      const hashes = heading[2]?.length ?? 1;
      type = hashes === 1 ? 'h1' : hashes === 2 ? 'h2' : 'h3';
      leadOffset = headingPrefix.length;
      displayText = (heading[3] ?? '').trimEnd();
    } else {
      leadOffset = /^(\s*)/.exec(lineBody)?.[1]?.length ?? 0;
      displayText = lineBody.slice(leadOffset).trimEnd();
    }

    if (!displayText) return;

    const visibleStart = lineStart + leadOffset;
    const visibleEnd = visibleStart + displayText.length;
    let hlStart: number | null = null;
    let hlEnd: number | null = null;

    if (overlapsHighlight) {
      const clampedStart = Math.max(matchRange.startOffset, visibleStart);
      const clampedEnd = Math.min(matchRange.endOffset, visibleEnd);
      if (clampedEnd > clampedStart) {
        hlStart = clampedStart - visibleStart;
        hlEnd = clampedEnd - visibleStart;
      }
    }

    blocks.push({ key: `${i}-${lineStart}`, type, text: displayText, hlStart, hlEnd });
  });

  return blocks;
}
