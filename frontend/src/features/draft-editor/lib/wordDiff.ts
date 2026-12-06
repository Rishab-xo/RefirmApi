export type DiffSegmentType = 'equal' | 'delete' | 'insert';

export interface DiffSegment {
  type: DiffSegmentType;
  text: string;
}

const MAX_LCS_CELLS = 1_000_000;

function tokenizePreservingWhitespace(input: string): string[] {
  if (!input) return [];
  const normalized = input.replace(/\r\n?/g, '\n');

  if (typeof Intl !== 'undefined' && typeof Intl.Segmenter === 'function') {
    const segmenter = new Intl.Segmenter(undefined, { granularity: 'word' });
    const tokens: string[] = [];
    for (const { segment } of segmenter.segment(normalized)) {
      if (segment) {
        tokens.push(segment);
      }
    }
    if (tokens.length > 0) {
      return tokens;
    }
  }

  const matches = normalized.match(/\s+|[\p{L}\p{M}\p{N}_']+|[^\s\p{L}\p{M}\p{N}_']/gu);
  return matches ?? [normalized];
}

function coalesceSegments(raw: DiffSegment[]): DiffSegment[] {
  const result: DiffSegment[] = [];
  for (const seg of raw) {
    if (!seg.text) continue;
    const prev = result[result.length - 1];
    if (prev && prev.type === seg.type) {
      prev.text += seg.text;
    } else {
      result.push({ ...seg });
    }
  }
  return result;
}

/**
 * Deterministic word/token-level LCS diff preserving whitespace and punctuation.
 * Keeps unchanged wording intact so legal redlines highlight exact surgical edits.
 */
export function computeWordDiff(original: string, proposed: string): DiffSegment[] {
  if (original === proposed) {
    return original ? [{ type: 'equal', text: original }] : [];
  }
  if (!original) {
    return proposed ? [{ type: 'insert', text: proposed }] : [];
  }
  if (!proposed) {
    return [{ type: 'delete', text: original }];
  }

  const a = tokenizePreservingWhitespace(original);
  const b = tokenizePreservingWhitespace(proposed);

  let prefixLen = 0;
  const minLen = Math.min(a.length, b.length);
  while (prefixLen < minLen && a[prefixLen] === b[prefixLen]) {
    prefixLen += 1;
  }

  let suffixLen = 0;
  while (
    suffixLen < minLen - prefixLen &&
    a[a.length - 1 - suffixLen] === b[b.length - 1 - suffixLen]
  ) {
    suffixLen += 1;
  }

  const aMid = a.slice(prefixLen, a.length - suffixLen);
  const bMid = b.slice(prefixLen, b.length - suffixLen);

  const raw: DiffSegment[] = [];
  if (prefixLen > 0) {
    raw.push({ type: 'equal', text: a.slice(0, prefixLen).join('') });
  }

  if (aMid.length === 0 && bMid.length > 0) {
    raw.push({ type: 'insert', text: bMid.join('') });
  } else if (bMid.length === 0 && aMid.length > 0) {
    raw.push({ type: 'delete', text: aMid.join('') });
  } else if (aMid.length > 0 && bMid.length > 0) {
    if (aMid.length * bMid.length > MAX_LCS_CELLS) {
      // Fallback for unusually huge blocks to keep UI responsive
      raw.push({ type: 'delete', text: aMid.join('') });
      raw.push({ type: 'insert', text: bMid.join('') });
    } else {
      const m = aMid.length;
      const n = bMid.length;
      const cols = n + 1;
      const dp = new Int32Array((m + 1) * cols);

      for (let i = m - 1; i >= 0; i -= 1) {
        const rowOffset = i * cols;
        const nextRowOffset = (i + 1) * cols;
        for (let j = n - 1; j >= 0; j -= 1) {
          if (aMid[i] === bMid[j]) {
            dp[rowOffset + j] = (dp[nextRowOffset + j + 1] ?? 0) + 1;
          } else {
            const down = dp[nextRowOffset + j] ?? 0;
            const right = dp[rowOffset + j + 1] ?? 0;
            dp[rowOffset + j] = down >= right ? down : right;
          }
        }
      }

      let i = 0;
      let j = 0;
      while (i < m && j < n) {
        if (aMid[i] === bMid[j]) {
          raw.push({ type: 'equal', text: aMid[i] ?? '' });
          i += 1;
          j += 1;
        } else {
          const down = dp[(i + 1) * cols + j] ?? 0;
          const right = dp[i * cols + (j + 1)] ?? 0;
          if (down >= right) {
            raw.push({ type: 'delete', text: aMid[i] ?? '' });
            i += 1;
          } else {
            raw.push({ type: 'insert', text: bMid[j] ?? '' });
            j += 1;
          }
        }
      }
      while (i < m) {
        raw.push({ type: 'delete', text: aMid[i] ?? '' });
        i += 1;
      }
      while (j < n) {
        raw.push({ type: 'insert', text: bMid[j] ?? '' });
        j += 1;
      }
    }
  }

  if (suffixLen > 0) {
    raw.push({ type: 'equal', text: a.slice(a.length - suffixLen).join('') });
  }

  return coalesceSegments(raw);
}
