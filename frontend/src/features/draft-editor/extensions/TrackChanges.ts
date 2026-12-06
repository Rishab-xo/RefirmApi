import { Extension, Mark, mergeAttributes, type Editor } from '@tiptap/core';
import type { Mark as PmMark, Node as PmNode, Schema } from '@tiptap/pm/model';
import { Plugin, PluginKey, TextSelection } from '@tiptap/pm/state';
import { Decoration, DecorationSet } from '@tiptap/pm/view';
import { computeWordDiff } from '../lib/wordDiff';

export interface SuggestionMarkAttrs {
  suggestionId: string;
  author: string;
  label: string;
}

export interface PendingSuggestionItem {
  id: string;
  label: string;
  author: string;
  from: number;
  to: number;
  preview: string;
}

export interface ApplyAiRedlineOptions {
  from: number;
  to: number;
  originalText: string;
  proposedText: string;
  suggestionId: string;
  label?: string;
  author?: string;
}

export interface InsertAiSuggestionOptions {
  pos: number;
  text: string;
  suggestionId: string;
  label?: string;
  author?: string;
}

export interface TrackChangesStorage {
  suggestingMode: boolean;
  activeSuggestionId: string | null;
}

let suggestionSeqCounter = 0;

function nextSuggestionId(prefix: string): string {
  suggestionSeqCounter += 1;
  return `${prefix}-${Date.now()}-${suggestionSeqCounter}`;
}

declare module '@tiptap/core' {
  interface Storage {
    trackChanges?: TrackChangesStorage;
  }
  interface Commands<ReturnType> {
    trackChanges: {
      /** Enables or disables lawyer Suggesting (tracked-edits) mode. */
      setSuggestingMode: (enabled: boolean) => ReturnType;
      /** Toggles Suggesting mode on/off. */
      toggleSuggestingMode: () => ReturnType;
      /** Focuses/highlights a pending suggestion ID in the canvas. */
      setActiveSuggestionId: (suggestionId: string | null) => ReturnType;
      /** Applies a word-level redline diff across [from, to] without silent overwrite. */
      applyAiRedline: (options: ApplyAiRedlineOptions) => ReturnType;
      /** Inserts newly AI-drafted text wrapped strictly in SuggestionInsertion marks. */
      insertAiSuggestion: (options: InsertAiSuggestionOptions) => ReturnType;
      /** Accepts a specific suggestion ID (keeps insertions, deletes deletions, strips marks). */
      acceptSuggestion: (suggestionId: string) => ReturnType;
      /** Rejects a specific suggestion ID (deletes insertions, keeps deletions, strips marks). */
      rejectSuggestion: (suggestionId: string) => ReturnType;
      /** Accepts every pending suggestion in the document. */
      acceptAllSuggestions: () => ReturnType;
      /** Rejects every pending suggestion in the document. */
      rejectAllSuggestions: () => ReturnType;
    };
  }
}

export const SuggestionInsertion = Mark.create({
  name: 'suggestionInsertion',
  inclusive: false,
  excludes: 'suggestionDeletion',

  addAttributes() {
    return {
      suggestionId: {
        default: '',
        parseHTML: (el) => el.getAttribute('data-suggestion-id') ?? '',
        renderHTML: (attrs) => ({ 'data-suggestion-id': String(attrs.suggestionId ?? '') }),
      },
      author: {
        default: 'Refirm AI',
        parseHTML: (el) => el.getAttribute('data-suggestion-author') ?? 'Refirm AI',
        renderHTML: (attrs) => ({
          'data-suggestion-author': String(attrs.author ?? 'Refirm AI'),
        }),
      },
      label: {
        default: 'AI Suggestion',
        parseHTML: (el) => el.getAttribute('data-suggestion-label') ?? 'AI Suggestion',
        renderHTML: (attrs) => ({
          'data-suggestion-label': String(attrs.label ?? 'AI Suggestion'),
        }),
      },
    };
  },

  parseHTML() {
    return [{ tag: 'ins[data-suggestion-id]' }, { tag: 'ins.legal-suggestion-ins' }];
  },

  renderHTML({ HTMLAttributes }) {
    return ['ins', mergeAttributes(HTMLAttributes, { class: 'legal-suggestion-ins' }), 0];
  },
});

