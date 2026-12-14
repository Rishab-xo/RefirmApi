'use client';

import { Loader2, Plus, Sparkles, X } from 'lucide-react';
import { useCallback, useMemo, useState, type ReactNode } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Select } from '@/components/ui/Field';
import { StateView } from '@/components/ui/StateView';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { getErrorMessage, type ApiClient } from '@/lib/api';
import { cn } from '@/lib/cn';
import {
  getRecommendedPrecedents,
  listPinnedPrecedents,
  pinPrecedent,
  unpinPrecedent,
} from '@/lib/drafting/api';
import {
  blockDisplayLabel,
  canonicalBlockKey,
  isWeavableSource,
  MAX_SELECTED_WEAVE,
  primaryCitationOf,
} from '@/lib/drafting/precedentWeave';
import type {
  CounselCitationInput,
  DocumentBlock,
  PinnedPrecedent,
  PinPrecedentResponse,
  PrecedentPostureTag,
  PrecedentSourceType,
  WeaveMode,
  WorkspaceDraft,
} from '@/lib/drafting/types';
import { CounselCitationForm } from './CounselCitationForm';
import { PrecedentPostureBadge, PrecedentSourceBadge } from './PrecedentBadges';
import { usePrecedentSearch } from './usePrecedentSearch';

export interface PanelWeaveRequest {
  mode: WeaveMode;
  precedentIds?: string[];
}

interface PrecedentsPanelProps {
  client: ApiClient;
  workspaceId: string;
  draft: WorkspaceDraft;
  /** Bumped by the parent after a weave so ranks and cited / queued flags reload. */
  refreshKey: number;
  /** Non-null when weaving is unavailable (AI population running, legacy draft, no target). */
  weaveBlockedReason: string | null;
  /** True while a weave preview or apply is running. */
  weaveBusy: boolean;
  /** Unlocked narrative sections a sidebar weave can target. */
  weaveTargets: DocumentBlock[];
  weaveTargetKey: string | null;
  onWeaveTargetChange: (key: string) => void;
  onWeave: (request: PanelWeaveRequest) => void;
  /** The draft's ready-to-weave queue after a pin / unpin. */
  onQueueChanged: (readyToWeaveIds: string[]) => void;
  notify: (message: string) => void;
}

/** One authority row in "In this draft / pinned". */
interface PinnedRow {
  id: string;
  caseTitle: string;
  citation: string | null;
  ratio: string | null;
  sourceType: PrecedentSourceType;
  postureTag: PrecedentPostureTag | null;
  pinned: boolean;
  cited: boolean;
  queued: boolean;
}

/** A pin made in this session, shown at once while the server's pinned list reloads. */
type SessionPin = Pick<PinnedRow, 'id' | 'caseTitle' | 'citation' | 'ratio' | 'sourceType'>;

function sessionPinFrom(response: PinPrecedentResponse): SessionPin {
  return {
    id: response.authorityId,
    caseTitle: response.caseTitle,
    citation: response.citation || null,
    ratio: response.twoLineRatio || null,
    sourceType: response.sourceType,
  };
}

/**
 * Flat Precedents tab: quick search, counsel-supplied citation, weave actions, then two lists —
 * authorities already in this draft / pinned to the matter, and the 0-LLM matter ranking.
 */
