'use client';

import { useAuth } from '@clerk/nextjs';
import { useParams, useRouter } from 'next/navigation';
import {
  createContext,
  use,
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { ConfirmDeleteDialog, type DeleteTarget } from '@/components/workspace/ConfirmDeleteDialog';
import { MatterFormDialog } from '@/components/workspace/MatterFormDialog';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useApiClient } from '@/lib/api';
import { getMatterDashboard, listWorkspaces } from '@/lib/workspaces/api';
import type { CourtCaseTracked, WorkspaceSummaryItem } from '@/lib/workspaces/types';
import { workspaceHref } from '@/lib/workspaces/view';

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export interface TemporaryBannerState {
  isTemporary: boolean;
  onSaveTemporary?: () => void;
}

export interface WorkspaceGlanceMetrics {
  mattersCount: number;
  recentMattersThisMonth: number;
  documentsCount: number;
  upcomingHearingsCount: number;
  nextHearingDate: string | null;
  loading: boolean;
}

interface WorkspaceShellContextValue {
  workspaces: WorkspaceSummaryItem[];
  workspacesLoading: boolean;
  workspacesError: string | null;
  reloadWorkspaces: () => void;
  glanceMetrics: WorkspaceGlanceMetrics;
  trackedCasesByWorkspaceId: Record<string, CourtCaseTracked[]>;
  trackedCasesLoading: boolean;
  isSignedIn: boolean;
  activeWorkspaceId: string | null;
  activeMatterTitle: string | null;
  setActiveMatterTitle: (title: string | null) => void;
  temporaryBanner: TemporaryBannerState | null;
  setTemporaryBanner: (state: TemporaryBannerState | null) => void;
  assistantOpen: boolean;
  setAssistantOpen: (open: boolean | ((prev: boolean) => boolean)) => void;
  upgradeOpen: boolean;
  setUpgradeOpen: (open: boolean) => void;
  openNewMatterDialog: (promoteWorkspaceId?: string | null) => void;
  confirmDeleteWorkspace: (target: DeleteTarget) => void;
  notifyDeleted: (workspaceId: string) => void;
  triggerNewChat: () => void;
  registerNewChatHandler: (handler: (() => void) | null) => void;
  registerMatterSavedHandler: (handler: ((workspaceId: string) => void) | null) => void;
  registerDeletedHandler: (handler: ((workspaceId: string) => void) | null) => void;
}

const WorkspaceShellContext = createContext<WorkspaceShellContextValue | null>(null);

