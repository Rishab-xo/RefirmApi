import { apiPath, type ApiClient } from '@/lib/api';
import type { PartyPerspective } from '@/lib/workspaces/types';

/** Mirrors `com.app.refirm.arguments.*` DTOs. Keep in sync with the backend. */

export interface FramedLegalIssue {
  issueId: string;
  questionFramed: string;
  burdenOfProof: string | null;
}

export interface ArgumentSubmission {
  submissionId: string;
  title: string;
  legalProposition: string;
  pinnedStatutes: string[];
  pinnedPrecedents: string[];
  verifiedEvidenceAnchor: string | null;
  evidentiaryGapWarning: string | null;
}

export interface ArgumentDossier {
  openingPitch60Seconds: string;
  framedIssues: FramedLegalIssue[];
  coreSubmissions: ArgumentSubmission[];
  rebuttalMatrix: Array<{
    rebuttalId: string;
    anticipatedOppositeArgument: string;
    ourCounterRebuttal: string;
    statutoryOrEvidentiaryAnchor: string | null;
  }>;
  benchGrillQuestions: Array<{
    questionFromJudge: string;
    recommendedCourtroomAnswer: string;
    authorityPin: string | null;
  }>;
  preHearingEvidenceChecklist: string[];
}

export interface ArgumentSheet {
  sheetId: string;
  workspaceId: string;
  title: string;
  partyPerspective: PartyPerspective;
  version: number;
  versionChangeSummary: string | null;
  sourceFactLedgerVersion: number;
  argumentDossier: ArgumentDossier | null;
  lockedSubmissionIds: string[];
  renderedMarkdown: string;
  stale: boolean;
  staleReasonBanner: string | null;
  createdAt: string | null;
  updatedAt: string | null;
}

const AI_TIMEOUT_MS = 120_000;

export function listArgumentSheets(client: ApiClient, workspaceId: string, signal?: AbortSignal) {
  return client.get<ArgumentSheet[]>(apiPath`/workspaces/${workspaceId}/arguments`, { signal });
}

export function getArgumentSheet(
  client: ApiClient,
  workspaceId: string,
  sheetId: string,
  signal?: AbortSignal,
) {
  return client.get<ArgumentSheet>(apiPath`/workspaces/${workspaceId}/arguments/${sheetId}`, {
    signal,
  });
}

export interface GenerateArgumentSheetInput {
  partyPerspective: PartyPerspective;
  customFocusInstruction?: string | null;
  title?: string | null;
}

export function generateArgumentSheet(
  client: ApiClient,
  workspaceId: string,
  input: GenerateArgumentSheetInput,
) {
  return client.post<ArgumentSheet>(apiPath`/workspaces/${workspaceId}/arguments`, input, {
    timeoutMs: AI_TIMEOUT_MS,
  });
}

/** Adds a counter-rebuttal to an opposing contention. */
export function appendRebuttal(
  client: ApiClient,
  workspaceId: string,
  sheetId: string,
  oppositePartyContention: string,
) {
  return client.post<ArgumentSheet>(
    apiPath`/workspaces/${workspaceId}/arguments/${sheetId}/rebuttals`,
    { oppositePartyContention },
    { timeoutMs: AI_TIMEOUT_MS },
  );
}

export const ARGUMENT_DOMAINS = [
  { value: 'GENERAL_CIVIL', label: 'General Civil Litigation' },
  { value: 'CRIMINAL_DEFENSE', label: 'Criminal Law & Defence' },
  { value: 'CONSTITUTIONAL_WRIT', label: 'Constitutional & Writ' },
  { value: 'PROPERTY_REAL_ESTATE', label: 'Property & Real Estate' },
  { value: 'FAMILY_MATRIMONIAL', label: 'Family & Matrimonial' },
  { value: 'CONSUMER_PROTECTION', label: 'Consumer Protection' },
  { value: 'CORPORATE_COMMERCIAL', label: 'Corporate & Commercial' },
  { value: 'INSOLVENCY_BANKRUPTCY', label: 'Insolvency & Bankruptcy (IBC)' },
  { value: 'LABOUR_EMPLOYMENT', label: 'Labour & Employment' },
  { value: 'TAX_REVENUE', label: 'Tax & Revenue' },
  { value: 'TRADEMARK_IP', label: 'Trademark & Intellectual Property' },
  { value: 'CYBER_IT_LAW', label: 'Cyber & IT Law' },
  { value: 'ARBITRATION_ADR', label: 'Arbitration & ADR' },
] as const;

export type ArgumentDomain = (typeof ARGUMENT_DOMAINS)[number]['value'];

/** Adds the session context the argument prompt router expects. */
export function buildArgumentPrompt(
  text: string,
  context: { domainLabel: string; perspectiveLabel: string; matterTitle: string },
): string {
  return `[Domain: ${context.domainLabel}] [Perspective: ${context.perspectiveLabel}] [Matter: ${context.matterTitle}]\n\n${text}`;
}
