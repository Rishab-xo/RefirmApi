import { computeWordDiff, type DiffSegment } from './wordDiff';

export type VersionParagraphStatus = 'unchanged' | 'added' | 'removed' | 'modified';

export interface VersionDiffParagraph {
  status: VersionParagraphStatus;
  segments: DiffSegment[];
}

export interface DocumentVersionDiffResult {
  paragraphs: VersionDiffParagraph[];
  stats: {
    wordsAdded: number;
    wordsRemoved: number;
    unchangedParagraphs: number;
  };
}

function splitParagraphs(text: string): string[] {
  return text
    .replace(/\r\n?/g, '\n')
    .split(/\n+/)
    .map((p) => p.trim())
    .filter(Boolean);
}

function countSegmentWords(text: string): number {
  const trimmed = text.trim();
  if (!trimmed) return 0;
  return trimmed.split(/\s+/).length;
}

const MAX_VERSION_LCS_CELLS = 1_000_000;

/**
 * Paragraph-aligned + word-level LCS document diff built on Phase 5's `computeWordDiff`.
 * Pairs adjacent removed/added paragraphs as `modified` with surgical inline word redlines.
 */
export function computeDocumentVersionDiff(
  olderText: string,
  newerText: string,
): DocumentVersionDiffResult {
  const oldParas = splitParagraphs(olderText);
  const newParas = splitParagraphs(newerText);

  let prefixLen = 0;
  while (
    prefixLen < oldParas.length &&
    prefixLen < newParas.length &&
    oldParas[prefixLen] === newParas[prefixLen]
  ) {
    prefixLen += 1;
  }

  let suffixLen = 0;
  while (
    suffixLen < oldParas.length - prefixLen &&
    suffixLen < newParas.length - prefixLen &&
    oldParas[oldParas.length - 1 - suffixLen] === newParas[newParas.length - 1 - suffixLen]
  ) {
    suffixLen += 1;
  }

  const midOld = oldParas.slice(prefixLen, oldParas.length - suffixLen);
  const midNew = newParas.slice(prefixLen, newParas.length - suffixLen);
  const m = midOld.length;
  const n = midNew.length;

  type RawOp = { kind: 'equal' | 'remove' | 'add'; text: string };
  const ops: RawOp[] = [];

  for (let p = 0; p < prefixLen; p += 1) {
    ops.push({ kind: 'equal', text: oldParas[p] ?? '' });
  }

  if (m === 0 && n === 0) {
    // Only common prefix/suffix
  } else if (m * n > MAX_VERSION_LCS_CELLS) {
    for (let i = 0; i < m; i += 1) ops.push({ kind: 'remove', text: midOld[i] ?? '' });
    for (let j = 0; j < n; j += 1) ops.push({ kind: 'add', text: midNew[j] ?? '' });
  } else {
    const cols = n + 1;
    const dp = new Int32Array((m + 1) * cols);

    for (let i = m - 1; i >= 0; i -= 1) {
      const rowOffset = i * cols;
      const nextRowOffset = (i + 1) * cols;
      for (let j = n - 1; j >= 0; j -= 1) {
        if (midOld[i] === midNew[j]) {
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
      if (midOld[i] === midNew[j]) {
        ops.push({ kind: 'equal', text: midOld[i] ?? '' });
        i += 1;
        j += 1;
      } else {
        const down = dp[(i + 1) * cols + j] ?? 0;
        const right = dp[i * cols + (j + 1)] ?? 0;
        if (down >= right) {
          ops.push({ kind: 'remove', text: midOld[i] ?? '' });
          i += 1;
        } else {
          ops.push({ kind: 'add', text: midNew[j] ?? '' });
          j += 1;
        }
      }
    }
    while (i < m) {
      ops.push({ kind: 'remove', text: midOld[i] ?? '' });
      i += 1;
    }
    while (j < n) {
      ops.push({ kind: 'add', text: midNew[j] ?? '' });
      j += 1;
    }
  }

  for (let s = 0; s < suffixLen; s += 1) {
    ops.push({ kind: 'equal', text: oldParas[oldParas.length - suffixLen + s] ?? '' });
  }

  const paragraphs: VersionDiffParagraph[] = [];
  let wordsAdded = 0;
  let wordsRemoved = 0;
  let unchangedParagraphs = 0;

  let idx = 0;
  while (idx < ops.length) {
    const current = ops[idx];
    if (!current) break;

    if (current.kind === 'equal') {
      unchangedParagraphs += 1;
      paragraphs.push({
        status: 'unchanged',
        segments: [{ type: 'equal', text: current.text }],
      });
      idx += 1;
      continue;
    }

    // Group contiguous remove + add runs so corresponding paragraphs pair as `modified`.
    const removedRun: string[] = [];
    while (idx < ops.length && ops[idx]?.kind === 'remove') {
      removedRun.push(ops[idx]!.text);
      idx += 1;
    }
    const addedRun: string[] = [];
    while (idx < ops.length && ops[idx]?.kind === 'add') {
      addedRun.push(ops[idx]!.text);
      idx += 1;
    }

    const pairCount = Math.min(removedRun.length, addedRun.length);
    for (let k = 0; k < pairCount; k += 1) {
      const oldP = removedRun[k] ?? '';
      const newP = addedRun[k] ?? '';
      const segments = computeWordDiff(oldP, newP);
      for (const seg of segments) {
        if (seg.type === 'insert') wordsAdded += countSegmentWords(seg.text);
        if (seg.type === 'delete') wordsRemoved += countSegmentWords(seg.text);
      }
      paragraphs.push({ status: 'modified', segments });
    }

    for (let k = pairCount; k < removedRun.length; k += 1) {
      const oldP = removedRun[k] ?? '';
      wordsRemoved += countSegmentWords(oldP);
      paragraphs.push({ status: 'removed', segments: [{ type: 'delete', text: oldP }] });
    }

    for (let k = pairCount; k < addedRun.length; k += 1) {
      const newP = addedRun[k] ?? '';
      wordsAdded += countSegmentWords(newP);
      paragraphs.push({ status: 'added', segments: [{ type: 'insert', text: newP }] });
    }
  }

  return {
    paragraphs,
    stats: { wordsAdded, wordsRemoved, unchangedParagraphs },
  };
}