export const SuggestionDeletion = Mark.create({
  name: 'suggestionDeletion',
  inclusive: false,
  excludes: 'suggestionInsertion',

  addAttributes() {
    return {
      suggestionId: {
        default: '',
        parseHTML: (el) => el.getAttribute('data-suggestion-id') ?? '',
        renderHTML: (attrs) => ({ 'data-suggestion-id': String(attrs.suggestionId ?? '') }),
      },
      author: {
        default: 'Refirm AI',
        parseHTML: (el) => el.getAttribute('data-suggestion-author') ?? 'Refirm AI',
        renderHTML: (attrs) => ({
          'data-suggestion-author': String(attrs.author ?? 'Refirm AI'),
        }),
      },
      label: {
        default: 'AI Suggestion',
        parseHTML: (el) => el.getAttribute('data-suggestion-label') ?? 'AI Suggestion',
        renderHTML: (attrs) => ({
          'data-suggestion-label': String(attrs.label ?? 'AI Suggestion'),
        }),
      },
    };
  },

  parseHTML() {
    return [{ tag: 'del[data-suggestion-id]' }, { tag: 'del.legal-suggestion-del' }];
  },

  renderHTML({ HTMLAttributes }) {
    return ['del', mergeAttributes(HTMLAttributes, { class: 'legal-suggestion-del' }), 0];
  },
});

const TRACK_CHANGES_PLUGIN_KEY = new PluginKey('legalTrackChanges');

function isSuggestionMark(mark: PmMark): boolean {
  return mark.type.name === 'suggestionInsertion' || mark.type.name === 'suggestionDeletion';
}

function buildInlineNodesFromText(schema: Schema, rawText: string, marks: PmMark[]): PmNode[] {
  const normalized = rawText.replace(/\r\n?/g, '\n');
  const lines = normalized.split('\n');
  const nodes: PmNode[] = [];
  const hardBreakType = schema.nodes.hardBreak;

  lines.forEach((line, index) => {
    if (line.length > 0) {
      nodes.push(schema.text(line, marks));
    }
    if (index < lines.length - 1 && hardBreakType) {
      const breakMarks = marks.filter((m) => hardBreakType.allowsMarkType(m.type));
      nodes.push(hardBreakType.create(null, null, breakMarks));
    }
  });

  return nodes;
}

interface MarkedRun {
  from: number;
  to: number;
  kind: 'ins' | 'del';
  mark: PmMark;
  suggestionId: string;
}

function collectMarkedRuns(doc: PmNode, targetId?: string): MarkedRun[] {
  const runs: MarkedRun[] = [];
  doc.descendants((node, pos) => {
    const isTaggedInline =
      node.isText || (node.type.name === 'hardBreak' && node.marks.some(isSuggestionMark));
    if (!isTaggedInline) return;
    for (const mark of node.marks) {
      if (isSuggestionMark(mark)) {
        const id = String(mark.attrs.suggestionId ?? '');
        if (targetId !== undefined && id !== targetId) continue;
        runs.push({
          from: pos,
          to: pos + node.nodeSize,
          kind: mark.type.name === 'suggestionInsertion' ? 'ins' : 'del',
          mark,
          suggestionId: id,
        });
      }
    }
  });
  return runs;
}

export function collectPendingSuggestionsFromDoc(doc: PmNode): PendingSuggestionItem[] {
  const grouped = new Map<
    string,
    {
      id: string;
      label: string;
      author: string;
      from: number;
      to: number;
      insTexts: string[];
      delTexts: string[];
    }
  >();

  doc.descendants((node, pos) => {
    const isTaggedInline =
      node.isText || (node.type.name === 'hardBreak' && node.marks.some(isSuggestionMark));
    if (!isTaggedInline) return;
    for (const mark of node.marks) {
      if (!isSuggestionMark(mark)) {
        continue;
      }
      const id = String(mark.attrs.suggestionId ?? '').trim();
      if (!id) continue;
      const existing = grouped.get(id) ?? {
        id,
        label: String(mark.attrs.label || 'AI Suggestion'),
        author: String(mark.attrs.author || 'Refirm AI'),
        from: pos,
        to: pos + node.nodeSize,
        insTexts: [],
        delTexts: [],
      };
      existing.from = Math.min(existing.from, pos);
      existing.to = Math.max(existing.to, pos + node.nodeSize);
      if (mark.type.name === 'suggestionInsertion' && node.text) {
        existing.insTexts.push(node.text);
      } else if (mark.type.name === 'suggestionDeletion' && node.text) {
        existing.delTexts.push(node.text);
      }
      grouped.set(id, existing);
    }
  });

  return Array.from(grouped.values()).map((item) => {
    const ins = item.insTexts.join('').trim();
    const del = item.delTexts.join('').trim();
    const rawPreview = ins || del || item.label;
    const clipped = rawPreview.length > 68 ? `${rawPreview.slice(0, 65).trimEnd()}…` : rawPreview;
    return {
      id: item.id,
      label: item.label,
      author: item.author,
      from: item.from,
      to: item.to,
      preview: clipped,
    };
  });
}

