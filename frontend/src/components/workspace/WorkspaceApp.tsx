'use client';

import { Briefcase, Plus } from 'lucide-react';
import { useParams, useRouter, useSearchParams } from 'next/navigation';
import { useCallback, useEffect, useMemo, useRef, useState, type ChangeEvent } from 'react';
import { useToast } from '@/components/ui/Toast';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { getErrorMessage, isAbortError, useApiClient } from '@/lib/api';
import {
  deleteWorkspace,
  getWorkspace,
  listWorkspaces,
  submitWorkspacePrompt,
  uploadDocument,
} from '@/lib/workspaces/api';
import {
  mergeHistory,
  messagesFromHistory,
  newMessageId,
  type ChatMessage,
} from '@/lib/workspaces/chat';
import type {
  MatterArgumentSheetSummary,
  NextStepSuggestionCard,
  PromptExecutionMode,
  WorkspaceDetail,
} from '@/lib/workspaces/types';
import { PDF_ACCEPT, validatePdfUpload } from '@/lib/workspaces/upload';
import {
  formatDateDmy,
  parseWorkspaceView,
  promptModeLabel,
  workspaceHref,
  type TaskCard,
  type WorkspaceView,
} from '@/lib/workspaces/view';
import { ChatStudio } from './ChatStudio';
import { ConfirmDeleteDialog, type DeleteTarget } from './ConfirmDeleteDialog';
import { MatterDashboard } from './MatterDashboard';
import { ArgumentsStudio } from './arguments/ArgumentsStudio';
import { DocumentReviewStudio } from './documents/DocumentReviewStudio';
import { DraftingStudio } from './drafting/DraftingStudio';
import { DocumentsStudio } from './documents/DocumentsStudio';
import { MatterFormDialog } from './MatterFormDialog';
import type { PromptState } from './PromptState';
import { WorkspaceLoading } from './WorkspaceLoading';
import { WorkspaceHeader } from './WorkspaceHeader';
import { WorkspaceHome } from './WorkspaceHome';
import { WorkspaceSidebar, type SidebarChatItem } from './WorkspaceSidebar';
import '@/styles/WorkspacePage.css';
import '@/styles/WorkspaceAdditions.css';

/** In-memory chat key for a conversation that has no workspace yet. */
const NEW_CHAT_KEY = '__new__';
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * The signed-in workspace. Mounted once in `app/workspaces/layout.tsx`, so its
 * state (including the in-memory chat) survives navigation between
 * `/workspaces` and `/workspaces/[id]`.
 */
