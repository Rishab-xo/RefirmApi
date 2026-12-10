'use client';

import {
  AlertCircle,
  ArrowLeft,
  ArrowUpRight,
  Calendar,
  Clock,
  Download,
  ExternalLink,
  FileText,
  RefreshCw,
  Shield,
  Sparkles,
  Users,
} from 'lucide-react';
import Link from 'next/link';
import { useMemo, useState } from 'react';
import { useWorkspaceShell } from '@/components/layout/WorkspaceShellContext';
import { AdvocacyIcon, MatterDossierIcon, PrecedentScaleIcon } from '@/components/ui/RefirmIcons';
import { useToast } from '@/components/ui/Toast';
import { cn } from '@/lib/cn';
import { workspaceHref } from '@/lib/workspaces/view';
import { WorkspaceLoading } from './WorkspaceLoading';
import {
  buildCaseRowModels,
  buildCombinedCasesByMatter,
  formatDateTimeWithYear,
  formatFullDateWithYear,
  formatSyncedLabel,
  parseHearingDate,
  readLocalTrackedCnrs,
  startOfToday,
  type CaseEntityInfo,
  type CaseHearingHistoryItem,
  type CaseOrderItem,
  type CaseProvisionItem,
  type TrackedCaseViewModel,
} from './caseTrackingModel';

type DetailsTab = 'overview' | 'history' | 'orders' | 'provisions';

interface CaseDetailsViewProps {
  /** Case CNR, local case ID, or rowKey from the `/case-tracking/[cnr]` segment. */
  caseIdentifier: string;
  /** Optional parent workspace ID from `?workspaceId=`. */
  workspaceIdHint?: string | null;
  /** Optional external case record passed directly when wired to eCourtsIndia backend. */
  courtCaseData?: Partial<TrackedCaseViewModel> | null;
  hearingHistory?: CaseHearingHistoryItem[];
  orders?: CaseOrderItem[];
  provisions?: CaseProvisionItem[];
  entityInfo?: CaseEntityInfo | null;
  onRefresh?: (cnrOrKey: string, workspaceId: string) => Promise<void> | void;
  onDownloadOrders?: (orders: CaseOrderItem[], cnrOrKey: string) => Promise<void> | void;
}

/**
 * Dedicated Case Details workspace screen inside <AppShell />.
 */
