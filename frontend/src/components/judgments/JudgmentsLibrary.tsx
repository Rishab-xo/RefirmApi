'use client';

import {
  AlertTriangle,
  BookOpen,
  Building,
  Check,
  ChevronRight,
  Copy,
  RefreshCw,
  Scale,
  Search,
  X,
} from 'lucide-react';
import Link from 'next/link';
import { usePathname, useRouter, useSearchParams } from 'next/navigation';
import { useCallback, useEffect, useMemo, useRef, useState, type KeyboardEvent } from 'react';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { isAbortError, useApiClient } from '@/lib/api';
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
import '@/styles/JudgmentsPage.css';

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

  return (
    <div className="judgments-page-wrapper">
      <div className="judgments-topic-container">
        {/* ─── BREADCRUMBS ─── */}
        <nav className="topic-breadcrumbs" aria-label="Breadcrumb">
          <button type="button" className="crumb-root" onClick={resetAll}>
            Judgments Library
          </button>
          <ChevronRight size={13} className="crumb-sep" aria-hidden="true" />
          <span className="crumb-active">{court.name}</span>
          {filters.domain !== DEFAULT_DOMAIN && (
            <>
              <ChevronRight size={13} className="crumb-sep" aria-hidden="true" />
              <span className="crumb-active">{domain.label}</span>
            </>
          )}
          {filters.topic && (
            <>
              <ChevronRight size={13} className="crumb-sep" aria-hidden="true" />
              <span className="crumb-active">
                {topicDetail?.title ?? filters.topic.replace(/-/g, ' ')}
              </span>
            </>
          )}
        </nav>

        {/* ─── COURT SELECTOR ─── */}
        <div className="court-jurisdiction-section">
          <div className="court-tabs-bar" role="tablist" aria-label="Courts">
            {COURTS.map((option) => {
              const isSelected = option.code === filters.court;
              return (
                <button
                  key={option.code}
                  type="button"
                  role="tab"
                  aria-selected={isSelected}
                  className={`court-tab-card${isSelected ? ' active' : ''}`}
                  title={option.name}
                  onClick={() => applyFilters({ court: option.code, topic: '', issue: ALL_ISSUES })}
                >
                  <Building size={14} aria-hidden="true" />
                  <span>{option.shortName}</span>
                  {option.active ? (
                    <span className="court-badge-count">
                      {option.count.toLocaleString('en-IN')}
                    </span>
                  ) : (
                    <span className="court-badge-next">Soon</span>
                  )}
                </button>
              );
            })}
          </div>
        </div>

        {/* ─── HEADER & SEARCH ─── */}
        <header className="topic-header-section">
          <div className="topic-title-row">
            <h1 className="topic-main-title">
              {topicDetail?.title ?? `${court.shortName} Judgments`}
            </h1>
            <span className="topic-count-pill">
              {court.active ? `${totalMatches.toLocaleString('en-IN')} Judgments` : 'Coming soon'}
            </span>
          </div>

          <p className="topic-lead-subtitle">
            {topicDetail?.subtitle ??
              'Verified Supreme Court precedents with their ratio, key propositions and full judgment text.'}
          </p>

          <div className="topic-meta-bar">
            <span>{court.name}</span>
            <span className="meta-dot" aria-hidden="true">
              ·
            </span>
            <span>
              {court.active
                ? `${court.count.toLocaleString('en-IN')} judgments available`
                : 'Coming soon'}
            </span>
            {court.active && (
              <>
                <span className="meta-dot" aria-hidden="true">
                  ·
                </span>
                <span style={{ color: '#047857', fontWeight: 600 }}>
                  Full-text reader available
                </span>
              </>
            )}
          </div>

          <div className="topic-search-wrap" role="search">
            <Search size={16} className="topic-search-icon" aria-hidden="true" />
            <input
              type="search"
              className="topic-search-input"
              aria-label={`Search ${court.shortName} judgments`}
              placeholder={`Search ${court.shortName} by case title, section (e.g. 439 CrPC, 138 NI Act, Art. 21) or keyword...`}
              maxLength={MAX_QUERY_LENGTH}
              value={searchInput}
              onChange={(event) => handleSearchChange(event.target.value)}
              onKeyDown={handleSearchKeyDown}
            />
            {searchInput && (
              <button
                type="button"
                className="btn-clear-search"
                onClick={clearQuery}
                aria-label="Clear search"
              >
                <X size={14} aria-hidden="true" />
              </button>
            )}
          </div>
        </header>

        {/* ─── DOMAIN FILTER ─── */}
        <div className="domain-tabs-scroll" role="tablist" aria-label="Legal domains">
          {DOMAINS.map((option) => {
            const isSelected = filters.domain === option.id;
            return (
              <button
                key={option.id}
                type="button"
                role="tab"
                aria-selected={isSelected}
                className={`domain-pill-btn${isSelected ? ' active' : ''}`}
                onClick={() => applyFilters({ domain: option.id, topic: '', issue: ALL_ISSUES })}
              >
                <span>{option.label}</span>
                <span className="domain-pill-count">{option.count.toLocaleString('en-IN')}</span>
              </button>
            );
          })}
        </div>

        {/* ─── TOPICS ─── */}
        {visibleTopics.length > 0 && (
          <div
            className="topic-tabs-bar"
            style={{ marginBottom: '20px' }}
            role="group"
            aria-label="Topics"
          >
            <button
              type="button"
              aria-pressed={!filters.topic}
              className={`topic-tab-pill${!filters.topic ? ' active' : ''}`}
              onClick={() => applyFilters({ topic: '', issue: ALL_ISSUES })}
            >
              <span>All {domain.label} Topics</span>
            </button>
            {visibleTopics.map((topic) => {
              const isSelected = topic.topicSlug === filters.topic;
              return (
                <button
                  key={topic.topicSlug}
                  type="button"
                  aria-pressed={isSelected}
                  className={`topic-tab-pill${isSelected ? ' active' : ''}`}
                  onClick={() =>
                    applyFilters({ topic: isSelected ? '' : topic.topicSlug, issue: ALL_ISSUES })
                  }
                >
                  <span>{topic.title.replace(/\s+Judgments$/i, '')}</span>
                  {topic.totalJudgments > 0 && (
                    <span className="topic-tab-count">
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
          <section className="topic-section" aria-labelledby="issue-filter-heading">
            <h2 className="topic-section-caption" id="issue-filter-heading">
              NARROW BY LEGAL ISSUE
            </h2>
            <div className="narrow-pills-row">
              <button
                type="button"
                aria-pressed={filters.issue === ALL_ISSUES}
                className={`narrow-pill${filters.issue === ALL_ISSUES ? ' active' : ''}`}
                onClick={() => applyFilters({ issue: ALL_ISSUES })}
              >
                <span>All Issues</span>
              </button>
              {topicDetail.issuePills.map((pill) => {
                const isActive = filters.issue === pill.issueSlug;
                return (
                  <button
                    key={pill.issueSlug}
                    type="button"
                    aria-pressed={isActive}
                    className={`narrow-pill${isActive ? ' active' : ''}`}
                    onClick={() => applyFilters({ issue: pill.issueSlug })}
                  >
                    <span>{pill.label}</span>
                    <span className="narrow-pill-count">{pill.count.toLocaleString('en-IN')}</span>
                  </button>
                );
              })}
            </div>
          </section>
        )}

        {/* ─── COURT NOT YET AVAILABLE ─── */}
        {!court.active && (
          <div className="high-court-ready-card">
            <Scale size={32} style={{ color: '#6366f1', marginBottom: '8px' }} aria-hidden="true" />
            <h2
              style={{
                margin: '0 0 6px 0',
                fontSize: '1.05rem',
                fontWeight: 700,
                color: '#1e293b',
              }}
            >
              {court.name} judgments are coming soon
            </h2>
            <p
              style={{
                color: '#64748b',
                fontSize: '0.88rem',
                maxWidth: '600px',
                margin: '0 auto 16px auto',
                lineHeight: 1.5,
              }}
            >
              We are adding {court.name} judgments to Refirm. In the meantime you can research the
              full Supreme Court library.
            </p>
            <button
              type="button"
              className="btn-modal-action-dark"
              onClick={() => applyFilters({ court: DEFAULT_COURT, topic: '', issue: ALL_ISSUES })}
            >
              Browse Supreme Court Judgments
            </button>
          </div>
        )}

        {/* ─── RESULTS ─── */}
        {court.active && (
          <section
            className="topic-section"
            aria-labelledby="results-heading"
            aria-busy={results.loading}
          >
            <div className="section-header-block">
              <h2 className="topic-section-caption" id="results-heading">
                {isSearching ? 'SEARCH RESULTS' : 'LEADING PRECEDENTS & AUTHORITIES'}
              </h2>
              <p className="section-sub-text">
                Ranked by citation network hierarchy, bench strength, and substantive legal ratio.
              </p>
            </div>

            {results.loading ? (
              <div className="drawer-loading" role="status">
                <RefreshCw className="spin" size={24} aria-hidden="true" />
                <span>Loading judgments…</span>
              </div>
            ) : results.error ? (
              <div className="search-error-banner" role="alert">
                <div className="search-error-content">
                  <AlertTriangle size={18} className="search-error-icon" aria-hidden="true" />
                  <div>
                    <div className="search-error-title">Could not load judgments</div>
                    <div className="search-error-msg">{results.error}</div>
                  </div>
                </div>
                <button type="button" className="search-error-retry-btn" onClick={results.reload}>
                  <RefreshCw size={13} aria-hidden="true" />
                  <span>Retry</span>
                </button>
              </div>
            ) : judgments.length === 0 ? (
              <div
                className="drawer-loading"
                style={{ padding: '40px 20px', background: '#f8fafc', borderRadius: '8px' }}
              >
                <Scale size={32} style={{ color: '#94a3b8' }} aria-hidden="true" />
                <p style={{ margin: 0, fontWeight: 600 }}>No judgments match your search.</p>
                <span style={{ fontSize: '0.8rem', color: '#64748b' }}>
                  Try a different search or clear the filters to see all judgments.
                </span>
                <button
                  type="button"
                  className="btn-modal-action-subtle"
                  style={{ marginTop: '10px' }}
                  onClick={resetAll}
                >
                  Reset All Filters
                </button>
              </div>
            ) : (
              <div className="leading-judgments-grid">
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
    // The title link is stretched over the whole card (see JudgmentsPage.css).
    <article className="judgment-card-box clickable">
      <div className="judgment-card-header-row">
        <h3 className="judgment-card-title">
          <Link href={href} className="judgment-card-link">
            {item.caseTitle}
          </Link>
        </h3>
        <div className="judgment-card-badges">
          <span className="tag-pill">{item.courtName || 'Supreme Court of India'}</span>
          {item.judgmentDate && <span className="tag-pill">{item.judgmentDate}</span>}
          {item.primaryCitation && (
            <span className="tag-pill" style={{ color: '#4338ca', fontWeight: 600 }}>
              {item.primaryCitation}
            </span>
          )}
          {item.citedByCount > 0 && (
            <span
              className="tag-pill"
              style={{ background: '#ecfdf5', color: '#047857', fontWeight: 600 }}
            >
              Cited by {item.citedByCount}
            </span>
          )}
        </div>
      </div>

      {item.summary && (
        <p className="judgment-card-ratio">
          <strong>Ratio:</strong> {item.summary}
        </p>
      )}

      {item.keyPropositions.length > 0 && (
        <div className="propositions-block">
          <span className="prop-lead">Key Legal Propositions:</span>
          <ul className="prop-list">
            {item.keyPropositions.slice(0, 2).map((proposition, i) => (
              <li key={i}>{proposition}</li>
            ))}
          </ul>
        </div>
      )}

      {item.actSectionTuples.length > 0 && (
        <div className="statutory-tuples-row">
          {item.actSectionTuples.slice(0, 4).map((tuple) => (
            <span key={tuple} className="tuple-pill">
              {formatActSectionTuple(tuple)}
            </span>
          ))}
        </div>
      )}

      <div className="card-footer-actions">
        <Link href={href} className="btn-read-full-judgment">
          <BookOpen size={13} aria-hidden="true" />
          <span>Read Full Judgment</span>
        </Link>
        {item.primaryCitation && (
          <button type="button" className="btn-card-copy-cite" onClick={onCopyCitation}>
            {copied ? (
              <Check size={12} aria-hidden="true" />
            ) : (
              <Copy size={12} aria-hidden="true" />
            )}
            <span>{copied ? 'Copied' : 'Copy Cite'}</span>
          </button>
        )}
      </div>
    </article>
  );
}
