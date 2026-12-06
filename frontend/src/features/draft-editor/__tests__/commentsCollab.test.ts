import { getSchema } from '@tiptap/core';
import { EditorState } from '@tiptap/pm/state';
import { describe, expect, it } from 'vitest';
import * as Y from 'yjs';
import { createLegalEditorExtensions, findCommentThreadRangeInDoc } from '../extensions';
import {
  unsetCommentThreadOnTransaction,
  updateCommentThreadOnTransaction,
} from '../extensions/CommentMark';
import { buildPrintableHtml } from '../lib/pdfExport';

describe('Phase 7 Comments & Opt-In Collaboration', () => {
  it('CommentMark attaches alongside bold/italic, updates state, unsets cleanly, and handles deleted anchors', () => {
    const schema = getSchema(createLegalEditorExtensions());
    const boldMark = schema.marks.bold!.create();
    const commentMark = schema.marks.comment!.create({
      threadId: 'thread-1',
      resolved: false,
      visibility: 'internal',
    });

    const p1 = schema.nodes.paragraph!.create(null, [
      schema.text('The '),
      schema.text('Respondent', [boldMark, commentMark]),
      schema.text(' shall pay.'),
    ]);
    const p2 = schema.nodes.paragraph!.create(null, [schema.text('Second paragraph.')]);
    const doc = schema.nodes.doc!.create(null, [p1, p2]);
    let state = EditorState.create({ schema, doc });

    const range = findCommentThreadRangeInDoc(state.doc, 'thread-1');
    expect(range).toEqual({ from: 5, to: 15 });

    // Preserves bold mark on the commented span
    const commentedNode = state.doc.nodeAt(5);
    expect(commentedNode?.marks.some((m) => m.type.name === 'bold')).toBe(true);
    expect(commentedNode?.marks.some((m) => m.type.name === 'comment')).toBe(true);

    // Update resolved & visibility in one transaction
    const updateTr = state.tr;
    expect(
      updateCommentThreadOnTransaction(state.doc, updateTr, schema.marks.comment!, 'thread-1', {
        resolved: true,
        visibility: 'external',
      }),
    ).toBe(true);
    state = state.apply(updateTr);

    const updatedMark = state.doc.nodeAt(5)?.marks.find((m) => m.type.name === 'comment');
    expect(updatedMark?.attrs.resolved).toBe(true);
    expect(updatedMark?.attrs.visibility).toBe('external');

    // Unset removes comment mark without deleting text
    const unsetTr = state.tr;
    expect(unsetCommentThreadOnTransaction(state.doc, unsetTr, 'thread-1')).toBe(true);
    const unsetState = state.apply(unsetTr);
    expect(unsetState.doc.child(0).textContent).toBe('The Respondent shall pay.');
    expect(findCommentThreadRangeInDoc(unsetState.doc, 'thread-1')).toBeNull();
    expect(unsetState.doc.nodeAt(5)?.marks.some((m) => m.type.name === 'bold')).toBe(true);

    // Deleting the anchored paragraph causes findCommentThreadRangeInDoc to return null cleanly
    const deleteParaTr = state.tr.delete(0, state.doc.child(0).nodeSize);
    const deletedState = state.apply(deleteParaTr);
    expect(findCommentThreadRangeInDoc(deletedState.doc, 'thread-1')).toBeNull();
  });

  it('registers built-in undoRedo without collaboration and registers Collaboration/Caret when Y.Doc is provided', () => {
    const singleUserExts = createLegalEditorExtensions();
    const singleNames = singleUserExts.map((ext) => ext.name);
    expect(singleNames).toContain('comment');
    expect(singleNames).not.toContain('collaboration');
    expect(singleNames).not.toContain('collaborationCaret');
    const singleStarter = singleUserExts.find((ext) => ext.name === 'starterKit');
    expect((singleStarter?.options as { undoRedo?: unknown })?.undoRedo).not.toBe(false);

    const ydoc = new Y.Doc();
    const mockProvider = {
      awareness: {
        setLocalStateField: () => {},
        on: () => {},
        off: () => {},
        getStates: () => new Map(),
        clientID: 1,
      },
      on: () => {},
      off: () => {},
    };

    const collabExts = createLegalEditorExtensions({
      collaboration: {
        ydoc,
        provider: mockProvider,
        user: { name: 'Advocate Rao', color: '#963417' },
      },
    });
    const collabNames = collabExts.map((ext) => ext.name);
    expect(collabNames).toContain('collaboration');
    expect(collabNames).toContain('collaborationCaret');
    const collabStarter = collabExts.find((ext) => ext.name === 'starterKit');
    expect((collabStarter?.options as { undoRedo?: unknown })?.undoRedo).toBe(false);

    ydoc.destroy();
  });

  it('buildPrintableHtml strips inline comment mark spans while keeping text intact', () => {
    const htmlWithComment =
      '<p>Notice sent to <span data-comment-thread-id="thread-9" data-comment-resolved="false" data-comment-visibility="internal" class="legal-comment-mark">Opposite Party</span> on time.</p>';

    const printable = buildPrintableHtml({
      html: htmlWithComment,
      title: 'Clean Notice Export',
      pageSize: 'A4',
    });

    expect(printable).toContain('Notice sent to Opposite Party on time.');
    expect(printable).not.toContain('data-comment-thread-id');
    expect(printable).not.toContain('class="legal-comment-mark"');
  });
});
