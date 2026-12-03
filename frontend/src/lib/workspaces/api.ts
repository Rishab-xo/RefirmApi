import { apiPath, type ApiClient } from '@/lib/api';
import type { InAppJudgmentDrawerResponse } from '@/lib/judgments/types';
import type {
  DocumentDetailSummary,
  DocumentType,
  LegalWorkspace,
  MatterDashboard,
  PartyPerspective,
  WorkspaceDetail,
  WorkspaceDocument,
  WorkspacePromptRequest,
  WorkspacePromptResponse,
  WorkspaceSummaryItem,
} from './types';

export type { PartyPerspective } from './types';

/** AI-backed calls can take a while. */
const AI_TIMEOUT_MS = 120_000;

// ─── Workspaces ───────────────────────────────────────────────────────────

export function listWorkspaces(client: ApiClient, signal?: AbortSignal) {
  return client.get<WorkspaceSummaryItem[]>('/workspaces', { signal });
}

export function getWorkspace(client: ApiClient, workspaceId: string, signal?: AbortSignal) {
  return client.get<WorkspaceDetail>(apiPath`/workspaces/${workspaceId}`, { signal });
}

export function deleteWorkspace(client: ApiClient, workspaceId: string) {
  return client.delete<void>(apiPath`/workspaces/${workspaceId}`, { responseType: 'none' });
}

/** Creates a fast "Quick Consult" workspace. `POST /workspaces/quick-consult` */
export function createQuickConsult(
  client: ApiClient,
  perspective: PartyPerspective = 'CLAIMANT_PETITIONER',
) {
  return client.post<LegalWorkspace>('/workspaces/quick-consult', { perspective });
}

export interface CreateCaseProjectInput {
  caseTitle: string;
  clientName: string;
  perspective: PartyPerspective;
}

/** Creates a formal matter ("Case Project"). `POST /workspaces/case-projects` */
export function createCaseProject(client: ApiClient, input: CreateCaseProjectInput) {
  return client.post<LegalWorkspace>('/workspaces/case-projects', input);
}

/** Converts a quick consult / temporary chat into a saved matter, in place. */
export function promoteWorkspace(
  client: ApiClient,
  workspaceId: string,
  input: CreateCaseProjectInput & { excludedDocumentIds?: string[] },
) {
  return client.post<unknown>(apiPath`/workspaces/${workspaceId}/promote`, {
    ...input,
    excludedDocumentIds: input.excludedDocumentIds ?? [],
  });
}

export function getMatterDashboard(client: ApiClient, workspaceId: string, signal?: AbortSignal) {
  return client.get<MatterDashboard>(apiPath`/workspaces/${workspaceId}/dashboard`, { signal });
}

// ─── Prompt router ────────────────────────────────────────────────────────

/**
 * Sends a prompt to the workspace router. Without a workspace the backend
 * creates one and returns its id in the response.
 */
export function submitWorkspacePrompt(
  client: ApiClient,
  workspaceId: string | null,
  request: WorkspacePromptRequest,
  signal?: AbortSignal,
) {
  const path = workspaceId ? apiPath`/workspaces/${workspaceId}/prompt` : '/workspaces/prompt';
  return client.post<WorkspacePromptResponse>(path, request, { signal, timeoutMs: AI_TIMEOUT_MS });
}

// ─── Documents ────────────────────────────────────────────────────────────

export const MAX_UPLOAD_BYTES = 5 * 1024 * 1024;

export function uploadDocument(
  client: ApiClient,
  workspaceId: string,
  file: File,
  documentType: DocumentType = 'EVIDENCE_OTHER',
) {
  const form = new FormData();
  form.append('file', file);
  form.append('documentType', documentType);
  return client.post<WorkspaceDocument>(apiPath`/workspaces/${workspaceId}/documents`, form, {
    timeoutMs: AI_TIMEOUT_MS,
  });
}

export function getDocumentSummary(
  client: ApiClient,
  workspaceId: string,
  documentId: string,
  signal?: AbortSignal,
) {
  return client.get<DocumentDetailSummary>(
    apiPath`/workspaces/${workspaceId}/documents/${documentId}/summary`,
    { signal },
  );
}

// ─── Authorities ──────────────────────────────────────────────────────────

export function getAuthorityDrawer(
  client: ApiClient,
  workspaceId: string,
  authorityId: string,
  signal?: AbortSignal,
) {
  return client.get<InAppJudgmentDrawerResponse>(
    apiPath`/workspaces/${workspaceId}/authorities/${authorityId}/drawer`,
    { signal, timeoutMs: 60_000 },
  );
}

export function saveAuthorityToMatter(client: ApiClient, workspaceId: string, authorityId: string) {
  return client.post<unknown>(apiPath`/workspaces/${workspaceId}/authorities/${authorityId}/save`);
}
