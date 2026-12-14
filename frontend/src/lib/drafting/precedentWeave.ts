/**
 * Pure helpers for precedent pinning and the surgical, block-level weave (Preview → Apply).
 * They mirror the server rules in `SurgicalPrecedentWeaveService` so the UI never offers an
 * action the server is bound to reject, and so an applied weave is merged into the local draft
 * exactly as the server stored it.
 */

import type {
  CounselCitationInput,
  DocumentBlock,
  DocumentBlockType,
  DraftVerificationReport,
  PrecedentSearchHit,
  PrecedentSourceType,
  RecommendedPrecedent,
  WeavePrecedentsApplyRequest,
  WeavePrecedentsApplyResponse,
  WeavePrecedentsPreviewResponse,
  WorkspaceDraft,
} from './types';

/** `SurgicalPrecedentWeaveService.MAX_SELECTED_WEAVE`. */
export const MAX_SELECTED_WEAVE = 3;

/** Only narrative blocks may receive precedents; formal blocks (cause title, affidavit…) never. */
export const WEAVABLE_BLOCK_TYPES: ReadonlySet<DocumentBlockType> = new Set([
  'AI_SECTION',
  'PARAGRAPH',
]);

/** True when precedents may be woven into a block of this type and lock state. */
export function isWeavableBlockKind(blockType: string, locked: boolean): boolean {
  return !locked && WEAVABLE_BLOCK_TYPES.has(blockType as DocumentBlockType);
}

/** A block is locked by its own flag or by the draft's locked AI keys (server `isBlockLocked`). */
export function isBlockLockedInDraft(draft: WorkspaceDraft, block: DocumentBlock): boolean {
  return (
    block.locked ||
    (block.aiBlockKey !== null && draft.lockedAiBlockKeys.includes(block.aiBlockKey))
  );
}

export function isWeavableBlock(draft: WorkspaceDraft, block: DocumentBlock): boolean {
  return isWeavableBlockKind(block.type, isBlockLockedInDraft(draft, block));
}

/** Finds a block by `blockId` or `aiBlockKey`, as the server's `findBlockIndex` does. */
export function findBlockByKey(
  blocks: readonly DocumentBlock[],
  key: string | null | undefined,
): DocumentBlock | null {
  const trimmed = key?.trim();
  if (!trimmed) return null;
  return blocks.find((b) => b.blockId === trimmed || b.aiBlockKey === trimmed) ?? null;
}

/** The key the server reports for a block: its `aiBlockKey` when present, else its `blockId`. */
export function canonicalBlockKey(block: DocumentBlock): string {
  return block.aiBlockKey?.trim() ? block.aiBlockKey : block.blockId;
}

/**
 * The block a sidebar weave targets, following the server's default order (an AI section whose
 * key/title mentions GROUND, then SUBMISSION / OBJECTION / LEGAL, then any AI section, then the
 * first non-empty paragraph) but skipping blocks the server would reject (locked or formal).
 * Returns null when no block can receive precedents.
 */
export function resolveDefaultWeaveTarget(draft: WorkspaceDraft): DocumentBlock | null {
  const candidates = draft.documentBlocks.filter((b) => isWeavableBlock(draft, b));
  const label = (b: DocumentBlock) => `${b.aiBlockKey ?? ''} ${b.title ?? ''}`.toUpperCase();
  const aiSections = candidates.filter((b) => b.type === 'AI_SECTION');
  return (
    aiSections.find((b) => label(b).includes('GROUND')) ??
    aiSections.find((b) => /SUBMISSION|OBJECTION|LEGAL/.test(label(b))) ??
    aiSections[0] ??
    candidates.find((b) => b.type === 'PARAGRAPH' && b.rawContent.trim().length > 0) ??
    null
  );
}

/** Human label for a block in the weave UI. */
export function blockDisplayLabel(block: DocumentBlock | null): string {
  if (!block) return 'section';
  return block.title?.trim() || block.aiBlockKey?.trim() || 'Untitled section';
}

/**
 * True when the server wove nothing (empty AI-pick shortlist, or no authority survived the
 * firewall), so there is no diff worth showing and nothing to apply.
 */
export function isEmptyWeavePreview(preview: WeavePrecedentsPreviewResponse): boolean {
  return (
    preview.wovenAuthorities.length === 0 &&
    preview.proposedContent.trim() === preview.originalContent.trim()
  );
}

function sameCitation(a: { title: string; citation: string | null }, b: CounselCitationInput) {
  return a.title.trim() === b.caseTitle.trim() && (a.citation ?? '').trim() === b.citation.trim();
}

/**
 * Builds the apply payload from a preview. Only custom (not yet pinned) counsel citations that
 * were actually woven are sent for persistence, with the ratio counsel typed — never the
 * model's excerpt — so an existing pinned ratio is never overwritten.
 */
