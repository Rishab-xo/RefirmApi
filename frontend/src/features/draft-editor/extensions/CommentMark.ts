import { Mark, mergeAttributes, type Editor } from '@tiptap/core';
import type { Mark as PmMark, MarkType, Node as PmNode } from '@tiptap/pm/model';
import { Plugin, PluginKey, type Transaction } from '@tiptap/pm/state';
import { Decoration, DecorationSet } from '@tiptap/pm/view';
import type { CommentVisibility } from '../types/comments';

export interface CommentMarkAttrs {
  threadId: string | null;
  resolved: boolean;
  visibility: CommentVisibility;
}

export interface SetCommentThreadOptions {
  threadId: string;
  visibility?: CommentVisibility;
  from?: number;
  to?: number;
}

export interface CommentMarkStorage {
  activeThreadId: string | null;
}

declare module '@tiptap/core' {
  interface Commands<ReturnType> {
    comment: {
      /** Attaches a comment thread mark to the current selection or explicit range. */
      setCommentThread: (options: SetCommentThreadOptions) => ReturnType;
      /** Updates `resolved` and/or `visibility` on every span matching `threadId` without shifting cursor. */
      updateCommentThreadState: (
        threadId: string,
        attrs: { resolved?: boolean; visibility?: CommentVisibility },
      ) => ReturnType;
      /** Removes all comment marks for `threadId` across the doc without deleting text. */
      unsetCommentThread: (threadId: string) => ReturnType;
      /** Highlights a specific comment thread in the canvas cleanly. */
      setActiveCommentThread: (threadId: string | null) => ReturnType;
    };
  }
  interface Storage {
    comment: CommentMarkStorage;
  }
}

const COMMENT_PLUGIN_KEY = new PluginKey('legalCommentActiveDecoration');

export function findCommentThreadRangeInDoc(
  doc: PmNode,
  threadId: string,
): { from: number; to: number } | null {
  let minFrom = Number.POSITIVE_INFINITY;
  let maxTo = -1;

  doc.descendants((node, pos) => {
    if (!node.isText) return;
    const hasMatch = node.marks.some(
      (mark) => mark.type.name === 'comment' && mark.attrs.threadId === threadId,
    );
    if (hasMatch) {
      minFrom = Math.min(minFrom, pos);
      maxTo = Math.max(maxTo, pos + node.nodeSize);
    }
  });

  if (maxTo < 0 || !Number.isFinite(minFrom)) return null;
  return { from: minFrom, to: maxTo };
}

export function findCommentThreadRange(
  editor: Editor | null,
  threadId: string,
): { from: number; to: number } | null {
  if (!editor || editor.isDestroyed) return null;
  return findCommentThreadRangeInDoc(editor.state.doc, threadId);
}

interface MarkedCommentSpan {
  from: number;
  to: number;
  mark: PmMark;
}

function collectCommentSpans(doc: PmNode, threadId: string): MarkedCommentSpan[] {
  const spans: MarkedCommentSpan[] = [];
  doc.descendants((node, pos) => {
    if (!node.isText) return;
    for (const mark of node.marks) {
      if (mark.type.name === 'comment' && mark.attrs.threadId === threadId) {
        spans.push({ from: pos, to: pos + node.nodeSize, mark });
      }
    }
  });
  return spans;
}

export function updateCommentThreadOnTransaction(
  doc: PmNode,
  tr: Transaction,
  markType: MarkType,
  threadId: string,
  patch: { resolved?: boolean; visibility?: CommentVisibility },
): boolean {
  const spans = collectCommentSpans(doc, threadId);
  if (spans.length === 0) return false;

  for (const span of spans) {
    const nextAttrs: CommentMarkAttrs = {
      threadId,
      resolved:
        typeof patch.resolved === 'boolean' ? patch.resolved : Boolean(span.mark.attrs.resolved),
      visibility:
        patch.visibility ?? (span.mark.attrs.visibility === 'external' ? 'external' : 'internal'),
    };
    tr.removeMark(span.from, span.to, span.mark);
    tr.addMark(span.from, span.to, markType.create(nextAttrs));
  }
  return true;
}

export function unsetCommentThreadOnTransaction(
  doc: PmNode,
  tr: Transaction,
  threadId: string,
): boolean {
  const spans = collectCommentSpans(doc, threadId);
  if (spans.length === 0) return false;

  for (const span of spans) {
    tr.removeMark(span.from, span.to, span.mark);
  }
  return true;
}

