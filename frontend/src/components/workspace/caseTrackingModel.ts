import type { CourtCaseTracked, WorkspaceSummaryItem } from '@/lib/workspaces/types';
import { formatDateShort } from '@/lib/workspaces/view';
import type { CourtPortalId } from './TrackCaseModal';

export const CNR_STORAGE_KEY = 'refirm:case-tracking:cnrs:v1';

export interface CaseHearingHistoryItem {
  date: string;
  stage: string;
  judgeName?: string | null;
  courtName?: string | null;
  businessOnDate?: string | null;
}

export interface CaseOrderItem {
  id: string;
  orderDate: string;
  orderType: string;
  title: string;
  filename?: string | null;
  pdfUrl?: string | null;
  aiSummary?: string | null;
}

export interface CaseProvisionItem {
  act: string;
  section: string;
  description?: string | null;
}

export interface CaseEntityInfo {
  petitioner?: string | null;
  respondent?: string | null;
  petitionerAdvocate?: string | null;
  respondentAdvocate?: string | null;
  judgeName?: string | null;
  bench?: string | null;
}

/** Clean backend-ready shape so eCourtsIndia API payloads plug straight in later. */
export interface TrackedCaseViewModel {
  rowKey: string;
  routeId: string;
  workspaceId: string;
  matterTitle: string;
  cnr: string | null;
  caseTitle: string;
  caseType: string;
  courtName: string | null;
  filingDate: string | null;
  firstHearingDate: string | null;
  nextHearingDate: string | null;
  lastHearingDate: string | null;
  decisionDate: string | null;
  parsedHearingDate: Date | null;
  hearingTiming: 'future' | 'past' | 'none';
  stage: string | null;
  caseStatus: string;
  statusBadge: string;
  statusTone: 'upcoming' | 'stale' | 'active' | 'neutral';
  lastSyncedAt: string | null;
  updatedAt: string | null;
  isDisposed: boolean;
  isLinked: boolean;
  localId?: string;
  entityInfo?: CaseEntityInfo | null;
  hearingHistory?: CaseHearingHistoryItem[];
  orders?: CaseOrderItem[];
  provisions?: CaseProvisionItem[];
  onRefresh?: () => Promise<void> | void;
}

export interface LocalTrackedCnr {
  id: string;
  workspaceId: string;
  cnrNumber: string | null;
  courtPortal?: CourtPortalId;
  tribunalName?: string | null;
  bench?: string | null;
  caseNumber?: string | null;
  caseYear?: string | null;
  courtName: string | null;
  caseTitle: string | null;
  caseType: string | null;
  nextHearingDate: string | null;
  status: string | null;
  lastSyncedAt: string | null;
  createdAt: string;
}

export interface CombinedTrackedCase extends CourtCaseTracked {
  localId?: string;
  caseTitle?: string | null;
  caseType?: string | null;
  filingDate?: string | null;
  firstHearingDate?: string | null;
  decisionDate?: string | null;
  lastSyncedAt?: string | null;
  entityInfo?: CaseEntityInfo | null;
  hearingHistory?: CaseHearingHistoryItem[];
  orders?: CaseOrderItem[];
  provisions?: CaseProvisionItem[];
  isLocal?: boolean;
}

export function readLocalTrackedCnrs(): LocalTrackedCnr[] {
  if (typeof window === 'undefined') return [];
  try {
    const raw = window.localStorage.getItem(CNR_STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw) as unknown;
    return Array.isArray(parsed) ? (parsed as LocalTrackedCnr[]) : [];
  } catch {
    return [];
  }
}

export function writeLocalTrackedCnrs(entries: LocalTrackedCnr[]): void {
  if (typeof window === 'undefined') return;
  try {
    window.localStorage.setItem(CNR_STORAGE_KEY, JSON.stringify(entries));
  } catch {
    // Ignore storage quota or private mode failures gracefully.
  }
}

