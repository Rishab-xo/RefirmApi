import { apiPath, type ApiClient } from '@/lib/api';
import { BoundedCache } from '@/lib/boundedCache';
import type {
  CitationMutation,
  DraftCitationMutationResult,
  InspectorResponse,
  InspectorTargetType,
  TemplateManifest,
  TemplateRecommendation,
  WorkspaceDraft,
} from './types';

const AI_TIMEOUT_MS = 120_000;

// ─── Templates (static catalogue; cached for the session) ─────────────────

const templateCache = new BoundedCache<TemplateManifest>(100);

export function listTemplates(client: ApiClient, signal?: AbortSignal) {
  return client.get<TemplateManifest[]>('/templates', { signal });
}

export async function getTemplate(client: ApiClient, templateId: string, signal?: AbortSignal) {
  const cached = templateCache.get(templateId);
  if (cached) return cached;
  const manifest = await client.get<TemplateManifest>(apiPath`/templates/${templateId}`, {
    signal,
  });
  templateCache.set(templateId, manifest);
  return manifest;
}

export function getTemplateRecommendations(
  client: ApiClient,
  workspaceId: string,
  signal?: AbortSignal,
) {
  return client.get<TemplateRecommendation[]>(
    apiPath`/workspaces/${workspaceId}/templates/recommendations`,
    { signal },
  );
}

// ─── Drafts ───────────────────────────────────────────────────────────────

export function listDrafts(client: ApiClient, workspaceId: string, signal?: AbortSignal) {
  return client.get<WorkspaceDraft[]>(apiPath`/workspaces/${workspaceId}/drafts`, { signal });
}

export function getDraft(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  signal?: AbortSignal,
) {
  return client.get<WorkspaceDraft>(apiPath`/workspaces/${workspaceId}/drafts/${draftId}`, {
    signal,
  });
}

/** Creates v1 of a draft from a template (deterministic, no AI). */
export function initializeDraft(client: ApiClient, workspaceId: string, templateId: string) {
  return client.post<WorkspaceDraft>(apiPath`/workspaces/${workspaceId}/drafts`, {
    templateId,
    userProvidedOverrides: {},
  });
}

export function updateDraftParticulars(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  particulars: Record<string, string>,
) {
  return client.patch<WorkspaceDraft>(
    apiPath`/workspaces/${workspaceId}/drafts/${draftId}/particulars`,
    particulars,
  );
}

/** Drafts every unlocked AI narrative block. */
export function populateAiBlocks(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  customLawyerInstruction: string,
) {
  return client.post<WorkspaceDraft>(
    apiPath`/workspaces/${workspaceId}/drafts/${draftId}/ai-populate`,
    { customLawyerInstruction },
    { timeoutMs: AI_TIMEOUT_MS },
  );
}

export function refineAiBlock(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  blockKey: string,
  input: { lawyerInstruction: string; lockAfterRefine: boolean },
) {
  return client.post<WorkspaceDraft>(
    apiPath`/workspaces/${workspaceId}/drafts/${draftId}/blocks/${blockKey}/refine`,
    input,
    { timeoutMs: AI_TIMEOUT_MS },
  );
}

export function updateAiBlock(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  blockKey: string,
  input: { manualMarkdownContent: string; lockBlock: boolean },
) {
  return client.patch<WorkspaceDraft>(
    apiPath`/workspaces/${workspaceId}/drafts/${draftId}/blocks/${blockKey}`,
    input,
  );
}

// ─── Inspector ────────────────────────────────────────────────────────────

export function getInspector(
  client: ApiClient,
  workspaceId: string,
  targetType: InspectorTargetType,
  targetId: string | null,
  signal?: AbortSignal,
) {
  return client.get<InspectorResponse>(apiPath`/workspaces/${workspaceId}/inspector`, {
    signal,
    query: { targetType, targetId: targetId ?? undefined },
  });
}

export function mutateDraftCitation(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  mutation: CitationMutation,
) {
  return client.post<DraftCitationMutationResult>(
    apiPath`/workspaces/${workspaceId}/drafts/${draftId}/citations/mutate`,
    mutation,
    { timeoutMs: AI_TIMEOUT_MS },
  );
}

/** Mutates citations of an argument sheet. Response shape is defined with the Arguments studio. */
export function mutateArgumentCitation(
  client: ApiClient,
  workspaceId: string,
  sheetId: string,
  mutation: Omit<CitationMutation, 'targetBlockKey'>,
) {
  return client.post<{ inspector?: InspectorResponse } & Record<string, unknown>>(
    apiPath`/workspaces/${workspaceId}/arguments/${sheetId}/citations/mutate`,
    mutation,
    { timeoutMs: AI_TIMEOUT_MS },
  );
}

export { countOccurrences, safeFileName } from './text';