export function WorkspaceApp() {
  const router = useRouter();
  const params = useParams<{ workspaceId?: string }>();
  const searchParams = useSearchParams();
  const client = useApiClient();
  const showToast = useToast();

  const rawId = typeof params.workspaceId === 'string' ? params.workspaceId : null;
  const workspaceId = rawId && UUID_RE.test(rawId) ? rawId : null;
  const invalidWorkspaceId = rawId !== null && workspaceId === null;
  const view = parseWorkspaceView(searchParams.get('tab'));

  const go = useCallback(
    (
      targetView: WorkspaceView,
      targetWorkspaceId: string | null = workspaceId,
      extra?: Record<string, string>,
    ) => router.push(workspaceHref(targetWorkspaceId, targetView, extra)),
    [router, workspaceId],
  );

  // ─── Data ──────────────────────────────────────────────────────────────

  const listFetcher = useCallback(
    (signal: AbortSignal) => listWorkspaces(client, signal),
    [client],
  );
  const workspaceList = useAsyncResource(listFetcher);
  const workspaces = useMemo(() => workspaceList.data ?? [], [workspaceList.data]);

  const detailFetcher = useCallback(
    (signal: AbortSignal) => getWorkspace(client, workspaceId as string, signal),
    [client, workspaceId],
  );
  const detail = useAsyncResource(workspaceId ? detailFetcher : null);
  const workspace = detail.data?.workspace ?? null;

  // ─── Chat (memory only) ────────────────────────────────────────────────

  const [messagesByKey, setMessagesByKey] = useState<Record<string, ChatMessage[]>>({});
  const chatKey = workspaceId ?? NEW_CHAT_KEY;
  const messages = messagesByKey[chatKey] ?? [];

  // Merge server chat history in whenever a workspace's detail (re)loads.
  const [hydratedDetail, setHydratedDetail] = useState<WorkspaceDetail | null>(null);
  if (detail.data && detail.data !== hydratedDetail && workspaceId) {
    setHydratedDetail(detail.data);
    const server = messagesFromHistory(detail.data.workspace.chatHistory);
    setMessagesByKey((prev) => ({
      ...prev,
      [workspaceId]: mergeHistory(server, prev[workspaceId]),
    }));
  }

  const appendMessage = useCallback((key: string, message: ChatMessage) => {
    setMessagesByKey((prev) => ({ ...prev, [key]: [...(prev[key] ?? []), message] }));
  }, []);

  // ─── Prompt ────────────────────────────────────────────────────────────

  const [input, setInput] = useState('');
  const [mode, setMode] = useState<PromptExecutionMode>('AUTO');
  const [temporary, setTemporary] = useState(false);
  const [isSending, setIsSending] = useState(false);
  const requestRef = useRef<AbortController | null>(null);

  useEffect(() => () => requestRef.current?.abort(), []);

  const sendPrompt = useCallback(
    async (text: string, sendMode: PromptExecutionMode) => {
      const promptText = text.trim();
      if (!promptText || requestRef.current) return;

      const sourceKey = workspaceId ?? NEW_CHAT_KEY;
      appendMessage(sourceKey, {
        id: newMessageId('user'),
        role: 'user',
        text: promptText,
        timestamp: new Date().toISOString(),
      });
      setInput('');
      if (view !== 'chat') go('chat');

      const controller = new AbortController();
      requestRef.current = controller;
      setIsSending(true);

      try {
        const response = await submitWorkspacePrompt(
          client,
          workspaceId,
          { promptText, executionMode: sendMode, responseLanguage: 'English', temporary },
          controller.signal,
        );
        const targetId = response.workspaceId ?? workspaceId;
        const targetKey = targetId ?? NEW_CHAT_KEY;

        // A new workspace was created: carry the conversation over to it.
        if (targetKey !== sourceKey) {
          setMessagesByKey((prev) => {
            const { [sourceKey]: moved = [], ...rest } = prev;
            return { ...rest, [targetKey]: [...(rest[targetKey] ?? []), ...moved] };
          });
        }

        const artifact = response.createdArtifact;
        if (artifact?.artifactType === 'ARGUMENT_SHEET' && targetId) {
          appendMessage(targetKey, {
            id: newMessageId('assistant'),
            role: 'assistant',
            title: 'Arguments',
            text: `Created **${artifact.title || 'Courtroom Argument Sheet'}** (v${artifact.version}). Opening the Arguments Studio…`,
            timestamp: new Date().toISOString(),
          });
          workspaceList.reload();
          go('free-arguments', targetId, { sheetId: artifact.artifactId });
          return;
        }

        appendMessage(targetKey, {
          id: newMessageId('assistant'),
          role: 'assistant',
          title: promptModeLabel(sendMode) === 'Auto' ? 'Response' : promptModeLabel(sendMode),
          text: response.answerMarkdown || 'The request was processed, but no answer was returned.',
          timestamp: new Date().toISOString(),
          nextCards: response.whatIsNextCards,
          citations: response.citations,
        });

        if (targetId && targetId !== workspaceId) {
          workspaceList.reload();
          router.replace(workspaceHref(targetId, 'chat'));
        } else if (targetId) {
          workspaceList.reload();
        }
      } catch (error) {
        if (controller.signal.aborted || isAbortError(error)) return;
        appendMessage(sourceKey, {
          id: newMessageId('error'),
          role: 'assistant',
          title: 'Notice',
          isError: true,
          text: `**Unable to process your request.** ${getErrorMessage(error)}`,
          timestamp: new Date().toISOString(),
        });
      } finally {
        if (requestRef.current === controller) {
          requestRef.current = null;
          setIsSending(false);
        }
      }
    },
    [appendMessage, client, go, router, temporary, view, workspaceId, workspaceList],
  );

  // ─── Uploads from the prompt bar ───────────────────────────────────────

  const fileInputRef = useRef<HTMLInputElement>(null);
  const [isUploading, setIsUploading] = useState(false);

  const handleAttach = async (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file || !workspaceId) return;
    const validationError = validatePdfUpload(file);
    if (validationError) {
      showToast(validationError);
      return;
    }
    setIsUploading(true);
    try {
      await uploadDocument(client, workspaceId, file);
      showToast(`Attached ${file.name} to this matter`);
      detail.reload();
    } catch (error) {
      showToast(`Upload failed: ${getErrorMessage(error)}`);
    } finally {
      setIsUploading(false);
    }
  };

  // ─── Dialogs & layout state ────────────────────────────────────────────

  const [matterDialog, setMatterDialog] = useState<{ promoteId: string | null } | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<DeleteTarget | null>(null);
  const [sidebarCollapsed, setSidebarCollapsed] = useState(false);
  const [chatSearch, setChatSearch] = useState('');

  const startNewTask = () => {
    requestRef.current?.abort();
    setMessagesByKey((prev) => ({ ...prev, [NEW_CHAT_KEY]: [] }));
    setInput('');
    setMode('AUTO');
    go('home', null);
  };

  const confirmDeleteWorkspace = (id: string, title: string) =>
    setDeleteTarget({
      title,
      heading: 'Delete Consultation?',
      warning:
        'This will permanently delete this conversation and all associated documents, briefs and notes. This cannot be undone.',
      onConfirm: async () => {
        await deleteWorkspace(client, id);
        setMessagesByKey((prev) => {
          const next = { ...prev };
          delete next[id];
          return next;
        });
        workspaceList.reload();
        showToast(`Deleted “${title}”`);
        if (id === workspaceId) go('home', null);
      },
    });

  const handleTask = (task: TaskCard) => {
    if (task.action.kind === 'prompt') {
      setMode(task.action.mode);
      setInput(task.action.initialPrompt);
      go('chat');
    } else {
      go(task.action.view);
    }
  };

  const handleCardAction = (card: NextStepSuggestionCard) => {
    if (card.actionType === 'INITIALIZE_TEMPLATE_DRAFT') {
      go('drafting', workspaceId, card.templateId ? { templateId: card.templateId } : undefined);
    } else if (card.actionType === 'OPEN_ARGUMENT_SHEET') {
      go('free-arguments', workspaceId, { generate: '1' });
    } else if (card.actionType === 'RUN_FOLLOWUP_PROMPT' && card.followupPrompt) {
      setMode('RESEARCH');
      void sendPrompt(card.followupPrompt, 'RESEARCH');
    }
  };

  const openArguments = (sheet: MatterArgumentSheetSummary | null) =>
    go('free-arguments', workspaceId, sheet ? { sheetId: sheet.sheetId } : undefined);

  // ─── Derived ───────────────────────────────────────────────────────────

  const sidebarItems: SidebarChatItem[] = workspaces.map((ws) => ({
    id: ws.workspaceId,
    title: ws.title || 'Untitled Matter',
    subtitle: [ws.clientName, formatDateDmy(ws.updatedAt)].filter(Boolean).join(' · '),
    active: ws.workspaceId === workspaceId && view === 'chat',
    hasArgumentSheet: Boolean(ws.hasArgumentSheet),
    onOpen: () => go('chat', ws.workspaceId),
    onDelete: () => confirmDeleteWorkspace(ws.workspaceId, ws.title || 'Untitled Matter'),
  }));

  const selectedTitle =
    workspace?.title ?? workspaces.find((w) => w.workspaceId === workspaceId)?.title ?? null;

  const prompt: PromptState = {
    input,
    setInput,
    mode,
    setMode,
    temporary,
    toggleTemporary: () => setTemporary((value) => !value),
    isSending,
    send: () => void sendPrompt(input, mode),
    workspaces,
    selectedWorkspaceId: workspaceId,
    selectedWorkspaceTitle: selectedTitle,
    selectWorkspace: (id) => go(view === 'home' ? 'matter' : view, id),
    createMatter: () => setMatterDialog({ promoteId: null }),
    attachFile: workspaceId ? () => fileInputRef.current?.click() : null,
    isUploading,
  };

  const isTemporaryWorkspace = Boolean(workspace?.temporary) || temporary;

  // ─── Render ────────────────────────────────────────────────────────────

  const renderMain = () => {
    if (invalidWorkspaceId) {
      return (
        <WorkspaceEmptyState
          title="Workspace not found"
          text="This link does not point to a valid workspace."
          actionLabel="Back to workspace home"
          onAction={() => go('home', null)}
        />
      );
    }

    switch (view) {
      case 'home':
        return <WorkspaceHome prompt={prompt} onTask={handleTask} />;
      case 'chat':
        return (
          <ChatStudio
            messages={messages}
            loadingHistory={detail.loading}
            workspaceTitle={selectedTitle}
            prompt={prompt}
            onCardAction={handleCardAction}
          />
        );
      case 'matter':
        if (!workspaceId) {
          return (
            <WorkspaceEmptyState
              title="Select or create a matter"
              text="Matters keep the chats, files, drafts and authorities for one case together."
              actionLabel="Create new matter"
              onAction={() => setMatterDialog({ promoteId: null })}
              matters={workspaces.map((ws) => ({
                id: ws.workspaceId,
                title: ws.title || 'Untitled Matter',
                onOpen: () => go('matter', ws.workspaceId),
              }))}
            />
          );
        }
        if (detail.error) {
          return (
            <WorkspaceEmptyState
              title="This matter could not be loaded"
              text={detail.error}
              actionLabel="Try again"
              onAction={detail.reload}
            />
          );
        }
        if (!workspace) {
          return <WorkspaceLoading />;
        }
        return (
          <div className="canvas-scroll-wrapper">
            <MatterDashboard
              key={workspace.workspaceId}
              workspace={workspace}
              onStartChat={() => go('chat')}
              onOpenChat={(id) => go('chat', id)}
              onOpenDocument={(documentId) => go('review', workspaceId, { documentId })}
              onOpenArguments={openArguments}
              onWorkspaceChanged={() => {
                detail.reload();
                workspaceList.reload();
              }}
            />
          </div>
        );
      case 'drafting': {
        if (!workspaceId) {
          return (
            <WorkspaceEmptyState
              title="Choose a matter to draft in"
              text="Drafts use the facts of a matter. Select one or create a new matter to start drafting."
              actionLabel="Create new matter"
              onAction={() => setMatterDialog({ promoteId: null })}
              matters={workspaces.map((ws) => ({
                id: ws.workspaceId,
                title: ws.title || 'Untitled Matter',
                onOpen: () => go('drafting', ws.workspaceId),
              }))}
            />
          );
        }
        const draftParam = searchParams.get('draftId');
        const templateParam = searchParams.get('templateId');
        return (
          <div className="canvas-scroll-wrapper">
            <DraftingStudio
              key={workspaceId}
              workspaceId={workspaceId}
              selectedDraftId={draftParam && UUID_RE.test(draftParam) ? draftParam : null}
              onSelectDraft={(draftId) => go('drafting', workspaceId, { draftId })}
              suggestedTemplateId={
                templateParam && /^[\w.-]{1,120}$/.test(templateParam) ? templateParam : null
              }
            />
          </div>
        );
      }
      case 'documents':
        return (
          <div className="canvas-scroll-wrapper">
            <DocumentsStudio
              workspaceId={workspaceId}
              documents={detail.data?.documents ?? []}
              loading={detail.loading}
              onUploaded={(targetId, document) => {
                workspaceList.reload();
                if (targetId === workspaceId) detail.reload();
                go('review', targetId, { documentId: document.documentId });
              }}
              onOpenReview={(documentId) => go('review', workspaceId, { documentId })}
            />
          </div>
        );
      case 'review': {
        const documentId = searchParams.get('documentId');
        if (!workspaceId || !documentId || !UUID_RE.test(documentId)) {
          return (
            <WorkspaceEmptyState
              title="Choose a document to review"
              text="Upload a PDF or pick one from your documents to review it with Refirm."
              actionLabel="Go to documents"
              onAction={() => go('documents')}
            />
          );
        }
        return (
          <DocumentReviewStudio
            key={documentId}
            workspaceId={workspaceId}
            documentId={documentId}
            onBack={() => go('documents')}
          />
        );
      }
      case 'free-arguments': {
        const sheetParam = searchParams.get('sheetId');
        return (
          <div className="studio-canvas-fill">
            <ArgumentsStudio
              workspaceId={workspaceId}
              workspaceTitle={selectedTitle}
              defaultPerspective={workspace?.partyPerspective ?? null}
              sheetId={sheetParam && UUID_RE.test(sheetParam) ? sheetParam : null}
              suggestGenerate={searchParams.get('generate') === '1'}
              onWorkspaceCreated={(id) => {
                workspaceList.reload();
                router.replace(workspaceHref(id, 'free-arguments'));
              }}
              onOpenSheet={(sheetId, targetWorkspaceId) =>
                go(
                  'free-arguments',
                  targetWorkspaceId ?? workspaceId,
                  sheetId ? { sheetId } : undefined,
                )
              }
              onNewSession={() => go('free-arguments', null)}
            />
          </div>
        );
      }
      default: {
        // Every view is handled above; this keeps the switch exhaustive.
        const unreachable: never = view;
        return unreachable;
      }
    }
  };

  return (
    <div className="lawgic-app-container">
      <input ref={fileInputRef} type="file" accept={PDF_ACCEPT} hidden onChange={handleAttach} />

      <WorkspaceHeader
        isTemporary={isTemporaryWorkspace}
        onSaveTemporary={
          workspace?.temporary
            ? () => setMatterDialog({ promoteId: workspace.workspaceId })
            : undefined
        }
      />

      <div className="lawgic-layout-body">
        <WorkspaceSidebar
          collapsed={sidebarCollapsed}
          onCollapsedChange={setSidebarCollapsed}
          activeView={view}
          onNavigate={(target) => go(target)}
          onNewTask={startNewTask}
          items={sidebarItems}
          loading={workspaceList.loading}
          searchQuery={chatSearch}
          onSearchChange={setChatSearch}
        />
        <div className="lawgic-main-canvas">{renderMain()}</div>
      </div>

      <MatterFormDialog
        open={matterDialog !== null}
        promoteWorkspaceId={matterDialog?.promoteId}
        onClose={() => setMatterDialog(null)}
        onSaved={(id) => {
          setMatterDialog(null);
          setTemporary(false);
          workspaceList.reload();
          if (id === workspaceId) detail.reload();
          go('matter', id);
        }}
      />
      <ConfirmDeleteDialog target={deleteTarget} onClose={() => setDeleteTarget(null)} />
    </div>
  );
}

function WorkspaceEmptyState({
  title,
  text,
  actionLabel,
  onAction,
  matters,
}: {
  title: string;
  text: string;
  actionLabel: string;
  onAction: () => void;
  matters?: Array<{ id: string; title: string; onOpen: () => void }>;
}) {
  return (
    <div className="canvas-scroll-wrapper">
      <div className="workspace-empty-state">
        <div className="workspace-empty-icon" aria-hidden="true">
          <Briefcase size={22} />
        </div>
        <h1 className="workspace-empty-title">{title}</h1>
        <p className="workspace-empty-text">{text}</p>
        <button type="button" className="btn-save-clean" onClick={onAction}>
          <Plus size={14} aria-hidden="true" /> {actionLabel}
        </button>
        {matters && matters.length > 0 && (
          <ul className="workspace-empty-list">
            {matters.map((matter) => (
              <li key={matter.id}>
                <button type="button" className="case-list-item-row" onClick={matter.onOpen}>
                  <div className="item-primary-text">{matter.title}</div>
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </div>
  );
}
