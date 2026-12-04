'use client';

import { BookOpen, Check, ChevronRight, Copy, RefreshCw, Scale } from 'lucide-react';
import Link from 'next/link';
import { usePathname, useRouter, useSearchParams } from 'next/navigation';
import {
  useCallback,
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
} from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button, buttonClassName } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { SearchInput, Select } from '@/components/ui/Field';
import { PageHeader } from '@/components/ui/PageHeader';
import { StateView } from '@/components/ui/StateView';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { isAbortError, useApiClient } from '@/lib/api';
import { cn } from '@/lib/cn';
import { getJudgmentTopics, getTopicDetail, searchJudgments } from '@/lib/judgments/api';
import {
  ALL_ISSUES,
  COURTS,
  DEFAULT_COURT,
  DEFAULT_DOMAIN,
  DOMAINS,
  MAX_QUERY_LENGTH,
  RESULTS_LIMIT,
  findCourt,
  findDomain,
  formatActSectionTuple,
  judgmentHref,
  parseLibraryFilters,
  rememberLibraryFilters,
  sanitizeQuery,
  serializeLibraryFilters,
  type LibraryFilters,
} from '@/lib/judgments/library';
import type { JudgmentAuthorityCard, TopicDetailResponse } from '@/lib/judgments/types';

const SEARCH_DEBOUNCE_MS = 280;

interface LibraryResults {
  topicDetail: TopicDetailResponse | null;
  judgments: JudgmentAuthorityCard[];
  total: number;
}

