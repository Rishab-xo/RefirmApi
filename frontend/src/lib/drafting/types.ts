/**
 * Types mirroring the backend drafting DTOs (`com.app.refirm.templates.*`) and
 * the right-pane inspector (`InspectorDTOs`). Keep in sync with the backend.
 */

import type { JudgmentAuthorityCard } from '@/lib/judgments/types';
import type { LegalDomain, PartyPerspective } from '@/lib/workspaces/types';

export type TemplateCategory =
  | 'NOTICES'
  | 'PLEADINGS_COMPLAINTS'
  | 'REPLIES_DEFENSE'
  | 'AFFIDAVITS_CERTIFICATES'
  | 'APPEALS'
  | 'AGREEMENTS_DEEDS';

export const TEMPLATE_CATEGORY_LABELS: Record<TemplateCategory, string> = {
  NOTICES: 'Legal Notice',
  PLEADINGS_COMPLAINTS: 'Pleading / Complaint',
  REPLIES_DEFENSE: 'Reply / Defense',
  AFFIDAVITS_CERTIFICATES: 'Affidavit / Certificate',
  APPEALS: 'Statutory Appeal',
  AGREEMENTS_DEEDS: 'Agreement / Deed',
};

export interface TemplateParticular {
  key: string;
  label: string;
  required: boolean;
  ledgerSourceKey: string | null;
}

export interface TemplateAiBlockSpec {
  blockKey: string;
  title: string;
  draftingInstruction: string;
}

export interface TemplateManifest {
  templateId: string;
  title: string;
  category: TemplateCategory;
  primaryDomain: LegalDomain | null;
  targetPerspective: PartyPerspective | null;
  whenToUse: string | null;
  variantComparisonNote: string | null;
  youWillNeed: string | null;
  legalBasis: string | null;
  particulars: TemplateParticular[];
  aiBlocks: TemplateAiBlockSpec[];
}

export interface TemplateRecommendation {
  template: TemplateManifest;
  matchScore: number;
  recommendationReason: string | null;
  variantComparisonNote: string | null;
}

// ─── Draft contract (`WorkspaceDraftDTO`, `DocumentBlock`, `DraftVerificationReport`) ─────

/** `CourtFormatProfile` enum. */
export type CourtFormatProfile =
  'SC_A4' | 'HC_A4' | 'HC_LEGAL' | 'DISTRICT_STANDARD' | 'LEGAL_NOTICE';

export const COURT_FORMAT_PROFILES: readonly CourtFormatProfile[] = [
  'SC_A4',
  'HC_A4',
  'HC_LEGAL',
  'DISTRICT_STANDARD',
  'LEGAL_NOTICE',
];

/** `DraftSourceType` enum. */
export type DraftSourceType = 'TEMPLATE' | 'BLANK' | 'IMPORTED_DOCX' | 'CUSTOM_AI';

/** `DraftPopulationStatus` enum. `POPULATING` is the only in-flight state. */
export type DraftPopulationStatus = 'IDLE' | 'POPULATING' | 'COMPLETED' | 'FAILED';

/** `DocumentBlock.BlockType` enum. */
export type DocumentBlockType =
  | 'CAUSE_TITLE'
  | 'PARTY_BLOCK'
  | 'SUBJECT_TITLE'
  | 'HEADING'
  | 'PARAGRAPH'
  | 'TABLE'
  | 'AI_SECTION'
  | 'VERIFICATION'
  | 'AFFIDAVIT'
  | 'SIGNATURE';

export type DocumentBlockRole = 'HEADER' | 'PARTIES' | 'AI_BODY' | 'BOILERPLATE' | 'CLOSING';

export type DocumentBlockAlign = 'LEFT' | 'CENTER' | 'RIGHT' | 'JUSTIFY';

export type DocumentBlockStatus = 'STATIC' | 'PENDING_AI' | 'POPULATING' | 'READY' | 'FAILED';