/**
 * Returns ordered unique pending suggestions across the document so ReviewSuggestionBar
 * can show live counts, previews, and Prev/Next jumps.
 */
export function getPendingSuggestions(editor: Editor | null): PendingSuggestionItem[] {
  if (!editor || editor.isDestroyed) return [];
  return collectPendingSuggestionsFromDoc(editor.state.doc);
}

export function resolveSuggestionsOnTransaction(
  doc: PmNode,
  tr: Editor['state']['tr'],
  mode: 'accept' | 'reject',
  targetId?: string,
): boolean {
  const runs = collectMarkedRuns(doc, targetId);
  if (runs.length === 0) return false;

  // Identify paragraph blocks that were non-empty exclusively because of runs we are about to delete
  const touchedBlockStarts = new Set<number>();
  for (const run of runs) {
    const shouldDelete =
      (mode === 'accept' && run.kind === 'del') || (mode === 'reject' && run.kind === 'ins');
    if (shouldDelete) {
      const $p = doc.resolve(run.from);
      if (
        $p.depth >= 1 &&
        $p.parent.type.name === 'paragraph' &&
        $p.parent.textContent.length > 0
      ) {
        touchedBlockStarts.add($p.before($p.depth));
      }
    }
  }

  // Apply edits from end to start so earlier positions remain exact.
  const sorted = [...runs].sort((a, b) => b.from - a.from || b.to - a.to);
  for (const run of sorted) {
    const shouldDeleteText =
      (mode === 'accept' && run.kind === 'del') || (mode === 'reject' && run.kind === 'ins');
    if (shouldDeleteText) {
      tr.delete(run.from, run.to);
    } else {
      tr.removeMark(run.from, run.to, run.mark);
    }
  }

  // Remove empty wrapper paragraphs created exclusively by multi-paragraph deleted suggestions
  const blockCleanupPositions = Array.from(touchedBlockStarts)
    .map((oldPos) => tr.mapping.map(oldPos))
    .sort((a, b) => b - a);
  for (const mappedBlockPos of blockCleanupPositions) {
    if (tr.doc.childCount <= 1) break;
    const node = tr.doc.nodeAt(mappedBlockPos);
    if (
      node &&
      node.type.name === 'paragraph' &&
      node.childCount === 0 &&
      mappedBlockPos >= 0 &&
      mappedBlockPos + node.nodeSize <= tr.doc.content.size
    ) {
      tr.delete(mappedBlockPos, mappedBlockPos + node.nodeSize);
    }
  }

  return true;
}

interface TextPosEntry {
  pmFrom: number;
  pmTo: number;
  baseMarks: readonly PmMark[];
  isSeparator: boolean;
}

function buildRangeCharIndex(
  doc: PmNode,
  from: number,
  to: number,
): { text: string; entries: TextPosEntry[] } {
  const chars: string[] = [];
  const entries: TextPosEntry[] = [];
  let prevBlock: PmNode | null = null;

  doc.nodesBetween(from, to, (node, pos) => {
    if (node.isTextblock) {
      if (prevBlock && prevBlock !== node) {
        chars.push('\n');
        entries.push({
          pmFrom: pos,
          pmTo: pos,
          baseMarks: [],
          isSeparator: true,
        });
      }
      prevBlock = node;
      return true;
    }

    if (node.isText && node.text) {
      const startOffset = Math.max(0, from - pos);
      const endOffset = Math.min(node.text.length, to - pos);
      const baseMarks = node.marks.filter((m) => !isSuggestionMark(m));
      for (let i = startOffset; i < endOffset; i += 1) {
        chars.push(node.text[i]!);
        entries.push({
          pmFrom: pos + i,
          pmTo: pos + i + 1,
          baseMarks,
          isSeparator: false,
        });
      }
      return false;
    }

    if (node.type.name === 'hardBreak' && pos >= from && pos < to) {
      const baseMarks = node.marks.filter((m) => !isSuggestionMark(m));
      chars.push('\n');
      entries.push({
        pmFrom: pos,
        pmTo: pos + node.nodeSize,
        baseMarks,
        isSeparator: false,
      });
      return false;
    }

    return true;
  });

  return { text: chars.join(''), entries };
}