export function PrecedentsPanel({
  client,
  workspaceId,
  draft,
  refreshKey,
  weaveBlockedReason,
  weaveBusy,
  weaveTargets,
  weaveTargetKey,
  onWeaveTargetChange,
  onWeave,
  onQueueChanged,
  notify,
}: PrecedentsPanelProps) {
  const draftId = draft.draftId;
  const isPopulating = draft.populationStatus === 'POPULATING';
  const search = usePrecedentSearch(client, { limit: 8 });

  const [selected, setSelected] = useState<string[]>([]);
  const [sessionPins, setSessionPins] = useState<SessionPin[]>([]);
  const [unpinnedIds, setUnpinnedIds] = useState<string[]>([]);
  const [pendingId, setPendingId] = useState<string | null>(null);
  const [customOpen, setCustomOpen] = useState(false);
  const [rankReload, setRankReload] = useState(0);

  // Matter pins (verified + counsel-supplied) with this draft's flags; the source of truth for
  // "In this draft / pinned", so every pin survives a reload. Same reload triggers as the ranking.
  const pinnedFetcher = useCallback(
    (signal: AbortSignal) => listPinnedPrecedents(client, workspaceId, draftId, signal),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [client, draftId, rankReload, refreshKey, workspaceId],
  );
  const pinnedResource = useAsyncResource(pinnedFetcher);
  // Keep the last loaded list on screen while a reload is in flight (no flicker after pin / weave).
  const [lastPinned, setLastPinned] = useState<PinnedPrecedent[] | undefined>(undefined);
  if (pinnedResource.data && pinnedResource.data !== lastPinned) {
    setLastPinned(pinnedResource.data);
  }
  const serverPins = pinnedResource.data ?? lastPinned;

  // Ranked list: loads on mount, after every weave / pin, and again once population finishes.
  // `refreshKey` / `rankReload` are deliberate dependencies: a new fetcher identity reloads.
  const recommendedFetcher = useCallback(
    (signal: AbortSignal) => getRecommendedPrecedents(client, workspaceId, draftId, 8, signal),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [client, draftId, rankReload, refreshKey, workspaceId],
  );
  const recommended = useAsyncResource(isPopulating ? null : recommendedFetcher);

  const readyIds = useMemo(
    () => new Set(draft.verificationReport?.readyToWeaveAuthorityIds ?? []),
    [draft.verificationReport],
  );
  const citedIds = useMemo(
    () => new Set(draft.verificationReport?.citedAuthorityIds ?? []),
    [draft.verificationReport],
  );

  const { pinnedRows, rankedRows, unresolvedQueuedIds } = useMemo(() => {
    const removed = new Set(unpinnedIds);
    const rows = new Map<string, PinnedRow>();
    const ranked: PinnedRow[] = [];
    for (const pin of serverPins ?? []) {
      if (removed.has(pin.id)) continue;
      rows.set(pin.id, {
        id: pin.id,
        caseTitle: pin.caseTitle,
        citation: primaryCitationOf(pin),
        ratio: pin.oneLineRatio,
        sourceType: pin.sourceType,
        postureTag: null,
        pinned: true,
        cited: pin.alreadyCitedInDraft || citedIds.has(pin.id),
        queued: pin.readyToWeave || readyIds.has(pin.id),
      });
    }
    for (const rec of recommended.data ?? []) {
      const existing = rows.get(rec.id);
      if (existing) {
        // Matter pin that is also ranked: keep the pin row, add the ranking's posture.
        rows.set(rec.id, { ...existing, postureTag: rec.postureTag });
        continue;
      }
      const sessionPinned = sessionPins.some((p) => p.id === rec.id);
      const row: PinnedRow = {
        id: rec.id,
        caseTitle: rec.caseTitle,
        citation: primaryCitationOf(rec),
        ratio: rec.oneLineRatio,
        sourceType: rec.sourceType,
        postureTag: rec.postureTag,
        pinned: !removed.has(rec.id) && (rec.alreadyPinned || sessionPinned),
        cited: rec.alreadyCitedInDraft || citedIds.has(rec.id),
        queued: readyIds.has(rec.id),
      };
      if (row.pinned || row.cited || row.queued) rows.set(row.id, row);
      else ranked.push(row);
    }
    for (const pin of sessionPins) {
      if (removed.has(pin.id) || rows.has(pin.id)) continue;
      rows.set(pin.id, {
        ...pin,
        postureTag: null,
        pinned: true,
        cited: citedIds.has(pin.id),
        queued: readyIds.has(pin.id),
      });
    }
    const unresolved = [...readyIds].filter((id) => !rows.has(id));
    return { pinnedRows: [...rows.values()], rankedRows: ranked, unresolvedQueuedIds: unresolved };
  }, [citedIds, readyIds, recommended.data, serverPins, sessionPins, unpinnedIds]);

  const visibleIds = useMemo(
    () => new Set([...pinnedRows, ...rankedRows].map((row) => row.id)),
    [pinnedRows, rankedRows],
  );
  const selectedVisible = selected.filter((id) => visibleIds.has(id));
  const pinnedLoadError = !serverPins && pinnedResource.error;
  const weaveDisabled = weaveBlockedReason !== null || weaveBusy;

  const toggleSelected = (id: string) =>
    setSelected((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));

  const recordPin = (response: PinPrecedentResponse) => {
    setSessionPins((prev) => [
      sessionPinFrom(response),
      ...prev.filter((p) => p.id !== response.authorityId),
    ]);
    setUnpinnedIds((prev) => prev.filter((id) => id !== response.authorityId));
    if (response.queuedForDraftId === draftId) onQueueChanged(response.readyToWeaveAuthorityIds);
    setRankReload((n) => n + 1);
  };

  const pinVerified = async (authorityId: string) => {
    if (pendingId) return;
    setPendingId(authorityId);
    try {
      // Pinned from inside a draft: also queued on it as ready-to-weave (no background rewrite).
      recordPin(await pinPrecedent(client, workspaceId, { authorityId, draftId }));
      notify('Pinned to the matter and queued for this draft');
    } catch (error) {
      notify(`Not pinned: ${getErrorMessage(error)}`);
    } finally {
      setPendingId(null);
    }
  };

  const pinCounsel = async (citation: CounselCitationInput) => {
    try {
      recordPin(
        await pinPrecedent(client, workspaceId, {
          caseTitle: citation.caseTitle,
          citation: citation.citation,
          twoLineRatio: citation.twoLineRatio ?? null,
          draftId,
        }),
      );
      setCustomOpen(false);
      notify('Counsel-supplied citation pinned and queued for this draft');
    } catch (error) {
      notify(`Not pinned: ${getErrorMessage(error)}`);
      throw error;
    }
  };

  const unpin = async (authorityId: string) => {
    if (pendingId) return;
    setPendingId(authorityId);
    try {
      await unpinPrecedent(client, workspaceId, authorityId, draftId);
      setUnpinnedIds((prev) => [...prev, authorityId]);
      setSessionPins((prev) => prev.filter((p) => p.id !== authorityId));
      setSelected((prev) => prev.filter((id) => id !== authorityId));
      if (readyIds.has(authorityId)) {
        onQueueChanged([...readyIds].filter((id) => id !== authorityId));
      }
      setRankReload((n) => n + 1);
      notify('Unpinned from the matter');
    } catch (error) {
      notify(`Not unpinned: ${getErrorMessage(error)}`);
    } finally {
      setPendingId(null);
    }
  };

  const weaveIds = (ids: string[]) => onWeave({ mode: 'SELECTED', precedentIds: ids });

  return (
    <div className="flex min-h-0 flex-1 flex-col overflow-y-auto">
      {/* Quick search + optional counsel citation */}
      <div className="flex flex-col gap-2 border-b border-gray-200 p-3">
        <div className="flex items-center gap-1.5">
          <div className="relative min-w-0 flex-1">
            <input
              type="search"
              className="input h-8 w-full text-xs"
              placeholder="Search SC judgments or citations…"
              aria-label="Search judgments"
              maxLength={200}
              value={search.input}
              onChange={(event) => search.setInput(event.target.value)}
            />
            {search.status === 'loading' && (
              <Loader2
                size={13}
                className="absolute top-1/2 right-2.5 -translate-y-1/2 animate-spin text-gray-400"
                aria-label="Searching"
              />
            )}
          </div>
          <Button
            type="button"
            size="sm"
            variant={customOpen ? 'primary' : 'secondary'}
            aria-expanded={customOpen}
            title="Add counsel-supplied citation"
            onClick={() => setCustomOpen((open) => !open)}
          >
            {customOpen ? <X size={12} aria-hidden="true" /> : <Plus size={12} aria-hidden="true" />}
            <span>Custom</span>
          </Button>
        </div>
        {search.status === 'error' && (
          <p className="text-xs text-danger-700" role="alert">
            {getErrorMessage(search.error)}
          </p>
        )}
        {search.status === 'ready' && search.results.length === 0 && (
          <p className="text-xs text-gray-500">No verified judgment matches “{search.query}”.</p>
        )}
        {search.results.length > 0 && (
          <ul className="flex flex-col gap-1.5" aria-label="Search results">
            {search.results.map((hit) => (
              <li key={hit.id} className="rounded-md border border-gray-200 bg-white p-2">
                <AuthoritySummary
                  caseTitle={hit.caseTitle}
                  citation={primaryCitationOf(hit)}
                  ratio={hit.oneLineRatio}
                  expandableRatio
                  badges={<PrecedentSourceBadge sourceType={hit.sourceType} />}
                />
                <div className="mt-1.5 flex gap-1.5">
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={pendingId !== null}
                    onClick={() => void pinVerified(hit.id)}
                  >
                    <Plus size={12} aria-hidden="true" />
                    <span>Pin</span>
                  </Button>
                  <Button
                    size="sm"
                    variant="ghost"
                    disabled={weaveDisabled}
                    title={weaveBlockedReason ?? undefined}
                    onClick={() => weaveIds([hit.id])}
                  >
                    <Sparkles size={12} aria-hidden="true" />
                    <span>Weave</span>
                  </Button>
                </div>
              </li>
            ))}
          </ul>
        )}

        {customOpen && (
          <div className="rounded-md border border-gray-200 bg-gray-50 p-2.5">
            <div className="mb-2 flex items-center justify-between text-xs font-semibold text-gray-700">
              <span>Add counsel-supplied citation</span>
              <button
                type="button"
                className="text-gray-400 hover:text-gray-700"
                aria-label="Close custom citation form"
                onClick={() => setCustomOpen(false)}
              >
                <X size={13} aria-hidden="true" />
              </button>
            </div>
            <CounselCitationForm
              actions={[{ label: 'Pin to matter', variant: 'primary', onSelect: pinCounsel }]}
            />
          </div>
        )}
      </div>

      {/* Compact single-row weave bar */}
      <div className="flex flex-col gap-1.5 border-b border-gray-200 bg-gray-50/80 px-3 py-2">
        <div className="flex items-center justify-between gap-2">
          {weaveTargets.length > 1 ? (
            <Select
              aria-label="Target section to weave into"
              className="h-7 min-w-0 flex-1 text-xs"
              value={weaveTargetKey ?? ''}
              onChange={(event) => onWeaveTargetChange(event.target.value)}
            >
              {weaveTargets.map((block) => (
                <option key={block.blockId} value={canonicalBlockKey(block)}>
                  Into: {blockDisplayLabel(block)}
                </option>
              ))}
            </Select>
          ) : (
            <span className="min-w-0 truncate text-xs text-gray-600">
              {weaveTargets[0] ? (
                <>
                  Into: <strong className="text-gray-800">{blockDisplayLabel(weaveTargets[0])}</strong>
                </>
              ) : (
                'Weave authorities'
              )}
            </span>
          )}

          {selectedVisible.length > 0 ? (
            <div className="flex shrink-0 items-center gap-1">
              <Button
                size="sm"
                variant="primary"
                disabled={weaveDisabled || selectedVisible.length > MAX_SELECTED_WEAVE}
                onClick={() => weaveIds(selectedVisible)}
              >
                Weave ({selectedVisible.length})
              </Button>
              <Button
                size="sm"
                variant="ghost"
                onClick={() => setSelected([])}
                title="Clear selection"
              >
                Clear
              </Button>
            </div>
          ) : (
            <Button
              size="sm"
              variant="secondary"
              className="shrink-0"
              disabled={weaveDisabled}
              title={weaveBlockedReason ?? 'Let AI pick and weave 2–3 relevant authorities'}
              onClick={() => onWeave({ mode: 'AI_PICK' })}
            >
              <Sparkles size={12} aria-hidden="true" />
              <span>AI pick &amp; weave</span>
            </Button>
          )}
        </div>
        {selectedVisible.length > MAX_SELECTED_WEAVE && (
          <p className="text-xs text-amber-800" role="note">
            Select at most {MAX_SELECTED_WEAVE} authorities per weave.
          </p>
        )}
        {weaveBlockedReason && (
          <p className="text-xs text-gray-500" role="note">
            {weaveBlockedReason}
          </p>
        )}
      </div>

      {/* In this draft / pinned (shown only when items, loading, or errors exist) */}
      {(pinnedRows.length > 0 ||
        unresolvedQueuedIds.length > 0 ||
        Boolean(pinnedLoadError) ||
        (!serverPins && pinnedResource.loading)) && (
        <Section title="In this draft · Pinned" count={pinnedRows.length}>
          {pinnedLoadError && (
            <p className="mb-2 text-xs text-danger-700" role="alert">
              Pinned authorities could not be loaded: {pinnedLoadError}
            </p>
          )}
          {!serverPins && pinnedResource.loading && pinnedRows.length === 0 ? (
            <StateView kind="loading" compact title="Loading pinned authorities…" />
          ) : (
            <ul className="flex flex-col gap-1.5">
              {pinnedRows.map((row) => (
                <li key={row.id} className="rounded-md border border-gray-200 p-2">
                  <div className="flex items-start gap-2">
                    <SelectBox
                      id={row.id}
                      title={row.caseTitle}
                      checked={selected.includes(row.id)}
                      disabled={!isWeavableSource(row.sourceType)}
                      onToggle={toggleSelected}
                    />
                    <div className="min-w-0 flex-1">
                      <AuthoritySummary
                        caseTitle={row.caseTitle}
                        citation={row.citation}
                        ratio={row.ratio}
                        expandableRatio
                        badges={
                          <>
                            <PrecedentSourceBadge sourceType={row.sourceType} />
                            <PrecedentPostureBadge postureTag={row.postureTag} />
                            {row.cited && <Badge variant="success">Cited in draft</Badge>}
                            {row.queued && <Badge variant="accent">Ready to weave</Badge>}
                          </>
                        }
                      />
                      <div className="mt-1.5 flex gap-1.5">
                        {row.queued && isWeavableSource(row.sourceType) && (
                          <Button
                            size="sm"
                            variant="primary"
                            disabled={weaveDisabled}
                            title={weaveBlockedReason ?? undefined}
                            onClick={() => weaveIds([row.id])}
                          >
                            <Sparkles size={12} aria-hidden="true" />
                            <span>Weave</span>
                          </Button>
                        )}
                        {row.pinned && (
                          <Button
                            size="sm"
                            variant="ghost"
                            disabled={pendingId !== null}
                            onClick={() => void unpin(row.id)}
                          >
                            <X size={12} aria-hidden="true" />
                            <span>Unpin</span>
                          </Button>
                        )}
                      </div>
                    </div>
                  </div>
                </li>
              ))}
            </ul>
          )}
          {unresolvedQueuedIds.length > 0 && (
            <div className="mt-2 flex flex-wrap items-center justify-between gap-2 rounded-md border border-dashed border-gray-300 p-2 text-xs text-gray-600">
              <span>
                {unresolvedQueuedIds.length} more queued for this draft (details load after weaving)
              </span>
              <Button
                size="sm"
                variant="secondary"
                disabled={weaveDisabled}
                onClick={() => weaveIds(unresolvedQueuedIds.slice(0, MAX_SELECTED_WEAVE))}
              >
                Weave queued
              </Button>
            </div>
          )}
        </Section>
      )}

      {/* Ranked for this matter (0-LLM) */}
      <Section title="Ranked for this matter" count={rankedRows.length}>
        {isPopulating ? (
          <p className="text-xs text-gray-500">Rankings load once AI drafting finishes.</p>
        ) : recommended.loading && !recommended.data ? (
          <StateView kind="loading" compact title="Ranking authorities…" />
        ) : recommended.error ? (
          <StateView kind="error" compact title="Rankings unavailable" text={recommended.error} />
        ) : rankedRows.length === 0 ? (
          <p className="text-xs text-gray-500">No further ranked authorities for this matter.</p>
        ) : (
          <ul className="flex flex-col gap-1.5">
            {rankedRows.map((row) => (
              <li key={row.id} className="rounded-md border border-gray-200 p-2">
                <div className="flex items-start gap-2">
                  <SelectBox
                    id={row.id}
                    title={row.caseTitle}
                    checked={selected.includes(row.id)}
                    onToggle={toggleSelected}
                  />
                  <div className="min-w-0 flex-1">
                    <div className="flex items-start justify-between gap-1.5">
                      <p className="text-xs leading-snug font-semibold text-gray-900">
                        {row.caseTitle}
                      </p>
                      <Button
                        size="sm"
                        variant="ghost"
                        className="h-6 shrink-0 px-1.5 text-xs"
                        disabled={pendingId !== null}
                        title="Pin to matter"
                        onClick={() => void pinVerified(row.id)}
                      >
                        <Plus size={11} aria-hidden="true" />
                        <span>Pin</span>
                      </Button>
                    </div>
                    <AuthoritySummary
                      citation={row.citation}
                      ratio={row.ratio}
                      expandableRatio
                      badges={
                        <>
                          <PrecedentSourceBadge sourceType={row.sourceType} />
                          <PrecedentPostureBadge postureTag={row.postureTag} />
                        </>
                      }
                    />
                  </div>
                </div>
              </li>
            ))}
          </ul>
        )}
      </Section>
    </div>
  );
}

