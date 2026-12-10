/**
 * Types mirroring the Spring Boot workspace DTOs
 * (`com.app.refirm.workspace.*`, `com.app.refirm.dashboard.dto.MatterDashboardDTOs`).
 * Keep in sync with the backend records.
 */

import type { IracBrief, JudgmentAuthorityCard } from '@/lib/judgments/types';

export type WorkspaceMode = 'QUICK_CONSULT' | 'CASE_PROJECT';

export type PartyPerspective =
  'CLAIMANT_PETITIONER' | 'OPPOSITE_PARTY_RESPONDENT' | 'NEUTRAL_EVALUATOR';

export const PERSPECTIVE_LABELS: Record<PartyPerspective, string> = {
  CLAIMANT_PETITIONER: 'Claimant / Petitioner',
  OPPOSITE_PARTY_RESPONDENT: 'Opposite Party / Respondent',
  NEUTRAL_EVALUATOR: 'Neutral Evaluator',
};

export type LegalDomain =
  | 'BANKING'
  | 'CIVIL_PROPERTY'
  | 'CONSTITUTIONAL'
  | 'CONSUMER'
  | 'CORPORATE'
  | 'CRIMINAL'
  | 'CYBER'
  | 'EMPLOYMENT'
  | 'ENVIRONMENTAL'
  | 'FAMILY'
  | 'IP'
  | 'TAXATION'
  | 'TENANCY'
  | 'UNKNOWN';

export type PromptExecutionMode = 'AUTO' | 'DRAFT' | 'RESEARCH' | 'ARGUMENTS' | 'QUERY' | 'REVIEW';

export type DocumentType =
  | 'INVOICE_RECEIPT'
  | 'LEGAL_NOTICE'
  | 'IMPUGNED_ORDER'
  | 'FIR_CHARGESHEET'
  | 'CONTRACT_AGREEMENT'
  | 'JUDGMENT_PRECEDENT'
  | 'EVIDENCE_OTHER';

export type IngestionStatus = 'PENDING' | 'PROCESSING' | 'READY' | 'FAILED_LOW_QUALITY';

/** The structured facts are large and evolving; consumers read them defensively. */
export interface CaseFactLedger {
  version: number;
  extractedFacts: Record<string, unknown> | null;
  ruleEvaluationFacts: Record<string, unknown> | null;
  lawyerLockedFields: string[];
  lastUpdatedAt: string | null;
}

export interface ConversationTurn {
  role: 'USER' | 'AI' | (string & {});
  message: string;
  timestamp: string | null;
}

export interface LegalWorkspace {
  workspaceId: string;
  mode: WorkspaceMode;
  partyPerspective: PartyPerspective;
  title: string | null;
  clientName: string | null;
  primaryDomain: LegalDomain | null;
  factLedger: CaseFactLedger | null;
  latestBriefMarkdown: string | null;
  chatHistory: ConversationTurn[];
  createdAt: string | null;
  updatedAt: string | null;
  promotedAt: string | null;
  temporary: boolean;
}

export interface WorkspaceSummaryItem {
  workspaceId: string;
  mode: WorkspaceMode;
  title: string | null;
  linkedMatterTitle: string | null;
  clientName: string | null;
  primaryDomain: LegalDomain | null;
  partyPerspective: PartyPerspective;
  updatedAt: string | null;
  hasArgumentSheet: boolean | null;
  cnrNumber?: string | null;
  caseNumber?: string | null;
  courtName?: string | null;
  litigationStage?: string | null;
  nextHearingDate?: string | null;
}

export interface DocumentOkfManifest {
  executiveGist: string;
  keyEntities: string[];
  importantDates: string[];
  monetaryAmounts: string[];
  topicPagePins: Record<string, number[]>;
}

export interface StructuredDocumentSummary {
  detectedType: DocumentType | null;
  title: string | null;
  executiveGist: string;
  chronologyOfEvents: string[];
  keyPartiesAndRoles: string[];
  financialAndReliefFigures: string[];
  iracBrief: IracBrief | null;
}