/** `DocumentBlock.BlockProvenanceRef`. `pageNumber` is null unless it is >= 1. */
export interface BlockProvenanceRef {
  documentId: string | null;
  fileName: string | null;
  pageNumber: number | null;
}

/**
 * `DocumentBlock`. `rawContent` keeps inline `{{FACT:key}}` placeholders;
 * `resolvedContent` is server-rendered from it and must never be sent back as `rawContent`.
 */
export interface DocumentBlock {
  blockId: string;
  type: DocumentBlockType;
  role: DocumentBlockRole;
  aiBlockKey: string | null;
  title: string | null;
  align: DocumentBlockAlign;
  locked: boolean;
  status: DocumentBlockStatus;
  rawContent: string;
  resolvedContent: string;
  citationsUsed: string[];
  provenanceRefs: BlockProvenanceRef[];
  meta: Record<string, unknown>;
}

/** `DraftVerificationReport` (lists are never null server-side; `strategyPlan` is null when blank). */
export interface DraftVerificationReport {
  unverifiedCitationsStripped: number;
  strippedCitations: string[];
  unverifiedDocumentsFlagged: number;
  flaggedDocuments: string[];
  citedAuthorityIds: string[];
  negativeTreatmentAlerts: string[];
  verifiedAt: string | null;
  incompleteSections: string[];
  unverifiedAuthoritiesFlagged: string[];
  strategyPlan: string | null;
  readyToWeaveAuthorityIds: string[];
}

export interface WorkspaceDraft {
  draftId: string;
  workspaceId: string;
  /** Null for BLANK / IMPORTED_DOCX drafts. */
  templateId: string | null;
  title: string;
  version: number;
  versionChangeSummary: string | null;
  lastModifiedKeys: string[];
  filledParticulars: Record<string, string>;
  generatedAiBlocks: Record<string, string>;
  lockedAiBlockKeys: string[];
  missingParticularKeys: string[];
  renderedMarkdown: string;
  wordCount: number;
  updatedAt: string | null;
  sourceType: DraftSourceType;
  courtFormatProfile: CourtFormatProfile;
  populationStatus: DraftPopulationStatus;
  populationError: string | null;
  sourceFactLedgerVersion: number | null;
  sourceArgumentSheetVersion: number | null;
  /** Only computed by GET list / GET one; other endpoints return false. */
  stale: boolean;
  documentBlocks: DocumentBlock[];
  verificationReport: DraftVerificationReport | null;
  sourceStorageObjectKey: string | null;
}

// ─── Draft health (`DraftHealthReportDTO`) ──────────────────────────────────

export type DraftHealthStatus = 'READY' | 'NEEDS_ATTENTION' | 'BLOCKED';

export type DraftHealthSeverity = 'HIGH' | 'MEDIUM' | 'WARNING' | 'INFO';

export interface DraftHealthIssue {
  code: string;
  severity: DraftHealthSeverity;
  message: string;
  remediation: string | null;
  affectedItems: string[];
}

export interface DraftHealthReport {
  draftId: string;
  workspaceId: string;
  overallStatus: DraftHealthStatus;
  score: number;
  checks: DraftHealthIssue[];
}

// ─── Block commands (`BlockCommandRequest` / `BlockCommandResponse`) ────────

export type DraftBlockCommandType =
  'STRENGTHEN' | 'MAKE_PLAIN' | 'ADD_DETAIL' | 'ADD_PRECEDENT' | 'DRAFT_SECTION';

export interface BlockCommandRequest {
  command: DraftBlockCommandType;
  instruction?: string | null;
  selectedText?: string | null;
  /** Preview-only unless true. */
  applyImmediately?: boolean;
}

export interface InsertedCitation {
  authorityId: string;
  caseTitle: string;
  primaryCitation: string | null;
  decisionYear: number | null;
  goodLawStatus: string | null;
}

/** `AuthorityFirewallSanitizer.FirewallAuditResult`. */
export interface FirewallAuditResult {
  cleanedText: string | null;
  unverifiedCitationsStripped: number;
  strippedCitations: string[];
  unverifiedDocumentsFlagged: number;
  flaggedDocuments: string[];
  unverifiedAuthoritiesFlagged: string[];
}

