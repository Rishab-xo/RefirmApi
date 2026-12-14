import { getSchema, type Editor, type JSONContent } from '@tiptap/core';
import { Node as PmNode } from '@tiptap/pm/model';
import { EditorState, TextSelection } from '@tiptap/pm/state';
import { describe, expect, it, vi } from 'vitest';
import { createLegalEditorExtensions } from '../extensions';
import {
  citeTargetBlockAt,
  executeCiteCommand,
  type SlashCiteLookupPayload,
} from '../extensions/SlashCommand';
import {
  buildReplaceDocumentBlockTransaction,
  SERVER_BLOCK_REPLACE_META,
} from '../lib/documentBlockReplace';
import {
  DRAWER_ONLY_SLASH_COMMAND_IDS,
  filterSlashCommands,
  parseCiteQuery,
} from '../lib/slashCommands';

const schema = getSchema(createLegalEditorExtensions());

function section(blockId: string, blockType: string, locked: boolean, text: string): JSONContent {
  return {
    type: 'documentBlock',
    attrs: { blockId, blockType, locked, title: null },
    content: [{ type: 'paragraph', content: [{ type: 'text', text }] }],
  };
}

const TRIGGER = '/cite arnesh';

function stateFor(content: JSONContent[]): EditorState {
  return EditorState.create({ schema, doc: PmNode.fromJSON(schema, { type: 'doc', content }) });
}

/** Position of `needle` inside the document's text nodes. */
function posOf(state: EditorState, needle: string): number {
  let found = -1;
  state.doc.descendants((node, pos) => {
    if (found >= 0 || !node.isText || !node.text) return;
    const index = node.text.indexOf(needle);
    if (index >= 0) found = pos + index;
  });
  if (found < 0) throw new Error(`"${needle}" not found`);
  return found;
}

/** Just enough of an Editor for `executeCiteCommand`: state plus a deleteRange chain. */
function fakeEditor(initial: EditorState) {
  const holder = { state: initial };
  const editor = {
    get state() {
      return holder.state;
    },
    chain: () => ({
      focus: () => ({
        deleteRange: (range: { from: number; to: number }) => ({
          run: () => {
            const tr = holder.state.tr.delete(range.from, range.to);
            tr.setSelection(TextSelection.create(tr.doc, range.from));
            holder.state = holder.state.apply(tr);
            return true;
          },
        }),
      }),
    }),
  };
  return { editor: editor as unknown as Editor, holder };
}

describe('/cite slash command registry', () => {
  it('is hidden unless the host enables it, so existing commands are unchanged', () => {
    expect(filterSlashCommands('')).toHaveLength(14);
    expect(filterSlashCommands('', { citeEnabled: true })).toHaveLength(15);
    expect(filterSlashCommands('cite').some((item) => item.id === 'cite')).toBe(false);
  });

  it('becomes the only match for `/cite <text>` and carries the search text', () => {
    const items = filterSlashCommands('cite arnesh kumar', { citeEnabled: true });
    expect(items).toHaveLength(1);
    expect(items[0]).toMatchObject({ id: 'cite', citeQuery: 'arnesh kumar' });
    expect(parseCiteQuery('cite')).toBe('');
    expect(parseCiteQuery('citation')).toBeNull();
  });

  it('drops drawer-only Summarize / Review for server drafts but keeps block commands and /cite', () => {
    const items = filterSlashCommands('', {
      citeEnabled: true,
      hiddenCommandIds: DRAWER_ONLY_SLASH_COMMAND_IDS,
    });
    const ids = items.map((item) => item.id);
    expect(ids).not.toContain('summarize');
    expect(ids).not.toContain('review');
    expect(ids).toEqual(
      expect.arrayContaining(['strengthen', 'make-plain', 'add-detail', 'add-precedent', 'draft', 'cite']),
    );
    expect(items).toHaveLength(13);
    expect(filterSlashCommands('summ', { hiddenCommandIds: DRAWER_ONLY_SLASH_COMMAND_IDS })).toHaveLength(0);
  });
});

