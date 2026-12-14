'use client';

import { BookOpen, Check, ChevronRight, Copy, RefreshCw } from 'lucide-react';
import Link from 'next/link';
import { usePathname, useRouter, useSearchParams } from 'next/navigation';
import { useCallback, useEffect, useMemo, useRef, useState, type KeyboardEvent } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button, buttonClassName } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { SearchInput } from '@/components/ui/Field';
import { PageHeader } from '@/components/ui/PageHeader';
import { PrecedentScaleIcon } from '@/components/ui/RefirmIcons';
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
import { AddToMatterControl } from './AddToMatterControl';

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

  const isSearching = filters.q !== '';
  const hasNarrowingFilter =
    filters.domain !== DEFAULT_DOMAIN || Boolean(filters.topic) || filters.issue !== ALL_ISSUES;

  return (
    <div className="mx-auto max-w-[1200px] px-4 py-8 sm:px-6">
      {/* ─── HEADER ─── */}
      <PageHeader
        eyebrow="Verified Precedent Library"
        title={topicDetail?.title ?? `${court.shortName} Judgments`}
        subtitle={
          topicDetail?.subtitle ??
          'Search verified Indian precedents by case title, statutory section, or legal proposition.'
        }
        actions={
          <Badge variant="accent">
            {court.active ? `${totalMatches.toLocaleString('en-IN')} Judgments` : 'Coming soon'}
          </Badge>
        }
      />

      {/* ─── COURT SELECTOR PILLS (NO NATIVE SCROLLBAR) ─── */}
      <div
        className="scrollbar-none mb-5 flex flex-wrap gap-2 overflow-x-auto"
        role="tablist"
        aria-label="Court jurisdiction"
      >
        {COURTS.map((option) => {
          const isSelected = option.code === filters.court;
          return (
            <button
              key={option.code}
              type="button"
              role="tab"
              aria-selected={isSelected}
              title={option.name}
              onClick={() => applyFilters({ court: option.code, topic: '', issue: ALL_ISSUES })}
              className={cn(
                'inline-flex items-center gap-2 rounded-full border px-3.5 py-1.5 text-sm font-medium whitespace-nowrap transition-colors',
                isSelected
                  ? 'border-[#111110] bg-[#111110] text-white'
                  : 'border-[#E7E7E4] bg-white text-[#3A3A3A] hover:border-[#D4D3CE] hover:bg-[#EAE9E4]/50 hover:text-[#111110]',
              )}
            >
              <span>{option.shortName}</span>
              {option.active ? (
                <span
                  className={cn(
                    'rounded-full px-2 py-0.5 text-xs font-semibold',
                    isSelected ? 'bg-white/15 text-white' : 'bg-[#963417]/10 text-[#963417]',
                  )}
                >
                  {option.count.toLocaleString('en-IN')}
                </span>
              ) : (
                <span
                  className={cn(
                    'rounded-full px-2 py-0.5 text-xs font-semibold',
                    isSelected ? 'bg-white/15 text-white' : 'bg-[#E7E7E4] text-[#3A3A3A]/75',
                  )}
                >
                  Soon
                </span>
              )}
            </button>
          );
        })}
      </div>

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

        <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-[#3A3A3A]/75">
          <span className="font-semibold text-[#111110]">{court.name}</span>
          <span aria-hidden="true">·</span>
          <span>
            {court.active
              ? `${totalMatches.toLocaleString('en-IN')} judgments indexed`
              : 'Jurisdiction onboarding'}
          </span>
          {court.active && (
            <>
              <span aria-hidden="true">·</span>
              <span className="font-semibold text-[#963417]">Full-text reader available</span>
            </>
          )}
          {hasNarrowingFilter && (
            <>
              <span aria-hidden="true">·</span>
              <button
                type="button"
                className="inline-flex items-center gap-1 font-semibold text-[#963417] transition-colors hover:text-[#7A2810]"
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
          className="mb-5 flex flex-wrap items-center gap-1.5 text-xs text-[#3A3A3A]/75"
          aria-label="Active filter trail"
        >
          <button
            type="button"
            className="font-medium text-[#3A3A3A] transition-colors hover:text-[#111110]"
            onClick={resetAll}
          >
            All Domains
          </button>
          {filters.domain !== DEFAULT_DOMAIN && (
            <>
              <ChevronRight size={12} className="text-[#3A3A3A]/45" aria-hidden="true" />
              <span className="font-semibold text-[#111110]">{domain.label}</span>
            </>
          )}
          {filters.topic && (
            <>
              <ChevronRight size={12} className="text-[#3A3A3A]/45" aria-hidden="true" />
              <span className="font-semibold text-[#111110]">
                {topicDetail?.title ?? filters.topic.replace(/-/g, ' ')}
              </span>
            </>
          )}
          {filters.issue !== ALL_ISSUES && (
            <>
              <ChevronRight size={12} className="text-[#3A3A3A]/45" aria-hidden="true" />
              <span className="font-semibold text-[#963417]">
                {filters.issue.replace(/-/g, ' ')}
              </span>
            </>
          )}
        </nav>
      )}

      {/* ─── DOMAIN FILTER (NO NATIVE SCROLLBAR) ─── */}
      <div
        className="scrollbar-none mb-4 flex flex-wrap gap-2 overflow-x-auto"
        role="tablist"
        aria-label="Legal domains"
      >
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
                  ? 'border-[#111110] bg-[#111110] text-white'
                  : 'border-[#E7E7E4] bg-white text-[#3A3A3A] hover:border-[#D4D3CE] hover:bg-[#EAE9E4]/50 hover:text-[#111110]',
              )}
              onClick={() => applyFilters({ domain: option.id, topic: '', issue: ALL_ISSUES })}
            >
              <span>{option.label}</span>
              <span
                className={cn(
                  'rounded-full px-2 py-0.5 text-xs font-semibold',
                  isSelected ? 'bg-white/15 text-white' : 'bg-[#963417]/10 text-[#963417]',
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
        <div
          className="scrollbar-none mb-6 flex flex-wrap gap-2 overflow-x-auto"
          role="group"
          aria-label="Topics"
        >
          <button
            type="button"
            aria-pressed={!filters.topic}
            className={cn(
              'inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-semibold transition-colors',
              !filters.topic
                ? 'border-[#111110] bg-[#111110] text-white'
                : 'border-[#E7E7E4] bg-white text-[#3A3A3A] hover:border-[#D4D3CE] hover:bg-[#EAE9E4]/50',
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
                    ? 'border-[#111110] bg-[#111110] text-white'
                    : 'border-[#E7E7E4] bg-white text-[#3A3A3A] hover:border-[#D4D3CE] hover:bg-[#EAE9E4]/50',
                )}
                onClick={() =>
                  applyFilters({ topic: isSelected ? '' : topic.topicSlug, issue: ALL_ISSUES })
                }
              >
                <span>{topic.title.replace(/\s+Judgments$/i, '')}</span>
                {topic.totalJudgments > 0 && (
                  <span className={isSelected ? 'text-white/75' : 'text-[#963417]'}>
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
            className="mb-2.5 text-xs font-semibold tracking-wider text-[#3A3A3A]/70 uppercase"
            id="issue-filter-heading"
          >
            Narrow by legal issue
          </h2>
          <div className="scrollbar-none flex flex-wrap gap-2 overflow-x-auto">
            <button
              type="button"
              aria-pressed={filters.issue === ALL_ISSUES}
              className={cn(
                'inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-semibold transition-colors',
                filters.issue === ALL_ISSUES
                  ? 'border-[#963417] bg-[#963417]/10 text-[#963417]'
                  : 'border-[#E7E7E4] bg-white text-[#3A3A3A] hover:border-[#D4D3CE] hover:bg-[#EAE9E4]/50',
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
                      ? 'border-[#963417] bg-[#963417]/10 text-[#963417]'
                      : 'border-[#E7E7E4] bg-white text-[#3A3A3A] hover:border-[#D4D3CE] hover:bg-[#EAE9E4]/50',
                  )}
                  onClick={() => applyFilters({ issue: pill.issueSlug })}
                >
                  <span>{pill.label}</span>
                  <span className={isActive ? 'text-[#963417]' : 'text-[#3A3A3A]/55'}>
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
            icon={<PrecedentScaleIcon size={24} aria-hidden="true" />}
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
              className="text-xs font-semibold tracking-wider text-[#3A3A3A]/70 uppercase"
              id="results-heading"
            >
              {isSearching ? 'Search results' : 'Leading precedents & authorities'}
            </h2>
            <p className="mt-1 text-sm text-[#3A3A3A]/75">
              Ranked by citation network hierarchy, bench strength, and substantive legal ratio.
            </p>
          </div>

          {results.loading ? (
            <Card>
              <StateView kind="loading" title="Loading judgments…" />
            </Card>
          ) : results.error ? (
            <Card className="border-[#963417]/25">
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
                icon={<PrecedentScaleIcon size={24} aria-hidden="true" />}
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
        <p className="text-base leading-normal text-[#3A3A3A]">
          <strong className="font-semibold text-[#111110]">Ratio:</strong> {item.summary}
        </p>
      )}

      {item.keyPropositions.length > 0 && (
        <div className="rounded-xl border border-[#E7E7E4]/80 bg-[#FAF9F6] p-3.5 text-sm text-[#3A3A3A]">
          <span className="mb-1 block text-xs font-semibold tracking-wider text-[#3A3A3A]/65 uppercase">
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
        {item.authorityId && (
          <AddToMatterControl authorityId={item.authorityId} caseTitle={item.caseTitle} />
        )}
      </div>
    </article>
  );
}
