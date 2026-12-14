import { getSchema } from '@tiptap/core';
import { Node as PmNode } from '@tiptap/pm/model';
import { EditorState, TextSelection, type Transaction } from '@tiptap/pm/state';
import { findSuggestionMatch } from '@tiptap/suggestion';
import { describe, expect, it } from 'vitest';
import { createLegalEditorExtensions } from '../extensions';
import {
  isSlashTriggerJustTyped,
  shouldOpenSlashMenu,
  type SlashSuggestionSnapshot,
} from '../extensions/SlashCommand';

const schema = getSchema(createLegalEditorExtensions());
const SALUTATION = 'Dear Sir / Madam,';

/**
 * Plays transactions the way the slash suggestion plugin sees them: after each one it finds the
 * `/` match at the cursor (same trigger settings as the extension) and asks the open rule.
 */
class SlashSession {
  state: EditorState;
  menu: SlashSuggestionSnapshot = { active: false, range: { from: 0, to: 0 } };

  constructor(text: string) {
    const paragraph = text
      ? { type: 'paragraph', content: [{ type: 'text', text }] }
      : { type: 'paragraph' };
    this.state = EditorState.create({
      schema,
      doc: PmNode.fromJSON(schema, { type: 'doc', content: [paragraph] }),
    });
  }

  /** Document position right after the first `needle` in the paragraph. */
  after(needle: string): number {
    const index = this.state.doc.textContent.indexOf(needle);
    if (index < 0) throw new Error(`"${needle}" not found`);
    return 1 + index + needle.length;
  }

  dispatch(transaction: Transaction, remoteChange = false) {
    this.state = this.state.apply(transaction);
    const match = findSuggestionMatch({
      char: '/',
      allowSpaces: true,
      allowToIncludeChar: false,
      allowedPrefixes: [' '],
      startOfLine: false,
      $position: this.state.selection.$from,
    });
    const open =
      match !== null &&
      shouldOpenSlashMenu({
        transaction,
        triggerFrom: match.range.from,
        previous: this.menu,
        remoteChange,
      });
    this.menu = open
      ? { active: true, range: match.range }
      : { active: false, range: { from: 0, to: 0 } };
  }

  moveCursor(pos: number) {
    this.dispatch(this.state.tr.setSelection(TextSelection.create(this.state.doc, pos)));
  }

  /** Types `text` one character at a time at `pos`, as keystrokes do. */
  type(pos: number, text: string) {
    this.moveCursor(pos);
    for (const char of text) this.dispatch(this.state.tr.insertText(char));
  }
}

describe('slash menu trigger', () => {
  it('stays closed when the cursor is placed right after the "/" in "Sir / Madam"', () => {
    const session = new SlashSession(SALUTATION);
    session.moveCursor(session.after('Sir /'));
    expect(session.menu.active).toBe(false);
    session.moveCursor(session.after('Sir / Mad'));
    expect(session.menu.active).toBe(false);
  });

  it('stays closed when "Sir / Madam" is pasted in one go', () => {
    const session = new SlashSession('');
    session.dispatch(session.state.tr.insertText(SALUTATION));
    expect(session.state.doc.textContent).toBe(SALUTATION);
    expect(session.menu.active).toBe(false);
  });

  it('opens when "/" is typed at the start of a line and stays open while the query is typed', () => {
    const session = new SlashSession('');
    session.type(1, '/');
    expect(session.menu.active).toBe(true);
    session.type(session.after('/'), 'table');
    expect(session.menu).toEqual({ active: true, range: { from: 1, to: 7 } });
  });

  it('opens when "/" is typed after a space, and for "/cite" with a search query', () => {
    const session = new SlashSession('Grounds ');
    session.type(session.after('Grounds '), '/cite arnesh kumar');
    expect(session.menu.active).toBe(true);
  });

  it('never opens for a "/" typed inside a word, such as "and/or"', () => {
    const session = new SlashSession('and');
    session.type(session.after('and'), '/');
    expect(session.menu.active).toBe(false);
  });

  it('does not reopen when the cursor leaves a typed "/" and comes back', () => {
    const session = new SlashSession('Grounds ');
    session.type(session.after('Grounds '), '/');
    expect(session.menu.active).toBe(true);
    session.moveCursor(1);
    expect(session.menu.active).toBe(false);
    session.moveCursor(session.after('Grounds /'));
    expect(session.menu.active).toBe(false);
  });

  it('closes when the cursor jumps from an open menu to another existing "/"', () => {
    const session = new SlashSession(`${SALUTATION} `);
    session.type(session.after(`${SALUTATION} `), '/');
    expect(session.menu.active).toBe(true);
    session.moveCursor(session.after('Sir /'));
    expect(session.menu.active).toBe(false);
  });

  it('stays open when the query is edited with Backspace', () => {
    const session = new SlashSession('Grounds ');
    session.type(session.after('Grounds '), '/tab');
    const cursor = session.state.selection.from;
    session.dispatch(session.state.tr.delete(cursor - 1, cursor));
    expect(session.menu.active).toBe(true);
  });

  it('stays open across an edit earlier in the text', () => {
    const session = new SlashSession('Grounds ');
    session.type(session.after('Grounds '), '/ci');
    const cursor = session.state.selection.from;
    const tr = session.state.tr.insertText('Fresh ', 1);
    tr.setSelection(TextSelection.create(tr.doc, tr.mapping.map(cursor)));
    session.dispatch(tr);
    expect(session.menu.active).toBe(true);
  });

  it('never opens for a "/" a collaborator typed, and a collaborator edit keeps an open menu', () => {
    const remote = new SlashSession('Grounds ');
    const pos = remote.after('Grounds ');
    remote.moveCursor(pos);
    remote.dispatch(remote.state.tr.insertText('/', pos), true);
    expect(remote.state.doc.textContent).toBe('Grounds /');
    expect(remote.menu.active).toBe(false);

    const local = new SlashSession('Grounds ');
    local.type(local.after('Grounds '), '/ci');
    local.dispatch(local.state.tr.insertText('Fresh ', 1), true);
    expect(local.menu.active).toBe(true);
  });
});

describe('isSlashTriggerJustTyped', () => {
  it('is false for a selection-only transaction', () => {
    const session = new SlashSession(SALUTATION);
    const tr = session.state.tr.setSelection(
      TextSelection.create(session.state.doc, session.after('Sir /')),
    );
    expect(isSlashTriggerJustTyped(tr, session.after('Sir '))).toBe(false);
  });

  it('is true when the inserted text ends with the "/"', () => {
    const session = new SlashSession('Grounds ');
    const pos = session.after('Grounds ');
    expect(isSlashTriggerJustTyped(session.state.tr.insertText('/', pos), pos)).toBe(true);
  });
});
