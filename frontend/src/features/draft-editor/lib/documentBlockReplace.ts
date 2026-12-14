import { createNodeFromContent, type Editor } from '@tiptap/core';
import type { Node as PmNode, Schema } from '@tiptap/pm/model';
import type { EditorState, Transaction } from '@tiptap/pm/state';
import { documentBlocksToEditorHtml } from '@/lib/drafting/documentBlocks';
import type { DocumentBlock } from '@/lib/drafting/types';
import { DOCUMENT_BLOCK_NODE_NAME } from '../extensions/DocumentBlockNode';

/**
 * Transaction meta set on a surgical server-block replacement. Such a replacement mirrors text the
 * server already stored, so it must not be undone into a stale state or trigger an autosave.
 */
export const SERVER_BLOCK_REPLACE_META = 'serverDocumentBlockReplace';

/** Position of the top-level wrapper for `blockId`, or null. */
export function findDocumentBlockPosition(
  doc: PmNode,
  blockId: string,
): { pos: number; node: PmNode } | null {
  let found: { pos: number; node: PmNode } | null = null;
  doc.forEach((node, offset) => {
    if (found) return;
    if (node.type.name === DOCUMENT_BLOCK_NODE_NAME && String(node.attrs.blockId) === blockId) {
      found = { pos: offset, node };
    }
  });
  return found;
}

/**
 * Builds a transaction that swaps exactly one unlocked `documentBlock` wrapper for `replacement`
 * (same `blockId`). Sibling blocks, comments outside the block, and the selection elsewhere are
 * untouched. Returns null when the block is missing, locked, or the replacement does not match.
 */
export function buildReplaceDocumentBlockTransaction(
  state: EditorState,
  replacement: PmNode,
): Transaction | null {
  if (replacement.type.name !== DOCUMENT_BLOCK_NODE_NAME) return null;
  const blockId = String(replacement.attrs.blockId ?? '');
  if (!blockId) return null;
  const target = findDocumentBlockPosition(state.doc, blockId);
  if (!target || target.node.attrs.locked || replacement.attrs.locked) return null;

  return state.tr
    .replaceWith(target.pos, target.pos + target.node.nodeSize, replacement)
    .setMeta(SERVER_BLOCK_REPLACE_META, true)
    .setMeta('addToHistory', false)
    .setMeta('preventUpdate', true);
}

/** Parses one server block into a `documentBlock` node (needs a DOM: browser only). */
export function createDocumentBlockNode(schema: Schema, block: DocumentBlock): PmNode | null {
  const parsed = createNodeFromContent(documentBlocksToEditorHtml([block]), schema, {
    slice: false,
  });
  if (!('type' in parsed)) return null;
  const first = parsed.type.name === DOCUMENT_BLOCK_NODE_NAME ? parsed : parsed.firstChild;
  return first && first.type.name === DOCUMENT_BLOCK_NODE_NAME ? first : null;
}

/**
 * Replaces one server block on the canvas with its stored content, without reloading the editor.
 * Returns false when it could not be done safely (the caller should then reload the canvas).
 */
export function replaceDocumentBlockInEditor(editor: Editor, block: DocumentBlock): boolean {
  if (editor.isDestroyed) return false;
  const node = createDocumentBlockNode(editor.schema, block);
  if (!node) return false;
  const tr = buildReplaceDocumentBlockTransaction(editor.state, node);
  if (!tr) return false;
  editor.view.dispatch(tr);
  return true;
}
