'use client';

import {
  ArrowRight,
  Calendar,
  Check,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  ChevronsLeft,
  ChevronsRight,
  LayoutGrid,
  LayoutList,
  MoreHorizontal,
  Plus,
  RefreshCw,
  Search,
  Trash2,
  X,
} from 'lucide-react';
import { useRouter } from 'next/navigation';
import { useEffect, useMemo, useRef, useState } from 'react';
import { PrecedentScaleIcon } from '@/components/ui/RefirmIcons';
import { useToast } from '@/components/ui/Toast';
import { cn } from '@/lib/cn';
import type { CourtCaseTracked, WorkspaceSummaryItem } from '@/lib/workspaces/types';
import {
  buildCaseRowModels,
  buildCombinedCasesByMatter,
  caseDetailsHref,
  formatFullDateWithYear,
  formatSyncedLabel,
  readLocalTrackedCnrs,
  startOfToday,
  writeLocalTrackedCnrs,
  type LocalTrackedCnr,
  type TrackedCaseViewModel,
} from './caseTrackingModel';
import {
  TrackCaseModal,
  type CourtLookupPayload,
  type FetchedCourtCaseData,
  type SaveTrackedCasePayload,
} from './TrackCaseModal';

type TrackingTab = 'all' | 'upcoming' | 'pending' | 'unlinked';
type SortMode = 'next-hearing' | 'updated' | 'title' | 'status';
type ViewMode = 'list' | 'grid';

const WEEKDAYS = ['Su', 'Mo', 'Tu', 'We', 'Th', 'Fr', 'Sa'] as const;

const SORT_OPTIONS: Array<{ id: SortMode; label: string }> = [
  { id: 'next-hearing', label: 'Hearing Date' },
  { id: 'updated', label: 'Recently Updated' },
  { id: 'title', label: 'Case Title' },
  { id: 'status', label: 'Status' },
];

