import type { BlockCommandResponse, BlockProvenanceRef, DocumentBlock } from '@/lib/drafting/types';

function provenanceKey(ref: BlockProvenanceRef): string {
  return `${ref.documentId ?? ''}|${ref.fileName ?? ''}|${ref.pageNumber ?? ''}`;
}

/**
 * Applies a previewed `/command` result to its block exactly as the server's apply path does
 * (`DraftBlockCommandService.commitBlockCommand`): the previewed text becomes the content,
 * inserted citations are appended as `caseTitle (primaryCitation)`, provenance refs are merged
 * without duplicates, and every other field (id, type, key, lock, meta) is kept.
 */
export function mergeCommandIntoBlock(
  block: DocumentBlock,
  response: BlockCommandResponse,
): DocumentBlock {
  const citations = new Set(block.citationsUsed);
  for (const citation of response.insertedCitations) {
    const primary = citation.primaryCitation?.trim();
    citations.add(primary ? `${citation.caseTitle} (${primary})` : citation.caseTitle);
  }

  const provenance = new Map(block.provenanceRefs.map((ref) => [provenanceKey(ref), ref] as const));
  for (const ref of response.provenanceRefs) {
    if (!provenance.has(provenanceKey(ref))) provenance.set(provenanceKey(ref), ref);
  }

  return {
    ...block,
    rawContent: response.proposedContent,
    resolvedContent: response.proposedContent,
    status: block.type === 'AI_SECTION' ? 'READY' : block.status,
    citationsUsed: [...citations],
    provenanceRefs: [...provenance.values()],
  };
}