export function JudgmentsLibrary() {
  const router = useRouter();
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const client = useApiClient();
  const { copy, copiedKey } = useCopyToClipboard();

  // The URL is the single source of truth for filters (shareable, back-button friendly).
  const filtersKey = searchParams.toString();
  const filters = useMemo(() => parseLibraryFilters(new URLSearchParams(filtersKey)), [filtersKey]);

  // Local text box state; committed to the URL after a short pause or on Enter.
  const [searchInput, setSearchInput] = useState(filters.q);
  const [syncedQuery, setSyncedQuery] = useState(filters.q);
  if (syncedQuery !== filters.q) {
    // The URL changed from outside (back/forward, link): reflect it in the box.
    setSyncedQuery(filters.q);
    setSearchInput(filters.q);
  }

  const debounceRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const cancelDebounce = () => {
    if (debounceRef.current) {
      clearTimeout(debounceRef.current);
      debounceRef.current = null;
    }
  };
  useEffect(() => cancelDebounce, []);

  const navigate = useCallback(
    (next: LibraryFilters) => {
      router.replace(`${pathname}${serializeLibraryFilters(next)}`, { scroll: false });
    },
    [router, pathname],
  );

  /** Applies filter changes, always committing whatever is currently typed in the search box. */
  const applyFilters = (changes: Partial<LibraryFilters>) => {
    cancelDebounce();
    navigate({ ...filters, q: sanitizeQuery(searchInput), ...changes });
  };

  useEffect(() => {
    rememberLibraryFilters(filters);
  }, [filters]);

  // ─── Data ────────────────────────────────────────────────────────────────

  const topicsFetcher = useCallback(
    (signal: AbortSignal) => getJudgmentTopics(client, signal),
    [client],
  );
  const { data: topics } = useAsyncResource(topicsFetcher);

  const court = findCourt(filters.court);
  const domain = findDomain(filters.domain);

  const resultsFetcher = useCallback(
    async (signal: AbortSignal): Promise<LibraryResults> => {
      const issue = filters.issue !== ALL_ISSUES ? filters.issue : '';

      if (filters.topic) {
        try {
          const detail = await getTopicDetail(
            client,
            filters.topic,
            { issue, court: filters.court, q: filters.q, limit: RESULTS_LIMIT },
            signal,
          );
          return {
            topicDetail: detail,
            judgments: detail.judgments,
            total: detail.judgments.length,
          };
        } catch (error) {
          if (isAbortError(error)) throw error;
          // Topic lookup failed: fall back to a filtered search below.
        }
      }

      const response = await searchJudgments(
        client,
        {
          q: filters.q,
          court: filters.court,
          domain: filters.domain !== DEFAULT_DOMAIN ? filters.domain : '',
          topic: filters.topic,
          issue,
          limit: RESULTS_LIMIT,
        },
        signal,
      );
      return {
        topicDetail: null,
        judgments: response.results,
        total: response.totalResults || response.results.length,
      };
    },
    [client, filters],
  );
  const results = useAsyncResource(court.active ? resultsFetcher : null);

  const topicDetail = results.data?.topicDetail ?? null;
  const judgments = results.data?.judgments ?? [];
  const totalMatches = results.data?.total ?? court.count;

  const visibleTopics = useMemo(() => {
    const list = topics ?? [];
    return filters.domain === DEFAULT_DOMAIN
      ? list
      : list.filter((t) => t.primaryDomain === filters.domain);
  }, [topics, filters.domain]);

  // ─── Handlers ────────────────────────────────────────────────────────────

  const handleSearchChange = (value: string) => {
    setSearchInput(value);
    cancelDebounce();
    debounceRef.current = setTimeout(() => {
      debounceRef.current = null;
      navigate({ ...filters, q: sanitizeQuery(value) });
    }, SEARCH_DEBOUNCE_MS);
  };

  const handleSearchKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key === 'Enter') applyFilters({});
  };

  const clearQuery = () => {
    setSearchInput('');
    applyFilters({ q: '' });
  };

  const resetAll = () => {
    cancelDebounce();
    setSearchInput('');
    navigate({ court: filters.court, domain: DEFAULT_DOMAIN, topic: '', issue: ALL_ISSUES, q: '' });
  };

  const courtSelectId = useId();
  const isSearching = filters.q !== '';
  const hasNarrowingFilter =
    filters.domain !== DEFAULT_DOMAIN || Boolean(filters.topic) || filters.issue !== ALL_ISSUES;

  return (
    <div className="mx-auto max-w-[1320px] px-4 pt-10 pb-16 sm:px-6">
      {/* ─── HEADER & COURT SELECTOR ─── */}
      <PageHeader
        eyebrow="Verified Precedent Library"
        title={topicDetail?.title ?? `${court.shortName} Judgments`}
        subtitle={
          topicDetail?.subtitle ??
          'Search verified Indian precedents by case title, statutory section, or legal proposition.'
        }
        actions={
          <div className="flex flex-wrap items-center gap-3">
            <label htmlFor={courtSelectId} className="sr-only">
              Court jurisdiction
            </label>
            <Select
              id={courtSelectId}
              className="w-auto min-w-[220px]"
              value={filters.court}
              onChange={(event) =>
                applyFilters({ court: event.target.value, topic: '', issue: ALL_ISSUES })
              }
            >
              {COURTS.map((option) => (
                <option key={option.code} value={option.code}>
                  {option.active
                    ? `${option.name} (${option.count.toLocaleString('en-IN')})`
                    : `${option.name} (Coming soon)`}
                </option>
              ))}
            </Select>
          </div>
        }
      />

      {/* ─── SEARCH & STATUS STRIP ─── */}
      <div className="mb-6 flex flex-col gap-3">
        <div className="max-w-[760px]" role="search">
          <SearchInput
            aria-label={`Search ${court.shortName} judgments`}
            placeholder="Search judgments, sections, or keywords…"
            maxLength={MAX_QUERY_LENGTH}
            value={searchInput}
            onChange={(event) => handleSearchChange(event.target.value)}
            onKeyDown={handleSearchKeyDown}
            onClear={clearQuery}
          />
        </div>

        <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-gray-500">
          <span className="font-semibold text-gray-900">{court.name}</span>
          <span aria-hidden="true">·</span>
          <span>
            {court.active
              ? `${totalMatches.toLocaleString('en-IN')} judgments indexed`
              : 'Jurisdiction onboarding'}
          </span>
          {court.active && (
            <>
              <span aria-hidden="true">·</span>
              <span className="font-semibold text-success-700">Full-text reader available</span>
            </>
          )}
          {hasNarrowingFilter && (
            <>
              <span aria-hidden="true">·</span>
              <button
                type="button"
                className="inline-flex items-center gap-1 font-semibold text-accent-600 transition-colors hover:text-accent-700"
                onClick={resetAll}
              >
                <span>Clear filters</span>
              </button>
            </>
          )}
        </div>
      </div>

      {/* ─── ACTIVE BREADCRUMB (WHEN NARROWED) ─── */}
      {hasNarrowingFilter && (
        <nav
          className="mb-5 flex flex-wrap items-center gap-1.5 text-xs text-gray-500"
          aria-label="Active filter trail"
        >
          <button
            type="button"
            className="font-medium text-gray-700 transition-colors hover:text-gray-900"
            onClick={resetAll}
          >
            All Domains
          </button>
          {filters.domain !== DEFAULT_DOMAIN && (
            <>
              <ChevronRight size={12} className="text-gray-400" aria-hidden="true" />
              <span className="font-semibold text-gray-900">{domain.label}</span>
            </>
          )}
          {filters.topic && (
            <>
              <ChevronRight size={12} className="text-gray-400" aria-hidden="true" />
              <span className="font-semibold text-gray-900">
                {topicDetail?.title ?? filters.topic.replace(/-/g, ' ')}
              </span>
            </>
          )}
          {filters.issue !== ALL_ISSUES && (
            <>
              <ChevronRight size={12} className="text-gray-400" aria-hidden="true" />
              <span className="font-semibold text-accent-700">
                {filters.issue.replace(/-/g, ' ')}
              </span>
            </>
          )}
        </nav>
      )}

      {/* ─── DOMAIN FILTER ─── */}
      <div className="mb-4 flex flex-wrap gap-2" role="tablist" aria-label="Legal domains">
        {DOMAINS.map((option) => {
          const isSelected = filters.domain === option.id;
          return (
            <button
              key={option.id}
              type="button"
              role="tab"
              aria-selected={isSelected}
              className={cn(
                'inline-flex items-center gap-2 rounded-full border px-3.5 py-1.5 text-sm font-medium whitespace-nowrap transition-colors',
                isSelected
                  ? 'border-gray-900 bg-gray-900 text-white'
                  : 'border-gray-200 bg-white text-gray-700 hover:border-gray-300 hover:bg-gray-100',
              )}
              onClick={() => applyFilters({ domain: option.id, topic: '', issue: ALL_ISSUES })}
            >
              <span>{option.label}</span>
              <span
                className={cn(
                  'text-xs font-semibold',
                  isSelected ? 'text-gray-300' : 'text-gray-500',
                )}
              >
                {option.count.toLocaleString('en-IN')}
              </span>
            </button>
          );
        })}
      </div>

      {/* ─── TOPICS ─── */}
      {visibleTopics.length > 0 && filters.domain !== DEFAULT_DOMAIN && (
        <div className="mb-6 flex flex-wrap gap-2" role="group" aria-label="Topics">
          <button
            type="button"
            aria-pressed={!filters.topic}
            className={cn(
              'inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-semibold transition-colors',
              !filters.topic
                ? 'border-gray-900 bg-gray-900 text-white'
                : 'border-gray-200 bg-white text-gray-600 hover:border-gray-300 hover:bg-gray-100',
            )}
            onClick={() => applyFilters({ topic: '', issue: ALL_ISSUES })}
          >
            <span>All {domain.label} topics</span>
          </button>
          {visibleTopics.map((topic) => {
            const isSelected = topic.topicSlug === filters.topic;
            return (
              <button
                key={topic.topicSlug}
                type="button"
                aria-pressed={isSelected}
                className={cn(
                  'inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-semibold transition-colors',
                  isSelected
                    ? 'border-gray-900 bg-gray-900 text-white'
                    : 'border-gray-200 bg-white text-gray-600 hover:border-gray-300 hover:bg-gray-100',
                )}
                onClick={() =>
                  applyFilters({ topic: isSelected ? '' : topic.topicSlug, issue: ALL_ISSUES })
                }
              >
                <span>{topic.title.replace(/\s+Judgments$/i, '')}</span>
                {topic.totalJudgments > 0 && (
                  <span className={isSelected ? 'text-gray-300' : 'text-gray-500'}>
                    {topic.totalJudgments.toLocaleString('en-IN')}
                  </span>
                )}
              </button>
            );
          })}
        </div>
      )}

      {/* ─── ISSUES ─── */}
      {topicDetail && topicDetail.issuePills.length > 0 && (
        <section className="mb-6" aria-labelledby="issue-filter-heading">
          <h2
            className="mb-2.5 text-xs font-semibold tracking-wider text-gray-500 uppercase"
            id="issue-filter-heading"
          >
            Narrow by legal issue
          </h2>
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              aria-pressed={filters.issue === ALL_ISSUES}
              className={cn(
                'inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-semibold transition-colors',
                filters.issue === ALL_ISSUES
                  ? 'border-accent-600 bg-accent-50 text-accent-700'
                  : 'border-gray-200 bg-white text-gray-600 hover:border-gray-300 hover:bg-gray-100',
              )}
              onClick={() => applyFilters({ issue: ALL_ISSUES })}
            >
              <span>All issues</span>
            </button>
            {topicDetail.issuePills.map((pill) => {
              const isActive = filters.issue === pill.issueSlug;
              return (
                <button
                  key={pill.issueSlug}
                  type="button"
                  aria-pressed={isActive}
                  className={cn(
                    'inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-semibold transition-colors',
                    isActive
                      ? 'border-accent-600 bg-accent-50 text-accent-700'
                      : 'border-gray-200 bg-white text-gray-600 hover:border-gray-300 hover:bg-gray-100',
                  )}
                  onClick={() => applyFilters({ issue: pill.issueSlug })}
                >
                  <span>{pill.label}</span>
                  <span className={isActive ? 'text-accent-600' : 'text-gray-400'}>
                    {pill.count.toLocaleString('en-IN')}
                  </span>
                </button>
              );
            })}
          </div>
        </section>
      )}

      {/* ─── COURT NOT YET AVAILABLE ─── */}
      {!court.active && (
        <Card className="mt-4">
          <StateView
            kind="empty"
            accentIcon
            icon={<Scale size={24} aria-hidden="true" />}
            title={`${court.name} judgments are coming soon`}
            text={`We are adding ${court.name} judgments to Refirm. In the meantime you can research the full Supreme Court library.`}
            action={
              <Button
                variant="primary"
                onClick={() => applyFilters({ court: DEFAULT_COURT, topic: '', issue: ALL_ISSUES })}
              >
                Browse Supreme Court judgments
              </Button>
            }
          />
        </Card>
      )}

      {/* ─── RESULTS ─── */}
      {court.active && (
        <section className="mt-6" aria-labelledby="results-heading" aria-busy={results.loading}>
          <div className="mb-4">
            <h2
              className="text-xs font-semibold tracking-wider text-gray-500 uppercase"
              id="results-heading"
            >
              {isSearching ? 'Search results' : 'Leading precedents & authorities'}
            </h2>
            <p className="mt-1 text-sm text-gray-500">
              Ranked by citation network hierarchy, bench strength, and substantive legal ratio.
            </p>
          </div>

          {results.loading ? (
            <Card>
              <StateView kind="loading" title="Loading judgments…" />
            </Card>
          ) : results.error ? (
            <Card>
              <StateView
                kind="error"
                title="Could not load judgments"
                text={results.error}
                action={
                  <Button variant="secondary" size="sm" onClick={results.reload}>
                    <RefreshCw size={14} aria-hidden="true" />
                    <span>Retry</span>
                  </Button>
                }
              />
            </Card>
          ) : judgments.length === 0 ? (
            <Card>
              <StateView
                kind="empty"
                icon={<Scale size={24} aria-hidden="true" />}
                title="No judgments match your search."
                text="Try a different search or clear the filters to see all judgments."
                action={
                  <Button variant="secondary" size="sm" onClick={resetAll}>
                    Reset all filters
                  </Button>
                }
              />
            </Card>
          ) : (
            <div className="grid grid-cols-1 gap-4">
              {judgments.map((item) => (
                <JudgmentResultCard
                  key={item.authorityId || item.primaryCitation || item.caseTitle}
                  item={item}
                  copied={copiedKey === item.authorityId}
                  onCopyCitation={() =>
                    copy(
                      item.primaryCitation,
                      `Copied citation: ${item.primaryCitation}`,
                      item.authorityId,
                    )
                  }
                />
              ))}
            </div>
          )}
        </section>
      )}
    </div>
  );
}

