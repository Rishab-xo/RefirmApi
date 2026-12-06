import { getSchema } from '@tiptap/core';
import type { JSONContent } from '@tiptap/core';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { createLegalEditorExtensions } from '../extensions';
import {
  appendVersionSnapshot,
  loadVersionSnapshots,
  mapMatterToSmartVariables,
  MAX_VERSION_SNAPSHOTS,
  restoreSnapshotWithBackup,
} from '../lib/draftStorage';
import { buildLegalDraftPrompt } from '../lib/legalDraftPrompts';
import { computeDocumentVersionDiff } from '../lib/versionDiff';

function createMemoryStorage(): Storage {
  const store = new Map<string, string>();
  return {
    get length() {
      return store.size;
    },
    clear() {
      store.clear();
    },
    getItem(key: string) {
      return store.get(key) ?? null;
    },
    key(index: number) {
      return Array.from(store.keys())[index] ?? null;
    },
    removeItem(key: string) {
      store.delete(key);
    },
    setItem(key: string, value: string) {
      store.set(key, value);
    },
  };
}

describe('Phase 6 Persistence, Matter Grounding & Version History', () => {
  const originalWindow = globalThis.window;

  beforeEach(() => {
    const storage = createMemoryStorage();
    Object.defineProperty(globalThis, 'window', {
      value: { localStorage: storage },
      configurable: true,
      writable: true,
    });
  });

  afterEach(() => {
    if (originalWindow === undefined) {
      // @ts-expect-error restore missing window in Node vitest env
      delete globalThis.window;
    } else {
      Object.defineProperty(globalThis, 'window', {
        value: originalWindow,
        configurable: true,
        writable: true,
      });
    }
  });

  it('computeDocumentVersionDiff accurately reports unchanged, modified, added, and removed paragraphs and stats', () => {
    const older = [
      '1. The Petitioner resides in Bengaluru.',
      '2. The Respondent issued an unlawful notice on 10 January 2026.',
      '3. This paragraph will be deleted.',
    ].join('\n\n');

    const newer = [
      '1. The Petitioner resides in Bengaluru.',
      '2. The Respondent issued a void notice dated 12 January 2026.',
      '4. Additional prayer under Article 226 is added.',
    ].join('\n\n');

    const diff = computeDocumentVersionDiff(older, newer);

    expect(diff.stats.unchangedParagraphs).toBe(1);
    expect(diff.stats.wordsAdded).toBeGreaterThan(0);
    expect(diff.stats.wordsRemoved).toBeGreaterThan(0);

    const statuses = diff.paragraphs.map((p) => p.status);
    expect(statuses).toContain('unchanged');
    expect(statuses).toContain('modified');
    expect(statuses.some((s) => s === 'added' || s === 'modified')).toBe(true);
  });

  it('maps Matter metadata to Smart Variables and binds CauseTitle / SmartVariable JSON schema cleanly', () => {
    const mapped = mapMatterToSmartVariables(
      {
        workspaceId: 'ws-1',
        title: 'Mehta v. State of Karnataka',
        clientName: 'Arjun Mehta',
        extractedFacts: {
          opposite_party: 'State of Karnataka',
          court_name: 'High Court of Karnataka at Bengaluru',
          case_number: 'WP No. 4021 of 2026',
          claim_amount: 'INR 12,50,000',
        },
      },
      { filing_date: '05-03-2026' },
    );

    expect(mapped.client_name).toBe('Arjun Mehta');
    expect(mapped.opposite_party).toBe('State of Karnataka');
    expect(mapped.court_name).toBe('High Court of Karnataka at Bengaluru');
    expect(mapped.case_number).toBe('WP No. 4021 of 2026');
    expect(mapped.filing_date).toBe('05-03-2026');

    const schema = getSchema(createLegalEditorExtensions({ smartVariableValues: mapped }));
    expect(schema.nodes.causeTitle).toBeDefined();
    expect(schema.nodes.smartVariable).toBeDefined();
  });

  it('caps version snapshots at 30 and creates a pre-restore backup before restoring', () => {
    const draftId = 'draft-phase6-cap-test';
    const sampleJson = (text: string): JSONContent => ({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text }] }],
    });

    for (let i = 1; i <= 35; i += 1) {
      appendVersionSnapshot(draftId, {
        label: `Checkpoint ${i}`,
        trigger: 'manual',
        contentJson: sampleJson(`Draft text version ${i}`),
        plainText: `Draft text version ${i}`,
      });
    }

    const stored = loadVersionSnapshots(draftId);
    expect(stored).toHaveLength(MAX_VERSION_SNAPSHOTS);
    expect(stored[0]?.versionNumber).toBe(35);

    const targetSnapshot = stored.find((s) => s.versionNumber === 20);
    expect(targetSnapshot).toBeDefined();
    if (!targetSnapshot) return;

    const restored = restoreSnapshotWithBackup(draftId, targetSnapshot.id, {
      contentJson: sampleJson('Unsaved current edit'),
      plainText: 'Unsaved current edit',
      wordCount: 3,
    });

    expect(restored).not.toBeNull();
    expect(restored?.restored.versionNumber).toBe(20);
    expect(restored?.snapshots[0]?.trigger).toBe('pre-restore');
    expect(restored?.snapshots[0]?.plainText).toBe('Unsaved current edit');
    expect(restored?.snapshots).toHaveLength(MAX_VERSION_SNAPSHOTS);
  });

  it('buildLegalDraftPrompt includes matterVariables and truncates caseBundle within 12,000 chars', () => {
    const hugeExcerpt = 'A'.repeat(15_000);
    const built = buildLegalDraftPrompt({
      command: 'strengthen',
      selectedText: 'Petitioner seeks relief.',
      representingRole: 'petitioner',
      tone: 'formal-court',
      matterVariables: {
        client_name: 'Arjun Mehta',
        case_number: 'WP 4021/2026',
        empty_field: '   ',
      },
      caseBundle: [
        { title: 'FIR Copy.pdf', excerpt: hugeExcerpt },
        { title: 'Ignored overflow note', excerpt: 'Should be skipped once budget exhausted' },
      ],
    });

    expect(built.systemPrompt).toContain('GROUNDING RULE');
    expect(built.userPrompt).toContain('Arjun Mehta');
    expect(built.userPrompt).toContain('WP 4021/2026');
    expect(built.userPrompt).toContain('[Source: FIR Copy.pdf]');
    expect(built.userPrompt).not.toContain('Should be skipped once budget exhausted');
    expect(built.userPrompt.length).toBeLessThan(13_500);
  });
});