function Section({
  title,
  count,
  children,
}: {
  title: string;
  count: number;
  children: ReactNode;
}) {
  return (
    <section className="border-b border-gray-200 p-3" aria-label={title}>
      <h3 className="mb-2 flex items-center gap-1.5 text-xs font-semibold tracking-wide text-gray-500 uppercase">
        <span>{title}</span>
        {count > 0 && <Badge variant="neutral">{count}</Badge>}
      </h3>
      {children}
    </section>
  );
}

function SelectBox({
  id,
  title,
  checked,
  disabled = false,
  onToggle,
}: {
  id: string;
  title: string;
  checked: boolean;
  disabled?: boolean;
  onToggle: (id: string) => void;
}) {
  return (
    <input
      type="checkbox"
      className="mt-0.5 h-3.5 w-3.5 shrink-0 accent-[#963417]"
      aria-label={`Select ${title} for weaving`}
      checked={checked && !disabled}
      disabled={disabled}
      onChange={() => onToggle(id)}
    />
  );
}

function AuthoritySummary({
  caseTitle,
  citation,
  ratio,
  badges,
  expandableRatio = false,
}: {
  caseTitle?: string;
  citation: string | null;
  ratio: string | null;
  badges?: ReactNode;
  expandableRatio?: boolean;
}) {
  const [expanded, setExpanded] = useState(false);
  return (
    <div className="flex min-w-0 flex-col gap-1">
      {caseTitle && <p className="text-xs leading-snug font-semibold text-gray-900">{caseTitle}</p>}
      {citation && <p className="text-xs text-gray-600">{citation}</p>}
      {badges && <div className="flex flex-wrap gap-1">{badges}</div>}
      {ratio &&
        (expandableRatio ? (
          <button
            type="button"
            className={cn(
              'text-left text-xs leading-normal text-gray-600',
              !expanded && 'line-clamp-1',
            )}
            aria-expanded={expanded}
            title={expanded ? 'Collapse ratio' : 'Show full ratio'}
            onClick={() => setExpanded((open) => !open)}
          >
            {ratio}
          </button>
        ) : (
          <p className="line-clamp-1 text-xs leading-normal text-gray-600" title={ratio}>
            {ratio}
          </p>
        ))}
    </div>
  );
}