describe('/cite execution', () => {
  it('removes the whole trigger from the block before handing over the target', () => {
    const state = stateFor([
      section('B01', 'CAUSE_TITLE', true, 'IN THE HIGH COURT'),
      section('B02', 'AI_SECTION', false, `Grounds ${TRIGGER}`),
    ]);
    const { editor, holder } = fakeEditor(state);
    const from = posOf(state, TRIGGER);
    const onCiteLookup = vi.fn<(payload: SlashCiteLookupPayload) => void>();

    const ran = executeCiteCommand(editor, { from, to: from + TRIGGER.length }, 'arnesh', {
      onCiteLookup,
    });

    expect(ran).toBe(true);
    expect(holder.state.doc.textContent).not.toContain('/cite');
    expect(holder.state.doc.child(1).textContent).toBe('Grounds ');
    expect(holder.state.doc.child(0).textContent).toBe('IN THE HIGH COURT');
    expect(onCiteLookup).toHaveBeenCalledWith(
      expect.objectContaining({
        blockId: 'B02',
        blockType: 'AI_SECTION',
        query: 'arnesh',
        insertPos: from,
      }),
    );
  });

  it.each([
    ['locked paragraph', 'PARAGRAPH', true],
    ['cause title', 'CAUSE_TITLE', false],
    ['affidavit', 'AFFIDAVIT', false],
  ])('refuses a %s and leaves the text untouched', (_label, blockType, locked) => {
    const state = stateFor([section('B09', blockType, locked, `Text ${TRIGGER}`)]);
    const { editor, holder } = fakeEditor(state);
    const from = posOf(state, TRIGGER);
    const onCiteLookup = vi.fn();

    expect(citeTargetBlockAt(state, from)).toBeNull();
    expect(
      executeCiteCommand(editor, { from, to: from + TRIGGER.length }, 'arnesh', { onCiteLookup }),
    ).toBe(false);
    expect(holder.state.doc.textContent).toContain(TRIGGER);
    expect(onCiteLookup).not.toHaveBeenCalled();
  });

  it('refuses content outside any server block (local drafts)', () => {
    const state = EditorState.create({
      schema,
      doc: PmNode.fromJSON(schema, {
        type: 'doc',
        content: [{ type: 'paragraph', content: [{ type: 'text', text: TRIGGER }] }],
      }),
    });
    expect(citeTargetBlockAt(state, 2)).toBeNull();
  });
});

describe('surgical block replacement', () => {
  const doc = [
    section('B01', 'CAUSE_TITLE', true, 'IN THE HIGH COURT'),
    section('B02', 'AI_SECTION', false, 'Old grounds.'),
    section('B03', 'PARAGRAPH', false, 'Sibling typed by counsel.'),
  ];

  it('replaces only the target block and keeps siblings byte-identical', () => {
    const state = stateFor(doc);
    const replacement = PmNode.fromJSON(
      schema,
      section('B02', 'AI_SECTION', false, 'New grounds citing Arnesh Kumar.'),
    );
    const tr = buildReplaceDocumentBlockTransaction(state, replacement);
    expect(tr).not.toBeNull();
    const next = state.apply(tr!);
    expect(next.doc.child(1).textContent).toBe('New grounds citing Arnesh Kumar.');
    expect(next.doc.child(0).eq(state.doc.child(0))).toBe(true);
    expect(next.doc.child(2).eq(state.doc.child(2))).toBe(true);
    expect(tr!.getMeta(SERVER_BLOCK_REPLACE_META)).toBe(true);
    expect(tr!.getMeta('addToHistory')).toBe(false);
  });

  it('never replaces a locked block or an unknown block', () => {
    const state = stateFor(doc);
    const locked = PmNode.fromJSON(schema, section('B01', 'CAUSE_TITLE', false, 'Hijacked'));
    const unknown = PmNode.fromJSON(schema, section('B99', 'PARAGRAPH', false, 'x'));
    expect(buildReplaceDocumentBlockTransaction(state, locked)).toBeNull();
    expect(buildReplaceDocumentBlockTransaction(state, unknown)).toBeNull();
  });
});