interface JudgmentResultCardProps {
  item: JudgmentAuthorityCard;
  copied: boolean;
  onCopyCitation: () => void;
}

function JudgmentResultCard({ item, copied, onCopyCitation }: JudgmentResultCardProps) {
  const href = judgmentHref(item.authorityId);

  return (
    <article className="card card-interactive flex flex-col gap-3">
      <div className="flex flex-col gap-2">
        <h3 className="text-lg leading-snug font-semibold text-gray-900">
          <Link href={href} className="hover:text-accent-600 transition-colors">
            {item.caseTitle}
          </Link>
        </h3>
        <div className="flex flex-wrap items-center gap-1.5">
          <Badge variant="neutral">{item.courtName || 'Supreme Court of India'}</Badge>
          {item.judgmentDate && <Badge variant="neutral">{item.judgmentDate}</Badge>}
          {item.primaryCitation && <Badge variant="accent">{item.primaryCitation}</Badge>}
          {item.citedByCount > 0 && <Badge variant="success">Cited by {item.citedByCount}</Badge>}
        </div>
      </div>

      {item.summary && (
        <p className="text-base leading-normal text-gray-700">
          <strong className="font-semibold text-gray-900">Ratio:</strong> {item.summary}
        </p>
      )}

      {item.keyPropositions.length > 0 && (
        <div className="rounded-md bg-gray-50 p-3 text-sm text-gray-700">
          <span className="mb-1 block text-xs font-semibold tracking-wider text-gray-500 uppercase">
            Key Legal Propositions
          </span>
          <ul className="flex list-disc flex-col gap-1 pl-4">
            {item.keyPropositions.slice(0, 2).map((proposition, i) => (
              <li key={i}>{proposition}</li>
            ))}
          </ul>
        </div>
      )}

      {item.actSectionTuples.length > 0 && (
        <div className="flex flex-wrap gap-1.5">
          {item.actSectionTuples.slice(0, 4).map((tuple) => (
            <Badge key={tuple} variant="neutral">
              {formatActSectionTuple(tuple)}
            </Badge>
          ))}
        </div>
      )}

      <div className="flex flex-wrap items-center gap-2 border-t border-gray-100 pt-3">
        <Link href={href} className={buttonClassName({ variant: 'primary', size: 'sm' })}>
          <BookOpen size={14} aria-hidden="true" />
          <span>Read full judgment</span>
        </Link>
        {item.primaryCitation && (
          <Button variant="secondary" size="sm" onClick={onCopyCitation}>
            {copied ? (
              <Check size={14} aria-hidden="true" />
            ) : (
              <Copy size={14} aria-hidden="true" />
            )}
            <span>{copied ? 'Copied' : 'Copy citation'}</span>
          </Button>
        )}
      </div>
    </article>
  );
}