export function CaseDetailsView({
  caseIdentifier,
  workspaceIdHint,
  courtCaseData,
  hearingHistory: externalHistory,
  orders: externalOrders,
  provisions: externalProvisions,
  entityInfo: externalEntityInfo,
  onRefresh,
  onDownloadOrders,
}: CaseDetailsViewProps) {
  const showToast = useToast();
  const {
    workspaces,
    workspacesLoading,
    trackedCasesByWorkspaceId,
    trackedCasesLoading,
    reloadWorkspaces,
  } = useWorkspaceShell();

  const [activeTab, setActiveTab] = useState<DetailsTab>('overview');
  const [refreshing, setRefreshing] = useState(false);
  const [syncedAtOverride, setSyncedAtOverride] = useState<string | null>(null);
  const [expandedAiOrderId, setExpandedAiOrderId] = useState<string | null>(null);
  const [localCnrs] = useState(() => readLocalTrackedCnrs());

  const mattersOnly = useMemo(
    () => workspaces.filter((ws) => ws.mode === 'CASE_PROJECT'),
    [workspaces],
  );

  const matchedCase = useMemo<TrackedCaseViewModel | null>(() => {
    const combined = buildCombinedCasesByMatter(mattersOnly, trackedCasesByWorkspaceId, localCnrs);
    const allRows = buildCaseRowModels(mattersOnly, combined);
    const normalizedId = caseIdentifier.trim().toLowerCase();

    const found =
      allRows.find((row) => {
        if (workspaceIdHint && row.workspaceId !== workspaceIdHint) return false;
        return (
          row.routeId.toLowerCase() === normalizedId ||
          row.cnr?.toLowerCase() === normalizedId ||
          row.rowKey.toLowerCase() === normalizedId ||
          row.localId?.toLowerCase() === normalizedId
        );
      }) ??
      allRows.find(
        (row) =>
          row.routeId.toLowerCase() === normalizedId ||
          row.cnr?.toLowerCase() === normalizedId ||
          row.rowKey.toLowerCase() === normalizedId ||
          row.localId?.toLowerCase() === normalizedId,
      );

    if (!found && !courtCaseData) return null;

    if (!found && courtCaseData) {
      return {
        rowKey: caseIdentifier,
        routeId: caseIdentifier,
        workspaceId: workspaceIdHint ?? '',
        matterTitle: courtCaseData.matterTitle ?? 'Linked Matter',
        cnr: courtCaseData.cnr ?? caseIdentifier,
        caseTitle: courtCaseData.caseTitle ?? caseIdentifier,
        caseType: courtCaseData.caseType ?? 'Court Matter',
        courtName: courtCaseData.courtName ?? null,
        filingDate: courtCaseData.filingDate ?? null,
        firstHearingDate: courtCaseData.firstHearingDate ?? null,
        nextHearingDate: courtCaseData.nextHearingDate ?? null,
        lastHearingDate: courtCaseData.lastHearingDate ?? null,
        decisionDate: courtCaseData.decisionDate ?? null,
        parsedHearingDate: parseHearingDate(
          courtCaseData.nextHearingDate ?? courtCaseData.lastHearingDate,
        ),
        hearingTiming: 'none',
        stage: courtCaseData.stage ?? null,
        caseStatus: courtCaseData.caseStatus ?? 'Pending Sync',
        statusBadge: courtCaseData.statusBadge ?? 'Pending',
        statusTone: courtCaseData.statusTone ?? 'active',
        lastSyncedAt: syncedAtOverride ?? courtCaseData.lastSyncedAt ?? null,
        updatedAt: courtCaseData.updatedAt ?? null,
        isDisposed: courtCaseData.isDisposed ?? false,
        isLinked: true,
        entityInfo: externalEntityInfo ?? courtCaseData.entityInfo ?? null,
        hearingHistory: externalHistory ?? courtCaseData.hearingHistory ?? [],
        orders: externalOrders ?? courtCaseData.orders ?? [],
        provisions: externalProvisions ?? courtCaseData.provisions ?? [],
      };
    }

    if (!found) return null;
    return {
      ...found,
      ...courtCaseData,
      lastSyncedAt: syncedAtOverride ?? courtCaseData?.lastSyncedAt ?? found.lastSyncedAt,
      entityInfo: externalEntityInfo ?? courtCaseData?.entityInfo ?? found.entityInfo ?? null,
      hearingHistory:
        externalHistory ?? courtCaseData?.hearingHistory ?? found.hearingHistory ?? [],
      orders: externalOrders ?? courtCaseData?.orders ?? found.orders ?? [],
      provisions: externalProvisions ?? courtCaseData?.provisions ?? found.provisions ?? [],
    };
  }, [
    caseIdentifier,
    courtCaseData,
    externalEntityInfo,
    externalHistory,
    externalOrders,
    externalProvisions,
    localCnrs,
    mattersOnly,
    syncedAtOverride,
    trackedCasesByWorkspaceId,
    workspaceIdHint,
  ]);

  const handleRefresh = async () => {
    if (!matchedCase || refreshing) return;
    setRefreshing(true);
    try {
      if (onRefresh) {
        await onRefresh(matchedCase.cnr ?? matchedCase.routeId, matchedCase.workspaceId);
        setSyncedAtOverride(new Date().toISOString());
      } else {
        reloadWorkspaces();
        await new Promise((resolve) => setTimeout(resolve, 450));
        showToast('Ready for eCourts sync once backend court integration is connected');
      }
    } finally {
      setRefreshing(false);
    }
  };

  const handleDownloadOrdersClick = async () => {
    if (!matchedCase) return;
    const caseOrders = matchedCase.orders ?? [];
    if (onDownloadOrders && caseOrders.length > 0) {
      await onDownloadOrders(caseOrders, matchedCase.cnr ?? matchedCase.routeId);
      return;
    }
    setActiveTab('orders');
    if (caseOrders.length === 0) {
      showToast('No court orders synced for this case yet');
    }
  };

  if ((workspacesLoading || trackedCasesLoading) && !matchedCase) {
    return <WorkspaceLoading />;
  }

  if (!matchedCase) {
    return (
      <div className="h-full flex-1 overflow-x-clip overflow-y-auto">
        <div className="mx-auto w-full max-w-[1040px] px-4 pt-4 pb-10 sm:px-6 xl:px-10">
          <Link
            href="/workspaces?tab=case-tracking"
            className="mb-4 inline-flex items-center gap-1.5 text-xs font-medium text-[#3A3A3A]/75 transition-colors hover:text-[#963417]"
          >
            <ArrowLeft size={14} aria-hidden="true" />
            <span>Back to Case Tracking</span>
          </Link>

          <div className="rounded-3xl border border-white/90 bg-white/75 p-8 text-center shadow-[0_16px_48px_rgba(150,52,23,0.08)] backdrop-blur-xl">
            <div className="mx-auto mb-3 inline-flex h-12 w-12 items-center justify-center rounded-2xl bg-[#FDE6D8] text-[#963417]">
              <PrecedentScaleIcon size={22} aria-hidden="true" />
            </div>
            <h1 className="font-display text-xl font-semibold text-[#111110]">
              Case record not found
            </h1>
            <p className="mx-auto mt-1.5 max-w-[44ch] text-sm text-[#3A3A3A]/75">
              We could not locate a tracked case matching{' '}
              <span className="font-mono">{caseIdentifier}</span>. Return to Case Tracking to view
              or link a court case.
            </p>
            <div className="mt-5">
              <Link
                href="/workspaces?tab=case-tracking"
                className="inline-flex items-center gap-1.5 rounded-full bg-[#111110] px-5 py-2.5 text-xs font-medium text-white shadow-sm hover:bg-[#232323]"
              >
                <ArrowLeft size={13} aria-hidden="true" />
                <span>Back to Case Tracking</span>
              </Link>
            </div>
          </div>
        </div>
      </div>
    );
  }

  const today = startOfToday();
  const parsedFilingDate = parseHearingDate(matchedCase.filingDate);
  const parsedFirstHearingDate = parseHearingDate(matchedCase.firstHearingDate);
  const parsedHearingDate = matchedCase.parsedHearingDate;
  const parsedDecisionDate = parseHearingDate(matchedCase.decisionDate);

  const isFutureHearing =
    parsedHearingDate !== null && parsedHearingDate.getTime() >= today.getTime();
  const isPastHearing =
    parsedHearingDate !== null &&
    parsedHearingDate.getTime() < today.getTime() &&
    !matchedCase.isDisposed;

  const hearings = [...(matchedCase.hearingHistory ?? [])].sort((a, b) => {
    const da = parseHearingDate(a.date)?.getTime() ?? 0;
    const db = parseHearingDate(b.date)?.getTime() ?? 0;
    return db - da;
  });
  const orders = matchedCase.orders ?? [];
  const provisions = matchedCase.provisions ?? [];
  const entity = matchedCase.entityInfo;

  const lastUpdatedText =
    formatDateTimeWithYear(matchedCase.lastSyncedAt ?? matchedCase.updatedAt) ?? 'Not synced yet';

  const statusBadgeClass =
    matchedCase.statusTone === 'upcoming' || (matchedCase.statusTone === 'active' && !isPastHearing)
      ? 'bg-emerald-500/12 text-emerald-700'
      : matchedCase.statusTone === 'stale' || isPastHearing
        ? 'bg-[#FBEAD2] text-[#9A4A0B]'
        : 'bg-[#F3F2EF] text-[#3A3A3A]';

  const statusDisplayLabel =
    matchedCase.statusTone === 'active'
      ? 'Active'
      : matchedCase.statusTone === 'upcoming'
        ? 'Active'
        : matchedCase.statusBadge;

  // 4-node timeline milestone state (1 = Filing, 2 = First Hearing, 3 = Active Hearing, 4 = Judgment)
  const timelineCurrentStep = matchedCase.isDisposed
    ? 4
    : parsedHearingDate !== null
      ? 3
      : parsedFirstHearingDate !== null
        ? 2
        : 1;

  const parentMatterHref = matchedCase.workspaceId
    ? workspaceHref(matchedCase.workspaceId, 'matter')
    : '/workspaces?tab=matter';

  const tabs: Array<{ id: DetailsTab; label: string; count?: number }> = [
    { id: 'overview', label: 'Overview' },
    { id: 'history', label: 'Hearing History', count: hearings.length },
    { id: 'orders', label: 'Orders & Judgments', count: orders.length },
    { id: 'provisions', label: 'Legal Provisions', count: provisions.length },
  ];

  return (
    <div className="h-full flex-1 overflow-x-clip overflow-y-auto">
      <div className="mx-auto w-full max-w-[1040px] px-4 pt-3 pb-10 sm:px-6 xl:px-10">
        {/* Compact Back Link */}
        <Link
          href="/workspaces?tab=case-tracking"
          className="mb-3 inline-flex items-center gap-1.5 text-xs font-medium text-[#3A3A3A]/75 transition-colors hover:text-[#963417]"
        >
          <ArrowLeft size={14} aria-hidden="true" />
          <span>Back to Case Tracking</span>
        </Link>

        {/* Main Frosted Glass Container */}
        <div className="overflow-hidden rounded-3xl border border-white/90 bg-white/75 shadow-[0_16px_48px_rgba(150,52,23,0.08)] backdrop-blur-xl">
          {/* Header Block */}
          <div className="px-6 pt-6 pb-5 sm:px-8">
            {/* Top Meta Row */}
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-2.5">
                <span aria-hidden="true" className="h-4 w-1 rounded-full bg-[#963417]" />
                <span className="font-mono text-xs font-semibold text-[#111110] sm:text-[13px]">
                  CNR: {matchedCase.cnr || 'Pending Sync'}
                </span>
                <span
                  className={cn(
                    'rounded-full px-2.5 py-0.5 text-[11.5px] font-semibold',
                    statusBadgeClass,
                  )}
                >
                  {statusDisplayLabel}
                </span>
              </div>

              {/* Desktop / Tablet Quick Actions */}
              <div className="flex flex-wrap items-center gap-2">
                <Link
                  href={parentMatterHref}
                  className="inline-flex items-center gap-1.5 rounded-full border border-[#E7E7E4] bg-white/80 px-3.5 py-1.5 text-xs font-medium text-[#111110] shadow-xs transition-colors hover:bg-white"
                >
                  <span>Open Matter</span>
                  <ArrowUpRight size={13} aria-hidden="true" />
                </Link>
                <button
                  type="button"
                  onClick={() => void handleDownloadOrdersClick()}
                  className="inline-flex cursor-pointer items-center gap-1.5 rounded-full border border-[#E7E7E4] bg-white/80 px-3.5 py-1.5 text-xs font-medium text-[#111110] shadow-xs transition-colors hover:bg-white"
                >
                  <Download size={13} aria-hidden="true" />
                  <span>Download Orders</span>
                </button>
                <button
                  type="button"
                  onClick={() => void handleRefresh()}
                  className="inline-flex cursor-pointer items-center gap-1.5 rounded-full bg-[#111110] px-4 py-1.5 text-xs font-medium text-white shadow-sm transition-colors hover:bg-[#232323]"
                >
                  <span>Refresh Case</span>
                  <RefreshCw
                    size={13}
                    className={cn(refreshing && 'animate-spin')}
                    aria-hidden="true"
                  />
                </button>
              </div>
            </div>

            {/* Title & Subtitle */}
            <h1 className="font-display mt-3.5 text-2xl leading-tight font-semibold tracking-tight text-[#111110] sm:text-[26px]">
              {matchedCase.caseTitle}
            </h1>
            <div className="mt-1.5 flex flex-wrap items-center gap-x-2.5 gap-y-1 text-sm text-[#3A3A3A]/75">
              <span>{matchedCase.caseType}</span>
              <span aria-hidden="true">•</span>
              <span>{matchedCase.courtName || 'Court not synced yet'}</span>
              {matchedCase.lastSyncedAt && (
                <>
                  <span aria-hidden="true">•</span>
                  <span className="text-xs text-[#3A3A3A]/60">
                    {formatSyncedLabel(matchedCase.lastSyncedAt)}
                  </span>
                </>
              )}
            </div>
          </div>

          {/* 4-Tab Navigation Strip */}
          <div
            className="scrollbar-none flex items-center gap-6 overflow-x-auto border-b border-[#E7E7E4]/80 px-6 sm:px-8"
            role="tablist"
            aria-label="Case details sections"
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
                    '-mb-px inline-flex cursor-pointer items-center gap-1.5 border-b-2 pt-2 pb-3 text-[13.5px] whitespace-nowrap transition-colors',
                    active
                      ? 'border-[#963417] font-semibold text-[#963417]'
                      : 'border-transparent font-medium text-[#3A3A3A]/75 hover:text-[#111110]',
                  )}
                >
                  <span>{tab.label}</span>
                  {typeof tab.count === 'number' && tab.count > 0 && (
                    <span
                      className={cn(
                        'rounded-full px-1.5 py-0.5 text-[10.5px] font-semibold',
                        active ? 'bg-[#FBE4D6] text-[#963417]' : 'bg-[#F3F2EF] text-[#3A3A3A]',
                      )}
                    >
                      {tab.count}
                    </span>
                  )}
                </button>
              );
            })}
          </div>

          {/* Tab Panel Content */}
          <div className="p-6 sm:p-8">
            {activeTab === 'overview' && (
              <div>
                {/* 1. Case Timeline Highlight Card */}
                <div className="mb-7 rounded-2xl border border-[#F5D6C3]/70 bg-[#FDF0E7]/85 p-5 sm:p-6">
                  <div className="mb-5 flex items-center gap-2">
                    <Calendar size={16} className="text-[#963417]" aria-hidden="true" />
                    <h2 className="text-[15px] font-semibold text-[#111110]">Case Timeline</h2>
                  </div>

                  {/* 4-Node Stepper */}
                  <div className="relative grid grid-cols-1 gap-4 sm:grid-cols-4 sm:gap-2">
                    {/* Desktop connecting track */}
                    <div
                      aria-hidden="true"
                      className="absolute top-2.5 right-[12%] left-[12%] hidden h-[2px] bg-[#E5C9B6] sm:block"
                    >
                      <div
                        className={cn(
                          'h-full bg-[#C84B1E] transition-all',
                          timelineCurrentStep >= 4
                            ? 'w-full'
                            : timelineCurrentStep === 3
                              ? 'w-2/3'
                              : timelineCurrentStep === 2
                                ? 'w-1/3'
                                : 'w-0',
                        )}
                      />
                    </div>

                    <TimelineNode
                      label="Filing"
                      dateText={parsedFilingDate ? formatFullDateWithYear(parsedFilingDate) : '—'}
                      state={
                        timelineCurrentStep > 1
                          ? 'completed'
                          : timelineCurrentStep === 1
                            ? 'active'
                            : 'upcoming'
                      }
                    />
                    <TimelineNode
                      label="First Hearing"
                      dateText={
                        parsedFirstHearingDate
                          ? formatFullDateWithYear(parsedFirstHearingDate)
                          : '—'
                      }
                      state={
                        timelineCurrentStep > 2
                          ? 'completed'
                          : timelineCurrentStep === 2
                            ? 'active'
                            : 'upcoming'
                      }
                    />
                    <TimelineNode
                      label={isPastHearing ? 'Last Hearing' : 'Next Hearing'}
                      badge={isPastHearing ? 'Outdated' : undefined}
                      dateText={parsedHearingDate ? formatFullDateWithYear(parsedHearingDate) : '—'}
                      state={
                        timelineCurrentStep > 3
                          ? 'completed'
                          : timelineCurrentStep === 3
                            ? 'active'
                            : 'upcoming'
                      }
                      emphasizeDate={isFutureHearing}
                    />
                    <TimelineNode
                      label="Judgment"
                      dateText={
                        parsedDecisionDate
                          ? formatFullDateWithYear(parsedDecisionDate)
                          : matchedCase.isDisposed
                            ? 'Disposed'
                            : 'Pending'
                      }
                      state={matchedCase.isDisposed ? 'completed' : 'upcoming'}
                    />
                  </div>
                </div>

                {/* 2. 2-Column Case Metadata Grid */}
                <div className="grid grid-cols-1 gap-x-10 gap-y-5 md:grid-cols-2 md:divide-x md:divide-[#E7E7E4]/80">
                  {/* Left Column */}
                  <div className="space-y-5">
                    <MetaRow
                      icon={<Users size={16} aria-hidden="true" />}
                      label="Parties"
                      value={
                        entity?.petitioner || entity?.respondent ? (
                          <div className="space-y-0.5 text-sm font-medium text-[#111110]">
                            <div>{entity.petitioner || 'Petitioner'} (Petitioner)</div>
                            <div className="text-xs font-normal text-[#3A3A3A]/70">vs</div>
                            <div>{entity.respondent || 'Respondent'} (Respondent)</div>
                          </div>
                        ) : (
                          <span className="text-sm font-medium text-[#3A3A3A]/70">
                            Not synced yet
                          </span>
                        )
                      }
                    />

                    <MetaRow
                      icon={<AdvocacyIcon size={16} aria-hidden="true" />}
                      label="Judge / Bench"
                      value={entity?.judgeName || entity?.bench || 'Not assigned / Not synced'}
                    />

                    <MetaRow
                      icon={<Calendar size={16} aria-hidden="true" />}
                      label="Filing Date"
                      value={
                        parsedFilingDate
                          ? formatFullDateWithYear(parsedFilingDate)
                          : 'Not synced yet'
                      }
                    />

                    <MetaRow
                      icon={<Clock size={16} aria-hidden="true" />}
                      label="Last Updated"
                      value={lastUpdatedText}
                    />
                  </div>

                  {/* Right Column */}
                  <div className="space-y-5 md:pl-10">
                    <MetaRow
                      icon={<PrecedentScaleIcon size={16} aria-hidden="true" />}
                      label="Case Type"
                      value={matchedCase.caseType}
                    />

                    <MetaRow
                      icon={<AlertCircle size={16} aria-hidden="true" />}
                      label="Case Status"
                      value={matchedCase.caseStatus}
                    />

                    <MetaRow
                      icon={<Shield size={16} aria-hidden="true" />}
                      label="Court"
                      value={matchedCase.courtName || 'Not synced yet'}
                    />

                    <MetaRow
                      icon={<MatterDossierIcon size={16} aria-hidden="true" />}
                      label="Linked Matter"
                      value={
                        <Link
                          href={parentMatterHref}
                          className="inline-flex items-center gap-1 text-sm font-semibold text-[#963417] hover:underline"
                        >
                          <span>{matchedCase.matterTitle}</span>
                          <ArrowUpRight size={13} aria-hidden="true" />
                        </Link>
                      }
                    />
                  </div>
                </div>

                {/* 3. Linked Provisions Section */}
                <div className="mt-7 border-t border-[#E7E7E4]/70 pt-6">
                  <div className="mb-3 flex items-center gap-2">
                    <PrecedentScaleIcon size={16} className="text-[#963417]" aria-hidden="true" />
                    <h2 className="text-sm font-semibold text-[#111110]">Linked Provisions</h2>
                  </div>

                  {provisions.length > 0 ? (
                    <div className="flex flex-wrap gap-2">
                      {provisions.map((prov, idx) => (
                        <button
                          key={`${prov.act}-${prov.section}-${idx}`}
                          type="button"
                          onClick={() => setActiveTab('provisions')}
                          className="cursor-pointer rounded-xl border border-[#E7E7E4] bg-[#F3F2EF] px-3.5 py-1.5 text-[13px] font-medium text-[#111110] transition-colors hover:border-[#963417]/30 hover:bg-[#FDE6D8]/70"
                        >
                          {prov.act} § {prov.section}
                        </button>
                      ))}
                    </div>
                  ) : (
                    <div className="flex flex-wrap items-center gap-3 text-xs text-[#3A3A3A]/70">
                      <span>No provisions synced yet.</span>
                      <Link
                        href="/acts"
                        className="inline-flex items-center gap-1 font-semibold text-[#963417] hover:underline"
                      >
                        <span>Browse Indian Acts →</span>
                      </Link>
                    </div>
                  )}
                </div>

                {/* 4. Bottom Action Footer */}
                <div className="mt-7 flex flex-wrap items-center justify-between gap-3 border-t border-[#E7E7E4]/70 pt-5">
                  <div className="flex flex-wrap items-center gap-2.5">
                    <Link
                      href={parentMatterHref}
                      className="inline-flex items-center gap-2 rounded-full border border-[#E7E7E4] bg-white/80 px-5 py-2.5 text-[13.5px] font-medium text-[#111110] shadow-xs transition-colors hover:bg-white"
                    >
                      <MatterDossierIcon size={15} aria-hidden="true" />
                      <span>Open Linked Matter</span>
                    </Link>

                    <button
                      type="button"
                      onClick={() => void handleDownloadOrdersClick()}
                      className="inline-flex cursor-pointer items-center gap-2 rounded-full border border-[#E7E7E4] bg-white/80 px-5 py-2.5 text-[13.5px] font-medium text-[#111110] shadow-xs transition-colors hover:bg-white"
                    >
                      <Download size={15} aria-hidden="true" />
                      <span>Download Orders</span>
                    </button>
                  </div>

                  <button
                    type="button"
                    onClick={() => void handleRefresh()}
                    className="inline-flex cursor-pointer items-center gap-2 rounded-full bg-[#111110] px-5 py-2.5 text-[13.5px] font-medium text-white shadow-sm transition-colors hover:bg-[#232323]"
                  >
                    <span>Refresh Case</span>
                    <RefreshCw
                      size={14}
                      className={cn(refreshing && 'animate-spin')}
                      aria-hidden="true"
                    />
                  </button>
                </div>
              </div>
            )}

            {/* Tab 2: Hearing History */}
            {activeTab === 'history' && (
              <div>
                {hearings.length > 0 ? (
                  <div className="relative space-y-4 before:absolute before:top-2 before:bottom-2 before:left-[11px] before:w-[2px] before:bg-[#E7E7E4]">
                    {hearings.map((item, idx) => {
                      const d = parseHearingDate(item.date);
                      return (
                        <div key={`${item.date}-${idx}`} className="relative pl-8">
                          <span
                            aria-hidden="true"
                            className={cn(
                              'absolute top-1.5 left-1.5 h-3 w-3 rounded-full border-2 border-white',
                              idx === 0 ? 'bg-[#963417]' : 'bg-[#B5ADA5]',
                            )}
                          />
                          <div className="rounded-2xl border border-[#E7E7E4]/80 bg-[#FAF8F5]/80 p-4">
                            <div className="flex flex-wrap items-center justify-between gap-2">
                              <span className="text-sm font-semibold text-[#111110]">
                                {d ? formatFullDateWithYear(d) : item.date}
                              </span>
                              <span className="rounded-full bg-[#FBE4D6]/85 px-2.5 py-0.5 text-[11.5px] font-semibold text-[#963417]">
                                {item.stage}
                              </span>
                            </div>
                            {(item.courtName || item.judgeName) && (
                              <div className="mt-1 text-xs text-[#3A3A3A]/75">
                                {[item.courtName, item.judgeName].filter(Boolean).join(' · ')}
                              </div>
                            )}
                            {item.businessOnDate && (
                              <p className="mt-2 text-xs leading-relaxed text-[#232323]">
                                {item.businessOnDate}
                              </p>
                            )}
                          </div>
                        </div>
                      );
                    })}
                  </div>
                ) : (
                  <TabEmptyState
                    icon={<Calendar size={20} aria-hidden="true" />}
                    title="No hearing history synced yet"
                    text="Past and scheduled court dates, judge details, and business-on-date entries will appear here once synced from eCourts."
                    refreshing={refreshing}
                    onRefresh={() => void handleRefresh()}
                  />
                )}
              </div>
            )}

            {/* Tab 3: Orders & Judgments */}
            {activeTab === 'orders' && (
              <div>
                {orders.length > 0 ? (
                  <div className="space-y-3.5">
                    {orders.map((order) => {
                      const d = parseHearingDate(order.orderDate);
                      const aiOpen = expandedAiOrderId === order.id;
                      return (
                        <div
                          key={order.id}
                          className="rounded-2xl border border-[#E7E7E4]/85 bg-[#FAF8F5]/80 p-4"
                        >
                          <div className="flex flex-wrap items-start justify-between gap-3">
                            <div className="min-w-0">
                              <div className="flex flex-wrap items-center gap-2">
                                <span className="rounded-md bg-[#FBE4D6]/80 px-2 py-0.5 text-[11px] font-semibold text-[#963417]">
                                  {order.orderType}
                                </span>
                                <span className="text-xs font-medium text-[#3A3A3A]/70">
                                  {d ? formatFullDateWithYear(d) : order.orderDate}
                                </span>
                              </div>
                              <h3 className="mt-1.5 text-sm font-semibold text-[#111110]">
                                {order.title}
                              </h3>
                            </div>

                            <div className="flex flex-wrap items-center gap-2">
                              {order.pdfUrl && (
                                <a
                                  href={order.pdfUrl}
                                  target="_blank"
                                  rel="noopener noreferrer"
                                  className="inline-flex items-center gap-1 rounded-full border border-[#E7E7E4] bg-white px-3 py-1.5 text-xs font-medium text-[#111110] hover:bg-[#FAF6F2]"
                                >
                                  <FileText size={12} aria-hidden="true" />
                                  <span>View PDF</span>
                                  <ExternalLink size={11} aria-hidden="true" />
                                </a>
                              )}
                              <button
                                type="button"
                                onClick={() => setExpandedAiOrderId(aiOpen ? null : order.id)}
                                className="inline-flex cursor-pointer items-center gap-1 rounded-full border border-[#963417]/25 bg-white px-3 py-1.5 text-xs font-medium text-[#963417] hover:bg-[#FBE4D6]/50"
                              >
                                <Sparkles size={12} aria-hidden="true" />
                                <span>AI Summary</span>
                              </button>
                              <button
                                type="button"
                                onClick={() => {
                                  if (order.pdfUrl) {
                                    window.open(order.pdfUrl, '_blank', 'noopener,noreferrer');
                                  } else {
                                    showToast('Order PDF URL will attach on eCourts sync');
                                  }
                                }}
                                className="inline-flex cursor-pointer items-center gap-1 rounded-full bg-[#111110] px-3 py-1.5 text-xs font-medium text-white hover:bg-[#232323]"
                              >
                                <Download size={12} aria-hidden="true" />
                                <span>Download</span>
                              </button>
                            </div>
                          </div>

                          {aiOpen && (
                            <div className="mt-3 rounded-xl border border-[#F5D6C3]/70 bg-[#FDF0E7]/75 p-3 text-xs leading-relaxed text-[#232323]">
                              {order.aiSummary ||
                                'AI order summary will generate automatically once eCourts order PDFs are synced.'}
                            </div>
                          )}
                        </div>
                      );
                    })}
                  </div>
                ) : (
                  <TabEmptyState
                    icon={<FileText size={20} aria-hidden="true" />}
                    title="No court orders synced yet"
                    text="Interim orders, daily zimni orders, and final judgments from the court portal will appear here for PDF viewing and AI summarization."
                    refreshing={refreshing}
                    onRefresh={() => void handleRefresh()}
                  />
                )}
              </div>
            )}

            {/* Tab 4: Legal Provisions */}
            {activeTab === 'provisions' && (
              <div>
                {provisions.length > 0 ? (
                  <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-2">
                    {provisions.map((prov, idx) => (
                      <div
                        key={`${prov.act}-${prov.section}-${idx}`}
                        className="flex flex-col justify-between gap-3 rounded-2xl border border-[#E7E7E4]/85 bg-[#FAF8F5]/80 p-4"
                      >
                        <div>
                          <div className="text-xs font-semibold text-[#963417]">{prov.act}</div>
                          <h3 className="mt-0.5 text-sm font-semibold text-[#111110]">
                            Section {prov.section}
                          </h3>
                          <p className="mt-1.5 text-xs leading-relaxed text-[#3A3A3A]/75">
                            {prov.description || 'Statutory reference linked to this proceeding.'}
                          </p>
                        </div>
                        <div>
                          <Link
                            href="/acts"
                            className="inline-flex items-center gap-1 text-xs font-semibold text-[#963417] hover:underline"
                          >
                            <span>View in Acts →</span>
                          </Link>
                        </div>
                      </div>
                    ))}
                  </div>
                ) : (
                  <TabEmptyState
                    icon={<PrecedentScaleIcon size={20} aria-hidden="true" />}
                    title="No statutory provisions linked yet"
                    text="Acts and sections cited in the court record (BNS, BNSS, IPC, CrPC, Consumer Protection Act, etc.) appear here once synced."
                    refreshing={refreshing}
                    onRefresh={() => void handleRefresh()}
                    secondaryHref="/acts"
                    secondaryLabel="Browse Acts Library →"
                  />
                )}
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}

function TimelineNode({
  label,
  badge,
  dateText,
  state,
  emphasizeDate,
}: {
  label: string;
  badge?: string;
  dateText: string;
  state: 'completed' | 'active' | 'upcoming';
  emphasizeDate?: boolean;
}) {
  return (
    <div className="relative flex items-start gap-3 sm:flex-col sm:items-center sm:gap-0 sm:text-center">
      {state === 'completed' ? (
        <span className="flex h-5 w-5 shrink-0 items-center justify-center rounded-full bg-[#C84B1E] text-[10px] font-bold text-white shadow-xs">
          ✓
        </span>
      ) : state === 'active' ? (
        <span className="flex h-5 w-5 shrink-0 items-center justify-center rounded-full border-2 border-[#C84B1E] bg-white ring-4 ring-[#C84B1E]/20">
          <span className="h-2 w-2 rounded-full bg-[#C84B1E]" />
        </span>
      ) : (
        <span className="h-5 w-5 shrink-0 rounded-full border-2 border-[#111110]/20 bg-white" />
      )}

      <div className="sm:mt-2">
        <div className="flex flex-wrap items-center gap-1.5 sm:justify-center">
          <span className="text-xs font-semibold text-[#111110]">{label}</span>
          {badge && (
            <span className="rounded-full bg-[#FBEAD2] px-1.5 py-0.5 text-[10px] font-semibold text-[#9A4A0B]">
              {badge}
            </span>
          )}
        </div>
        <div
          className={cn(
            'mt-0.5 text-xs',
            emphasizeDate ? 'font-semibold text-[#963417]' : 'text-[#3A3A3A]/75',
          )}
        >
          {dateText}
        </div>
      </div>
    </div>
  );
}

function MetaRow({
  icon,
  label,
  value,
}: {
  icon: React.ReactNode;
  label: string;
  value: React.ReactNode;
}) {
  return (
    <div className="flex items-start gap-3">
      <span className="mt-0.5 shrink-0 text-[#3A3A3A]/55">{icon}</span>
      <div className="min-w-0">
        <div className="text-xs font-medium text-[#3A3A3A]/70">{label}</div>
        <div className="mt-0.5 text-sm font-medium text-[#111110]">{value}</div>
      </div>
    </div>
  );
}

function TabEmptyState({
  icon,
  title,
  text,
  refreshing,
  onRefresh,
  secondaryHref,
  secondaryLabel,
}: {
  icon: React.ReactNode;
  title: string;
  text: string;
  refreshing: boolean;
  onRefresh: () => void;
  secondaryHref?: string;
  secondaryLabel?: string;
}) {
  return (
    <div className="flex flex-col items-center rounded-2xl border border-[#E7E7E4]/75 bg-[#FAF8F5]/75 px-6 py-10 text-center">
      <span className="mb-3 inline-flex h-11 w-11 items-center justify-center rounded-2xl bg-[#FDE6D8] text-[#963417]">
        {icon}
      </span>
      <h2 className="font-display text-base font-semibold text-[#111110]">{title}</h2>
      <p className="mt-1.5 max-w-[44ch] text-xs leading-relaxed text-[#3A3A3A]/75">{text}</p>
      <div className="mt-4 flex flex-wrap items-center justify-center gap-2.5">
        <button
          type="button"
          onClick={onRefresh}
          className="inline-flex cursor-pointer items-center gap-1.5 rounded-full bg-[#111110] px-4 py-2 text-xs font-medium text-white shadow-xs hover:bg-[#232323]"
        >
          <span>Refresh Case</span>
          <RefreshCw size={13} className={cn(refreshing && 'animate-spin')} aria-hidden="true" />
        </button>
        {secondaryHref && secondaryLabel && (
          <Link
            href={secondaryHref}
            className="inline-flex items-center rounded-full border border-[#E7E7E4] bg-white px-4 py-2 text-xs font-medium text-[#111110] hover:bg-[#FAF6F2]"
          >
            {secondaryLabel}
          </Link>
        )}
      </div>
    </div>
  );
}