export function WorkspaceShellProvider({ children }: { children: ReactNode }) {
  const { isLoaded, isSignedIn } = useAuth();
  const router = useRouter();
  const params = useParams<{ workspaceId?: string }>();
  const client = useApiClient();

  const rawId = typeof params?.workspaceId === 'string' ? params.workspaceId : null;
  const activeWorkspaceId = rawId && UUID_RE.test(rawId) ? rawId : null;

  const listFetcher = useCallback(
    (signal: AbortSignal) => listWorkspaces(client, signal),
    [client],
  );
  const workspaceList = useAsyncResource(isLoaded && isSignedIn ? listFetcher : null);
  const workspaces = useMemo(() => workspaceList.data ?? [], [workspaceList.data]);

  const [matterDialog, setMatterDialog] = useState<{ promoteId: string | null } | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<DeleteTarget | null>(null);
  const [activeMatterTitle, setActiveMatterTitle] = useState<string | null>(null);
  const [temporaryBanner, setTemporaryBanner] = useState<TemporaryBannerState | null>(null);
  const [assistantOpen, setAssistantOpen] = useState(false);
  const [upgradeOpen, setUpgradeOpen] = useState(false);

  // Aggregate real document & upcoming hearing metrics from user's Case Project matters.
  const caseMatters = useMemo(
    () => workspaces.filter((ws) => ws.mode === 'CASE_PROJECT'),
    [workspaces],
  );
  const matterIdsKey = useMemo(
    () =>
      caseMatters
        .slice(0, 10)
        .map((m) => m.workspaceId)
        .join(','),
    [caseMatters],
  );

  const [dashboardStats, setDashboardStats] = useState<{
    key: string;
    documentsCount: number;
    upcomingHearingsCount: number;
    nextHearingDate: string | null;
    courtCasesByWorkspaceId: Record<string, CourtCaseTracked[]>;
  } | null>(null);

  useEffect(() => {
    if (!isLoaded || !isSignedIn || !matterIdsKey) return;
    const ids = matterIdsKey.split(',').filter(Boolean);
    const controller = new AbortController();

    void Promise.allSettled(
      ids.map((id) => getMatterDashboard(client, id, controller.signal)),
    ).then((results) => {
      if (controller.signal.aborted) return;

      let docs = 0;
      let hearings = 0;
      let earliestTime = Number.POSITIVE_INFINITY;
      let earliestDate: string | null = null;
      const courtCasesByWorkspaceId: Record<string, CourtCaseTracked[]> = {};
      const startOfToday = new Date();
      startOfToday.setHours(0, 0, 0, 0);

      for (const res of results) {
        if (res.status !== 'fulfilled') continue;
        const dash = res.value;
        courtCasesByWorkspaceId[dash.workspaceId] = dash.courtCasesTracked ?? [];
        docs += dash.statsSubtitle?.filesCount ?? dash.files.length;
        for (const courtCase of dash.courtCasesTracked) {
          if (!courtCase.nextHearingDate) continue;
          const parsed = new Date(courtCase.nextHearingDate);
          if (Number.isNaN(parsed.getTime())) continue;
          if (parsed.getTime() >= startOfToday.getTime()) {
            hearings += 1;
            if (parsed.getTime() < earliestTime) {
              earliestTime = parsed.getTime();
              earliestDate = courtCase.nextHearingDate;
            }
          }
        }
      }

      setDashboardStats({
        key: matterIdsKey,
        documentsCount: docs,
        upcomingHearingsCount: hearings,
        nextHearingDate: earliestDate,
        courtCasesByWorkspaceId,
      });
    });

    return () => controller.abort();
  }, [client, isLoaded, isSignedIn, matterIdsKey]);

  const syncedDashboardStats = Boolean(matterIdsKey) && dashboardStats?.key === matterIdsKey;
  const trackedCasesByWorkspaceId = useMemo(
    () => (syncedDashboardStats ? (dashboardStats?.courtCasesByWorkspaceId ?? {}) : {}),
    [dashboardStats, syncedDashboardStats],
  );
  const trackedCasesLoading =
    Boolean(isLoaded && isSignedIn) &&
    (workspaceList.loading || (Boolean(matterIdsKey) && !syncedDashboardStats));

  const glanceMetrics = useMemo<WorkspaceGlanceMetrics>(() => {
    const now = new Date();
    const recentMattersThisMonth = caseMatters.filter((m) => {
      if (!m.updatedAt) return false;
      const d = new Date(m.updatedAt);
      return d.getFullYear() === now.getFullYear() && d.getMonth() === now.getMonth();
    }).length;

    const synced = Boolean(matterIdsKey) && dashboardStats?.key === matterIdsKey;
    return {
      mattersCount: caseMatters.length,
      recentMattersThisMonth,
      documentsCount: synced ? (dashboardStats?.documentsCount ?? 0) : 0,
      upcomingHearingsCount: synced ? (dashboardStats?.upcomingHearingsCount ?? 0) : 0,
      nextHearingDate: synced ? (dashboardStats?.nextHearingDate ?? null) : null,
      loading:
        Boolean(isLoaded && isSignedIn) &&
        (workspaceList.loading || (Boolean(matterIdsKey) && !synced)),
    };
  }, [caseMatters, dashboardStats, isLoaded, isSignedIn, matterIdsKey, workspaceList.loading]);

  const newChatHandlerRef = useRef<(() => void) | null>(null);
  const matterSavedHandlerRef = useRef<((workspaceId: string) => void) | null>(null);
  const deletedHandlerRef = useRef<((workspaceId: string) => void) | null>(null);

  const openNewMatterDialog = useCallback((promoteWorkspaceId: string | null = null) => {
    setMatterDialog({ promoteId: promoteWorkspaceId });
  }, []);

  const confirmDeleteWorkspace = useCallback((target: DeleteTarget) => {
    setDeleteTarget(target);
  }, []);

  const triggerNewChat = useCallback(() => {
    if (newChatHandlerRef.current) {
      newChatHandlerRef.current();
    } else {
      router.push('/workspaces?tab=home');
    }
  }, [router]);

  const registerNewChatHandler = useCallback((handler: (() => void) | null) => {
    newChatHandlerRef.current = handler;
  }, []);

  const registerMatterSavedHandler = useCallback(
    (handler: ((workspaceId: string) => void) | null) => {
      matterSavedHandlerRef.current = handler;
    },
    [],
  );

  const registerDeletedHandler = useCallback((handler: ((workspaceId: string) => void) | null) => {
    deletedHandlerRef.current = handler;
  }, []);

  const notifyDeleted = useCallback((workspaceId: string) => {
    deletedHandlerRef.current?.(workspaceId);
  }, []);

  const value = useMemo<WorkspaceShellContextValue>(
    () => ({
      workspaces,
      workspacesLoading: Boolean(isLoaded && isSignedIn && workspaceList.loading),
      workspacesError: isLoaded && isSignedIn ? workspaceList.error : null,
      reloadWorkspaces: workspaceList.reload,
      glanceMetrics,
      trackedCasesByWorkspaceId,
      trackedCasesLoading,
      isSignedIn: Boolean(isLoaded && isSignedIn),
      activeWorkspaceId,
      activeMatterTitle,
      setActiveMatterTitle,
      temporaryBanner,
      setTemporaryBanner,
      assistantOpen,
      setAssistantOpen,
      upgradeOpen,
      setUpgradeOpen,
      openNewMatterDialog,
      confirmDeleteWorkspace,
      notifyDeleted,
      triggerNewChat,
      registerNewChatHandler,
      registerMatterSavedHandler,
      registerDeletedHandler,
    }),
    [
      workspaces,
      isLoaded,
      isSignedIn,
      workspaceList.loading,
      workspaceList.error,
      workspaceList.reload,
      glanceMetrics,
      trackedCasesByWorkspaceId,
      trackedCasesLoading,
      activeWorkspaceId,
      activeMatterTitle,
      temporaryBanner,
      assistantOpen,
      upgradeOpen,
      openNewMatterDialog,
      confirmDeleteWorkspace,
      notifyDeleted,
      triggerNewChat,
      registerNewChatHandler,
      registerMatterSavedHandler,
      registerDeletedHandler,
    ],
  );

  return (
    <WorkspaceShellContext value={value}>
      {children}
      {isSignedIn && (
        <>
          <MatterFormDialog
            open={matterDialog !== null}
            promoteWorkspaceId={matterDialog?.promoteId}
            onClose={() => setMatterDialog(null)}
            onSaved={(id) => {
              setMatterDialog(null);
              workspaceList.reload();
              if (matterSavedHandlerRef.current) {
                matterSavedHandlerRef.current(id);
              } else {
                router.push(workspaceHref(id, 'matter'));
              }
            }}
          />
          <ConfirmDeleteDialog target={deleteTarget} onClose={() => setDeleteTarget(null)} />
        </>
      )}
    </WorkspaceShellContext>
  );
}

export function useWorkspaceShell(): WorkspaceShellContextValue {
  const ctx = use(WorkspaceShellContext);
  if (!ctx) throw new Error('useWorkspaceShell must be used within WorkspaceShellProvider');
  return ctx;
}
