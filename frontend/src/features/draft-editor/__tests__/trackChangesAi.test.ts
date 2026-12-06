import { getSchema } from '@tiptap/core';
import { EditorState } from '@tiptap/pm/state';
import { describe, expect, it } from 'vitest';
import { createLegalEditorExtensions } from '../extensions';
import {
  applyRedlineToTransaction,
  collectPendingSuggestionsFromDoc,
  resolveSuggestionsOnTransaction,
} from '../extensions/TrackChanges';
import { buildLegalDraftPrompt, type DraftAiCommandId } from '../lib/legalDraftPrompts';
import { computeWordDiff } from '../lib/wordDiff';

function buildParagraphState(text: string) {
  const schema = getSchema(createLegalEditorExtensions());
  const p = schema.nodes.paragraph!.create(null, text ? [schema.text(text)] : []);
  const doc = schema.nodes.doc!.create(null, [p]);
  return EditorState.create({ schema, doc });
}

function buildTwoParagraphState(first: string, second: string) {
  const schema = getSchema(createLegalEditorExtensions());
  const p1 = schema.nodes.paragraph!.create(null, [schema.text(first)]);
  const p2 = schema.nodes.paragraph!.create(null, [schema.text(second)]);
  const doc = schema.nodes.doc!.create(null, [p1, p2]);
  return EditorState.create({ schema, doc });
}

describe('Phase 5 Tracked Changes, Word Diff & Legal AI Prompts', () => {
  it('computeWordDiff produces word-level equal, delete, and insert segments', () => {
    const diff = computeWordDiff(
      'The tenant shall pay rent on time.',
      'The Lessee shall forthwith pay monthly rent on or before the 5th day.',
    );

    const equalText = diff
      .filter((s) => s.type === 'equal')
      .map((s) => s.text)
      .join('');
    const deletedText = diff
      .filter((s) => s.type === 'delete')
      .map((s) => s.text)
      .join('');
    const insertedText = diff
      .filter((s) => s.type === 'insert')
      .map((s) => s.text)
      .join('');

    expect(equalText).toContain('The ');
    expect(equalText).toContain('shall');
    expect(equalText).toContain('pay');
    expect(equalText).toContain('rent');
    expect(deletedText).toContain('tenant');
    expect(insertedText).toContain('Lessee');
    expect(insertedText).toContain('forthwith');
  });

  it('applyAiRedline inserts tagged suggestion marks and accept/reject resolve cleanly', () => {
    const original = 'The Seller will deliver goods soon.';
    const proposed = 'The Vendor shall strictly deliver the Goods within 7 days.';

    let state = buildParagraphState(original);
    const tr = state.tr;
    const applied = applyRedlineToTransaction(state, tr, {
      from: 1,
      to: 1 + original.length,
      originalText: original,
      proposedText: proposed,
      suggestionId: 'ai-sug-1',
      label: 'AI · Strengthen',
    });
    expect(applied).toBe(true);
    state = state.apply(tr);

    const pending = collectPendingSuggestionsFromDoc(state.doc);
    expect(pending).toHaveLength(1);
    expect(pending[0]?.id).toBe('ai-sug-1');
    expect(pending[0]?.label).toBe('AI · Strengthen');

    // Accept keeps proposed wording and removes all suggestion marks
    const acceptTr = state.tr;
    expect(resolveSuggestionsOnTransaction(state.doc, acceptTr, 'accept', 'ai-sug-1')).toBe(true);
    const acceptedState = state.apply(acceptTr);
    expect(acceptedState.doc.textContent).toBe(proposed);
    expect(collectPendingSuggestionsFromDoc(acceptedState.doc)).toHaveLength(0);

    // Reject restores exact original text and removes all suggestion marks
    const rejectTr = state.tr;
    expect(resolveSuggestionsOnTransaction(state.doc, rejectTr, 'reject', 'ai-sug-1')).toBe(true);
    const rejectedState = state.apply(rejectTr);
    expect(rejectedState.doc.textContent).toBe(original);
    expect(collectPendingSuggestionsFromDoc(rejectedState.doc)).toHaveLength(0);
  });

  it('acceptAllSuggestions and rejectAllSuggestions resolve multiple independent suggestions cleanly', () => {
    const firstOrig = 'Clause one applies.';
    const firstProp = 'Clause 1 applies strictly.';
    const secondOrig = 'Notice period is short.';
    const secondProp = 'Statutory notice period is 15 days.';

    let state = buildTwoParagraphState(firstOrig, secondOrig);

    const tr1 = state.tr;
    expect(
      applyRedlineToTransaction(state, tr1, {
        from: 1,
        to: 1 + firstOrig.length,
        originalText: firstOrig,
        proposedText: firstProp,
        suggestionId: 'sug-1',
      }),
    ).toBe(true);
    state = state.apply(tr1);

    const p2Start = state.doc.child(0).nodeSize + 1;
    const tr2 = state.tr;
    expect(
      applyRedlineToTransaction(state, tr2, {
        from: p2Start,
        to: p2Start + secondOrig.length,
        originalText: secondOrig,
        proposedText: secondProp,
        suggestionId: 'sug-2',
      }),
    ).toBe(true);
    state = state.apply(tr2);

    expect(collectPendingSuggestionsFromDoc(state.doc)).toHaveLength(2);

    const acceptAllTr = state.tr;
    expect(resolveSuggestionsOnTransaction(state.doc, acceptAllTr, 'accept')).toBe(true);
    const allAccepted = state.apply(acceptAllTr);
    expect(allAccepted.doc.child(0).textContent).toBe(firstProp);
    expect(allAccepted.doc.child(1).textContent).toBe(secondProp);
    expect(collectPendingSuggestionsFromDoc(allAccepted.doc)).toHaveLength(0);

    const rejectAllTr = state.tr;
    expect(resolveSuggestionsOnTransaction(state.doc, rejectAllTr, 'reject')).toBe(true);
    const allRejected = state.apply(rejectAllTr);
    expect(allRejected.doc.child(0).textContent).toBe(firstOrig);
    expect(allRejected.doc.child(1).textContent).toBe(secondOrig);
    expect(collectPendingSuggestionsFromDoc(allRejected.doc)).toHaveLength(0);
  });

  it('buildLegalDraftPrompt produces role- and tone-aware prompts for all commands', () => {
    const allCommands: DraftAiCommandId[] = [
      'strengthen',
      'make-plain',
      'add-detail',
      'add-precedent',
      'draft',
      'summarize',
      'review',
      'custom',
    ];

    for (const command of allCommands) {
      const built = buildLegalDraftPrompt({
        command,
        selectedText: 'The Respondent unlawfully terminated the agreement.',
        representingRole: 'petitioner',
        tone: 'formal-court',
        customInstruction:
          command === 'custom' ? 'Invoke Section 14 Specific Relief Act' : undefined,
      });
      expect(built.systemPrompt).toContain('Petitioner');
      expect(built.systemPrompt).toContain('formal Indian court-pleading');
      expect(built.userPrompt.length).toBeGreaterThan(10);

      if (command === 'add-precedent') {
        expect(built.systemPrompt).toContain('[VERIFY CITATION]');
      }
      if (command === 'summarize' || command === 'review') {
        expect(built.mode).toBe('analyze');
      }
    }
  });
});
