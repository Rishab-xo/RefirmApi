'use client';

import { ArrowRight, Bookmark, Plus, RefreshCw } from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Badge, type BadgeVariant } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { PrecedentScaleIcon } from '@/components/ui/RefirmIcons';
import { StateView } from '@/components/ui/StateView';
import { Tab, TabList } from '@/components/ui/Tabs';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { getErrorMessage, isAbortError, useApiClient } from '@/lib/api';
import { BoundedCache } from '@/lib/boundedCache';
import { cn } from '@/lib/cn';
import { getRelatedCitationsPage, getRelatedJudgments } from '@/lib/judgments/api';
import { formatActSectionTuple } from '@/lib/judgments/library';
import type {
  CitationDirection,
  CitationTreatmentFilter,
  JudgmentAnchor,
  RelatedJudgmentItem,
  RelatedJudgmentsResponse,
} from '@/lib/judgments/types';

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

const TREATMENT_BADGES: Record<string, { label: string; variant: BadgeVariant }> = {
  OVERRULED: { label: 'Overruled', variant: 'danger' },
  PER_INCURIAM: { label: 'Per Incuriam', variant: 'danger' },
  DISTINGUISHED: { label: 'Distinguished', variant: 'warning' },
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
    return <StateView kind="loading" compact title="Loading related judgments…" />;
  }

  if (error || !summary) {
    return (
      <StateView
        kind="error"
        compact
        title="Related judgments unavailable"
        text={error ?? 'Related judgments are not available.'}
        action={
          <Button variant="secondary" size="sm" onClick={reload}>
            <RefreshCw size={14} aria-hidden="true" />
            <span>Retry</span>
          </Button>
        }
      />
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
    { id: 'SIMILAR', label: `Similar (${similarCases.length})` },
  ];

  return (
    <div
      className="flex flex-col gap-3"
      aria-label={
        currentAuthorityTitle
          ? `Related judgments for ${currentAuthorityTitle}`
          : 'Related judgments'
      }
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <TabList label="Related judgment categories" className="w-full">
          {tabs.map((tab) => (
            <Tab
              key={tab.id}
              selected={subTab === tab.id}
              className="flex-1 text-xs"
              onClick={() => switchSubTab(tab.id)}
            >
              {tab.label}
            </Tab>
          ))}
        </TabList>
      </div>

      {showFilterBar && activeDirection && (
        <div className="flex flex-wrap gap-1.5" role="group" aria-label="Treatment filter">
          <button
            type="button"
            aria-pressed={activeFilter === 'ALL'}
            className={cn(
              'rounded-full border px-2.5 py-1 text-xs font-semibold transition-colors',
              activeFilter === 'ALL'
                ? 'border-gray-900 bg-gray-900 text-white'
                : 'border-gray-200 bg-white text-gray-600 hover:bg-gray-50',
            )}
            onClick={() => changeFilter(activeDirection, 'ALL')}
          >
            All ({allCountForTab})
          </button>
          <button
            type="button"
            aria-pressed={activeFilter === 'NEGATIVE'}
            className={cn(
              'rounded-full border px-2.5 py-1 text-xs font-semibold transition-colors',
              activeFilter === 'NEGATIVE'
                ? 'border-danger-600 bg-danger-600 text-white'
                : 'border-gray-200 bg-white text-gray-600 hover:bg-gray-50',
            )}
            onClick={() => changeFilter(activeDirection, 'NEGATIVE')}
          >
            Negative &amp; Distinguished ({negativeCountForTab})
          </button>
        </div>
      )}

      {pageError && (
        <div
          className="flex items-center justify-between gap-2 rounded-md border border-danger-600/20 bg-danger-50 px-3 py-2 text-xs text-danger-700"
          role="alert"
        >
          <span>{pageError.message}</span>
          <Button variant="secondary" size="sm" onClick={pageError.retry}>
            <RefreshCw size={12} aria-hidden="true" />
            <span>Retry</span>
          </Button>
        </div>
      )}

      {busy === 'filter' ? (
        <StateView kind="loading" compact title="Filtering citations…" />
      ) : visibleItems.length === 0 ? (
        <StateView
          kind="empty"
          compact
          icon={<PrecedentScaleIcon size={24} aria-hidden="true" />}
          title="No matching citations"
          text={emptyMessage}
        />
      ) : (
        <div className="flex flex-col gap-3">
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
            <Button
              variant="secondary"
              size="sm"
              className="w-full"
              disabled={busy === 'more'}
              onClick={loadMore}
            >
              {busy === 'more' ? 'Loading more authorities…' : 'Load more'}
            </Button>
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
    <Card interactive className="flex flex-col gap-2.5 p-4">
      <div className="flex flex-col gap-1.5">
        <button
          type="button"
          className="text-left text-base leading-snug font-semibold text-gray-900 transition-colors hover:text-accent-600"
          onClick={() => onOpenAuthority(item.authorityId, null)}
        >
          {item.caseTitle}
        </button>
        <div className="flex flex-wrap items-center gap-1.5">
          {treatment && <Badge variant={treatment.variant}>{treatment.label}</Badge>}
          {isPotentiallyOverruled && <Badge variant="danger">Potentially Overruled</Badge>}
          {showGoodLaw && <Badge variant="success">Good Law</Badge>}
          {matchPercent !== null && <Badge variant="accent">{matchPercent}% match</Badge>}
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-1.5">
        {item.primaryCitation && <Badge variant="accent">{item.primaryCitation}</Badge>}
        {item.decisionYear ? <Badge variant="neutral">{item.decisionYear}</Badge> : null}
        {item.courtCode && <Badge variant="neutral">{item.courtCode}</Badge>}
        {item.benchCount && item.benchCount > 0 ? (
          <Badge variant="neutral">
            {item.isConstitutionBench ? `${item.benchCount}J Const. Bench` : `${item.benchCount}J`}
          </Badge>
        ) : null}
        {item.citedByCount > 0 && <Badge variant="neutral">Cited by {item.citedByCount}</Badge>}
      </div>

      {item.substantiveReason ? (
        <div className="rounded-md bg-gray-50 p-2.5 text-xs leading-normal text-gray-700">
          <p>{item.substantiveReason}</p>
          {item.paraRef && (
            <Badge variant="neutral" className="mt-1.5">
              {item.paraRef}
            </Badge>
          )}
        </div>
      ) : snippet ? (
        <div className="rounded-md bg-gray-50 p-2.5 text-xs leading-normal text-gray-600">
          <p>{snippet}</p>
          {item.paraRef && (
            <Badge variant="neutral" className="mt-1.5">
              {item.paraRef}
            </Badge>
          )}
        </div>
      ) : null}

      {subTab === 'SIMILAR' && (
        <>
          {item.twoLineRatio && (
            <p className="line-clamp-2 text-xs leading-normal text-gray-600">{item.twoLineRatio}</p>
          )}
          {item.sharedTuples.length > 0 && (
            <div className="flex flex-wrap gap-1">
              {item.sharedTuples.map((tuple) => (
                <Badge key={tuple} variant="neutral">
                  {formatActSectionTuple(tuple)}
                </Badge>
              ))}
            </div>
          )}
        </>
      )}

      {showActions && (
        <div className="flex flex-wrap items-center justify-between gap-2 border-t border-gray-100 pt-2">
          <div className="flex flex-wrap items-center gap-2">
            {subTab === 'CITED_BY' && hasPassageJump && (
              <Button
                variant="ghost"
                size="sm"
                onClick={() => onOpenAuthority(item.authorityId, anchor)}
              >
                <span>Read passage</span>
                <ArrowRight size={12} aria-hidden="true" />
              </Button>
            )}
            {subTab === 'RELIES_ON' && hasPassageJump && onJumpInCurrentJudgment && (
              <Button variant="ghost" size="sm" onClick={() => onJumpInCurrentJudgment(anchor)}>
                <span>Read passage here</span>
                <ArrowRight size={12} aria-hidden="true" />
              </Button>
            )}
            {isPotentiallyOverruled && item.overruledByAuthorityId && (
              <Button
                variant="ghost"
                size="sm"
                className="text-danger-700 hover:bg-danger-50"
                onClick={() => onOpenAuthority(item.overruledByAuthorityId as string, null)}
              >
                <span>View Overruling Case</span>
                <ArrowRight size={12} aria-hidden="true" />
              </Button>
            )}
          </div>

          {(onSaveToMatter || onUseInDraft) && (
            <div className="flex flex-wrap items-center gap-1.5">
              {onSaveToMatter && (
                <Button variant="secondary" size="sm" onClick={() => onSaveToMatter(item)}>
                  <Bookmark size={12} aria-hidden="true" />
                  <span>Save to Matter</span>
                </Button>
              )}
              {onUseInDraft && (
                <Button variant="primary" size="sm" onClick={() => onUseInDraft(item)}>
                  <Plus size={12} aria-hidden="true" />
                  <span>Use in draft</span>
                </Button>
              )}
            </div>
          )}
        </div>
      )}
    </Card>
  );
}