/**
 * Anchored inline comment Mark (`name: 'comment'`, coexists with bold/italic/underline/other comments).
 */
export const CommentMark = Mark.create<Record<string, never>, CommentMarkStorage>({
  name: 'comment',
  inclusive: false,
  clearable: false,
  excludes: '',

  addStorage() {
    return {
      activeThreadId: null,
    };
  },

  addAttributes() {
    return {
      threadId: {
        default: null,
        parseHTML: (el) => (el as HTMLElement).dataset.commentThreadId || null,
        renderHTML: (attrs) =>
          attrs.threadId ? { 'data-comment-thread-id': String(attrs.threadId) } : {},
      },
      resolved: {
        default: false,
        parseHTML: (el) => (el as HTMLElement).dataset.commentResolved === 'true',
        renderHTML: (attrs) => ({
          'data-comment-resolved': attrs.resolved ? 'true' : 'false',
        }),
      },
      visibility: {
        default: 'internal',
        parseHTML: (el) =>
          (el as HTMLElement).dataset.commentVisibility === 'external' ? 'external' : 'internal',
        renderHTML: (attrs) => ({
          'data-comment-visibility': attrs.visibility === 'external' ? 'external' : 'internal',
        }),
      },
    };
  },

  parseHTML() {
    return [{ tag: 'span[data-comment-thread-id]' }, { tag: 'span.legal-comment-mark' }];
  },

  renderHTML({ HTMLAttributes }) {
    return [
      'span',
      mergeAttributes(HTMLAttributes, {
        class: 'legal-comment-mark',
      }),
      0,
    ];
  },

  addCommands() {
    return {
      setCommentThread:
        ({ threadId, visibility = 'internal', from, to }) =>
        ({ state, tr, dispatch }) => {
          const markType = state.schema.marks.comment;
          if (!markType) return false;

          const start = Math.max(0, Math.min(from ?? state.selection.from, state.doc.content.size));
          const end = Math.max(start, Math.min(to ?? state.selection.to, state.doc.content.size));
          if (start >= end) return false;

          tr.addMark(
            start,
            end,
            markType.create({
              threadId,
              resolved: false,
              visibility,
            }),
          );
          if (dispatch) {
            this.storage.activeThreadId = threadId;
            tr.setMeta(COMMENT_PLUGIN_KEY, { refresh: true });
            dispatch(tr);
          }
          return true;
        },

      updateCommentThreadState:
        (threadId, attrs) =>
        ({ tr, dispatch }) => {
          const markType = tr.doc.type.schema.marks.comment;
          if (!markType) return false;
          const changed = updateCommentThreadOnTransaction(tr.doc, tr, markType, threadId, attrs);
          if (!changed) return false;
          if (dispatch) {
            tr.setMeta(COMMENT_PLUGIN_KEY, { refresh: true });
            dispatch(tr);
          }
          return true;
        },

      unsetCommentThread:
        (threadId) =>
        ({ tr, dispatch }) => {
          const changed = unsetCommentThreadOnTransaction(tr.doc, tr, threadId);
          if (!changed) return false;
          if (dispatch) {
            if (this.storage.activeThreadId === threadId) {
              this.storage.activeThreadId = null;
            }
            tr.setMeta(COMMENT_PLUGIN_KEY, { refresh: true });
            dispatch(tr);
          }
          return true;
        },

      setActiveCommentThread:
        (threadId) =>
        ({ tr, dispatch }) => {
          if (dispatch) {
            this.storage.activeThreadId = threadId;
            dispatch(tr.setMeta(COMMENT_PLUGIN_KEY, { refresh: true }));
          }
          return true;
        },
    };
  },

  addProseMirrorPlugins() {
    const storage = this.storage;

    return [
      new Plugin({
        key: COMMENT_PLUGIN_KEY,
        props: {
          decorations: (state) => {
            const activeId = storage.activeThreadId;
            if (!activeId) return DecorationSet.empty;

            const decorations: Decoration[] = [];
            state.doc.descendants((node, pos) => {
              if (!node.isText) return;
              const matches = node.marks.some(
                (mark) => mark.type.name === 'comment' && mark.attrs.threadId === activeId,
              );
              if (matches) {
                decorations.push(
                  Decoration.inline(pos, pos + node.nodeSize, {
                    class: 'legal-comment-active',
                  }),
                );
              }
            });

            return DecorationSet.create(state.doc, decorations);
          },
        },
      }),
    ];
  },
});