export function applyRedlineToTransaction(
  state: Editor['state'],
  tr: Editor['state']['tr'],
  { from, to, originalText, proposedText, suggestionId, label, author }: ApplyAiRedlineOptions,
): boolean {
  const insType = state.schema.marks.suggestionInsertion;
  const delType = state.schema.marks.suggestionDeletion;
  if (!insType || !delType) return false;

  const doc = tr.doc;
  const clampedFrom = Math.max(0, Math.min(from, doc.content.size));
  const clampedTo = Math.max(clampedFrom, Math.min(to, doc.content.size));

  const markAttrs: SuggestionMarkAttrs = {
    suggestionId,
    author: author ?? 'Refirm AI',
    label: label ?? 'AI Suggestion',
  };
  const insMark = insType.create(markAttrs);
  const delMark = delType.create(markAttrs);

  const { text: liveText, entries } = buildRangeCharIndex(doc, clampedFrom, clampedTo);
  const diffBaseText = liveText || originalText;
  const diffSegments = computeWordDiff(diffBaseText, proposedText.trim());
  const hasChanges = diffSegments.some((s) => s.type !== 'equal');
  if (!hasChanges) return false;

  // Prefer minimal reverse-order hunk edits when entries map 1-to-1 to the live doc range.
  if (entries.length === diffBaseText.length && entries.length > 0) {
    // Track original start/end offsets per segment so we can iterate strictly in reverse doc order.
    const hunks: Array<{
      type: 'equal' | 'insert' | 'delete';
      text: string;
      origStart: number;
      origEnd: number;
    }> = [];
    let cursor = 0;
    for (const seg of diffSegments) {
      if (seg.type === 'insert') {
        hunks.push({ type: 'insert', text: seg.text, origStart: cursor, origEnd: cursor });
      } else {
        const len = seg.text.length;
        hunks.push({ type: seg.type, text: seg.text, origStart: cursor, origEnd: cursor + len });
        cursor += len;
      }
    }

    for (let i = hunks.length - 1; i >= 0; i -= 1) {
      const hunk = hunks[i]!;
      if (hunk.type === 'equal') continue;

      if (hunk.type === 'delete') {
        let spanStart: number | null = null;
        let spanEnd: number | null = null;
        for (let idx = hunk.origStart; idx < hunk.origEnd; idx += 1) {
          const entry = entries[idx];
          if (!entry || entry.isSeparator) {
            if (spanStart !== null && spanEnd !== null && spanStart < spanEnd) {
              tr.addMark(spanStart, spanEnd, delMark);
            }
            spanStart = null;
            spanEnd = null;
            continue;
          }
          if (spanStart === null) spanStart = entry.pmFrom;
          spanEnd = entry.pmTo;
        }
        if (spanStart !== null && spanEnd !== null && spanStart < spanEnd) {
          tr.addMark(spanStart, spanEnd, delMark);
        }
      } else if (hunk.type === 'insert') {
        const anchorIdx = hunk.origStart < entries.length ? hunk.origStart : entries.length - 1;
        const anchorEntry = entries[anchorIdx];
        const insertPos =
          hunk.origStart < entries.length
            ? (entries[hunk.origStart]?.pmFrom ?? clampedTo)
            : (entries[entries.length - 1]?.pmTo ?? clampedTo);
        const inheritedMarks = anchorEntry?.baseMarks ?? [];
        const nodes = buildInlineNodesFromText(state.schema, hunk.text, [
          ...inheritedMarks,
          insMark,
        ]);
        if (nodes.length > 0) {
          tr.insert(insertPos, nodes);
        }
      }
    }
    return true;
  }

  // Fallback for empty target or external synthetic range: safe inline replacement within block.
  const pmNodes: PmNode[] = [];
  for (const segment of diffSegments) {
    const marks =
      segment.type === 'insert' ? [insMark] : segment.type === 'delete' ? [delMark] : [];
    pmNodes.push(...buildInlineNodesFromText(state.schema, segment.text, marks));
  }
  if (pmNodes.length === 0) return false;
  tr.replaceWith(clampedFrom, clampedTo, pmNodes);
  return true;
}