export interface BlockCommandResponse {
  blockId: string;
  command: DraftBlockCommandType;
  originalContent: string;
  proposedContent: string;
  /** Set only when `selectedText` was sent. */
  proposedSelection: string | null;
  applied: boolean;
  /** ADD_PRECEDENT 0-hit guard: no LLM call was made and nothing changed. */
  noVerifiedPrecedentsFound: boolean;
  message: string | null;
  insertedCitations: InsertedCitation[];
  provenanceRefs: BlockProvenanceRef[];
  firewallAudit: FirewallAuditResult | null;
  /** Present only when `applied` is true. */
  updatedDraft: WorkspaceDraft | null;
}

// ─── Inspector ──────────────────────────────────────────────────────────────

export type InspectorTargetType = 'DRAFT' | 'ARGUMENT';

export interface InspectorParticular {
  key: string;
  label: string;
  sectionGroup: 'LOCKED_LEDGER' | 'BODY' | 'VERIFICATION' | (string & {});
  value: string | null;
  isLockedInLedger: boolean;
  required: boolean;
}

export interface StatuteProvision {
  statutePinId: string;
  sectionHeader: string;
  parentActTitle: string;
  cleanBareActText: string;
}

export interface ActSummary {
  actTitle: string;
  sectionsUsed: string[];
}

export interface InspectorResponse {
  countsHeader: {
    citedAuthoritiesCount: number;
    statutesCount: number;
    missingParticularsCount: number;
  } | null;
  particularsTab: InspectorParticular[];
  citedTab: JudgmentAuthorityCard[];
  statutesTab: { provisions: StatuteProvision[]; actsSummary: ActSummary[] } | null;
  relevantTab: JudgmentAuthorityCard[];
}

export type CitationAction = 'USE_IN_DRAFT' | 'REPLACE' | 'REMOVE';

export interface CitationMutation {
  action: CitationAction;
  targetAuthorityId: string;
  replacementAuthorityId?: string | null;
  targetBlockKey?: string | null;
}

export interface DraftCitationMutationResult {
  draft: WorkspaceDraft;
  inspector: InspectorResponse;
}

// ─── Precedents: search, recommendations, pinning, surgical weave (`PrecedentWeaveDTOs`) ─

/**
 * Where an authority comes from. `SC_VERIFIED` ids resolve against the verified index/corpus;
 * `COUNSEL_SUPPLIED` ids (`counsel:<hash>`) are derived server-side from a counsel-typed
 * case title + citation and are never shown as verified. `SAVED_UNRESOLVED` (pinned list only)
 * marks a saved id that no longer resolves against the index or corpus.
 */
export type PrecedentSourceType =
  'SC_VERIFIED' | 'COUNSEL_SUPPLIED' | 'SAVED_UNRESOLVED' | (string & {});

/** Server ranking posture for a recommendation. */
export type PrecedentPostureTag = 'SUPPORTS_CLIENT' | 'DISTINGUISH' | (string & {});

/** `PrecedentSearchHitDTO` (`GET /precedents/search`). */
export interface PrecedentSearchHit {
  id: string;
  caseTitle: string;
  neutralCitation: string | null;
  reportedCitation: string | null;
  decisionDate: string | null;
  oneLineRatio: string | null;
  sourceType: PrecedentSourceType;
}

/** `RecommendedPrecedentDTO` (`GET /workspaces/{id}/precedents/recommended`). */
export interface RecommendedPrecedent {
  id: string;
  caseTitle: string;
  neutralCitation: string | null;
  reportedCitation: string | null;
  oneLineRatio: string | null;
  postureTag: PrecedentPostureTag | null;
  alreadyPinned: boolean;
  alreadyCitedInDraft: boolean;
  sourceType: PrecedentSourceType;
  readyToWeave: boolean;
}

