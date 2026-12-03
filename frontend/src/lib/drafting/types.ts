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

export interface WorkspaceDraft {
  draftId: string;
  workspaceId: string;
  templateId: string;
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