function getAdjacentDeletionRange(
  doc: PmNode,
  cursor: number,
  direction: 'back' | 'forward',
): { from: number; to: number } | null {
  const $pos = doc.resolve(cursor);
  if (!$pos.parent.isTextblock) return null;
  const blockStart = $pos.start($pos.depth);
  const blockEnd = $pos.end($pos.depth);

  if (direction === 'back') {
    if (cursor <= blockStart) return null;
    const textBefore = doc.textBetween(blockStart, cursor, '');
    if (
      typeof Intl !== 'undefined' &&
      typeof Intl.Segmenter === 'function' &&
      textBefore.length > 0
    ) {
      const segs = Array.from(
        new Intl.Segmenter(undefined, { granularity: 'grapheme' }).segment(textBefore),
      );
      const last = segs[segs.length - 1];
      if (last) {
        return { from: blockStart + last.index, to: cursor };
      }
    }
    return { from: Math.max(blockStart, cursor - 1), to: cursor };
  }

  if (cursor >= blockEnd) return null;
  const textAfter = doc.textBetween(cursor, blockEnd, '');
  if (typeof Intl !== 'undefined' && typeof Intl.Segmenter === 'function' && textAfter.length > 0) {
    const first = new Intl.Segmenter(undefined, { granularity: 'grapheme' })
      .segment(textAfter)
      [Symbol.iterator]()
      .next().value;
    if (first) {
      return { from: cursor, to: cursor + first.segment.length };
    }
  }
  return { from: cursor, to: Math.min(blockEnd, cursor + 1) };
}

/**
 * Tiptap-native Track Changes extension (`suggestingMode` + word-level AI redlines + Accept/Reject).
 */