function dateKey(date: Date): string {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

function formatMonthYear(date: Date): string {
  return date.toLocaleDateString('en-IN', { month: 'long', year: 'numeric' });
}

function formatCountdown(target: Date, today: Date): string {
  const diffDays = Math.round((target.getTime() - today.getTime()) / (24 * 60 * 60 * 1000));
  if (diffDays === 0) return 'Today';
  if (diffDays === 1) return 'Tomorrow';
  return `In ${diffDays} days`;
}

interface CaseTrackingDashboardProps {
  matters: readonly WorkspaceSummaryItem[];
  selectedWorkspaceId: string | null;
  trackedCasesByWorkspaceId: Record<string, CourtCaseTracked[]>;
  loadingCases: boolean;
  onShowAllMatters: () => void;
  onOpenMatterOverview: (workspaceId: string) => void;
  onCreateMatter: () => void;
  /** Optional async handler wired once eCourtsIndia API sync is connected on the backend. */
  onRefreshCase?: (cnrOrRowKey: string, workspaceId: string) => Promise<void> | void;
  /** Optional async lookup handler for Supreme Court / HC / DC / NCLT / Consumer / GSTAT / Tribunals. */
  onFetchCaseDetails?: (lookup: CourtLookupPayload) => Promise<FetchedCourtCaseData | null>;
}

/**
 * Court & eCourts CNR tracking workspace inside <AppShell />.
 */
export function CaseTrackingDashboard({
  matters,
  selectedWorkspaceId,
  trackedCasesByWorkspaceId,
  loadingCases,
  onShowAllMatters,
  onOpenMatterOverview,
  onCreateMatter,
  onRefreshCase,
  onFetchCaseDetails,
}: CaseTrackingDashboardProps) {
  const router = useRouter();
  const showToast = useToast();
  const [localCnrs, setLocalCnrs] = useState<LocalTrackedCnr[]>(() => readLocalTrackedCnrs());
  const [query, setQuery] = useState('');
  const [activeTab, setActiveTab] = useState<TrackingTab>('all');
  const [sortMode, setSortMode] = useState<SortMode>('next-hearing');
  const [sortMenuOpen, setSortMenuOpen] = useState(false);
  const [viewMode, setViewMode] = useState<ViewMode>('list');
  const [openRowMenuKey, setOpenRowMenuKey] = useState<string | null>(null);
  const [inspectedRowKey, setInspectedRowKey] = useState<string | null>(null);
  const [refreshingKeys, setRefreshingKeys] = useState<Record<string, boolean>>({});
  const [syncedTimestamps, setSyncedTimestamps] = useState<Record<string, string>>({});

  const sortWrapRef = useRef<HTMLDivElement>(null);

  const [calendarOpen, setCalendarOpen] = useState(false);
  const [calendarMonth, setCalendarMonth] = useState<Date>(() => {
    const now = new Date();
    return new Date(now.getFullYear(), now.getMonth(), 1);
  });
  const [selectedDayKey, setSelectedDayKey] = useState<string | null>(null);

  // Track Case Modal target
  const [linkModalState, setLinkModalState] = useState<{
    open: boolean;
    matterId: string;
    seed: number;
  }>({ open: false, matterId: '', seed: 0 });

  // Close popovers cleanly on Escape or outside click
  useEffect(() => {
    const hasOpenOverlay = sortMenuOpen || openRowMenuKey !== null;
    if (!hasOpenOverlay) return;

    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return;
      setSortMenuOpen(false);
      setOpenRowMenuKey(null);
    };

    const onPointerDown = (event: PointerEvent) => {
      const target = event.target as Node;
      if (sortMenuOpen && sortWrapRef.current && !sortWrapRef.current.contains(target)) {
        setSortMenuOpen(false);
      }
      if (
        openRowMenuKey !== null &&
        !(target instanceof Element && target.closest('[data-row-menu]'))
      ) {
        setOpenRowMenuKey(null);
      }
    };

    document.addEventListener('keydown', onKeyDown);
    document.addEventListener('pointerdown', onPointerDown);
    return () => {
      document.removeEventListener('keydown', onKeyDown);
      document.removeEventListener('pointerdown', onPointerDown);
    };
  }, [openRowMenuKey, sortMenuOpen]);

  const activeMatter = useMemo(
    () =>
      selectedWorkspaceId
        ? (matters.find((m) => m.workspaceId === selectedWorkspaceId) ?? null)
        : null,
    [matters, selectedWorkspaceId],
  );

  const scopedMatters = useMemo(
    () => (activeMatter ? [activeMatter] : matters),
    [activeMatter, matters],
  );

  const combinedCasesByMatter = useMemo(
    () => buildCombinedCasesByMatter(matters, trackedCasesByWorkspaceId, localCnrs),
    [localCnrs, matters, trackedCasesByWorkspaceId],
  );

  const allRows = useMemo<TrackedCaseViewModel[]>(
    () => buildCaseRowModels(scopedMatters, combinedCasesByMatter, syncedTimestamps),
    [combinedCasesByMatter, scopedMatters, syncedTimestamps],
  );

  const openCaseDetails = (row: TrackedCaseViewModel) => {
    router.push(caseDetailsHref(row.routeId, row.workspaceId));
  };

  const tabCounts = useMemo(() => {
    let upcoming = 0;
    let pending = 0;
    let unlinked = 0;
    let totalLinked = 0;

    for (const row of allRows) {
      if (row.isLinked) totalLinked += 1;
      if (row.hearingTiming === 'future') upcoming += 1;
      if (row.isLinked && !row.isDisposed) pending += 1;
      if (!row.isLinked) unlinked += 1;
    }

    return {
      all: allRows.length,
      upcoming,
      pending,
      unlinked,
      totalLinked,
    };
  }, [allRows]);

  const nextUpcomingRow = useMemo(() => {
    const futureRows = allRows
      .filter((r) => r.hearingTiming === 'future' && r.parsedHearingDate !== null)
      .sort(
        (a, b) => (a.parsedHearingDate?.getTime() ?? 0) - (b.parsedHearingDate?.getTime() ?? 0),
      );
    return futureRows[0] ?? null;
  }, [allRows]);

  const inspectedRow = useMemo(() => {
    if (!inspectedRowKey) return null;
    return allRows.find((r) => r.rowKey === inspectedRowKey) ?? null;
  }, [allRows, inspectedRowKey]);

  // Eliminate single-case duplication: only show Spotlight when there is a real upcoming hearing OR user clicked a row to inspect
  const spotlightRow = inspectedRow ?? nextUpcomingRow;

  const hearingDaysSet = useMemo(() => {
    const set = new Set<string>();
    for (const row of allRows) {
      if (row.hearingTiming === 'future' && row.parsedHearingDate) {
        set.add(dateKey(row.parsedHearingDate));
      }
    }
    return set;
  }, [allRows]);

  const upcomingScheduleItems = useMemo(() => {
    const futureRows = allRows
      .filter((r) => r.hearingTiming === 'future' && r.parsedHearingDate !== null)
      .sort(
        (a, b) => (a.parsedHearingDate?.getTime() ?? 0) - (b.parsedHearingDate?.getTime() ?? 0),
      );

    if (selectedDayKey) {
      return futureRows.filter(
        (r) => r.parsedHearingDate && dateKey(r.parsedHearingDate) === selectedDayKey,
      );
    }

    return futureRows.slice(0, 5);
  }, [allRows, selectedDayKey]);

  const visibleRows = useMemo(() => {
    const q = query.trim().toLowerCase();

    const filtered = allRows.filter((row) => {
      if (activeTab === 'upcoming' && row.hearingTiming !== 'future') return false;
      if (activeTab === 'pending' && !(row.isLinked && !row.isDisposed)) return false;
      if (activeTab === 'unlinked' && row.isLinked) return false;
      if (
        selectedDayKey &&
        (!row.parsedHearingDate || dateKey(row.parsedHearingDate) !== selectedDayKey)
      ) {
        return false;
      }

      if (!q) return true;
      return [
        row.caseTitle,
        row.matterTitle,
        row.cnr ?? '',
        row.caseType,
        row.courtName ?? '',
        row.caseStatus,
      ]
        .join(' ')
        .toLowerCase()
        .includes(q);
    });

    const sorted = [...filtered];
    sorted.sort((a, b) => {
      if (sortMode === 'next-hearing') {
        const aTime = a.parsedHearingDate?.getTime() ?? Number.POSITIVE_INFINITY;
        const bTime = b.parsedHearingDate?.getTime() ?? Number.POSITIVE_INFINITY;
        if (aTime !== bTime) return aTime - bTime;
      } else if (sortMode === 'title') {
        return a.caseTitle.localeCompare(b.caseTitle);
      } else if (sortMode === 'status') {
        return a.statusBadge.localeCompare(b.statusBadge);
      }
      const aUpd = a.updatedAt ? new Date(a.updatedAt).getTime() : 0;
      const bUpd = b.updatedAt ? new Date(b.updatedAt).getTime() : 0;
      return bUpd - aUpd;
    });

    return sorted;
  }, [activeTab, allRows, query, selectedDayKey, sortMode]);

  const calendarGrid = useMemo(() => {
    const year = calendarMonth.getFullYear();
    const month = calendarMonth.getMonth();
    const firstDayOfWeek = new Date(year, month, 1).getDay();
    const daysInMonth = new Date(year, month + 1, 0).getDate();
    const prevMonthDays = new Date(year, month, 0).getDate();

    const cells: Array<{
      date: Date;
      dayNumber: number;
      inCurrentMonth: boolean;
      key: string;
    }> = [];

    for (let i = firstDayOfWeek - 1; i >= 0; i -= 1) {
      const d = new Date(year, month - 1, prevMonthDays - i);
      cells.push({ date: d, dayNumber: d.getDate(), inCurrentMonth: false, key: dateKey(d) });
    }

    for (let day = 1; day <= daysInMonth; day += 1) {
      const d = new Date(year, month, day);
      cells.push({ date: d, dayNumber: day, inCurrentMonth: true, key: dateKey(d) });
    }

    const trailing = (7 - (cells.length % 7)) % 7;
    for (let day = 1; day <= trailing; day += 1) {
      const d = new Date(year, month + 1, day);
      cells.push({ date: d, dayNumber: day, inCurrentMonth: false, key: dateKey(d) });
    }

    return cells;
  }, [calendarMonth]);

  const today = startOfToday();
  const todayKey = dateKey(today);

  const existingCnrsByMatter = useMemo(() => {
    const out: Record<string, string[]> = {};
    for (const ws of matters) {
      out[ws.workspaceId] = (combinedCasesByMatter[ws.workspaceId] ?? [])
        .map((c) => c.cnrNumber)
        .filter((v): v is string => Boolean(v));
    }
    return out;
  }, [combinedCasesByMatter, matters]);

  const openTrackModal = (preferredWorkspaceId?: string) => {
    if (matters.length === 0) {
      onCreateMatter();
      return;
    }
    setLinkModalState((prev) => ({
      open: true,
      matterId: preferredWorkspaceId ?? selectedWorkspaceId ?? matters[0]?.workspaceId ?? '',
      seed: prev.seed + 1,
    }));
  };

  const handleSaveCase = (payload: SaveTrackedCasePayload) => {
    const entry: LocalTrackedCnr = {
      id: `case-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
      workspaceId: payload.workspaceId,
      cnrNumber: payload.cnrNumber,
      courtPortal: payload.courtPortal,
      tribunalName: payload.tribunalName,
      bench: payload.bench,
      caseNumber: payload.caseNumber,
      caseYear: payload.caseYear,
      courtName: payload.courtName,
      caseTitle: payload.caseTitle,
      caseType: payload.caseType,
      nextHearingDate: payload.nextHearingDate,
      status: payload.stage,
      lastSyncedAt: null,
      createdAt: new Date().toISOString(),
    };

    const next = [...localCnrs, entry];
    setLocalCnrs(next);
    writeLocalTrackedCnrs(next);
    setLinkModalState((prev) => ({ ...prev, open: false }));
    const label =
      payload.cnrNumber ||
      (payload.caseNumber && payload.caseYear
        ? `${payload.caseNumber}/${payload.caseYear}`
        : 'case');
    showToast(`Linked ${label} to tracker`);
  };

  const handleRemoveLocalCnr = (localId: string, cnrLabel: string | null) => {
    const next = localCnrs.filter((item) => item.id !== localId);
    setLocalCnrs(next);
    writeLocalTrackedCnrs(next);
    setOpenRowMenuKey(null);
    if (inspectedRowKey?.endsWith(localId)) {
      setInspectedRowKey(null);
    }
    showToast(cnrLabel ? `Removed ${cnrLabel}` : 'Removed tracked case');
  };

  const handleRefreshRow = async (row: TrackedCaseViewModel) => {
    if (refreshingKeys[row.rowKey]) return;
    setRefreshingKeys((prev) => ({ ...prev, [row.rowKey]: true }));
    try {
      if (onRefreshCase) {
        await onRefreshCase(row.cnr ?? row.rowKey, row.workspaceId);
        const nowIso = new Date().toISOString();
        setSyncedTimestamps((prev) => ({ ...prev, [row.rowKey]: nowIso }));
      } else {
        await new Promise((resolve) => setTimeout(resolve, 450));
        showToast('Ready for eCourts API sync once backend integration is connected');
      }
    } finally {
      setRefreshingKeys((prev) => ({ ...prev, [row.rowKey]: false }));
    }
  };

  const tabs: Array<{ id: TrackingTab; label: string; count: number }> = [
    { id: 'all', label: 'All Cases', count: tabCounts.all },
    { id: 'upcoming', label: 'Upcoming Hearings', count: tabCounts.upcoming },
    { id: 'pending', label: 'Pending', count: tabCounts.pending },
    { id: 'unlinked', label: 'Unlinked', count: tabCounts.unlinked },
  ];

  const currentSortLabel = SORT_OPTIONS.find((opt) => opt.id === sortMode)?.label ?? 'Hearing Date';

  return (
    <div className="h-full flex-1 overflow-x-clip overflow-y-auto">
      <div className="w-full px-4 pt-3 pb-12 sm:px-6 lg:px-8 xl:px-10">
        {/* ─── 2-COLUMN COMMAND LAYOUT ─── */}
        <div
          className={cn(
            'grid grid-cols-1 items-start gap-6',
            calendarOpen && 'xl:grid-cols-[minmax(0,1fr)_320px]',
          )}
        >
          {/* ─── LEFT COLUMN ─── */}
          <div className="min-w-0 space-y-5">
            {/* Clean Editorial Page Header */}
            <div className="pt-1 pb-1">
              <div className="flex flex-wrap items-end justify-between gap-4">
                <div className="min-w-0">
                  <h1 className="font-display text-[28px] leading-tight font-semibold tracking-tight text-[#111110] sm:text-[32px]">
                    Track Your Cases
                  </h1>
                  <p className="mt-1 text-sm text-[#3A3A3A]/75">
                    Stay on top of hearings, deadlines and case updates.
                  </p>
                  {activeMatter && (
                    <div className="mt-2.5 flex flex-wrap items-center gap-2 text-xs">
                      <span className="inline-flex items-center gap-1.5 rounded-full border border-[#963417]/20 bg-[#FBE4D6]/75 px-2.5 py-1 font-medium text-[#963417]">
                        <span>Matter: {activeMatter.title || 'Untitled Matter'}</span>
                        <button
                          type="button"
                          onClick={onShowAllMatters}
                          className="cursor-pointer rounded-full p-0.5 hover:bg-[#963417]/15"
                          aria-label="Show all matters"
                          title="Show all matters"
                        >
                          <X size={11} aria-hidden="true" />
                        </button>
                      </span>
                      <button
                        type="button"
                        onClick={() => onOpenMatterOverview(activeMatter.workspaceId)}
                        className="inline-flex cursor-pointer items-center gap-1 font-medium text-[#963417] hover:underline"
                      >
                        <span>Open matter file</span>
                        <ArrowRight size={12} aria-hidden="true" />
                      </button>
                    </div>
                  )}
                </div>

                <div className="flex flex-wrap items-center gap-2">
                  <button
                    type="button"
                    onClick={onCreateMatter}
                    className="inline-flex shrink-0 cursor-pointer items-center gap-1.5 rounded-full border border-white/90 bg-white/75 px-4 py-2 text-[13px] font-medium text-[#111110] shadow-xs backdrop-blur-md transition-colors hover:bg-white"
                  >
                    <Plus size={14} aria-hidden="true" />
                    <span>New matter</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => openTrackModal()}
                    className="inline-flex shrink-0 cursor-pointer items-center gap-1.5 rounded-full bg-[#111110] px-4 py-2 text-[13px] font-medium text-white shadow-sm transition-colors hover:bg-[#232323]"
                  >
                    <Plus size={14} aria-hidden="true" />
                    <span>Track CNR Case</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => setCalendarOpen((prev) => !prev)}
                    aria-expanded={calendarOpen}
                    aria-controls="court-calendar-panel"
                    aria-label={calendarOpen ? 'Close Court Calendar' : 'Open Court Calendar'}
                    title={calendarOpen ? 'Close Court Calendar' : 'Open Court Calendar'}
                    className={cn(
                      'relative inline-flex shrink-0 cursor-pointer items-center gap-1.5 rounded-full border px-3.5 py-2 text-[13px] font-medium shadow-xs backdrop-blur-md transition-colors',
                      calendarOpen
                        ? 'border-[#963417]/25 bg-[#FBE4D6]/85 text-[#963417] hover:bg-[#FBE4D6]'
                        : 'border-white/90 bg-white/75 text-[#111110] hover:bg-white',
                    )}
                  >
                    <Calendar size={14} aria-hidden="true" />
                    {calendarOpen ? (
                      <ChevronsRight size={14} aria-hidden="true" />
                    ) : (
                      <ChevronsLeft size={14} aria-hidden="true" />
                    )}
                    {!calendarOpen && upcomingScheduleItems.length > 0 && (
                      <span
                        aria-hidden="true"
                        className="absolute top-1.5 right-1.5 h-1.5 w-1.5 rounded-full bg-[#963417]"
                      />
                    )}
                  </button>
                </div>
              </div>
            </div>

            {/* Clean Instant Live-Filter Search Bar */}
            <div className="relative flex h-11 items-center rounded-full border border-white/85 bg-white/75 px-4 shadow-[0_6px_20px_rgba(150,52,23,0.05)] backdrop-blur-xl transition-all focus-within:border-[#963417]/30 focus-within:bg-white focus-within:shadow-[0_0_0_3px_rgba(150,52,23,0.08)]">
              <Search size={16} className="mr-3 shrink-0 text-[#3A3A3A]/55" aria-hidden="true" />
              <input
                type="search"
                value={query}
                onChange={(event) => setQuery(event.target.value)}
                placeholder="Search by CNR, case title, court, or matter..."
                aria-label="Search by CNR, case title, court, or matter"
                className="min-w-0 flex-1 bg-transparent text-sm text-[#111110] placeholder:text-[#3A3A3A]/55 focus:shadow-none focus:outline-none focus-visible:shadow-none focus-visible:outline-none"
              />
              {query.length > 0 && (
                <button
                  type="button"
                  onClick={() => setQuery('')}
                  aria-label="Clear search"
                  className="ml-2 cursor-pointer rounded-full p-1 text-[#3A3A3A]/55 transition-colors hover:bg-[#111110]/8 hover:text-[#111110]"
                >
                  <X size={14} aria-hidden="true" />
                </button>
              )}
            </div>

            {/* Spotlight / Case Inspector Card — Only shown when a real future hearing exists OR user clicked a row to inspect */}
            {spotlightRow && (
              <CaseSpotlightCard
                row={spotlightRow}
                today={today}
                loading={loadingCases}
                refreshing={Boolean(refreshingKeys[spotlightRow.rowKey])}
                canDismiss={inspectedRow !== null}
                onDismiss={() => setInspectedRowKey(null)}
                onRefresh={() => void handleRefreshRow(spotlightRow)}
                onViewDetails={() => openCaseDetails(spotlightRow)}
                onLinkCnr={() => openTrackModal(spotlightRow.workspaceId)}
              />
            )}

            {/* Main Tracked Cases Card (Tabs + Custom Sort Dropdown + View Toggle + Table/Grid) */}
            <div className="overflow-visible rounded-2xl border border-white/85 bg-white/72 shadow-[0_10px_28px_rgba(150,52,23,0.06)] backdrop-blur-xl">
              {/* Top Tabs & Controls Bar */}
              <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[#111110]/8 px-5 pt-3">
                <div
                  className="-mb-px flex flex-wrap items-center gap-5"
                  role="tablist"
                  aria-label="Case status filter"
                >
                  {tabs.map((tab) => {
                    const active = activeTab === tab.id;
                    return (
                      <button
                        key={tab.id}
                        type="button"
                        role="tab"
                        aria-selected={active}
                        onClick={() => setActiveTab(tab.id)}
                        className={cn(
                          'cursor-pointer border-b-2 pb-3 text-[13px] font-medium whitespace-nowrap transition-colors',
                          active
                            ? 'border-[#D94E24] font-semibold text-[#111110]'
                            : 'border-transparent text-[#3A3A3A]/70 hover:text-[#111110]',
                        )}
                      >
                        {tab.label} ({tab.count})
                      </button>
                    );
                  })}
                </div>

                <div className="flex items-center gap-2 pb-2.5">
                  {selectedDayKey && (
                    <button
                      type="button"
                      onClick={() => setSelectedDayKey(null)}
                      className="inline-flex cursor-pointer items-center gap-1 rounded-full bg-[#FBE4D6]/85 px-2.5 py-1 text-[11px] font-semibold text-[#963417]"
                    >
                      <span>Date: {selectedDayKey}</span>
                      <X size={11} aria-hidden="true" />
                    </button>
                  )}

                  {/* Custom Frosted Sort Dropdown Pill */}
                  <div ref={sortWrapRef} className="relative">
                    <button
                      type="button"
                      aria-haspopup="menu"
                      aria-expanded={sortMenuOpen}
                      onClick={() => setSortMenuOpen((open) => !open)}
                      className="inline-flex cursor-pointer items-center gap-1.5 rounded-full border border-white/85 bg-white/75 px-3.5 py-1.5 text-[13px] font-medium text-[#111110] shadow-xs transition-all hover:bg-white"
                    >
                      <span className="text-[#3A3A3A]/70">Sort by:</span>
                      <span className="font-semibold">{currentSortLabel}</span>
                      <ChevronDown
                        size={13}
                        className={cn(
                          'text-[#3A3A3A]/65 transition-transform duration-150',
                          sortMenuOpen && 'rotate-180',
                        )}
                        aria-hidden="true"
                      />
                    </button>

                    {sortMenuOpen && (
                      <div
                        role="menu"
                        aria-label="Sort cases"
                        className="absolute top-full right-0 z-40 mt-1.5 min-w-[180px] rounded-2xl border border-white/90 bg-[#FCF8F5]/98 p-1.5 shadow-[0_16px_40px_rgba(150,52,23,0.12)] backdrop-blur-xl"
                      >
                        {SORT_OPTIONS.map((opt) => {
                          const selected = sortMode === opt.id;
                          return (
                            <button
                              key={opt.id}
                              type="button"
                              role="menuitemradio"
                              aria-checked={selected}
                              onClick={() => {
                                setSortMode(opt.id);
                                setSortMenuOpen(false);
                              }}
                              className={cn(
                                'flex w-full cursor-pointer items-center justify-between gap-2 rounded-xl px-3 py-2 text-left text-[13px] transition-colors',
                                selected
                                  ? 'bg-[#FBE4D6]/80 font-semibold text-[#963417]'
                                  : 'font-medium text-[#111110] hover:bg-white',
                              )}
                            >
                              <span>{opt.label}</span>
                              {selected && (
                                <Check size={13} className="text-[#963417]" aria-hidden="true" />
                              )}
                            </button>
                          );
                        })}
                      </div>
                    )}
                  </div>

                  {/* List / Grid Toggle */}
                  <div
                    className="inline-flex items-center rounded-full border border-white/85 bg-[#FAF8F5]/80 p-0.5"
                    role="group"
                    aria-label="Layout view"
                  >
                    <button
                      type="button"
                      aria-label="List view"
                      aria-pressed={viewMode === 'list'}
                      onClick={() => setViewMode('list')}
                      className={cn(
                        'inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full transition-colors',
                        viewMode === 'list'
                          ? 'bg-[#FBE4D6] text-[#963417]'
                          : 'text-[#3A3A3A]/60 hover:text-[#111110]',
                      )}
                    >
                      <LayoutList size={14} aria-hidden="true" />
                    </button>
                    <button
                      type="button"
                      aria-label="Grid view"
                      aria-pressed={viewMode === 'grid'}
                      onClick={() => setViewMode('grid')}
                      className={cn(
                        'inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full transition-colors',
                        viewMode === 'grid'
                          ? 'bg-[#FBE4D6] text-[#963417]'
                          : 'text-[#3A3A3A]/60 hover:text-[#111110]',
                      )}
                    >
                      <LayoutGrid size={14} aria-hidden="true" />
                    </button>
                  </div>
                </div>
              </div>

              {/* Body: Empty State OR List Table OR Grid Cards */}
              {scopedMatters.length === 0 ? (
                <div className="px-6 py-10 text-center">
                  <div className="mx-auto mb-3 inline-flex h-11 w-11 items-center justify-center rounded-2xl bg-[#FDE6D8] text-[#963417]">
                    <PrecedentScaleIcon size={20} aria-hidden="true" />
                  </div>
                  <h2 className="font-display text-base font-semibold text-[#111110]">
                    No matters yet
                  </h2>
                  <p className="mx-auto mt-1 max-w-[42ch] text-xs leading-relaxed text-[#3A3A3A]/75">
                    Create a matter first, then link its 16-character eCourts CNR number to monitor
                    hearing dates and stages.
                  </p>
                  <div className="mt-4">
                    <button
                      type="button"
                      onClick={onCreateMatter}
                      className="inline-flex cursor-pointer items-center gap-1.5 rounded-full bg-[#111110] px-4 py-2 text-xs font-medium text-white shadow-xs hover:bg-[#232323]"
                    >
                      <Plus size={14} aria-hidden="true" />
                      <span>New matter</span>
                    </button>
                  </div>
                </div>
              ) : visibleRows.length === 0 ? (
                <div className="px-6 py-10 text-center">
                  <p className="text-sm font-medium text-[#111110]">
                    No tracked cases match your current filter.
                  </p>
                  <button
                    type="button"
                    onClick={() => {
                      setQuery('');
                      setActiveTab('all');
                      setSelectedDayKey(null);
                    }}
                    className="mt-3 inline-flex cursor-pointer items-center gap-1 rounded-full border border-[#E7E7E4] bg-white px-3.5 py-1.5 text-xs font-medium text-[#111110] hover:bg-[#FAF8F5]"
                  >
                    Reset filters
                  </button>
                </div>
              ) : viewMode === 'list' ? (
                <>
                  {/* Desktop / Tablet Table */}
                  <div className="hidden md:block">
                    <table className="w-full table-fixed border-collapse text-left text-sm">
                      <thead>
                        <tr className="border-b border-[#111110]/6 text-[11.5px] font-medium text-[#3A3A3A]/65">
                          <th className="w-[38%] py-3 pr-3 pl-5">Matter / Case &amp; CNR</th>
                          <th className="w-[15%] px-3 py-3">Case Type</th>
                          <th className="w-[18%] px-3 py-3">Hearing Date</th>
                          <th className="w-[17%] px-3 py-3">Status</th>
                          <th className="w-[12%] py-3 pr-4 pl-2 text-right">Actions</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-[#111110]/6">
                        {visibleRows.map((row) => {
                          const menuOpen = openRowMenuKey === row.rowKey;
                          const isRefreshing = Boolean(refreshingKeys[row.rowKey]);
                          const isInspected = spotlightRow?.rowKey === row.rowKey;
                          return (
                            <tr
                              key={row.rowKey}
                              className={cn(
                                'group transition-colors hover:bg-[#FAF8F5]/90',
                                isInspected && 'bg-[#FAF6F2]/80',
                              )}
                            >
                              <td className="overflow-hidden py-3.5 pr-3 pl-5">
                                <button
                                  type="button"
                                  onClick={() => openCaseDetails(row)}
                                  className="block w-full min-w-0 cursor-pointer text-left"
                                >
                                  <div
                                    className="truncate font-semibold text-[#111110] group-hover:text-[#963417]"
                                    title={row.caseTitle}
                                  >
                                    {row.caseTitle}
                                  </div>
                                  <div className="mt-1 flex flex-wrap items-center gap-2">
                                    {row.cnr ? (
                                      <span className="rounded-md bg-[#F3F2EF] px-2 py-0.5 font-mono text-[11px] font-medium text-[#232323]">
                                        {row.cnr}
                                      </span>
                                    ) : (
                                      <span className="text-[11px] font-medium text-[#963417]">
                                        No CNR linked
                                      </span>
                                    )}
                                    {row.courtName && (
                                      <span
                                        className="truncate text-[11.5px] text-[#3A3A3A]/65"
                                        title={row.courtName}
                                      >
                                        {row.courtName}
                                      </span>
                                    )}
                                  </div>
                                </button>
                              </td>

                              <td
                                className="overflow-hidden px-3 py-3.5 text-xs whitespace-nowrap text-[#3A3A3A]/85"
                                title={row.caseType}
                              >
                                <span className="block truncate">{row.caseType}</span>
                              </td>

                              <td className="px-3 py-3.5 text-xs whitespace-nowrap text-[#111110]">
                                {row.parsedHearingDate ? (
                                  <div className="flex flex-col gap-0.5">
                                    <span className="font-medium">
                                      {formatFullDateWithYear(row.parsedHearingDate)}
                                    </span>
                                    <span
                                      className={cn(
                                        'text-[10.5px] font-medium',
                                        row.hearingTiming === 'future'
                                          ? 'text-[#963417]'
                                          : 'text-[#9A4A0B]',
                                      )}
                                    >
                                      {row.hearingTiming === 'future'
                                        ? `Next · ${formatCountdown(row.parsedHearingDate, today)}`
                                        : 'Last Hearing'}
                                    </span>
                                  </div>
                                ) : (
                                  <span className="text-[#3A3A3A]/50">—</span>
                                )}
                              </td>

                              <td className="px-3 py-3.5 whitespace-nowrap">
                                <span
                                  title={row.caseStatus}
                                  className={cn(
                                    'inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-[11.5px] font-medium whitespace-nowrap',
                                    row.statusTone === 'upcoming'
                                      ? 'bg-[#FBE4D6] text-[#963417]'
                                      : row.statusTone === 'stale'
                                        ? 'bg-[#FBEAD2] text-[#9A4A0B]'
                                        : row.statusTone === 'active'
                                          ? 'bg-[#F5EBE4] text-[#6E3219]'
                                          : 'bg-[#F3F2EF] text-[#3A3A3A]',
                                  )}
                                >
                                  <span
                                    aria-hidden="true"
                                    className={cn(
                                      'h-1.5 w-1.5 shrink-0 rounded-full',
                                      row.statusTone === 'upcoming'
                                        ? 'bg-[#D94E24]'
                                        : row.statusTone === 'stale'
                                          ? 'bg-[#B45309]'
                                          : row.statusTone === 'active'
                                            ? 'bg-[#963417]'
                                            : 'bg-[#8E8983]',
                                    )}
                                  />
                                  <span>{row.statusBadge}</span>
                                </span>
                              </td>

                              <td
                                data-row-menu
                                className="relative py-3.5 pr-4 pl-2 text-right whitespace-nowrap"
                              >
                                <div className="inline-flex items-center justify-end gap-1">
                                  <button
                                    type="button"
                                    onClick={() => void handleRefreshRow(row)}
                                    aria-label={`Refresh ${row.caseTitle}`}
                                    title="Refresh eCourts status"
                                    className="inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full text-[#3A3A3A]/65 transition-colors hover:bg-[#FBE4D6]/65 hover:text-[#963417]"
                                  >
                                    <RefreshCw
                                      size={13.5}
                                      className={cn(isRefreshing && 'animate-spin text-[#963417]')}
                                      aria-hidden="true"
                                    />
                                  </button>

                                  <button
                                    type="button"
                                    aria-label={`More actions for ${row.caseTitle}`}
                                    aria-expanded={menuOpen}
                                    onClick={() => setOpenRowMenuKey(menuOpen ? null : row.rowKey)}
                                    className="inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full text-[#3A3A3A]/65 transition-colors hover:bg-[#111110]/8 hover:text-[#111110]"
                                  >
                                    <MoreHorizontal size={15} aria-hidden="true" />
                                  </button>
                                </div>

                                {menuOpen && (
                                  <div className="absolute top-11 right-4 z-40 min-w-[185px] rounded-xl border border-white/95 bg-[#FCF8F5]/98 p-1 text-left shadow-lg backdrop-blur-xl">
                                    <button
                                      type="button"
                                      onClick={() => {
                                        setOpenRowMenuKey(null);
                                        openCaseDetails(row);
                                      }}
                                      className="flex w-full cursor-pointer items-center justify-between rounded-lg px-2.5 py-1.5 text-xs font-semibold text-[#963417] hover:bg-white"
                                    >
                                      <span>View Details</span>
                                      <ArrowRight size={12} aria-hidden="true" />
                                    </button>
                                    <button
                                      type="button"
                                      onClick={() => {
                                        setOpenRowMenuKey(null);
                                        onOpenMatterOverview(row.workspaceId);
                                      }}
                                      className="flex w-full cursor-pointer items-center justify-between rounded-lg px-2.5 py-1.5 text-xs font-medium text-[#111110] hover:bg-white"
                                    >
                                      <span>Open Linked Matter</span>
                                      <ArrowRight size={12} aria-hidden="true" />
                                    </button>
                                    <button
                                      type="button"
                                      onClick={() => {
                                        setOpenRowMenuKey(null);
                                        openTrackModal(row.workspaceId);
                                      }}
                                      className="flex w-full cursor-pointer items-center gap-1.5 rounded-lg px-2.5 py-1.5 text-xs font-medium text-[#3A3A3A] hover:bg-[#FBE4D6]/55 hover:text-[#963417]"
                                    >
                                      <Plus size={12} aria-hidden="true" />
                                      <span>Link another CNR</span>
                                    </button>
                                    {row.localId && (
                                      <button
                                        type="button"
                                        onClick={() => handleRemoveLocalCnr(row.localId!, row.cnr)}
                                        className="flex w-full cursor-pointer items-center gap-1.5 rounded-lg px-2.5 py-1.5 text-xs font-medium text-[#3A3A3A] hover:bg-white"
                                      >
                                        <Trash2 size={12} aria-hidden="true" />
                                        <span>Remove CNR</span>
                                      </button>
                                    )}
                                  </div>
                                )}
                              </td>
                            </tr>
                          );
                        })}
                      </tbody>
                    </table>
                  </div>

                  {/* Mobile Compact Rows (< 768px) */}
                  <div className="flex flex-col divide-y divide-[#111110]/6 md:hidden">
                    {visibleRows.map((row) => {
                      const isRefreshing = Boolean(refreshingKeys[row.rowKey]);
                      return (
                        <div key={row.rowKey} className="flex flex-col gap-2.5 p-4">
                          <div className="flex items-start justify-between gap-2">
                            <button
                              type="button"
                              onClick={() => openCaseDetails(row)}
                              className="min-w-0 flex-1 cursor-pointer text-left"
                            >
                              <div className="line-clamp-2 text-sm font-semibold text-[#111110]">
                                {row.caseTitle}
                              </div>
                              {row.courtName && (
                                <div className="mt-0.5 truncate text-xs text-[#3A3A3A]/70">
                                  {row.courtName}
                                </div>
                              )}
                            </button>
                            <div className="flex shrink-0 items-center gap-1.5">
                              <span
                                title={row.caseStatus}
                                className={cn(
                                  'rounded-full px-2.5 py-0.5 text-[11px] font-medium whitespace-nowrap',
                                  row.statusTone === 'upcoming'
                                    ? 'bg-[#FBE4D6] text-[#963417]'
                                    : row.statusTone === 'stale'
                                      ? 'bg-[#FBEAD2] text-[#9A4A0B]'
                                      : row.statusTone === 'active'
                                        ? 'bg-[#F5EBE4] text-[#6E3219]'
                                        : 'bg-[#F3F2EF] text-[#3A3A3A]',
                                )}
                              >
                                {row.statusBadge}
                              </span>
                              <button
                                type="button"
                                onClick={() => void handleRefreshRow(row)}
                                aria-label={`Refresh ${row.caseTitle}`}
                                className="inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full bg-white/80 text-[#3A3A3A]/70"
                              >
                                <RefreshCw
                                  size={13}
                                  className={cn(isRefreshing && 'animate-spin text-[#963417]')}
                                  aria-hidden="true"
                                />
                              </button>
                            </div>
                          </div>
                          <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-[#3A3A3A]/75">
                            {row.cnr ? (
                              <span className="rounded bg-[#F3F2EF] px-2 py-0.5 font-mono text-[11px] text-[#232323]">
                                {row.cnr}
                              </span>
                            ) : (
                              <button
                                type="button"
                                onClick={() => openTrackModal(row.workspaceId)}
                                className="cursor-pointer font-semibold text-[#963417]"
                              >
                                + Link CNR
                              </button>
                            )}
                            {row.parsedHearingDate && (
                              <span className="font-medium text-[#111110]">
                                {row.hearingTiming === 'future' ? 'Next: ' : 'Last: '}
                                {formatFullDateWithYear(row.parsedHearingDate)}
                              </span>
                            )}
                          </div>
                        </div>
                      );
                    })}
                  </div>
                </>
              ) : (
                <div className="grid grid-cols-1 gap-3.5 p-4 md:grid-cols-2">
                  {visibleRows.map((row) => {
                    const isRefreshing = Boolean(refreshingKeys[row.rowKey]);
                    return (
                      <div
                        key={row.rowKey}
                        className="flex flex-col justify-between gap-3 rounded-2xl border border-[#111110]/8 bg-[#FAF8F5]/75 p-4 transition-all hover:border-[#963417]/25 hover:bg-white"
                      >
                        <div className="space-y-2">
                          <div className="flex items-start justify-between gap-2">
                            <button
                              type="button"
                              onClick={() => openCaseDetails(row)}
                              className="min-w-0 cursor-pointer text-left"
                            >
                              <div className="line-clamp-1 text-sm font-semibold text-[#111110] hover:text-[#963417]">
                                {row.caseTitle}
                              </div>
                            </button>
                            <span
                              title={row.caseStatus}
                              className={cn(
                                'shrink-0 rounded-full px-2.5 py-0.5 text-[11px] font-medium whitespace-nowrap',
                                row.statusTone === 'upcoming'
                                  ? 'bg-[#FBE4D6] text-[#963417]'
                                  : row.statusTone === 'stale'
                                    ? 'bg-[#FBEAD2] text-[#9A4A0B]'
                                    : row.statusTone === 'active'
                                      ? 'bg-[#F5EBE4] text-[#6E3219]'
                                      : 'bg-[#F3F2EF] text-[#3A3A3A]',
                              )}
                            >
                              {row.statusBadge}
                            </span>
                          </div>
                          <div className="flex flex-wrap items-center gap-2 text-xs text-[#3A3A3A]/75">
                            {row.cnr ? (
                              <span className="rounded bg-[#F3F2EF] px-2 py-0.5 font-mono text-[11px] font-medium text-[#232323]">
                                {row.cnr}
                              </span>
                            ) : (
                              <span>Unlinked</span>
                            )}
                            <span>·</span>
                            <span>{row.caseType}</span>
                          </div>
                          {row.parsedHearingDate && (
                            <div className="text-xs font-medium text-[#111110]">
                              {row.hearingTiming === 'future' ? 'Next Hearing: ' : 'Last Hearing: '}
                              {formatFullDateWithYear(row.parsedHearingDate)}
                            </div>
                          )}
                        </div>

                        <div className="flex items-center justify-between border-t border-[#111110]/6 pt-2.5 text-xs">
                          <span className="text-[#3A3A3A]/65">
                            {formatSyncedLabel(row.lastSyncedAt)}
                          </span>
                          <div className="flex items-center gap-2.5">
                            <button
                              type="button"
                              onClick={() => void handleRefreshRow(row)}
                              aria-label={`Refresh ${row.caseTitle}`}
                              className="cursor-pointer text-[#3A3A3A]/70 hover:text-[#963417]"
                            >
                              <RefreshCw
                                size={13}
                                className={cn(isRefreshing && 'animate-spin text-[#963417]')}
                                aria-hidden="true"
                              />
                            </button>
                            <button
                              type="button"
                              onClick={() => openCaseDetails(row)}
                              className="inline-flex cursor-pointer items-center gap-1 font-semibold text-[#111110] hover:text-[#963417]"
                            >
                              <span>View Details</span>
                              <ArrowRight size={12} aria-hidden="true" />
                            </button>
                          </div>
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          </div>

          {/* ─── RIGHT COLUMN: COURT CALENDAR + UPCOMING SCHEDULE ─── */}
          {calendarOpen && (
            <>
              <div
                className="fixed inset-0 z-30 bg-[#111110]/20 backdrop-blur-[1px] xl:hidden"
                onClick={() => setCalendarOpen(false)}
                aria-hidden="true"
              />
              <aside
                id="court-calendar-panel"
                className="fixed top-[76px] right-4 z-40 max-h-[calc(100svh-6rem)] w-[320px] max-w-[calc(100vw-2rem)] overflow-y-auto rounded-3xl border border-white/90 bg-[#FCF8F5]/95 p-5 shadow-[0_20px_50px_rgba(17,17,16,0.16)] backdrop-blur-2xl xl:sticky xl:top-6 xl:z-auto xl:max-h-none xl:w-auto xl:max-w-none xl:overflow-visible xl:bg-white/78 xl:shadow-[0_12px_32px_rgba(150,52,23,0.06)] xl:backdrop-blur-xl"
                aria-label="Court Calendar and Schedule"
              >
                {/* Court Calendar Header */}
                <div className="mb-3 flex items-center justify-between">
                  <div className="flex items-center gap-2">
                    <span className="inline-flex h-6 w-6 items-center justify-center rounded-lg bg-[#FBE4D6] text-[#D94E24]">
                      <Calendar size={13} aria-hidden="true" />
                    </span>
                    <h2 className="font-display text-sm font-semibold text-[#111110]">
                      Court Calendar
                    </h2>
                  </div>

                  <div className="flex items-center gap-1">
                    <button
                      type="button"
                      aria-label="Previous month"
                      onClick={() =>
                        setCalendarMonth(
                          (prev) => new Date(prev.getFullYear(), prev.getMonth() - 1, 1),
                        )
                      }
                      className="inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full text-[#3A3A3A]/70 transition-colors hover:bg-[#FAF8F5] hover:text-[#111110]"
                    >
                      <ChevronLeft size={14} aria-hidden="true" />
                    </button>
                    <button
                      type="button"
                      aria-label="Next month"
                      onClick={() =>
                        setCalendarMonth(
                          (prev) => new Date(prev.getFullYear(), prev.getMonth() + 1, 1),
                        )
                      }
                      className="inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full text-[#3A3A3A]/70 transition-colors hover:bg-[#FAF8F5] hover:text-[#111110]"
                    >
                      <ChevronRight size={14} aria-hidden="true" />
                    </button>
                    <button
                      type="button"
                      aria-label="Close Court Calendar"
                      title="Close Court Calendar"
                      onClick={() => setCalendarOpen(false)}
                      className="ml-0.5 inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full text-[#3A3A3A]/70 transition-colors hover:bg-[#FBE4D6]/70 hover:text-[#963417]"
                    >
                      <ChevronsRight size={14} aria-hidden="true" />
                    </button>
                  </div>
                </div>

                <div className="mb-3 text-center text-xs font-semibold text-[#111110]">
                  {formatMonthYear(calendarMonth)}
                </div>

                {/* Weekday Headings */}
                <div className="mb-1.5 grid grid-cols-7 text-center text-[11px] font-medium text-[#3A3A3A]/60">
                  {WEEKDAYS.map((day) => (
                    <span key={day}>{day}</span>
                  ))}
                </div>

                {/* Interactive Day Grid */}
                <div className="grid grid-cols-7 gap-y-1 text-center text-xs">
                  {calendarGrid.map((cell) => {
                    const hasFutureHearing = hearingDaysSet.has(cell.key);
                    const isSelected = selectedDayKey === cell.key;
                    const isToday = cell.key === todayKey;
                    return (
                      <button
                        key={cell.key}
                        type="button"
                        onClick={() =>
                          setSelectedDayKey((prev) => (prev === cell.key ? null : cell.key))
                        }
                        aria-label={`${formatFullDateWithYear(cell.date)}${hasFutureHearing ? ' (upcoming hearing)' : ''}`}
                        className={cn(
                          'relative mx-auto flex h-8 w-8 cursor-pointer items-center justify-center rounded-full text-xs transition-colors',
                          !cell.inCurrentMonth && 'text-[#3A3A3A]/35',
                          cell.inCurrentMonth &&
                            !hasFutureHearing &&
                            !isSelected &&
                            'text-[#111110] hover:bg-[#FAF8F5]',
                          hasFutureHearing &&
                            !isSelected &&
                            'bg-[#FBE4D6]/85 font-semibold text-[#963417] hover:bg-[#FBE4D6]',
                          isSelected && 'bg-[#111110] font-semibold text-white shadow-xs',
                          isToday &&
                            !hasFutureHearing &&
                            !isSelected &&
                            'border border-[#D94E24]/50 font-semibold text-[#963417]',
                        )}
                      >
                        <span>{cell.dayNumber}</span>
                        {hasFutureHearing && (
                          <span
                            aria-hidden="true"
                            className={cn(
                              'absolute bottom-0.5 h-1 w-1 rounded-full',
                              isSelected ? 'bg-white' : 'bg-[#963417]',
                            )}
                          />
                        )}
                      </button>
                    );
                  })}
                </div>

                {/* Upcoming Schedule Section */}
                <div className="mt-5 border-t border-[#111110]/8 pt-4">
                  <div className="mb-3 flex items-center justify-between gap-2">
                    <h3 className="text-xs font-semibold text-[#111110]">
                      {selectedDayKey ? `Schedule · ${selectedDayKey}` : 'Upcoming Schedule'}
                    </h3>
                    {upcomingScheduleItems.length > 0 && (
                      <button
                        type="button"
                        onClick={() => {
                          setSelectedDayKey(null);
                          setActiveTab('upcoming');
                        }}
                        className="inline-flex cursor-pointer items-center gap-0.5 text-[11.5px] font-medium text-[#3A3A3A]/75 hover:text-[#963417]"
                      >
                        <span>View All</span>
                        <ArrowRight size={11} aria-hidden="true" />
                      </button>
                    )}
                  </div>

                  {upcomingScheduleItems.length > 0 ? (
                    <div className="flex flex-col gap-3">
                      {upcomingScheduleItems.map((item, idx) => (
                        <button
                          key={item.rowKey}
                          type="button"
                          onClick={() => openCaseDetails(item)}
                          className="group flex w-full cursor-pointer items-start gap-2.5 text-left"
                        >
                          <span
                            aria-hidden="true"
                            className={cn(
                              'mt-1.5 h-2 w-2 shrink-0 rounded-full',
                              idx === 0 ? 'bg-[#D94E24]' : 'bg-[#B5ADA5]',
                            )}
                          />
                          <span className="w-[74px] shrink-0 text-[11px] font-medium text-[#3A3A3A]/75">
                            {item.parsedHearingDate
                              ? formatFullDateWithYear(item.parsedHearingDate)
                              : '—'}
                          </span>
                          <div className="min-w-0 flex-1">
                            <div className="truncate text-xs font-semibold text-[#111110] group-hover:text-[#963417]">
                              {item.caseTitle}
                            </div>
                            <div className="truncate text-[11px] text-[#3A3A3A]/65">
                              {item.courtName || item.caseStatus}
                            </div>
                          </div>
                        </button>
                      ))}
                    </div>
                  ) : (
                    <div className="rounded-2xl border border-[#E7E7E4]/70 bg-[#FAF8F5]/80 px-3.5 py-4 text-center">
                      <p className="text-xs font-semibold text-[#111110]">
                        {tabCounts.totalLinked === 0
                          ? 'No cases tracked yet'
                          : selectedDayKey
                            ? 'No upcoming hearings on this date'
                            : 'No upcoming hearings'}
                      </p>
                      <p className="mt-1 text-[11px] leading-relaxed text-[#3A3A3A]/70">
                        {tabCounts.totalLinked === 0
                          ? 'Link a 16-character eCourts CNR to populate your court calendar.'
                          : 'Your tracked cases have no future hearing dates on record. Refresh a case to check eCourts for updates.'}
                      </p>
                    </div>
                  )}
                </div>
              </aside>
            </>
          )}
        </div>
      </div>

      {/* ─── CENTERED PORTAL MODAL: COURT PORTALS & CNR/CASE NUMBER LOOKUP ─── */}
      {linkModalState.open && (
        <TrackCaseModal
          key={linkModalState.seed}
          open={linkModalState.open}
          matters={matters}
          initialWorkspaceId={linkModalState.matterId}
          existingCnrsByMatter={existingCnrsByMatter}
          onClose={() => setLinkModalState((prev) => ({ ...prev, open: false }))}
          onSave={handleSaveCase}
          onFetchCaseDetails={onFetchCaseDetails}
        />
      )}
    </div>
  );
}

/** Focused case detail & neutral lifecycle card. */
function CaseSpotlightCard({
  row,
  today,
  loading,
  refreshing,
  canDismiss,
  onDismiss,
  onRefresh,
  onViewDetails,
  onLinkCnr,
}: {
  row: TrackedCaseViewModel;
  today: Date;
  loading: boolean;
  refreshing: boolean;
  canDismiss: boolean;
  onDismiss: () => void;
  onRefresh: () => void;
  onViewDetails: () => void;
  onLinkCnr: () => void;
}) {
  const isFuture = row.hearingTiming === 'future' && row.parsedHearingDate !== null;
  const isPast = row.hearingTiming === 'past' && row.parsedHearingDate !== null && !row.isDisposed;
  const dateLabel = isFuture ? 'Next Hearing' : isPast ? 'Last Hearing' : 'Hearing Date';
  const currentStageIndex = row.isDisposed ? 3 : row.isLinked ? 2 : 1;

  return (
    <div className="rounded-2xl border border-white/90 bg-white/75 p-5 shadow-[0_10px_28px_rgba(150,52,23,0.06)] backdrop-blur-xl">
      <div className="grid grid-cols-1 items-start gap-4 md:grid-cols-[minmax(200px,240px)_minmax(0,1fr)_auto]">
        {/* Date & Court */}
        <div className="flex min-w-0 items-center gap-3.5">
          <span className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-2xl bg-[#FDE6D8] text-[#D94E24]">
            <Calendar size={20} aria-hidden="true" />
          </span>
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-1.5">
              <span className="text-xs font-medium text-[#3A3A3A]/70">{dateLabel}</span>
              {isFuture && row.parsedHearingDate && (
                <span className="rounded-full bg-[#FBE4D6] px-2 py-0.5 text-[10.5px] font-semibold text-[#963417]">
                  {formatCountdown(row.parsedHearingDate, today)}
                </span>
              )}
              {isPast && (
                <span className="rounded-full border border-[#E6B87A]/40 bg-[#FBEAD2] px-2 py-0.5 text-[10.5px] font-semibold text-[#9A4A0B]">
                  Outdated · Sync needed
                </span>
              )}
            </div>
            <div className="mt-0.5 truncate text-base font-semibold text-[#111110]">
              {loading
                ? 'Loading docket…'
                : row.parsedHearingDate
                  ? formatFullDateWithYear(row.parsedHearingDate)
                  : 'Date not scheduled'}
            </div>
            <div
              className="mt-0.5 truncate text-xs text-[#3A3A3A]/75"
              title={row.courtName ?? undefined}
            >
              {row.courtName || 'Court not synced yet'}
            </div>
          </div>
        </div>

        {/* Case Title, Type, CNR & Sync Metadata */}
        <div className="flex min-w-0 flex-col gap-1.5 overflow-hidden">
          <div className="truncate text-[15px] font-semibold text-[#111110]" title={row.caseTitle}>
            {row.caseTitle}
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <span className="rounded-md bg-[#FBE4D6]/85 px-2 py-0.5 text-[11px] font-medium text-[#963417]">
              {row.caseType}
            </span>
            {row.cnr && (
              <span className="rounded-lg bg-[#F3F2EF] px-2.5 py-0.5 font-mono text-xs font-medium text-[#232323]">
                {row.cnr}
              </span>
            )}
            <span className="text-[11px] text-[#3A3A3A]/65">
              {formatSyncedLabel(row.lastSyncedAt)}
            </span>
          </div>
        </div>

        {/* Refresh + Action */}
        <div className="flex shrink-0 items-center gap-2 justify-self-start md:justify-self-end">
          <button
            type="button"
            onClick={onRefresh}
            aria-label={`Refresh ${row.caseTitle}`}
            title="Refresh eCourts data"
            className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-full border border-[#111110]/10 bg-white/85 text-[#3A3A3A] transition-colors hover:border-[#963417]/30 hover:text-[#963417]"
          >
            <RefreshCw
              size={14}
              className={cn(refreshing && 'animate-spin text-[#963417]')}
              aria-hidden="true"
            />
          </button>

          {row.isLinked ? (
            <button
              type="button"
              onClick={onViewDetails}
              className="inline-flex cursor-pointer items-center gap-1.5 rounded-full border border-[#D94E24]/30 bg-white/85 px-3.5 py-1.5 text-xs font-semibold text-[#963417] transition-colors hover:bg-[#FBE4D6]/60"
            >
              <span>View Details</span>
              <ArrowRight size={13} aria-hidden="true" />
            </button>
          ) : (
            <button
              type="button"
              onClick={onLinkCnr}
              className="inline-flex cursor-pointer items-center gap-1.5 rounded-full border border-[#D94E24]/30 bg-white/85 px-3.5 py-1.5 text-xs font-semibold text-[#963417] transition-colors hover:bg-[#FBE4D6]/60"
            >
              <span>Link CNR</span>
              <ArrowRight size={13} aria-hidden="true" />
            </button>
          )}

          {canDismiss && (
            <button
              type="button"
              onClick={onDismiss}
              aria-label="Close case inspector"
              title="Close"
              className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-full text-[#3A3A3A]/55 transition-colors hover:bg-[#111110]/8 hover:text-[#111110]"
            >
              <X size={14} aria-hidden="true" />
            </button>
          )}
        </div>
      </div>

      {/* Neutral Universal 3-Stage Stepper (Linked -> Active Stage -> Disposed) */}
      <div className="mt-5 border-t border-[#111110]/6 pt-4">
        <div className="relative grid grid-cols-3 gap-2">
          <div
            aria-hidden="true"
            className="absolute top-2.5 right-[16%] left-[16%] h-[2px] bg-[#E5DDD6]"
          >
            <div
              className={cn(
                'h-full bg-[#D94E24] transition-all',
                currentStageIndex >= 3 ? 'w-full' : currentStageIndex === 2 ? 'w-1/2' : 'w-0',
              )}
            />
          </div>

          {/* Stage 1: Linked */}
          <div className="relative flex flex-col items-center text-center">
            {currentStageIndex > 1 ? (
              <span className="flex h-5 w-5 items-center justify-center rounded-full border border-[#D94E24] bg-[#D94E24] text-[10px] font-bold text-white">
                ✓
              </span>
            ) : (
              <span className="flex h-5 w-5 items-center justify-center rounded-full border-2 border-[#D94E24] bg-white ring-4 ring-[#D94E24]/15">
                <span className="h-2 w-2 rounded-full bg-[#D94E24]" />
              </span>
            )}
            <span className="mt-1.5 text-xs font-semibold text-[#111110]">Linked</span>
            <span className="mt-0.5 text-[11px] text-[#3A3A3A]/65">
              {row.isLinked ? row.cnr || 'Matter tracked' : 'Awaiting CNR'}
            </span>
          </div>

          {/* Stage 2: Active Stage (Ringed Active Dot, never checkmark while active) */}
          <div className="relative flex min-w-0 flex-col items-center text-center">
            {currentStageIndex > 2 ? (
              <span className="flex h-5 w-5 items-center justify-center rounded-full border border-[#D94E24] bg-[#D94E24] text-[10px] font-bold text-white">
                ✓
              </span>
            ) : currentStageIndex === 2 ? (
              <span className="flex h-5 w-5 items-center justify-center rounded-full border-2 border-[#D94E24] bg-white ring-4 ring-[#D94E24]/15">
                <span className="h-2 w-2 rounded-full bg-[#D94E24]" />
              </span>
            ) : (
              <span className="h-5 w-5 rounded-full border border-[#CFC7C0] bg-white" />
            )}
            <span
              title={row.caseStatus}
              className={cn(
                'mt-1.5 line-clamp-2 max-w-[200px] text-xs font-semibold',
                currentStageIndex >= 2 ? 'text-[#111110]' : 'text-[#3A3A3A]/65',
              )}
            >
              {row.isLinked ? row.caseStatus : 'Active Stage'}
            </span>
            <span className="mt-0.5 text-[11px] text-[#3A3A3A]/65">
              {row.parsedHearingDate
                ? formatFullDateWithYear(row.parsedHearingDate)
                : 'No hearing date'}
            </span>
          </div>

          {/* Stage 3: Disposed */}
          <div className="relative flex flex-col items-center text-center">
            {currentStageIndex >= 3 ? (
              <span className="flex h-5 w-5 items-center justify-center rounded-full border border-[#D94E24] bg-[#D94E24] text-[10px] font-bold text-white">
                ✓
              </span>
            ) : (
              <span className="h-5 w-5 rounded-full border border-[#CFC7C0] bg-white" />
            )}
            <span
              className={cn(
                'mt-1.5 text-xs font-semibold',
                currentStageIndex >= 3 ? 'text-[#111110]' : 'text-[#3A3A3A]/65',
              )}
            >
              Disposed
            </span>
            <span className="mt-0.5 text-[11px] text-[#3A3A3A]/65">Final resolution</span>
          </div>
        </div>
      </div>
    </div>
  );
}