/**
 * `PinnedPrecedentDTO` (`GET /workspaces/{id}/precedents/pinned`): every authority pinned to the
 * matter, newest first. The draft flags are only meaningful when the list was fetched with a
 * `draftId`.
 */
export interface PinnedPrecedent {
  id: string;
  caseTitle: string;
  neutralCitation: string | null;
  reportedCitation: string | null;
  oneLineRatio: string | null;
  sourceType: PrecedentSourceType;
  pinnedAt: string | null;
  alreadyCitedInDraft: boolean;
  readyToWeave: boolean;
}

/** `CounselCitationInput`: a counsel-typed authority (never treated as SC-verified). */
export interface CounselCitationInput {
  caseTitle: string;
  citation: string;
  twoLineRatio?: string | null;
}

/**
 * `PinPrecedentRequest`: send `authorityId` for a verified authority, or `caseTitle` + `citation`
 * (and optional `twoLineRatio`) for a counsel-supplied one. `draftId` also queues it as
 * ready-to-weave on that draft (no background rewrite).
 */
export interface PinPrecedentRequest {
  authorityId?: string | null;
  caseTitle?: string | null;
  citation?: string | null;
  twoLineRatio?: string | null;
  draftId?: string | null;
}

/** `PinPrecedentResponse`. */
export interface PinPrecedentResponse {
  pinned: boolean;
  authorityId: string;
  sourceType: PrecedentSourceType;
  caseTitle: string;
  citation: string;
  twoLineRatio: string;
  queuedForDraftId: string | null;
  /** The draft's full ready-to-weave list after queueing; empty when no `draftId` was sent. */
  readyToWeaveAuthorityIds: string[];
}

/** `DELETE /workspaces/{id}/precedents/{authorityId}` response body. */
export interface UnpinPrecedentResponse {
  unpinned: boolean;
  authorityId: string;
}

/** `WeaveMode`. The server allows at most 3 authorities per `SELECTED` weave. */
export type WeaveMode = 'SELECTED' | 'AI_PICK';

/** `WeavePrecedentsPreviewRequest`. A blank `targetBlockKey` lets the server pick GROUNDS / SUBMISSIONS. */
export interface WeavePrecedentsPreviewRequest {
  mode: WeaveMode;
  precedentIds?: string[];
  customCitations?: CounselCitationInput[];
  targetBlockKey?: string | null;
  instruction?: string | null;
}

/** `WovenAuthorityDTO`. */
export interface WovenAuthority {
  id: string;
  title: string;
  citation: string | null;
  sourceType: PrecedentSourceType;
  excerpt: string | null;
}

/**
 * `WeavePrecedentsPreviewResponse` (read-only; nothing is persisted). `targetBlockKey` is the
 * block's `aiBlockKey` when it has one, else its `blockId`. When no authority could be woven,
 * `proposedContent` equals `originalContent` and `wovenAuthorities` is empty.
 */
export interface WeavePrecedentsPreviewResponse {
  targetBlockKey: string;
  /** SHA-256 of `originalContent`; echo it as `expectedBaseBlockHash` on apply. */
  baseBlockHash: string;
  originalContent: string;
  proposedContent: string;
  wovenAuthorities: WovenAuthority[];
  crossReferenceWarning: string | null;
  firewallWarnings: string[];
}

/** `WeavePrecedentsApplyRequest`. A stale `expectedBaseBlockHash` is rejected with `409`. */
export interface WeavePrecedentsApplyRequest {
  targetBlockKey: string;
  expectedBaseBlockHash: string;
  approvedContent: string;
  wovenAuthorityIds: string[];
  counselSuppliedCitations: CounselCitationInput[];
}

/** `WeavePrecedentsApplyResponse`. `healthReport` is null when health could not be computed. */
export interface WeavePrecedentsApplyResponse {
  updatedBlock: DocumentBlock;
  verificationReport: DraftVerificationReport;
  healthReport: DraftHealthReport | null;
  version: number;
  renderedMarkdown: string;
}
