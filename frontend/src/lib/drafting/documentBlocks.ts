/**
 * Round-trip bridge between the server's canonical `DocumentBlock[]` and the Tiptap canvas.
 *
 * Load: every block becomes a `<div data-type="document-block">` wrapper whose body is the
 * block's `rawContent` (Markdown with `{{FACT:key}}` / `[FILL: ...]` placeholders kept as text).
 *
 * Save: the editor HTML is converted back to one Markdown string per wrapper. The server stores
 * `rawContent` and `locked` exactly as sent, so the save payload is built defensively:
 * - locked blocks are always sent as the server's original block, whatever the canvas shows;
 * - unchanged blocks are sent verbatim (byte-identical `rawContent`), so the Markdown round trip
 *   can never alter text the lawyer did not touch;
 * - locked blocks missing from the canvas are re-inserted at their original position;
 * - content outside any wrapper, and duplicated (pasted) wrappers, become new PARAGRAPH blocks.
 */

import { createLegalTurndownService, markdownToEditorHtml } from './markdownBridge';
import type { DocumentBlock } from './types';

export const DOCUMENT_BLOCK_NODE_TYPE = 'document-block';

/** Matches the placeholders the server resolves (`{{FACT:key}}`) or flags (`[FILL: ...]`). */
export const DRAFT_PLACEHOLDER_PATTERN = /\{\{FACT:[^{}\n]+\}\}|\[FILL:[^\]\n]*\]/g;

// Private-use sentinels delimit wrappers inside the Turndown output; they never occur in drafts.
const BLOCK_START = '';
const BLOCK_ID_END = '';
const BLOCK_END = '';
const SENTINEL_PATTERN = /[-]/g;
const SEGMENT_PATTERN = /([^]*)([\s\S]*?)/g;

/**
 * Turndown tuned for the server's court exporter, which parses `*` / `**` emphasis, pipe tables
 * and `___` blanks literally: no backslash escaping, `*` emphasis, single `\n` for line breaks.
 */
function isDocumentBlockWrapper(node: Node): node is HTMLElement {
  return (
    node.nodeName === 'DIV' &&
    (node as HTMLElement).getAttribute('data-type') === DOCUMENT_BLOCK_NODE_TYPE
  );
}

function wrapperMarker(node: HTMLElement, content: string): string {
  const id = node.getAttribute('data-block-id') ?? '';
  return `\n\n${BLOCK_START}${encodeURIComponent(id)}${BLOCK_ID_END}${content.trim()}${BLOCK_END}\n\n`;
}

const blockTurndown = createLegalTurndownService({
  emDelimiter: '*',
  strongDelimiter: '**',
  br: '',
  // Turndown routes empty elements here, bypassing rules: an empty section must still be marked.
  blankReplacement: (_content, node) => {
    if (isDocumentBlockWrapper(node)) return wrapperMarker(node, '');
    return (node as HTMLElement & { isBlock?: boolean }).isBlock ? '\n\n' : '';
  },
});
// Identity escape: Markdown in `rawContent` is authored Markdown; escaping would insert
// visible backslashes into `{{FACT:a_b}}`, `[FILL: ...]` and `_____` blanks in court exports.
blockTurndown.escape = (text: string) => text;

// Pending tracked insertions are not accepted text; pending deletions still are.
blockTurndown.addRule('pendingSuggestionInsertion', {
  filter: (node) => node.nodeName === 'INS',
  replacement: () => '',
});
blockTurndown.addRule('pendingSuggestionDeletion', {
  filter: (node) => node.nodeName === 'DEL',
  replacement: (content) => content,
});
// Escape cell pipes so a `|` typed in a cell can't split the Markdown table row.
blockTurndown.addRule('tableCellPipes', {
  filter: ['th', 'td'],
  replacement: (content) =>
    ` ${content
      .replace(/\n+/g, ' ')
      .trim()
      .replace(/(^|[^\\])\|/g, '$1\\|')} |`,
});
// `thead` / `tbody` are transparent so header, divider and body rows stay contiguous.
blockTurndown.addRule('tableSections', {
  filter: ['thead', 'tbody', 'tfoot'],
  replacement: (content) => content,
});
/**
 * List items are always written loose (`1. text`, blank line between items): Tiptap wraps every
 * item in `<p>`, so this is the only form an untouched list and an edited list converge on.
 */