export function buildWeaveApplyRequest(
  preview: WeavePrecedentsPreviewResponse,
  approvedContent: string,
  requestedCustomCitations: readonly CounselCitationInput[] = [],
): WeavePrecedentsApplyRequest {
  const counselSuppliedCitations = requestedCustomCitations.filter((custom) =>
    preview.wovenAuthorities.some(
      (woven) => woven.sourceType === 'COUNSEL_SUPPLIED' && sameCitation(woven, custom),
    ),
  );
  return {
    targetBlockKey: preview.targetBlockKey,
    expectedBaseBlockHash: preview.baseBlockHash,
    approvedContent,
    wovenAuthorityIds: [...new Set(preview.wovenAuthorities.map((a) => a.id))],
    counselSuppliedCitations,
  };
}

/** Keeps the previous `strategyPlan` when a server report omits it (it is null when blank). */
export function mergeVerificationReport(
  previous: DraftVerificationReport | null,
  next: DraftVerificationReport,
): DraftVerificationReport {
  return { ...next, strategyPlan: next.strategyPlan ?? previous?.strategyPlan ?? null };
}

/**
 * Merges an applied weave into the local draft: only the target block changes (matched by
 * `blockId` or `aiBlockKey`), every sibling block is kept as-is, and the verification report
 * (cited / ready-to-weave ids) is taken from the server with the strategy plan preserved.
 * Returns null when the target is not in the draft, so the caller can reload instead.
 */
export function mergeWeaveApplyIntoDraft(
  draft: WorkspaceDraft,
  response: WeavePrecedentsApplyResponse,
): WorkspaceDraft | null {
  const updated = response.updatedBlock;
  const index = draft.documentBlocks.findIndex(
    (b) =>
      b.blockId === updated.blockId ||
      (updated.aiBlockKey !== null && b.aiBlockKey === updated.aiBlockKey),
  );
  if (index < 0) return null;

  const documentBlocks = draft.documentBlocks.map((b, i) => (i === index ? updated : b));
  const generatedAiBlocks = updated.aiBlockKey
    ? { ...draft.generatedAiBlocks, [updated.aiBlockKey]: updated.rawContent }
    : draft.generatedAiBlocks;

  return {
    ...draft,
    documentBlocks,
    generatedAiBlocks,
    version: response.version,
    renderedMarkdown: response.renderedMarkdown,
    verificationReport: mergeVerificationReport(
      draft.verificationReport,
      response.verificationReport,
    ),
    updatedAt: new Date().toISOString(),
  };
}

/** `DraftVerificationReport.empty()`; used when a draft has no report yet. */
export function emptyVerificationReport(): DraftVerificationReport {
  return {
    unverifiedCitationsStripped: 0,
    strippedCitations: [],
    unverifiedDocumentsFlagged: 0,
    flaggedDocuments: [],
    citedAuthorityIds: [],
    negativeTreatmentAlerts: [],
    verifiedAt: null,
    incompleteSections: [],
    unverifiedAuthoritiesFlagged: [],
    strategyPlan: null,
    readyToWeaveAuthorityIds: [],
  };
}

/**
 * The draft with its ready-to-weave queue replaced (after a pin with `draftId` or an unpin).
 * Pinning does not bump the draft version, so every other field is kept.
 */
export function withReadyToWeaveIds(draft: WorkspaceDraft, ids: readonly string[]): WorkspaceDraft {
  const report = draft.verificationReport ?? emptyVerificationReport();
  return {
    ...draft,
    verificationReport: { ...report, readyToWeaveAuthorityIds: [...new Set(ids)] },
  };
}

/** `Case Title, Citation` as inserted inline by `/cite` → "Insert citation only". */
export function formatInlineCitation(caseTitle: string, citation: string | null): string {
  const title = caseTitle.trim();
  const cite = citation?.trim();
  return cite ? `${title}, ${cite}` : title;
}

/** The citation to show for a search hit or recommendation (neutral first, then reported). */
export function primaryCitationOf(
  item: Pick<PrecedentSearchHit | RecommendedPrecedent, 'neutralCitation' | 'reportedCitation'>,
): string | null {
  return item.neutralCitation?.trim() || item.reportedCitation?.trim() || null;
}

/**
 * True when an authority can be sent to a weave: verified or counsel-supplied. A saved id that no
 * longer resolves (`SAVED_UNRESOLVED`) is shown but never offered for weaving.
 */
export function isWeavableSource(sourceType: PrecedentSourceType | null | undefined): boolean {
  return sourceType === 'SC_VERIFIED' || sourceType === 'COUNSEL_SUPPLIED';
}

export function isCounselSupplied(sourceType: string | null | undefined): boolean {
  return sourceType === 'COUNSEL_SUPPLIED';
}

/** Validates the inline counsel citation form (title and citation are required by the server). */
export function normalizeCounselCitation(input: {
  caseTitle: string;
  citation: string;
  twoLineRatio?: string;
}): CounselCitationInput | null {
  const caseTitle = input.caseTitle.trim();
  const citation = input.citation.trim();
  if (!caseTitle || !citation) return null;
  const ratio = input.twoLineRatio?.trim();
  return { caseTitle, citation, twoLineRatio: ratio ? ratio : null };
}