export function parseHearingDate(raw: string | null | undefined): Date | null {
  if (!raw) return null;
  const trimmed = raw.trim();
  const ymd = /^(\d{4})-(\d{2})-(\d{2})$/.exec(trimmed);
  if (ymd) {
    const localDate = new Date(Number(ymd[1]), Number(ymd[2]) - 1, Number(ymd[3]));
    return Number.isNaN(localDate.getTime()) ? null : localDate;
  }
  const parsed = new Date(trimmed);
  return Number.isNaN(parsed.getTime()) ? null : parsed;
}

export function startOfToday(): Date {
  const now = new Date();
  now.setHours(0, 0, 0, 0);
  return now;
}

export function formatFullDateWithYear(date: Date): string {
  return date.toLocaleDateString('en-IN', {
    day: 'numeric',
    month: 'short',
    year: 'numeric',
  });
}

export function formatDateTimeWithYear(raw: string | null | undefined): string | null {
  if (!raw) return null;
  const parsed = new Date(raw);
  if (Number.isNaN(parsed.getTime())) return null;
  return parsed.toLocaleString('en-IN', {
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    hour: 'numeric',
    minute: '2-digit',
  });
}

export function formatSyncedLabel(iso: string | null): string {
  if (!iso) return 'Not synced yet';
  const parsed = new Date(iso);
  if (Number.isNaN(parsed.getTime())) return 'Not synced yet';
  const diffMin = Math.floor((Date.now() - parsed.getTime()) / 60_000);
  if (diffMin < 1) return 'Synced just now';
  if (diffMin < 60) return `Synced ${diffMin}m ago`;
  const diffHours = Math.floor(diffMin / 60);
  if (diffHours < 24) return `Synced ${diffHours}h ago`;
  return `Synced ${formatDateShort(iso)}`;
}

export function isDisposedStatus(status: string | null | undefined): boolean {
  if (!status) return false;
  return /dispos|closed|dismiss|withdrawn|decree|settled/i.test(status);
}

export function formatDomainLabel(domain: string | null | undefined): string {
  if (!domain || domain === 'UNKNOWN') return 'General Matter';
  return domain
    .toLowerCase()
    .split('_')
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
    .join(' · ');
}

export function deriveShortStatusBadge(
  rawStatus: string | null | undefined,
  timing: 'future' | 'past' | 'none',
  disposed: boolean,
  isLinked: boolean,
): { badge: string; tone: TrackedCaseViewModel['statusTone'] } {
  if (!isLinked) return { badge: 'Unlinked', tone: 'neutral' };
  if (disposed) return { badge: 'Disposed', tone: 'neutral' };
  if (timing === 'future') return { badge: 'Upcoming', tone: 'upcoming' };
  if (timing === 'past') return { badge: 'Needs Sync', tone: 'stale' };
  const cleaned = rawStatus?.trim();
  if (cleaned && cleaned.length <= 16) {
    return { badge: cleaned, tone: 'active' };
  }
  return { badge: cleaned ? 'Pending' : 'Linked', tone: 'active' };
}

export function buildCombinedCasesByMatter(
  matters: readonly WorkspaceSummaryItem[],
  trackedCasesByWorkspaceId: Record<string, CourtCaseTracked[]>,
  localCnrs: readonly LocalTrackedCnr[],
): Record<string, CombinedTrackedCase[]> {
  const map: Record<string, CombinedTrackedCase[]> = {};
  for (const matter of matters) {
    const backendCases: CombinedTrackedCase[] = (
      trackedCasesByWorkspaceId[matter.workspaceId] ?? []
    ).map((item) => ({ ...item, isLocal: false }));

    const userCases: CombinedTrackedCase[] = localCnrs
      .filter((item) => item.workspaceId === matter.workspaceId)
      .map((item) => ({
        cnrNumber:
          item.cnrNumber ||
          (item.caseNumber && item.caseYear ? `${item.caseNumber}/${item.caseYear}` : null),
        courtName: item.courtName,
        caseTitle: item.caseTitle,
        caseType: item.caseType,
        nextHearingDate: item.nextHearingDate,
        status: item.status,
        lastSyncedAt: item.lastSyncedAt,
        localId: item.id,
        isLocal: true,
      }));

    map[matter.workspaceId] = [...backendCases, ...userCases];
  }
  return map;
}