blockTurndown.addRule('legalListItem', {
  filter: 'li',
  replacement: (content, node) => {
    const parent = node.parentNode as HTMLElement | null;
    let prefix = '- ';
    if (parent?.nodeName === 'OL') {
      const start = Number(parent.getAttribute('start') ?? '1') || 1;
      const index = Array.prototype.indexOf.call(parent.children, node) as number;
      prefix = `${start + index}. `;
    }
    const indent = ' '.repeat(prefix.length);
    const body = content
      .replace(/^\n+/, '')
      .replace(/\n+$/, '')
      .replace(/\n/g, `\n${indent}`)
      .replace(/^[ ]+$/gm, '');
    let next = node.nextSibling;
    while (next && next.nodeType !== 1) next = next.nextSibling;
    return `${prefix}${body}${next ? '\n\n' : ''}`;
  },
});
blockTurndown.addRule('documentBlockWrapper', {
  filter: (node) => isDocumentBlockWrapper(node),
  replacement: (content, node) => wrapperMarker(node as HTMLElement, content),
});

function escapeAttribute(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/"/g, '&quot;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

/** Renders one block's Markdown body as editor HTML (single newlines kept as line breaks). */
function blockBodyHtml(rawContent: string): string {
  return markdownToEditorHtml(rawContent.replace(SENTINEL_PATTERN, ''), { breaks: true });
}

/** Builds the editor HTML for a draft: one wrapper per block, in server order. */
export function documentBlocksToEditorHtml(blocks: readonly DocumentBlock[]): string {
  if (blocks.length === 0) return '<p></p>';
  return blocks
    .map((block) => {
      const attrs = [
        `data-type="${DOCUMENT_BLOCK_NODE_TYPE}"`,
        `data-block-id="${escapeAttribute(block.blockId)}"`,
        `data-block-type="${escapeAttribute(block.type)}"`,
        `data-locked="${block.locked ? 'true' : 'false'}"`,
        block.title ? `data-title="${escapeAttribute(block.title)}"` : '',
      ]
        .filter(Boolean)
        .join(' ');
      return `<div ${attrs}>${blockBodyHtml(block.rawContent)}</div>`;
    })
    .join('');
}

/** Converts editor HTML (a block body or a whole document) to block Markdown. */
export function editorHtmlToBlockMarkdown(html: string): string {
  const trimmed = html.trim();
  if (!trimmed) return '';
  return blockTurndown.turndown(trimmed).trim();
}

/**
 * The Markdown a block's `rawContent` produces after a load → save round trip with no edits.
 * Comparing against it is how untouched blocks are detected and sent back verbatim.
 */
export function canonicalBlockMarkdown(rawContent: string): string {
  return editorHtmlToBlockMarkdown(blockBodyHtml(rawContent));
}

type EditorSegment =
  { kind: 'block'; blockId: string; markdown: string } | { kind: 'orphan'; markdown: string };

function splitSegments(markdown: string): EditorSegment[] {
  const segments: EditorSegment[] = [];
  let cursor = 0;
  for (const match of markdown.matchAll(SEGMENT_PATTERN)) {
    const index = match.index ?? 0;
    const before = markdown.slice(cursor, index).trim();
    if (before) segments.push({ kind: 'orphan', markdown: before });
    let blockId = '';
    try {
      blockId = decodeURIComponent(match[1] ?? '');
    } catch {
      blockId = '';
    }
    segments.push({ kind: 'block', blockId, markdown: (match[2] ?? '').trim() });
    cursor = index + match[0].length;
  }
  const rest = markdown.slice(cursor).trim();
  if (rest) segments.push({ kind: 'orphan', markdown: rest });
  return segments;
}

function newParagraphBlock(markdown: string): DocumentBlock {
  return {
    blockId: '', // The server assigns a `blk_` id to blank ids.
    type: 'PARAGRAPH',
    role: 'BOILERPLATE',
    aiBlockKey: null,
    title: null,
    align: 'LEFT',
    locked: false,
    status: 'STATIC',
    rawContent: markdown,
    resolvedContent: markdown,
    citationsUsed: [],
    provenanceRefs: [],
    meta: {},
  };
}

export interface EditorBlocksSaveResult {
  /** The full block array for `PUT .../drafts/{draftId}/blocks`. */
  blocks: DocumentBlock[];
  /** Server blocks whose text the lawyer changed. */
  changedBlockIds: string[];
  /** New blocks (text outside any section, or pasted duplicates); ids are assigned by the server. */
  createdCount: number;
  /** Unlocked server blocks the lawyer removed from the canvas. */
  removedBlockIds: string[];
  /** Locked blocks that were missing from the canvas and were put back. */
  restoredLockedBlockIds: string[];
  /** True when the payload differs from the server's current blocks. */
  dirty: boolean;
}

/** Builds the `PUT .../blocks` payload from the editor HTML and the server's current blocks. */
export function editorHtmlToDocumentBlocks(
  html: string,
  serverBlocks: readonly DocumentBlock[],
): EditorBlocksSaveResult {
  const byId = new Map(serverBlocks.map((block) => [block.blockId, block] as const));
  const seen = new Set<string>();
  const blocks: DocumentBlock[] = [];
  const changedBlockIds: string[] = [];
  let createdCount = 0;

  for (const segment of splitSegments(editorHtmlToBlockMarkdown(html))) {
    if (segment.kind === 'orphan') {
      blocks.push(newParagraphBlock(segment.markdown));
      createdCount += 1;
      continue;
    }
    const server = byId.get(segment.blockId);
    if (!server || seen.has(segment.blockId)) {
      if (segment.markdown) {
        blocks.push(newParagraphBlock(segment.markdown));
        createdCount += 1;
      }
      continue;
    }
    seen.add(server.blockId);
    if (server.locked || segment.markdown === canonicalBlockMarkdown(server.rawContent)) {
      blocks.push(server);
      continue;
    }
    blocks.push({ ...server, rawContent: segment.markdown, resolvedContent: segment.markdown });
    changedBlockIds.push(server.blockId);
  }

  // Never let a locked block disappear: put it back after its nearest surviving predecessor.
  const restoredLockedBlockIds: string[] = [];
  serverBlocks.forEach((server, index) => {
    if (!server.locked || seen.has(server.blockId)) return;
    let insertAt = 0;
    for (let prev = index - 1; prev >= 0; prev -= 1) {
      const prevId = serverBlocks[prev]?.blockId;
      const pos = blocks.findIndex((b) => b.blockId === prevId && b.blockId !== '');
      if (pos >= 0) {
        insertAt = pos + 1;
        break;
      }
    }
    blocks.splice(insertAt, 0, server);
    seen.add(server.blockId);
    restoredLockedBlockIds.push(server.blockId);
  });

  const removedBlockIds = serverBlocks
    .filter((server) => !seen.has(server.blockId))
    .map((server) => server.blockId);

  const sameOrder =
    blocks.length === serverBlocks.length &&
    blocks.every((block, i) => block.blockId === serverBlocks[i]?.blockId);

  return {
    blocks,
    changedBlockIds,
    createdCount,
    removedBlockIds,
    restoredLockedBlockIds,
    dirty: changedBlockIds.length > 0 || createdCount > 0 || !sameOrder,
  };
}
