'use client';

import { ArrowRight, Bookmark, Plus, RefreshCw, Scale } from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { getErrorMessage, isAbortError, useApiClient } from '@/lib/api';
import { BoundedCache } from '@/lib/boundedCache';
import { getRelatedCitationsPage, getRelatedJudgments } from '@/lib/judgments/api';
import { formatActSectionTuple } from '@/lib/judgments/library';
import type {
  CitationDirection,
  CitationTreatmentFilter,
  JudgmentAnchor,
  RelatedJudgmentItem,
  RelatedJudgmentsResponse,
} from '@/lib/judgments/types';
import '@/styles/JudgmentsPage.css';

type SubTab = CitationDirection | 'SIMILAR';
type SliceKey = `${CitationDirection}:${CitationTreatmentFilter}`;

interface Slice {
  items: RelatedJudgmentItem[];
  totalCount: number;
  hasMore: boolean;
}

type Slices = Partial<Record<SliceKey, Slice>>;

const PAGE_SIZE = 20;
const SUMMARY_LIMIT = 15;
const NEGATIVE_TREATMENTS = new Set(['OVERRULED', 'PER_INCURIAM', 'DISTINGUISHED']);

const TREATMENT_BADGES: Record<string, { label: string; className: string }> = {
  OVERRULED: { label: 'Overruled', className: 'related-status-pill badge-rose' },
  PER_INCURIAM: { label: 'Per Incuriam', className: 'related-status-pill badge-rose' },
  DISTINGUISHED: { label: 'Distinguished', className: 'related-status-pill badge-distinguished' },
};

// Public citation data, cached across navigations within the session.
const summaryCache = new BoundedCache<RelatedJudgmentsResponse>(30);
const sliceCache = new BoundedCache<Slices>(30);

function sliceKey(direction: CitationDirection, treatment: CitationTreatmentFilter): SliceKey {
  return `${direction}:${treatment}`;
}

function dedupeByAuthorityId(...lists: RelatedJudgmentItem[][]): RelatedJudgmentItem[] {
  const seen = new Set<string>();
  const result: RelatedJudgmentItem[] = [];
  for (const item of lists.flat()) {
    if (!item.authorityId) result.push(item);
    else if (!seen.has(item.authorityId)) {
      seen.add(item.authorityId);
      result.push(item);
    }
  }
  return result;
}