export const TrackChanges = Extension.create<Record<string, never>, TrackChangesStorage>({
  name: 'trackChanges',

  addStorage() {
    return {
      suggestingMode: false,
      activeSuggestionId: null,
    };
  },

  addCommands() {
    return {
      setSuggestingMode:
        (enabled) =>
        ({ tr, dispatch }) => {
          if (dispatch) {
            this.storage.suggestingMode = enabled;
            dispatch(tr.setMeta(TRACK_CHANGES_PLUGIN_KEY, { refresh: true }));
          }
          return true;
        },

      toggleSuggestingMode:
        () =>
        ({ commands }) =>
          commands.setSuggestingMode(!this.storage.suggestingMode),

      setActiveSuggestionId:
        (suggestionId) =>
        ({ tr, dispatch }) => {
          if (dispatch) {
            this.storage.activeSuggestionId = suggestionId;
            dispatch(tr.setMeta(TRACK_CHANGES_PLUGIN_KEY, { refresh: true }));
          }
          return true;
        },

      applyAiRedline:
        (options) =>
        ({ state, tr, dispatch }) => {
          const applied = applyRedlineToTransaction(state, tr, options);
          if (!applied) return false;
          if (dispatch) {
            this.storage.activeSuggestionId = options.suggestionId;
            tr.setMeta(TRACK_CHANGES_PLUGIN_KEY, { refresh: true });
            dispatch(tr);
          }
          return true;
        },

      insertAiSuggestion:
        ({ pos, text, suggestionId, label, author }) =>
        ({ state, tr, dispatch }) => {
          const insType = state.schema.marks.suggestionInsertion;
          const paragraphType = state.schema.nodes.paragraph;
          if (!insType || !paragraphType) return false;

          const cleaned = text.replace(/\r\n?/g, '\n').trim();
          if (!cleaned) return false;

          const insMark = insType.create({
            suggestionId,
            author: author ?? 'Refirm AI',
            label: label ?? 'AI Draft',
          });

          const doc = tr.doc;
          const clampedPos = Math.max(0, Math.min(pos, doc.content.size));
          const $pos = doc.resolve(clampedPos);
          const paragraphs = cleaned
            .split(/\n{2,}/)
            .map((p) => p.trim())
            .filter(Boolean);

          const isEmptyParagraph =
            $pos.parent.type === paragraphType && $pos.parent.textContent.trim().length === 0;

          if (paragraphs.length <= 1 && !isEmptyParagraph && $pos.parent.isTextblock) {
            const inlineNodes = buildInlineNodesFromText(state.schema, cleaned, [insMark]);
            tr.insert(clampedPos, inlineNodes);
          } else if (isEmptyParagraph) {
            const blockNodes = paragraphs.map((p) =>
              paragraphType.create(null, buildInlineNodesFromText(state.schema, p, [insMark])),
            );
            const blockStart = $pos.before($pos.depth);
            const blockEnd = $pos.after($pos.depth);
            tr.replaceWith(blockStart, blockEnd, blockNodes);
          } else {
            // Insert block paragraphs cleanly at the sibling boundary AFTER the current block, never inside inline text!
            const blockNodes = paragraphs.map((p) =>
              paragraphType.create(null, buildInlineNodesFromText(state.schema, p, [insMark])),
            );
            const insertBlockPos = $pos.depth >= 1 ? $pos.after($pos.depth) : doc.content.size;
            tr.insert(Math.min(insertBlockPos, tr.doc.content.size), blockNodes);
          }

          if (dispatch) {
            this.storage.activeSuggestionId = suggestionId;
            tr.setMeta(TRACK_CHANGES_PLUGIN_KEY, { refresh: true });
            dispatch(tr);
          }
          return true;
        },

      acceptSuggestion:
        (suggestionId) =>
        ({ tr, dispatch }) => {
          const changed = resolveSuggestionsOnTransaction(tr.doc, tr, 'accept', suggestionId);
          if (!changed) return false;
          if (dispatch) {
            if (this.storage.activeSuggestionId === suggestionId) {
              const remaining = collectPendingSuggestionsFromDoc(tr.doc);
              this.storage.activeSuggestionId = remaining[0]?.id ?? null;
            }
            dispatch(tr);
          }
          return true;
        },

      rejectSuggestion:
        (suggestionId) =>
        ({ tr, dispatch }) => {
          const changed = resolveSuggestionsOnTransaction(tr.doc, tr, 'reject', suggestionId);
          if (!changed) return false;
          if (dispatch) {
            if (this.storage.activeSuggestionId === suggestionId) {
              const remaining = collectPendingSuggestionsFromDoc(tr.doc);
              this.storage.activeSuggestionId = remaining[0]?.id ?? null;
            }
            dispatch(tr);
          }
          return true;
        },

      acceptAllSuggestions:
        () =>
        ({ tr, dispatch }) => {
          const changed = resolveSuggestionsOnTransaction(tr.doc, tr, 'accept');
          if (!changed) return false;
          if (dispatch) {
            this.storage.activeSuggestionId = null;
            dispatch(tr);
          }
          return true;
        },

      rejectAllSuggestions:
        () =>
        ({ tr, dispatch }) => {
          const changed = resolveSuggestionsOnTransaction(tr.doc, tr, 'reject');
          if (!changed) return false;
          if (dispatch) {
            this.storage.activeSuggestionId = null;
            dispatch(tr);
          }
          return true;
        },
    };
  },

  addProseMirrorPlugins() {
    const storage = this.storage;

    return [
      new Plugin({
        key: TRACK_CHANGES_PLUGIN_KEY,
        props: {
          decorations: (state) => {
            const activeId = storage.activeSuggestionId;
            if (!activeId) return DecorationSet.empty;
            const decorations: Decoration[] = [];
            state.doc.descendants((node, pos) => {
              if (!node.isText) return;
              const matches = node.marks.some(
                (m) => isSuggestionMark(m) && m.attrs.suggestionId === activeId,
              );
              if (matches) {
                decorations.push(
                  Decoration.inline(pos, pos + node.nodeSize, {
                    class: 'legal-suggestion-active',
                  }),
                );
              }
            });
            return DecorationSet.create(state.doc, decorations);
          },

          handleTextInput: (view, from, to, text) => {
            if (!storage.suggestingMode) return false;
            const { state } = view;
            const { schema } = state;
            const insType = schema.marks.suggestionInsertion;
            const delType = schema.marks.suggestionDeletion;
            if (!insType || !delType) return false;

            const suggestionId = nextSuggestionId('lawyer-edit');
            const tr = state.tr;
            const activeMarks = (tr.storedMarks ?? state.selection.$from.marks()).filter(
              (m) => !isSuggestionMark(m),
            );
            const insMark = insType.create({
              suggestionId,
              author: 'Lawyer',
              label: 'Manual Edit',
            });

            if (from < to) {
              // Mark non-suggestion text as deleted without clobbering existing insertions/deletions.
              const delMark = delType.create({
                suggestionId,
                author: 'Lawyer',
                label: 'Manual Edit',
              });
              const insertRangesToErase: Array<{ from: number; to: number }> = [];
              state.doc.nodesBetween(from, to, (node, pos) => {
                if (!node.isText) return;
                const spanFrom = Math.max(from, pos);
                const spanTo = Math.min(to, pos + node.nodeSize);
                if (spanFrom >= spanTo) return;
                const hasIns = node.marks.some((m) => m.type.name === 'suggestionInsertion');
                const hasDel = node.marks.some((m) => m.type.name === 'suggestionDeletion');
                if (hasIns) {
                  insertRangesToErase.push({ from: spanFrom, to: spanTo });
                } else if (!hasDel) {
                  tr.addMark(spanFrom, spanTo, delMark);
                }
              });
              for (let i = insertRangesToErase.length - 1; i >= 0; i -= 1) {
                const r = insertRangesToErase[i]!;
                tr.delete(r.from, r.to);
              }
              const insertPos = tr.mapping.map(to);
              tr.insert(insertPos, schema.text(text, [...activeMarks, insMark]));
              tr.setSelection(TextSelection.create(tr.doc, insertPos + text.length));
            } else {
              tr.insert(from, schema.text(text, [...activeMarks, insMark]));
              tr.setSelection(TextSelection.create(tr.doc, from + text.length));
            }
            view.dispatch(tr);
            return true;
          },

          handleKeyDown: (view, event) => {
            if (!storage.suggestingMode) return false;
            if (event.key !== 'Backspace' && event.key !== 'Delete') return false;

            const { state } = view;
            const { from, to, empty } = state.selection;
            const delType = state.schema.marks.suggestionDeletion;
            if (!delType) return false;

            let rangeFrom = from;
            let rangeTo = to;
            if (empty) {
              const adj = getAdjacentDeletionRange(
                state.doc,
                from,
                event.key === 'Backspace' ? 'back' : 'forward',
              );
              if (!adj) return false;
              rangeFrom = adj.from;
              rangeTo = adj.to;
            }

            if (rangeFrom >= rangeTo) return false;

            const $from = state.doc.resolve(rangeFrom);
            const $to = state.doc.resolve(rangeTo);
            if ($from.parent !== $to.parent || !$from.parent.isTextblock) return false;

            let hasInlineContent = false;
            let allOwnInsertion = true;
            state.doc.nodesBetween(rangeFrom, rangeTo, (node) => {
              if (node.isInline) {
                hasInlineContent = true;
                if (
                  !node.isText ||
                  !node.marks.some((m) => m.type.name === 'suggestionInsertion')
                ) {
                  allOwnInsertion = false;
                }
              }
            });

            if (hasInlineContent && allOwnInsertion) {
              // Allow clean immediate removal of unaccepted inserted text.
              return false;
            }

            const tr = state.tr;
            const suggestionId = nextSuggestionId('lawyer-del');
            const delMark = delType.create({
              suggestionId,
              author: 'Lawyer',
              label: 'Manual Deletion',
            });
            state.doc.nodesBetween(rangeFrom, rangeTo, (node, pos) => {
              if (!node.isText) return;
              const spanFrom = Math.max(rangeFrom, pos);
              const spanTo = Math.min(rangeTo, pos + node.nodeSize);
              if (spanFrom >= spanTo) return;
              if (!node.marks.some((m) => m.type.name === 'suggestionDeletion')) {
                tr.addMark(spanFrom, spanTo, delMark);
              }
            });
            const nextCaret = event.key === 'Backspace' ? rangeFrom : rangeTo;
            tr.setSelection(TextSelection.create(tr.doc, nextCaret));
            view.dispatch(tr);
            return true;
          },
        },
      }),
    ];
  },
});
