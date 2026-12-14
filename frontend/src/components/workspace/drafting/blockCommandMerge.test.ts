import { describe, expect, it } from 'vitest';
import type { BlockCommandResponse, DocumentBlock } from '@/lib/drafting/types';
import { mergeCommandIntoBlock } from './blockCommandMerge';

const BLOCK: DocumentBlock = {
  blockId: 'B02',
  type: 'AI_SECTION',
  role: 'AI_BODY',
  aiBlockKey: 'grounds',
  title: 'Grounds',
  align: 'JUSTIFY',
  locked: false,
  status: 'PENDING_AI',
  rawContent: 'Old text with {{FACT:petitioner_name}}.',
  resolvedContent: 'Old text with Ravi.',
  citationsUsed: ['Arnesh Kumar v. State of Bihar ((2014) 8 SCC 273)'],
  provenanceRefs: [{ documentId: 'd1', fileName: 'fir.pdf', pageNumber: 2 }],
  meta: { numbering: 'auto' },
};

function response(overrides: Partial<BlockCommandResponse>): BlockCommandResponse {
  return {
    blockId: 'B02',
    command: 'ADD_PRECEDENT',
    originalContent: BLOCK.rawContent,
    proposedContent: 'New text with {{FACT:petitioner_name}}.',
    proposedSelection: null,
    applied: false,
    noVerifiedPrecedentsFound: false,
    message: null,
    insertedCitations: [],
    provenanceRefs: [],
    firewallAudit: null,
    updatedDraft: null,
    ...overrides,
  };
}

describe('mergeCommandIntoBlock', () => {
  it('stores exactly the previewed text and keeps identity, lock and meta', () => {
    const merged = mergeCommandIntoBlock(BLOCK, response({}));
    expect(merged.rawContent).toBe('New text with {{FACT:petitioner_name}}.');
    expect(merged).toMatchObject({
      blockId: 'B02',
      aiBlockKey: 'grounds',
      locked: false,
      align: 'JUSTIFY',
      status: 'READY',
      meta: { numbering: 'auto' },
    });
  });

  it('appends inserted citations in the server format without duplicates', () => {
    const merged = mergeCommandIntoBlock(
      BLOCK,
      response({
        insertedCitations: [
          {
            authorityId: 'a1',
            caseTitle: 'Arnesh Kumar v. State of Bihar',
            primaryCitation: '(2014) 8 SCC 273',
            decisionYear: 2014,
            goodLawStatus: 'GOOD_LAW',
          },
          {
            authorityId: 'a2',
            caseTitle: 'Satender Kumar Antil v. CBI',
            primaryCitation: null,
            decisionYear: 2022,
            goodLawStatus: null,
          },
        ],
      }),
    );
    // The existing citation is not duplicated; the new one is appended after it.
    expect(merged.citationsUsed).toEqual([
      'Arnesh Kumar v. State of Bihar ((2014) 8 SCC 273)',
      'Satender Kumar Antil v. CBI',
    ]);
  });

  it('merges provenance refs without duplicates', () => {
    const merged = mergeCommandIntoBlock(
      BLOCK,
      response({
        provenanceRefs: [
          { documentId: 'd1', fileName: 'fir.pdf', pageNumber: 2 },
          { documentId: 'd2', fileName: 'bail.pdf', pageNumber: null },
        ],
      }),
    );
    expect(merged.provenanceRefs).toHaveLength(2);
  });
});
