import { ApiError, type ApiClient } from '@/lib/api';

export interface PipelineBriefRequest {
  userNarrative: string;
  /** Optional forum/location hint; the backend infers it from the narrative when empty. */
  location?: string;
}

export interface PipelineBriefResult {
  brief: string;
  location: string;
}

/** AI reasoning can take a while under load. */
const PIPELINE_TIMEOUT_MS = 90_000;

/**
 * Runs the two-pass legal pipeline (fact extraction → statute retrieval →
 * reasoning) and returns the generated brief as Markdown.
 * `POST /triage/pipeline-brief`
 */
export async function submitPipelineBrief(
  client: ApiClient,
  request: PipelineBriefRequest,
  signal?: AbortSignal,
): Promise<PipelineBriefResult> {
  const response = await client.post<unknown>(
    '/triage/pipeline-brief',
    { userNarrative: request.userNarrative, location: request.location?.trim() ?? '' },
    { signal, timeoutMs: PIPELINE_TIMEOUT_MS },
  );

  const data = (typeof response === 'object' && response !== null ? response : {}) as Record<
    string,
    unknown
  >;
  const brief = typeof data.brief === 'string' ? data.brief : '';
  if (!brief.trim()) {
    throw new ApiError('server', 'The legal assessment came back empty. Please try again.');
  }

  return {
    brief,
    location: typeof data.location === 'string' ? data.location : (request.location ?? ''),
  };
}

/** Renders the brief Markdown to a PDF on the server. `POST /export/pdf` */
export function exportBriefPdf(client: ApiClient, markdownBrief: string): Promise<Blob> {
  return client.post<Blob>(
    '/export/pdf',
    { markdownBrief },
    { responseType: 'blob', timeoutMs: 60_000 },
  );
}
