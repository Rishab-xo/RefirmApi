import { mergeAttributes, Node } from '@tiptap/core';
import type { Node as PmNode } from '@tiptap/pm/model';
import { Plugin, PluginKey, type EditorState, type Transaction } from '@tiptap/pm/state';
import { Decoration, DecorationSet } from '@tiptap/pm/view';
import { DOCUMENT_BLOCK_NODE_TYPE, DRAFT_PLACEHOLDER_PATTERN } from '@/lib/drafting/documentBlocks';

export const DOCUMENT_BLOCK_NODE_NAME = 'documentBlock';

/** Transaction meta that lets a programmatic replace touch locked blocks (e.g. version restore). */
export const ALLOW_LOCKED_BLOCK_EDIT_META = 'allowLockedDocumentBlockEdit';

const LOCK_GUARD_KEY = new PluginKey('documentBlockLockGuard');
const PLACEHOLDER_KEY = new PluginKey('documentBlockPlaceholders');

/** The server block a canvas position sits in. */
export interface DocumentBlockAtPosition {
  blockId: string;
  blockType: string;
  locked: boolean;
  title: string | null;
  /** Position of the wrapper node. */
  pos: number;
  node: PmNode;
}

/** Finds the server `DocumentBlock` wrapper enclosing `pos`, if any. */
export function findDocumentBlockAt(
  state: EditorState,
  pos: number,
): DocumentBlockAtPosition | null {
  const clamped = Math.max(0, Math.min(pos, state.doc.content.size));
  const $pos = state.doc.resolve(clamped);
  for (let depth = $pos.depth; depth >= 1; depth -= 1) {
    const node = $pos.node(depth);
    if (node.type.name === DOCUMENT_BLOCK_NODE_NAME) {
      return {
        blockId: String(node.attrs.blockId ?? ''),
        blockType: String(node.attrs.blockType ?? ''),
        locked: Boolean(node.attrs.locked),
        title: (node.attrs.title as string | null) ?? null,
        pos: $pos.before(depth),
        node,
      };
    }
  }
  return null;
}

/** Locked blocks by id → a text fingerprint, used to detect any change to them. */
function lockedFingerprints(doc: PmNode): Map<string, string> {
  const result = new Map<string, string>();
  doc.forEach((node) => {
    if (node.type.name === DOCUMENT_BLOCK_NODE_NAME && node.attrs.locked) {
      result.set(String(node.attrs.blockId), `${node.childCount}|${node.textContent}`);
    }
  });
  return result;
}

function isTrustedReplace(tr: Transaction): boolean {
  return Boolean(
    tr.getMeta('preventUpdate') || // setContent(..., { emitUpdate: false }) when loading server blocks
    tr.getMeta(ALLOW_LOCKED_BLOCK_EDIT_META) ||
    tr.getMeta('y-sync$'), // remote collaboration steps must never be dropped
  );
}

/**
 * Rejects any untrusted transaction that changes the text or structure of a locked block,
 * removes it, or unlocks it (comment marks and selections still work).
 */
export function createDocumentBlockLockGuardPlugin(): Plugin {
  return new Plugin({
    key: LOCK_GUARD_KEY,
    filterTransaction: (tr, state) => {
      if (!tr.docChanged || isTrustedReplace(tr)) return true;
      const before = lockedFingerprints(state.doc);
      if (before.size === 0) return true;
      const after = lockedFingerprints(tr.doc);
      for (const [blockId, fingerprint] of before) {
        if (after.get(blockId) !== fingerprint) return false;
      }
      return true;
    },
  });
}

function placeholderDecorations(doc: PmNode): DecorationSet {
  const decorations: Decoration[] = [];
  doc.descendants((node, pos) => {
    if (!node.isText || !node.text) return;
    for (const match of node.text.matchAll(DRAFT_PLACEHOLDER_PATTERN)) {
      const from = pos + (match.index ?? 0);
      const isFill = match[0].startsWith('[FILL:');
      decorations.push(
        Decoration.inline(from, from + match[0].length, {
          class: isFill ? 'legal-draft-placeholder is-fill' : 'legal-draft-placeholder',
          title: isFill
            ? 'Missing particular — fill it in before filing'
            : 'Particular — resolved from the Particulars panel when exported',
        }),
      );
    }
  });
  return DecorationSet.create(doc, decorations);
}

/**
 * Wrapper for one server `DocumentBlock` (Pillar 3A). Holds the block's id, type and lock state
 * so the canvas can be saved back block by block. Locked blocks are rendered non-editable and a
 * transaction filter rejects any user edit that would change or remove them; the save path
 * additionally always sends their server `rawContent` (see `editorHtmlToDocumentBlocks`).
 */
export const DocumentBlockNode = Node.create({
  name: DOCUMENT_BLOCK_NODE_NAME,
  // Own group: the document accepts it at top level, but it can never nest inside itself.
  group: 'documentBlock',
  content: 'block+',
  defining: true,
  isolating: true,

  addAttributes() {
    return {
      blockId: {
        default: '',
        parseHTML: (el) => el.getAttribute('data-block-id') ?? '',
        renderHTML: (attrs) => ({ 'data-block-id': String(attrs.blockId ?? '') }),
      },
      blockType: {
        default: 'PARAGRAPH',
        parseHTML: (el) => el.getAttribute('data-block-type') ?? 'PARAGRAPH',
        renderHTML: (attrs) => ({ 'data-block-type': String(attrs.blockType ?? 'PARAGRAPH') }),
      },
      locked: {
        default: false,
        parseHTML: (el) => el.getAttribute('data-locked') === 'true',
        renderHTML: (attrs) => ({ 'data-locked': attrs.locked ? 'true' : 'false' }),
      },
      title: {
        default: null,
        parseHTML: (el) => el.getAttribute('data-title'),
        renderHTML: (attrs) => (attrs.title ? { 'data-title': String(attrs.title) } : {}),
      },
    };
  },

  parseHTML() {
    return [{ tag: `div[data-type="${DOCUMENT_BLOCK_NODE_TYPE}"]` }];
  },

  renderHTML({ node, HTMLAttributes }) {
    const locked = Boolean(node.attrs.locked);
    return [
      'div',
      mergeAttributes(HTMLAttributes, {
        'data-type': DOCUMENT_BLOCK_NODE_TYPE,
        class: locked ? 'legal-document-block is-locked' : 'legal-document-block',
        ...(locked
          ? { contenteditable: 'false', title: 'Locked section — unlock it to edit' }
          : {}),
      }),
      0,
    ];
  },

  addProseMirrorPlugins() {
    return [
      createDocumentBlockLockGuardPlugin(),
      new Plugin({
        key: PLACEHOLDER_KEY,
        state: {
          init: (_config, state) => placeholderDecorations(state.doc),
          apply: (tr, previous) => (tr.docChanged ? placeholderDecorations(tr.doc) : previous),
        },
        props: {
          decorations(state) {
            return PLACEHOLDER_KEY.getState(state) as DecorationSet | undefined;
          },
        },
      }),
    ];
  },
});