export interface WorkspaceDocumentSummary {
  documentId: string;
  fileName: string;
  documentType: DocumentType;
  totalPages: number;
  ingestionStatus: IngestionStatus;
  includedInCaseContext: boolean;
  okfManifest: DocumentOkfManifest | null;
  createdAt: string | null;
}

export interface WorkspaceDocument {
  documentId: string;
  workspaceId: string;
  fileName: string;
  documentType: DocumentType;
  totalPages: number;
  ingestionStatus: IngestionStatus;
  includedInCaseContext: boolean;
  okfManifest: DocumentOkfManifest | null;
  structuredSummary: StructuredDocumentSummary | null;
  updatedFactLedgerVersion: number;
}

export interface DocumentDetailSummary {
  documentId: string;
  fileName: string;
  okfManifest: DocumentOkfManifest | null;
  structuredSummary: StructuredDocumentSummary | null;
}

export interface WorkspaceDetail {
  workspace: LegalWorkspace;
  documents: WorkspaceDocumentSummary[];
}

export interface NextStepSuggestionCard {
  id: string;
  iconType: 'DRAFT' | 'ARGS' | 'BOOK_RESEARCH' | 'CHAT' | (string & {});
  label: string;
  actionType:
    'INITIALIZE_TEMPLATE_DRAFT' | 'OPEN_ARGUMENT_SHEET' | 'RUN_FOLLOWUP_PROMPT' | (string & {});
  templateId: string | null;
  followupPrompt: string | null;
  creditCostBadge: string | null;
}

export interface PromptCitationItem {
  documentId: string;
  fileName: string;
  pageNumber: number;
  matchedTopic: string;
}

export interface PromptCreatedArtifact {
  artifactType: 'DRAFT' | 'ARGUMENT_SHEET' | (string & {});
  artifactId: string;
  title: string | null;
  version: number;
}

export interface WorkspacePromptRequest {
  promptText: string;
  executionMode: PromptExecutionMode;
  responseLanguage: string;
  locationHint?: string;
  partyPerspective?: PartyPerspective | null;
  temporary: boolean;
}

export interface WorkspacePromptResponse {
  workspaceId: string | null;
  mode: WorkspaceMode | null;
  partyPerspective: PartyPerspective | null;
  resolvedDomain: LegalDomain | null;
  answerMarkdown: string | null;
  factLedger: CaseFactLedger | null;
  citations: PromptCitationItem[];
  createdArtifact: PromptCreatedArtifact | null;
  whatIsNextCards: NextStepSuggestionCard[];
}

export interface CourtCaseTracked {
  cnrNumber: string | null;
  courtName: string | null;
  nextHearingDate: string | null;
  status: string | null;
}

export interface MatterChatThread {
  /** The workspace that holds this chat. */
  chatThreadId: string;
  title: string;
  subtitleBadges: string[];
  updatedAt: string | null;
}

export interface MatterDraftSummary {
  draftId: string;
  title: string;
  version: number;
  updatedAt: string | null;
}

export interface MatterArgumentSheetSummary {
  sheetId: string;
  title: string;
  version: number;
  stale: boolean;
  updatedAt: string | null;
}

export interface MatterDashboard {
  workspaceId: string;
  title: string | null;
  clientName: string | null;
  primaryDomain: LegalDomain | null;
  partyPerspective: PartyPerspective | null;
  statsSubtitle: {
    chatsCount: number;
    filesCount: number;
    draftsCount: number;
    authoritiesCount: number;
  } | null;
  factLedger: CaseFactLedger | null;
  courtCasesTracked: CourtCaseTracked[];
  chats: MatterChatThread[];
  files: WorkspaceDocument[];
  drafts: MatterDraftSummary[];
  argumentSheets: MatterArgumentSheetSummary[];
  authorities: JudgmentAuthorityCard[];
}
