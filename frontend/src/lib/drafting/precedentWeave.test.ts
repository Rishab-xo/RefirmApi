import { describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '@/lib/api';
import { listPinnedPrecedents } from './api';
import {
  buildWeaveApplyRequest,
  findBlockByKey,
  formatInlineCitation,
  isEmptyWeavePreview,
  isWeavableBlockKind,
  isWeavableSource,
  mergeWeaveApplyIntoDraft,
  resolveDefaultWeaveTarget,
  withReadyToWeaveIds,
} from './precedentWeave';
import type {
  DocumentBlock,
  DraftVerificationReport,
  WeavePrecedentsApplyResponse,
  WeavePrecedentsPreviewResponse,
  WorkspaceDraft,
} from './types';

function block(overrides: Partial<DocumentBlock>): DocumentBlock {
  return {
    blockId: 'blk',
    type: 'PARAGRAPH',
    role: 'BOILERPLATE',
    aiBlockKey: null,
    title: null,
    align: 'LEFT',
    locked: false,
    status: 'STATIC',
    rawContent: 'text',
    resolvedContent: 'text',
    citationsUsed: [],
    provenanceRefs: [],
    meta: {},
    ...overrides,
  };
}

function report(overrides: Partial<DraftVerificationReport> = {}): DraftVerificationReport {
  return {
    unverifiedCitationsStripped: 0,
    strippedCitations: [],
    unverifiedDocumentsFlagged: 0,
    flaggedDocuments: [],
    citedAuthorityIds: ['old'],
    negativeTreatmentAlerts: [],
    verifiedAt: null,
    incompleteSections: [],
    unverifiedAuthoritiesFlagged: [],
    strategyPlan: 'Lead with Article 21.',
    readyToWeaveAuthorityIds: ['sc_1', 'sc_2'],
    ...overrides,
  };
}

const CAUSE = block({ blockId: 'b1', type: 'CAUSE_TITLE', locked: true, rawContent: 'IN THE HC' });
const FACTS = block({ blockId: 'b2', type: 'AI_SECTION', aiBlockKey: 'FACTS', title: 'Facts' });
const GROUNDS = block({
  blockId: 'b3',
  type: 'AI_SECTION',
  aiBlockKey: 'GROUNDS',
  title: 'Grounds',
  rawContent: 'A. Because the arrest was illegal.',
});
const PRAYER = block({ blockId: 'b4', type: 'PARAGRAPH', rawContent: 'It is prayed…' });

function draft(overrides: Partial<WorkspaceDraft> = {}): WorkspaceDraft {
  return {
    draftId: 'd1',
    workspaceId: 'w1',
    templateId: 't1',
    title: 'Bail',
    version: 4,
    versionChangeSummary: null,
    lastModifiedKeys: [],
    filledParticulars: {},
    generatedAiBlocks: { FACTS: 'f', GROUNDS: GROUNDS.rawContent },
    lockedAiBlockKeys: [],
    missingParticularKeys: [],
    renderedMarkdown: 'old render',
    wordCount: 0,
    updatedAt: null,
    sourceType: 'TEMPLATE',
    courtFormatProfile: 'HC_A4',
    populationStatus: 'COMPLETED',
    populationError: null,
    sourceFactLedgerVersion: null,
    sourceArgumentSheetVersion: null,
    stale: false,
    documentBlocks: [CAUSE, FACTS, GROUNDS, PRAYER],
    verificationReport: report(),
    sourceStorageObjectKey: null,
    ...overrides,
  };
}

function applyResponse(overrides: Partial<WeavePrecedentsApplyResponse> = {}) {
  return {
    updatedBlock: {
      ...GROUNDS,
      rawContent: 'A. Because the arrest was illegal. See Arnesh Kumar, (2014) 8 SCC 273.',
      citationsUsed: ['sc_1'],
      status: 'READY',
    },
    verificationReport: report({
      citedAuthorityIds: ['old', 'sc_1'],
      readyToWeaveAuthorityIds: ['sc_2'],
      strategyPlan: null,
    }),
    healthReport: null,
    version: 5,
    renderedMarkdown: 'new render',
    ...overrides,
  } satisfies WeavePrecedentsApplyResponse;
}

describe('weave target rules', () => {
  it('allows only unlocked AI_SECTION / PARAGRAPH blocks', () => {
    expect(isWeavableBlockKind('AI_SECTION', false)).toBe(true);
    expect(isWeavableBlockKind('PARAGRAPH', false)).toBe(true);
    expect(isWeavableBlockKind('PARAGRAPH', true)).toBe(false);
    expect(isWeavableBlockKind('CAUSE_TITLE', false)).toBe(false);
    expect(isWeavableBlockKind('AFFIDAVIT', false)).toBe(false);
  });

  it('defaults to the GROUNDS section and skips it when locked', () => {
    expect(resolveDefaultWeaveTarget(draft())?.blockId).toBe('b3');
    const locked = draft({ lockedAiBlockKeys: ['GROUNDS'] });
    expect(resolveDefaultWeaveTarget(locked)?.blockId).toBe('b2');
  });

  it('returns null when no block can receive precedents', () => {
    expect(resolveDefaultWeaveTarget(draft({ documentBlocks: [CAUSE] }))).toBeNull();
  });

  it('finds a block by blockId or aiBlockKey', () => {
    expect(findBlockByKey(draft().documentBlocks, 'GROUNDS')?.blockId).toBe('b3');
    expect(findBlockByKey(draft().documentBlocks, 'b4')?.blockId).toBe('b4');
    expect(findBlockByKey(draft().documentBlocks, '  ')).toBeNull();
  });
});

describe('mergeWeaveApplyIntoDraft', () => {
  it('updates only the target block and keeps every sibling identical', () => {
    const before = draft();
    const merged = mergeWeaveApplyIntoDraft(before, applyResponse());
    expect(merged).not.toBeNull();
    expect(merged?.documentBlocks[2]?.rawContent).toContain('Arnesh Kumar');
    expect(merged?.documentBlocks[0]).toBe(before.documentBlocks[0]);
    expect(merged?.documentBlocks[1]).toBe(before.documentBlocks[1]);
    expect(merged?.documentBlocks[3]).toBe(before.documentBlocks[3]);
    expect(merged?.generatedAiBlocks.GROUNDS).toContain('Arnesh Kumar');
    expect(merged?.generatedAiBlocks.FACTS).toBe('f');
    expect(merged?.version).toBe(5);
    expect(merged?.renderedMarkdown).toBe('new render');
  });

  it('takes cited / ready-to-weave ids from the server and preserves the strategy plan', () => {
    const merged = mergeWeaveApplyIntoDraft(draft(), applyResponse());
    expect(merged?.verificationReport?.citedAuthorityIds).toEqual(['old', 'sc_1']);
    expect(merged?.verificationReport?.readyToWeaveAuthorityIds).toEqual(['sc_2']);
    expect(merged?.verificationReport?.strategyPlan).toBe('Lead with Article 21.');
  });

  it('returns null when the target block is not in the local draft', () => {
    const response = applyResponse({
      updatedBlock: block({ blockId: 'missing', aiBlockKey: 'MISSING' }),
    });
    expect(mergeWeaveApplyIntoDraft(draft(), response)).toBeNull();
  });
});

const PREVIEW: WeavePrecedentsPreviewResponse = {
  targetBlockKey: 'GROUNDS',
  baseBlockHash: 'abc',
  originalContent: 'A.',
  proposedContent: 'A. Woven.',
  wovenAuthorities: [
    {
      id: 'sc_1',
      title: 'Arnesh Kumar',
      citation: '(2014) 8 SCC 273',
      sourceType: 'SC_VERIFIED',
      excerpt: 'x',
    },
    {
      id: 'counsel:ab',
      title: 'Pinned Case',
      citation: '2020 SCC 1',
      sourceType: 'COUNSEL_SUPPLIED',
      excerpt: 'model text',
    },
    {
      id: 'counsel:cd',
      title: 'New Case',
      citation: '2021 SCC 9',
      sourceType: 'COUNSEL_SUPPLIED',
      excerpt: 'model text',
    },
  ],
  crossReferenceWarning: null,
  firewallWarnings: [],
};

describe('buildWeaveApplyRequest', () => {
  it('echoes the base hash and sends every woven id once', () => {
    const request = buildWeaveApplyRequest(PREVIEW, 'approved');
    expect(request).toMatchObject({
      targetBlockKey: 'GROUNDS',
      expectedBaseBlockHash: 'abc',
      approvedContent: 'approved',
      wovenAuthorityIds: ['sc_1', 'counsel:ab', 'counsel:cd'],
      counselSuppliedCitations: [],
    });
  });

  it('persists only custom citations that were requested and woven, with counsel’s own ratio', () => {
    const request = buildWeaveApplyRequest(PREVIEW, 'approved', [
      { caseTitle: ' New Case ', citation: '2021 SCC 9', twoLineRatio: 'counsel ratio' },
      { caseTitle: 'Dropped Case', citation: '1999 SCC 1' },
    ]);
    expect(request.counselSuppliedCitations).toEqual([
      { caseTitle: ' New Case ', citation: '2021 SCC 9', twoLineRatio: 'counsel ratio' },
    ]);
  });
});

describe('isEmptyWeavePreview', () => {
  it('detects an AI_PICK no-op (nothing woven, text unchanged)', () => {
    expect(isEmptyWeavePreview({ ...PREVIEW, wovenAuthorities: [], proposedContent: 'A. ' })).toBe(
      true,
    );
    expect(isEmptyWeavePreview(PREVIEW)).toBe(false);
  });
});

describe('small helpers', () => {
  it('formats an inline citation', () => {
    expect(formatInlineCitation(' Arnesh Kumar v. State of Bihar ', '(2014) 8 SCC 273')).toBe(
      'Arnesh Kumar v. State of Bihar, (2014) 8 SCC 273',
    );
    expect(formatInlineCitation('Title only', null)).toBe('Title only');
  });

  it('replaces the ready-to-weave queue without touching other report fields', () => {
    const updated = withReadyToWeaveIds(draft(), ['sc_9', 'sc_9']);
    expect(updated.verificationReport?.readyToWeaveAuthorityIds).toEqual(['sc_9']);
    expect(updated.verificationReport?.strategyPlan).toBe('Lead with Article 21.');
    expect(updated.version).toBe(4);
    const fromEmpty = withReadyToWeaveIds(draft({ verificationReport: null }), ['sc_1']);
    expect(fromEmpty.verificationReport?.readyToWeaveAuthorityIds).toEqual(['sc_1']);
  });
});

describe('pinned precedents', () => {
  it('fetches the workspace pinned list with the draft id and abort signal', async () => {
    const get = vi.fn().mockResolvedValue([]);
    const client = { get } as unknown as ApiClient;
    const controller = new AbortController();

    await listPinnedPrecedents(client, 'ws 1', 'draft-9', controller.signal);

    expect(get).toHaveBeenCalledWith('/workspaces/ws%201/precedents/pinned', {
      query: { draftId: 'draft-9' },
      signal: controller.signal,
    });
  });

  it('omits draftId when there is no draft', async () => {
    const get = vi.fn().mockResolvedValue([]);
    await listPinnedPrecedents({ get } as unknown as ApiClient, 'ws', null);
    expect(get).toHaveBeenCalledWith('/workspaces/ws/precedents/pinned', {
      query: { draftId: undefined },
      signal: undefined,
    });
  });

  it('offers only verified and counsel-supplied authorities for weaving', () => {
    expect(isWeavableSource('SC_VERIFIED')).toBe(true);
    expect(isWeavableSource('COUNSEL_SUPPLIED')).toBe(true);
    expect(isWeavableSource('SAVED_UNRESOLVED')).toBe(false);
    expect(isWeavableSource(null)).toBe(false);
  });
});
