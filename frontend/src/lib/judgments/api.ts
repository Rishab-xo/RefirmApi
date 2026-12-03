import { apiPath, type ApiClient } from '@/lib/api';
import type {
  CitationDirection,
  CitationTreatmentFilter,
  InAppJudgmentDrawerResponse,
  JudgmentSearchResponse,
  RelatedCitationPageResponse,
  RelatedJudgmentsResponse,
  TopicDetailResponse,
  TopicSummaryItem,
} from './types';

/** Public Judgments Library endpoints (`/judgments/**` — no sign-in required). */

export function getJudgmentTopics(client: ApiClient, signal?: AbortSignal) {
  return client.get<TopicSummaryItem[]>('/judgments/topics', { signal });
}

export interface TopicDetailParams {
  issue?: string;
  court?: string;
  q?: string;
  limit?: number;
}

export function getTopicDetail(
  client: ApiClient,
  topicSlug: string,
  params: TopicDetailParams,
  signal?: AbortSignal,
) {
  return client.get<TopicDetailResponse>(apiPath`/judgments/topics/${topicSlug}`, {
    signal,
    query: {
      issue: params.issue || undefined,
      court: params.court || undefined,
      q: params.q || undefined,
      limit: params.limit,
    },
  });
}

export interface JudgmentSearchParams {
  q?: string;
  domain?: string;
  court?: string;
  topic?: string;
  issue?: string;
  limit?: number;
}

export function searchJudgments(
  client: ApiClient,
  params: JudgmentSearchParams,
  signal?: AbortSignal,
) {
  return client.get<JudgmentSearchResponse>('/judgments/search', {
    signal,
    query: {
      q: params.q || undefined,
      domain: params.domain || undefined,
      court: params.court || undefined,
      topic: params.topic || undefined,
      issue: params.issue || undefined,
      limit: params.limit,
    },
  });
}

export function getJudgmentDrawer(client: ApiClient, authorityId: string, signal?: AbortSignal) {
  return client.get<InAppJudgmentDrawerResponse>(apiPath`/judgments/${authorityId}/drawer`, {
    signal,
    // Full judgment text can be large.
    timeoutMs: 60_000,
  });
}

export function getRelatedJudgments(
  client: ApiClient,
  authorityId: string,
  limit = 15,
  signal?: AbortSignal,
) {
  return client.get<RelatedJudgmentsResponse>(apiPath`/judgments/${authorityId}/related`, {
    signal,
    query: { limit },
  });
}

export interface RelatedCitationsPageParams {
  direction: CitationDirection;
  treatment: CitationTreatmentFilter;
  offset: number;
  limit: number;
}

export function getRelatedCitationsPage(
  client: ApiClient,
  authorityId: string,
  params: RelatedCitationsPageParams,
  signal?: AbortSignal,
) {
  return client.get<RelatedCitationPageResponse>(
    apiPath`/judgments/${authorityId}/related/citations`,
    { signal, query: { ...params } },
  );
}