export function buildCaseRowModels(
  matters: readonly WorkspaceSummaryItem[],
  combinedCasesByMatter: Record<string, CombinedTrackedCase[]>,
  syncedTimestamps: Record<string, string> = {},
): TrackedCaseViewModel[] {
  const today = startOfToday();
  const rows: TrackedCaseViewModel[] = [];

  for (const ws of matters) {
    const linkedCases = combinedCasesByMatter[ws.workspaceId] ?? [];
    const fallbackTitle = ws.title || 'Untitled Matter';
    const fallbackType = formatDomainLabel(ws.primaryDomain);

    if (linkedCases.length === 0) {
      const rowKey = `matter-${ws.workspaceId}`;
      rows.push({
        rowKey,
        routeId: rowKey,
        workspaceId: ws.workspaceId,
        matterTitle: fallbackTitle,
        cnr: null,
        caseTitle: fallbackTitle,
        caseType: fallbackType,
        courtName: null,
        filingDate: null,
        firstHearingDate: null,
        nextHearingDate: null,
        lastHearingDate: null,
        decisionDate: null,
        parsedHearingDate: null,
        hearingTiming: 'none',
        stage: null,
        caseStatus: 'Unlinked',
        statusBadge: 'Unlinked',
        statusTone: 'neutral',
        lastSyncedAt: null,
        updatedAt: ws.updatedAt,
        isDisposed: false,
        isLinked: false,
      });
      continue;
    }

    for (let idx = 0; idx < linkedCases.length; idx += 1) {
      const c = linkedCases[idx];
      if (!c) continue;

      const rowKey = `${ws.workspaceId}-${c.localId ?? c.cnrNumber ?? idx}`;
      const routeId = c.cnrNumber?.trim() || c.localId || rowKey;
      const parsed = parseHearingDate(c.nextHearingDate);
      const timing: TrackedCaseViewModel['hearingTiming'] = !parsed
        ? 'none'
        : parsed.getTime() >= today.getTime()
          ? 'future'
          : 'past';
      const disposed = isDisposedStatus(c.status);
      const { badge, tone } = deriveShortStatusBadge(c.status, timing, disposed, true);
      const stageText = c.status?.trim() || null;

      rows.push({
        rowKey,
        routeId,
        workspaceId: ws.workspaceId,
        matterTitle: fallbackTitle,
        cnr: c.cnrNumber,
        caseTitle: c.caseTitle || fallbackTitle,
        caseType: c.caseType || fallbackType,
        courtName: c.courtName,
        filingDate: c.filingDate ?? null,
        firstHearingDate: c.firstHearingDate ?? null,
        nextHearingDate: timing === 'future' ? c.nextHearingDate : null,
        lastHearingDate: timing === 'past' ? c.nextHearingDate : null,
        decisionDate: c.decisionDate ?? null,
        parsedHearingDate: parsed,
        hearingTiming: timing,
        stage: stageText,
        caseStatus: stageText || (timing === 'future' ? 'Scheduled' : 'Pending Sync'),
        statusBadge: badge,
        statusTone: tone,
        lastSyncedAt: syncedTimestamps[rowKey] ?? c.lastSyncedAt ?? null,
        updatedAt: ws.updatedAt,
        isDisposed: disposed,
        isLinked: true,
        localId: c.localId,
        entityInfo: c.entityInfo ?? null,
        hearingHistory: c.hearingHistory ?? [],
        orders: c.orders ?? [],
        provisions: c.provisions ?? [],
      });
    }
  }

  return rows;
}

export function caseDetailsHref(routeId: string, workspaceId?: string | null): string {
  const base = `/case-tracking/${encodeURIComponent(routeId)}`;
  return workspaceId ? `${base}?workspaceId=${encodeURIComponent(workspaceId)}` : base;
}
