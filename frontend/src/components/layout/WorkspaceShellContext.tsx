'use client';

import { useAuth } from '@clerk/nextjs';
import { useParams, useRouter } from 'next/navigation';
import { createContext, use, useCallback, useMemo, useRef, useState, type ReactNode } from 'react';
import { ConfirmDeleteDialog, type DeleteTarget } from '@/components/workspace/ConfirmDeleteDialog';
import { MatterFormDialog } from '@/components/workspace/MatterFormDialog';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useApiClient } from '@/lib/api';
import { listWorkspaces } from '@/lib/workspaces/api';
import type { WorkspaceSummaryItem } from '@/lib/workspaces/types';
import { workspaceHref } from '@/lib/workspaces/view';

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export interface TemporaryBannerState {
  isTemporary: boolean;
  onSaveTemporary?: () => void;
}

interface WorkspaceShellContextValue {
  workspaces: WorkspaceSummaryItem[];
  workspacesLoading: boolean;
  workspacesError: string | null;
  reloadWorkspaces: () => void;
  isSignedIn: boolean;
  activeWorkspaceId: string | null;
  activeMatterTitle: string | null;
  setActiveMatterTitle: (title: string | null) => void;
  temporaryBanner: TemporaryBannerState | null;
  setTemporaryBanner: (state: TemporaryBannerState | null) => void;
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
      isSignedIn: Boolean(isLoaded && isSignedIn),
      activeWorkspaceId,
      activeMatterTitle,
      setActiveMatterTitle,
      temporaryBanner,
      setTemporaryBanner,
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
      activeWorkspaceId,
      activeMatterTitle,
      temporaryBanner,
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
  if (!ctx) throw new Error('useWorkspaceShell must be used inside <WorkspaceShellProvider>.');
  return ctx;
}
