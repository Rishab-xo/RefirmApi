import { getSchema, type JSONContent } from '@tiptap/core';
import { Node as PmNode } from '@tiptap/pm/model';
import { EditorState, TextSelection } from '@tiptap/pm/state';
import { describe, expect, it } from 'vitest';
import { createLegalEditorExtensions } from '../extensions';
import {
  ALLOW_LOCKED_BLOCK_EDIT_META,
  createDocumentBlockLockGuardPlugin,
  findDocumentBlockAt,
} from '../extensions/DocumentBlockNode';

const schema = getSchema(createLegalEditorExtensions());

function section(blockId: string, locked: boolean, text: string): JSONContent {
  return {
    type: 'documentBlock',
    attrs: { blockId, blockType: locked ? 'CAUSE_TITLE' : 'PARAGRAPH', locked, title: null },
    content: [{ type: 'paragraph', content: [{ type: 'text', text }] }],
  };
}

function stateFor(content: JSONContent[]): EditorState {
  return EditorState.create({
    schema,
    doc: PmNode.fromJSON(schema, { type: 'doc', content }),
    plugins: [createDocumentBlockLockGuardPlugin()],
  });
}

const DOC = [
  section('B01', true, 'IN THE HIGH COURT OF {{FACT:court_state}}'),
  section('B02', false, 'The petitioner was arrested.'),
];

describe('documentBlock schema', () => {
  it('accepts wrappers at top level next to plain blocks and round-trips attrs through JSON', () => {
    const doc = PmNode.fromJSON(schema, {
      type: 'doc',
      content: [...DOC, { type: 'paragraph', content: [{ type: 'text', text: 'loose' }] }],
    });
    expect(() => doc.check()).not.toThrow();
    expect(doc.toJSON().content[0].attrs).toEqual({
      blockId: 'B01',
      blockType: 'CAUSE_TITLE',
      locked: true,
      title: null,
    });
  });

  it('never allows a wrapper nested inside another wrapper', () => {
    const nested = {
      type: 'doc',
      content: [{ ...section('B01', false, 'x'), content: [section('B02', false, 'y')] }],
    };
    expect(() => PmNode.fromJSON(schema, nested).check()).toThrow();
  });
});

describe('locked block guard', () => {
  it('rejects typing inside a locked block', () => {
    const state = stateFor(DOC);
    const tr = state.tr.insertText('X', 3);
    expect(state.applyTransaction(tr).transactions).toHaveLength(0);
  });

  it('rejects deleting a locked block, even as part of a wider selection', () => {
    const state = stateFor(DOC);
    const tr = state.tr.delete(0, state.doc.content.size);
    expect(state.applyTransaction(tr).transactions).toHaveLength(0);
  });

  it('rejects unlocking a block through an attribute change', () => {
    const state = stateFor(DOC);
    const tr = state.tr.setNodeMarkup(0, undefined, { ...state.doc.child(0).attrs, locked: false });
    expect(state.applyTransaction(tr).transactions).toHaveLength(0);
  });

  it('allows edits in unlocked blocks', () => {
    const state = stateFor(DOC);
    const unlockedTextPos = state.doc.child(0).nodeSize + 3;
    const { state: next } = state.applyTransaction(state.tr.insertText('Z', unlockedTextPos));
    expect(next.doc.child(1).textContent).toContain('Z');
    expect(next.doc.child(0).textContent).toBe('IN THE HIGH COURT OF {{FACT:court_state}}');
  });

  it('allows trusted full replacements (server reload / explicit restore)', () => {
    const state = stateFor(DOC);
    for (const meta of ['preventUpdate', ALLOW_LOCKED_BLOCK_EDIT_META]) {
      const tr = state.tr.delete(0, state.doc.content.size).setMeta(meta, true);
      expect(state.applyTransaction(tr).transactions).toHaveLength(1);
    }
  });
});

describe('findDocumentBlockAt', () => {
  it('resolves the enclosing block id and lock state from a cursor position', () => {
    const state = stateFor(DOC);
    const inSecond = state.doc.child(0).nodeSize + 3;
    const withCursor = state.apply(
      state.tr.setSelection(TextSelection.create(state.doc, inSecond)),
    );
    expect(findDocumentBlockAt(withCursor, withCursor.selection.from)).toMatchObject({
      blockId: 'B02',
      locked: false,
    });
    expect(findDocumentBlockAt(state, 3)).toMatchObject({ blockId: 'B01', locked: true });
  });
});
