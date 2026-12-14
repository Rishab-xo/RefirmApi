import { apiPath, type ApiClient } from '@/lib/api';
import { BoundedCache } from '@/lib/boundedCache';
import type {
  BlockCommandRequest,
  BlockCommandResponse,
  CitationMutation,
  CourtFormatProfile,
  DocumentBlock,
  DraftHealthReport,
  DraftCitationMutationResult,
  InspectorResponse,
  InspectorTargetType,
  PinPrecedentRequest,
  PinnedPrecedent,
  PinPrecedentResponse,
  PrecedentSearchHit,
  RecommendedPrecedent,
  TemplateManifest,
  TemplateRecommendation,
  UnpinPrecedentResponse,
  WeavePrecedentsApplyRequest,
  WeavePrecedentsApplyResponse,
  WeavePrecedentsPreviewRequest,
  WeavePrecedentsPreviewResponse,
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

/**
 * Drafts every unlocked AI narrative block synchronously.
 * @deprecated Use `populateAiBlocksAsync` + polling; long runs can exceed the request timeout.
 */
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

/**
 * Queues population of every unlocked AI block (`202 Accepted`). The returned draft is
 * already `POPULATING`; poll `getDraft` until `populationStatus` is `COMPLETED` or `FAILED`.
 * A `409` means a run is already in progress for this draft.
 */
export function populateAiBlocksAsync(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  customLawyerInstruction: string,
  signal?: AbortSignal,
) {
  return client.post<WorkspaceDraft>(
    apiPath`/workspaces/${workspaceId}/drafts/${draftId}/ai-populate-async`,
    { customLawyerInstruction },
    { signal },
  );
}

export function getDraftHealth(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  signal?: AbortSignal,
) {
  return client.get<DraftHealthReport>(
    apiPath`/workspaces/${workspaceId}/drafts/${draftId}/health`,
    { signal },
  );
}

/**
 * Replaces the draft's full block array (bumps the version). The server stores each block's
 * `rawContent` and `locked` exactly as sent, so callers must send locked blocks unchanged.
 * Rejected with `409` while the draft is populating.
 */
export function replaceDocumentBlocks(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  input: {
    blocks: DocumentBlock[];
    title?: string | null;
    courtFormatProfile?: CourtFormatProfile | null;
  },
) {
  return client.put<WorkspaceDraft>(
    apiPath`/workspaces/${workspaceId}/drafts/${draftId}/blocks`,
    input,
  );
}

export function updateCourtFormatProfile(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  courtFormatProfile: CourtFormatProfile,
) {
  return client.patch<WorkspaceDraft>(
    apiPath`/workspaces/${workspaceId}/drafts/${draftId}/format-profile`,
    { courtFormatProfile },
  );
}

/**
 * Runs a surgical AI command on one block. `blockId` may be the block's `blockId` or `aiBlockKey`.
 * Preview-only unless `applyImmediately` is true; applying a locked block is rejected with `409`.
 */
export function executeBlockCommand(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  blockId: string,
  request: BlockCommandRequest,
  signal?: AbortSignal,
) {
  return client.post<BlockCommandResponse>(
    apiPath`/workspaces/${workspaceId}/drafts/${draftId}/blocks/${blockId}/command`,
    request,
    { timeoutMs: AI_TIMEOUT_MS, signal },
  );
}

/** Imports a `.docx` as a new server draft (`201 Created`, `sourceType: IMPORTED_DOCX`). */
export function importDocxDraft(
  client: ApiClient,
  workspaceId: string,
  file: File,
  options: { title?: string; courtFormatProfile?: CourtFormatProfile } = {},
) {
  const form = new FormData();
  form.append('file', file);
  if (options.title?.trim()) form.append('title', options.title.trim());
  if (options.courtFormatProfile) form.append('courtFormatProfile', options.courtFormatProfile);
  // No Content-Type header: the client lets the browser set the multipart boundary.
  return client.post<WorkspaceDraft>(apiPath`/workspaces/${workspaceId}/drafts/import-docx`, form, {
    timeoutMs: AI_TIMEOUT_MS,
  });
}

export type DraftExportFormat = 'docx' | 'pdf';

/** Downloads the court-formatted export rendered by the server from the saved blocks. */
export function exportDraftFile(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  format: DraftExportFormat,
  fallbackFilename: string,
  options: { profile?: CourtFormatProfile; signal?: AbortSignal } = {},
) {
  const path =
    format === 'pdf'
      ? apiPath`/workspaces/${workspaceId}/drafts/${draftId}/export/pdf`
      : apiPath`/workspaces/${workspaceId}/drafts/${draftId}/export/docx`;
  return client.requestBlobWithFilename(path, fallbackFilename, {
    query: { profile: options.profile },
    signal: options.signal,
    timeoutMs: AI_TIMEOUT_MS,
  });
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

// ─── Precedents (`PrecedentWeaveController`) ──────────────────────────────

/** The server rejects shorter queries with `400`; they are never sent. */
export const MIN_PRECEDENT_QUERY_LENGTH = 2;

/**
 * Fast case-title / citation lookup over the verified precedent index (no LLM).
 * Resolves to `[]` without a request when the trimmed query is shorter than 2 characters.
 */
export async function searchPrecedents(
  client: ApiClient,
  q: string,
  limit = 10,
  signal?: AbortSignal,
): Promise<PrecedentSearchHit[]> {
  const query = q.trim();
  if (query.length < MIN_PRECEDENT_QUERY_LENGTH) return [];
  return client.get<PrecedentSearchHit[]>('/precedents/search', {
    query: { q: query, limit },
    signal,
  });
}

/** Matter-ranked shortlist (0 LLM calls). `draftId` adds pinned / cited / ready-to-weave flags. */
export function getRecommendedPrecedents(
  client: ApiClient,
  workspaceId: string,
  draftId?: string | null,
  limit = 8,
  signal?: AbortSignal,
) {
  return client.get<RecommendedPrecedent[]>(
    apiPath`/workspaces/${workspaceId}/precedents/recommended`,
    { query: { draftId: draftId ?? undefined, limit }, signal },
  );
}

/**
 * Every authority pinned to the matter (verified and counsel-supplied), newest first. With
 * `draftId` (which must belong to the workspace) each row carries that draft's cited and
 * ready-to-weave flags.
 */
export function listPinnedPrecedents(
  client: ApiClient,
  workspaceId: string,
  draftId?: string | null,
  signal?: AbortSignal,
) {
  return client.get<PinnedPrecedent[]>(apiPath`/workspaces/${workspaceId}/precedents/pinned`, {
    query: { draftId: draftId ?? undefined },
    signal,
  });
}

/**
 * Pins a verified authority (`authorityId`) or a counsel-supplied one (`caseTitle` + `citation`)
 * to the matter. With `draftId` it is also queued as ready-to-weave on that draft; nothing is
 * rewritten in the background.
 */
export function pinPrecedent(client: ApiClient, workspaceId: string, payload: PinPrecedentRequest) {
  return client.post<PinPrecedentResponse>(
    apiPath`/workspaces/${workspaceId}/precedents/pin`,
    payload,
  );
}

/** Unpins an authority from the matter; with `draftId` it is also removed from that draft's queue. */
export function unpinPrecedent(
  client: ApiClient,
  workspaceId: string,
  authorityId: string,
  draftId?: string | null,
) {
  return client.delete<UnpinPrecedentResponse>(
    apiPath`/workspaces/${workspaceId}/precedents/${authorityId}`,
    { query: { draftId: draftId ?? undefined } },
  );
}

/**
 * Read-only weave preview for one block (the server persists nothing). Rejected with `409` while
 * the draft is populating or when the target block is locked.
 */
export function previewWeavePrecedents(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  payload: WeavePrecedentsPreviewRequest,
  signal?: AbortSignal,
) {
  return client.post<WeavePrecedentsPreviewResponse>(
    apiPath`/workspaces/${workspaceId}/drafts/${draftId}/weave-precedents/preview`,
    payload,
    { timeoutMs: AI_TIMEOUT_MS, signal },
  );
}

/**
 * Applies an approved weave to exactly one block. `409` when the block changed since the preview
 * (hash mismatch), is locked, or the draft is populating.
 */
export function applyWeavePrecedents(
  client: ApiClient,
  workspaceId: string,
  draftId: string,
  payload: WeavePrecedentsApplyRequest,
) {
  return client.post<WeavePrecedentsApplyResponse>(
    apiPath`/workspaces/${workspaceId}/drafts/${draftId}/weave-precedents/apply`,
    payload,
  );
}

export { countOccurrences, safeFileName } from './text';