/** Adds ellipses to a snippet that starts or ends mid-sentence. */
function formatSnippetFallback(raw: string | null): string {
  let text = (raw ?? '').replace(/\s+/g, ' ').trim();
  if (!text) return '';
  if (/^[a-z,;:\])]/.test(text) && !text.startsWith('…')) text = `…${text}`;
  if (!/[.!?…"'”)]$/.test(text)) text = `${text}…`;
  return text;
}

function summarySlice(summary: RelatedJudgmentsResponse, direction: CitationDirection): Slice {
  const items = direction === 'CITED_BY' ? summary.citedBy : summary.reliesOn;
  const totalCount =
    (direction === 'CITED_BY' ? summary.citedByCount : summary.reliesOnCount) ?? items.length;
  return { items, totalCount, hasMore: items.length < totalCount };
}

export interface RelatedJudgmentsPanelProps {
  authorityId: string;
  currentAuthorityTitle?: string | null;
  /** Open another judgment, optionally at a passage. */
  onOpenAuthority: (authorityId: string, anchor: JudgmentAnchor | null) => void;
  /** Jump to a passage within the judgment currently being read. */
  onJumpInCurrentJudgment?: (anchor: JudgmentAnchor) => void;
  onSaveToMatter?: (item: RelatedJudgmentItem) => void;
  onUseInDraft?: (item: RelatedJudgmentItem) => void;
}

/** Cited By / Relies On / Similar Cases panel for a judgment. */
export function RelatedJudgmentsPanel(props: RelatedJudgmentsPanelProps) {
  // Remount per judgment so tab, filter and pagination state always start fresh.
  return <RelatedJudgmentsPanelInner key={props.authorityId} {...props} />;
}

function RelatedJudgmentsPanelInner({
  authorityId,
  currentAuthorityTitle,
  onOpenAuthority,
  onJumpInCurrentJudgment,
  onSaveToMatter,
  onUseInDraft,
}: RelatedJudgmentsPanelProps) {
  const client = useApiClient();

  const summaryFetcher = useCallback(
    async (signal: AbortSignal) => {
      const cached = summaryCache.get(authorityId);
      if (cached) return cached;
      const response = await getRelatedJudgments(client, authorityId, SUMMARY_LIMIT, signal);
      summaryCache.set(authorityId, response);
      return response;
    },
    [client, authorityId],
  );
  const { data: summary, error, loading, reload } = useAsyncResource(summaryFetcher);

  const [subTab, setSubTab] = useState<SubTab>('CITED_BY');
  const [filters, setFilters] = useState<Record<CitationDirection, CitationTreatmentFilter>>({
    CITED_BY: 'ALL',
    RELIES_ON: 'ALL',
  });
  const [slices, setSlices] = useState<Slices>(() => sliceCache.get(authorityId) ?? {});
  const [busy, setBusy] = useState<'filter' | 'more' | null>(null);
  const [pageError, setPageError] = useState<{ message: string; retry: () => void } | null>(null);

  const requestRef = useRef<AbortController | null>(null);

  useEffect(() => {
    sliceCache.set(authorityId, slices);
  }, [authorityId, slices]);

  useEffect(() => () => requestRef.current?.abort(), []);

  /** Starts a page request, cancelling any previous one. */
  const runPageRequest = useCallback(
    async (
      kind: 'filter' | 'more',
      key: SliceKey,
      direction: CitationDirection,
      treatment: CitationTreatmentFilter,
      offset: number,
      existing: RelatedJudgmentItem[],
      retry: () => void,
    ) => {
      requestRef.current?.abort();
      const controller = new AbortController();
      requestRef.current = controller;
      setPageError(null);
      setBusy(kind);

      try {
        const page = await getRelatedCitationsPage(
          client,
          authorityId,
          { direction, treatment, offset, limit: PAGE_SIZE },
          controller.signal,
        );
        if (controller.signal.aborted) return;
        const items = dedupeByAuthorityId(existing, page.items);
        const totalCount = page.totalCount ?? items.length;
        setSlices((prev) => ({
          ...prev,
          [key]: { items, totalCount, hasMore: page.hasMore && items.length < totalCount },
        }));
      } catch (err) {
        if (controller.signal.aborted || isAbortError(err)) return;
        setPageError({ message: getErrorMessage(err), retry });
      } finally {
        if (requestRef.current === controller) {
          requestRef.current = null;
          setBusy(null);
        }
      }
    },
    [client, authorityId],
  );

  const switchSubTab = (next: SubTab) => {
    if (next === subTab) return;
    requestRef.current?.abort();
    requestRef.current = null;
    setBusy(null);
    setPageError(null);
    setSubTab(next);
  };

  const changeFilter = (direction: CitationDirection, next: CitationTreatmentFilter) => {
    requestRef.current?.abort();
    requestRef.current = null;
    setBusy(null);
    setPageError(null);
    setFilters((prev) => ({ ...prev, [direction]: next }));

    const key = sliceKey(direction, next);
    if (next === 'ALL' || slices[key]) return;
    void runPageRequest('filter', key, direction, next, 0, [], () => changeFilter(direction, next));
  };

  if (loading) {
    return (
      <div
        className="related-panel-loading"
        aria-busy="true"
        aria-label="Loading related judgments"
      >
        <div className="related-skeleton-bar" />
        <div className="related-skeleton-card" />
        <div className="related-skeleton-card" />
        <div className="related-skeleton-card" />
      </div>
    );
  }

  if (error || !summary) {
    return (
      <div className="related-error-box" role="alert">
        <p>{error ?? 'Related judgments are not available.'}</p>
        <button type="button" className="btn-modal-action-subtle" onClick={reload}>
          <RefreshCw size={13} aria-hidden="true" />
          <span>Retry</span>
        </button>
      </div>
    );
  }

  const citedByCount = summary.citedByCount ?? 0;
  const reliesOnCount = summary.reliesOnCount ?? 0;
  const negativeCitedCount = summary.negativeTreatmentCount ?? 0;
  const negativeReliesCount = summary.reliesOnNegativeCount ?? 0;
  const similarCases = summary.similarCases ?? [];

  const activeDirection: CitationDirection | null = subTab === 'SIMILAR' ? null : subTab;
  const activeFilter = activeDirection ? filters[activeDirection] : 'ALL';

  let activeSlice: Slice;
  if (!activeDirection) {
    activeSlice = { items: similarCases, totalCount: similarCases.length, hasMore: false };
  } else {
    const key = sliceKey(activeDirection, activeFilter);
    activeSlice =
      slices[key] ??
      (activeFilter === 'ALL'
        ? summarySlice(summary, activeDirection)
        : {
            items: [],
            totalCount: activeDirection === 'CITED_BY' ? negativeCitedCount : negativeReliesCount,
            hasMore: false,
          });
  }

  const visibleItems = activeSlice.items;
  const hasMore = activeSlice.hasMore && visibleItems.length < activeSlice.totalCount;

  const loadMore = () => {
    if (!activeDirection || busy) return;
    const key = sliceKey(activeDirection, activeFilter);
    void runPageRequest(
      'more',
      key,
      activeDirection,
      activeFilter,
      visibleItems.length,
      visibleItems,
      loadMore,
    );
  };

  const negativeCountForTab =
    activeDirection === 'CITED_BY'
      ? negativeCitedCount
      : activeDirection === 'RELIES_ON'
        ? negativeReliesCount
        : 0;
  const allCountForTab = activeDirection === 'CITED_BY' ? citedByCount : reliesOnCount;
  const showFilterBar = activeDirection !== null && negativeCountForTab > 0;

  const emptyMessage =
    activeFilter === 'NEGATIVE'
      ? 'No overruling, per incuriam or distinguishing treatments are recorded in the Supreme Court corpus.'
      : subTab === 'CITED_BY'
        ? 'No citing Supreme Court judgments are recorded yet.'
        : subTab === 'RELIES_ON'
          ? 'No relied-upon Supreme Court authorities are recorded yet.'
          : 'No similar Supreme Court judgments are available yet.';

  const tabs: Array<{ id: SubTab; label: string }> = [
    { id: 'CITED_BY', label: `Cited By (${citedByCount})` },
    { id: 'RELIES_ON', label: `Relies On (${reliesOnCount})` },
    { id: 'SIMILAR', label: `Similar Cases (${similarCases.length})` },
  ];

  return (
    <div
      className="related-panel-root"
      aria-label={
        currentAuthorityTitle
          ? `Related judgments for ${currentAuthorityTitle}`
          : 'Related judgments'
      }
    >
      <div className="related-header-strip">
        <div className="related-subtabs" role="tablist" aria-label="Related judgment categories">
          {tabs.map((tab) => (
            <button
              key={tab.id}
              type="button"
              role="tab"
              aria-selected={subTab === tab.id}
              className={`related-subtab-btn${subTab === tab.id ? ' active' : ''}`}
              onClick={() => switchSubTab(tab.id)}
            >
              {tab.label}
            </button>
          ))}
        </div>
        <span
          className="related-scope-tag"
          title="Citations and similarity reflect the Supreme Court judgments currently in Refirm."
        >
          SC Corpus
        </span>
      </div>

      {showFilterBar && activeDirection && (
        <div className="related-filter-bar" role="group" aria-label="Treatment filter">
          <button
            type="button"
            aria-pressed={activeFilter === 'ALL'}
            className={`related-filter-pill${activeFilter === 'ALL' ? ' active' : ''}`}
            onClick={() => changeFilter(activeDirection, 'ALL')}
          >
            All ({allCountForTab})
          </button>
          <button
            type="button"
            aria-pressed={activeFilter === 'NEGATIVE'}
            className={`related-filter-pill${activeFilter === 'NEGATIVE' ? ' active negative' : ''}`}
            onClick={() => changeFilter(activeDirection, 'NEGATIVE')}
          >
            Negative &amp; Distinguished ({negativeCountForTab})
          </button>
        </div>
      )}

      {pageError && (
        <div className="related-inline-error" role="alert">
          <span>{pageError.message}</span>
          <button type="button" className="btn-modal-action-subtle" onClick={pageError.retry}>
            <RefreshCw size={12} aria-hidden="true" />
            <span>Retry</span>
          </button>
        </div>
      )}

      {busy === 'filter' ? (
        <div className="related-panel-loading" aria-busy="true">
          <div className="related-skeleton-card" />
          <div className="related-skeleton-card" />
        </div>
      ) : visibleItems.length === 0 ? (
        <div className="related-empty-state">
          <Scale size={24} style={{ color: '#94a3b8' }} aria-hidden="true" />
          <p>{emptyMessage}</p>
        </div>
      ) : (
        <div className="related-cards-list">
          {visibleItems.map((item, index) => (
            <RelatedCard
              key={`${subTab}-${item.authorityId}-${item.paraRef ?? index}`}
              item={item}
              subTab={subTab}
              onOpenAuthority={onOpenAuthority}
              onJumpInCurrentJudgment={onJumpInCurrentJudgment}
              onSaveToMatter={onSaveToMatter}
              onUseInDraft={onUseInDraft}
            />
          ))}

          {hasMore && (
            <button
              type="button"
              className="related-load-more-btn"
              disabled={busy === 'more'}
              onClick={loadMore}
            >
              {busy === 'more' ? 'Loading more authorities…' : 'Load more'}
            </button>
          )}
        </div>
      )}
    </div>
  );
}

interface RelatedCardProps extends Pick<
  RelatedJudgmentsPanelProps,
  'onOpenAuthority' | 'onJumpInCurrentJudgment' | 'onSaveToMatter' | 'onUseInDraft'
> {
  item: RelatedJudgmentItem;
  subTab: SubTab;
}

function RelatedCard({
  item,
  subTab,
  onOpenAuthority,
  onJumpInCurrentJudgment,
  onSaveToMatter,
  onUseInDraft,
}: RelatedCardProps) {
  const treatment = item.treatmentType ? TREATMENT_BADGES[item.treatmentType] : undefined;
  const isPotentiallyOverruled = item.goodLawStatus === 'POTENTIALLY_OVERRULED';
  const showGoodLaw =
    !isPotentiallyOverruled &&
    (item.treatmentType === 'CITED' || item.treatmentType === 'SIMILAR') &&
    item.goodLawStatus === 'GOOD_LAW';
  const hasNegativeTreatment = NEGATIVE_TREATMENTS.has(item.treatmentType ?? '');
  const snippet =
    !item.substantiveReason && hasNegativeTreatment
      ? formatSnippetFallback(item.treatmentSnippet)
      : '';
  const hasPassageJump = Boolean(item.anchorQuote || hasNegativeTreatment);
  const anchor: JudgmentAnchor = { anchorQuote: item.anchorQuote, paraRef: item.paraRef };
  const matchPercent =
    subTab === 'SIMILAR' && item.similarityScore !== null && item.similarityScore !== undefined
      ? Math.round(Math.max(0, Math.min(1, item.similarityScore)) * 100)
      : null;

  const showActions =
    hasPassageJump ||
    (isPotentiallyOverruled && item.overruledByAuthorityId) ||
    onSaveToMatter ||
    onUseInDraft;

  return (
    <article className="related-card">
      <div className="related-card-top">
        <button
          type="button"
          className="related-card-title-btn"
          onClick={() => onOpenAuthority(item.authorityId, null)}
        >
          {item.caseTitle}
        </button>
        <div className="related-card-pills">
          {treatment && <span className={treatment.className}>{treatment.label}</span>}
          {isPotentiallyOverruled && (
            <span className="related-status-pill badge-rose">Potentially Overruled</span>
          )}
          {showGoodLaw && <span className="related-status-pill badge-emerald">Good Law</span>}
          {matchPercent !== null && (
            <span className="related-match-pill">{matchPercent}% match</span>
          )}
        </div>
      </div>

      <div className="related-card-meta">
        {item.primaryCitation && <span className="related-meta-cite">{item.primaryCitation}</span>}
        {item.decisionYear ? <span className="tag-pill">{item.decisionYear}</span> : null}
        {item.courtCode && <span className="tag-pill">{item.courtCode}</span>}
        {item.benchCount && item.benchCount > 0 ? (
          <span className="tag-pill">
            {item.isConstitutionBench ? `${item.benchCount}J Const. Bench` : `${item.benchCount}J`}
          </span>
        ) : null}
        {item.citedByCount > 0 && <span className="tag-pill">Cited by {item.citedByCount}</span>}
      </div>

      {item.substantiveReason ? (
        <div className="related-reason-box">
          <p>{item.substantiveReason}</p>
          {item.paraRef && <span className="related-para-badge">{item.paraRef}</span>}
        </div>
      ) : snippet ? (
        <div className="related-snippet">
          <p>{snippet}</p>
          {item.paraRef && <span className="related-para-badge">{item.paraRef}</span>}
        </div>
      ) : null}

      {subTab === 'SIMILAR' && (
        <>
          {item.twoLineRatio && <p className="related-ratio-clamp">{item.twoLineRatio}</p>}
          {item.sharedTuples.length > 0 && (
            <div className="statutory-tuples-row">
              {item.sharedTuples.map((tuple) => (
                <span key={tuple} className="tuple-pill">
                  {formatActSectionTuple(tuple)}
                </span>
              ))}
            </div>
          )}
        </>
      )}

      {showActions && (
        <div className="related-card-actions">
          <div className="related-nav-links">
            {subTab === 'CITED_BY' && hasPassageJump && (
              <button
                type="button"
                className="related-action-link"
                onClick={() => onOpenAuthority(item.authorityId, anchor)}
              >
                <span>Read passage</span>
                <ArrowRight size={12} aria-hidden="true" />
              </button>
            )}
            {subTab === 'RELIES_ON' && hasPassageJump && onJumpInCurrentJudgment && (
              <button
                type="button"
                className="related-action-link"
                onClick={() => onJumpInCurrentJudgment(anchor)}
              >
                <span>Read passage here</span>
                <ArrowRight size={12} aria-hidden="true" />
              </button>
            )}
            {isPotentiallyOverruled && item.overruledByAuthorityId && (
              <button
                type="button"
                className="related-action-link danger"
                onClick={() => onOpenAuthority(item.overruledByAuthorityId as string, null)}
              >
                <span>View Overruling Case</span>
                <ArrowRight size={12} aria-hidden="true" />
              </button>
            )}
          </div>

          {(onSaveToMatter || onUseInDraft) && (
            <div className="related-studio-btns">
              {onSaveToMatter && (
                <button
                  type="button"
                  className="related-studio-btn"
                  onClick={() => onSaveToMatter(item)}
                >
                  <Bookmark size={12} aria-hidden="true" />
                  <span>Save to Matter</span>
                </button>
              )}
              {onUseInDraft && (
                <button
                  type="button"
                  className="related-studio-btn primary"
                  onClick={() => onUseInDraft(item)}
                >
                  <Plus size={12} aria-hidden="true" />
                  <span>Use in draft</span>
                </button>
              )}
            </div>
          )}
        </div>
      )}
    </article>
  );
}
