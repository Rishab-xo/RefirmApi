'use client';

import { ArrowRight, FileText, Plus, RotateCcw } from 'lucide-react';
import { useParams, useRouter, useSearchParams } from 'next/navigation';
import {
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ChangeEvent,
  type ReactNode,
} from 'react';
import { useWorkspaceShell } from '@/components/layout/WorkspaceShellContext';
import { Button } from '@/components/ui/Button';
import { MatterDossierIcon } from '@/components/ui/RefirmIcons';
import { StateView } from '@/components/ui/StateView';
import { useToast } from '@/components/ui/Toast';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { getErrorMessage, isAbortError, useApiClient } from '@/lib/api';
import { getWorkspace, submitWorkspacePrompt, uploadDocument } from '@/lib/workspaces/api';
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
  formatDateShort,
  parseWorkspaceView,
  promptModeLabel,
  workspaceHref,
  type TaskCard,
  type WorkspaceView,
} from '@/lib/workspaces/view';
import { CaseTrackingDashboard } from './CaseTrackingDashboard';
import { ChatStudio } from './ChatStudio';
import { MatterDashboard } from './MatterDashboard';
import type { PromptState } from './PromptState';
import { WorkspaceHome } from './WorkspaceHome';
import { WorkspaceLoading } from './WorkspaceLoading';
import { ArgumentsStudio } from './arguments/ArgumentsStudio';
import { DocumentReviewStudio } from './documents/DocumentReviewStudio';
import { DocumentsStudio } from './documents/DocumentsStudio';
import { DraftingStudio } from './drafting/DraftingStudio';

/** In-memory chat key for a conversation that has no workspace yet. */
const NEW_CHAT_KEY = '__new__';
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * The signed-in workspace content mounted inside the unified <AppShell />.
 * Keeps in-memory chat state intact across workspace navigations.
 */
export function WorkspaceApp() {
  const router = useRouter();
  const params = useParams<{ workspaceId?: string }>();
  const searchParams = useSearchParams();
  const client = useApiClient();
  const showToast = useToast();

  const {
    workspaces,
    workspacesLoading,
    workspacesError,
    reloadWorkspaces,
    trackedCasesByWorkspaceId,
    trackedCasesLoading,
    openNewMatterDialog,
    setActiveMatterTitle,
    setTemporaryBanner,
    registerNewChatHandler,
    registerMatterSavedHandler,
    registerDeletedHandler,
  } = useWorkspaceShell();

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

  // ─── Detail Data ───────────────────────────────────────────────────────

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
  const [documentsStandalone, setDocumentsStandalone] = useState(false);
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
          reloadWorkspaces();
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
          reloadWorkspaces();
          router.replace(workspaceHref(targetId, 'chat'));
        } else if (targetId) {
          reloadWorkspaces();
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
    [appendMessage, client, go, reloadWorkspaces, router, temporary, view, workspaceId],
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

  // ─── Shell Integration ─────────────────────────────────────────────────

  const startNewTask = useCallback(() => {
    requestRef.current?.abort();
    setDocumentsStandalone(false);
    setMessagesByKey((prev) => ({ ...prev, [NEW_CHAT_KEY]: [] }));
    setInput('');
    setMode('AUTO');
    go('home', null);
  }, [go]);

  useEffect(() => {
    registerNewChatHandler(startNewTask);
    return () => registerNewChatHandler(null);
  }, [registerNewChatHandler, startNewTask]);

  useEffect(() => {
    registerMatterSavedHandler((id) => {
      setTemporary(false);
      if (id === workspaceId) detail.reload();
      go('matter', id);
    });
    return () => registerMatterSavedHandler(null);
  }, [detail, go, registerMatterSavedHandler, workspaceId]);

  useEffect(() => {
    registerDeletedHandler((deletedId) => {
      setMessagesByKey((prev) => {
        const next = { ...prev };
        delete next[deletedId];
        return next;
      });
    });
    return () => registerDeletedHandler(null);
  }, [registerDeletedHandler]);

  const selectedTitle =
    workspace?.title ?? workspaces.find((w) => w.workspaceId === workspaceId)?.title ?? null;
  const isTemporaryWorkspace = Boolean(workspace?.temporary) || temporary;
  const promoteWorkspaceId = workspace?.temporary ? workspace.workspaceId : null;

  useEffect(() => {
    setActiveMatterTitle(selectedTitle);
    return () => setActiveMatterTitle(null);
  }, [selectedTitle, setActiveMatterTitle]);

  useEffect(() => {
    setTemporaryBanner(
      isTemporaryWorkspace
        ? {
            isTemporary: true,
            onSaveTemporary: promoteWorkspaceId
              ? () => openNewMatterDialog(promoteWorkspaceId)
              : undefined,
          }
        : null,
    );
    return () => setTemporaryBanner(null);
  }, [isTemporaryWorkspace, openNewMatterDialog, promoteWorkspaceId, setTemporaryBanner]);

  // ─── Actions ───────────────────────────────────────────────────────────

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

  const mattersOnly = useMemo(
    () => workspaces.filter((ws) => ws.mode === 'CASE_PROJECT'),
    [workspaces],
  );

  const prompt: PromptState = {
    input,
    setInput,
    mode,
    setMode,
    temporary,
    toggleTemporary: () => setTemporary((value) => !value),
    isSending,
    send: () => void sendPrompt(input, mode),
    submitText: (text, overrideMode) => void sendPrompt(text, overrideMode ?? mode),
    workspaces,
    selectedWorkspaceId: workspaceId,
    selectedWorkspaceTitle: selectedTitle,
    selectWorkspace: (id) => go(view === 'home' ? 'matter' : view, id),
    createMatter: () => openNewMatterDialog(null),
    attachFile: workspaceId ? () => fileInputRef.current?.click() : null,
    isUploading,
  };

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
        return (
          <WorkspaceHome
            prompt={prompt}
            onTask={handleTask}
            onNavigateView={(target) => go(target)}
          />
        );
      case 'chat':
        if (workspaceId && detail.error && !workspace) {
          return (
            <WorkspaceErrorState
              title="This conversation could not be loaded"
              text={detail.error}
              onRetry={detail.reload}
            />
          );
        }
        return (
          <ChatStudio
            messages={messages}
            loadingHistory={detail.loading}
            workspaceTitle={selectedTitle}
            prompt={prompt}
            onCardAction={handleCardAction}
          />
        );
      case 'case-tracking': {
        if (workspacesError && workspaces.length === 0) {
          return (
            <WorkspaceErrorState
              title="Matters could not be loaded"
              text={workspacesError}
              onRetry={reloadWorkspaces}
            />
          );
        }
        if (workspacesLoading && workspaces.length === 0) {
          return <WorkspaceLoading />;
        }
        return (
          <CaseTrackingDashboard
            matters={mattersOnly}
            selectedWorkspaceId={workspaceId}
            trackedCasesByWorkspaceId={trackedCasesByWorkspaceId}
            loadingCases={trackedCasesLoading}
            onShowAllMatters={() => go('case-tracking', null)}
            onOpenMatterOverview={(id) => go('matter', id)}
            onCreateMatter={() => openNewMatterDialog(null)}
          />
        );
      }
      case 'matter': {
        if (!workspaceId) {
          if (workspacesError && workspaces.length === 0) {
            return (
              <WorkspaceErrorState
                title="Matters could not be loaded"
                text={workspacesError}
                onRetry={reloadWorkspaces}
              />
            );
          }
          if (workspacesLoading && workspaces.length === 0) {
            return <WorkspaceLoading />;
          }
          return (
            <div className="h-full flex-1 overflow-y-auto">
              <div className="w-full px-4 pt-4 pb-10 sm:px-6 lg:px-8 xl:px-10">
                <div className="mb-6 flex flex-wrap items-center justify-between gap-4">
                  <div className="min-w-0">
                    <h1 className="font-display text-2xl font-semibold tracking-tight text-[#111110] sm:text-[28px]">
                      Matters
                    </h1>
                    <p className="mt-1 text-sm text-[#3A3A3A]/75">
                      Matters keep the chats, files, drafts and authorities for one case together.
                    </p>
                  </div>

                  <button
                    type="button"
                    onClick={() => openNewMatterDialog(null)}
                    className="inline-flex shrink-0 cursor-pointer items-center gap-1.5 rounded-full bg-[#111110] px-4 py-2 text-[13.5px] font-medium text-white shadow-sm transition-colors hover:bg-[#232323]"
                  >
                    <Plus size={15} aria-hidden="true" />
                    <span>New matter</span>
                  </button>
                </div>

                {mattersOnly.length === 0 ? (
                  <div className="rounded-2xl border border-white/85 bg-white/75 p-2 shadow-[0_10px_30px_rgba(150,52,23,0.05)] backdrop-blur-md">
                    <StateView
                      kind="empty"
                      accentIcon
                      icon={<MatterDossierIcon size={24} aria-hidden="true" />}
                      title="No matters yet"
                      text="Create a matter to keep its chats, files, drafts and authorities in one place."
                      action={
                        <button
                          type="button"
                          onClick={() => openNewMatterDialog(null)}
                          className="inline-flex cursor-pointer items-center gap-1.5 rounded-full bg-[#111110] px-4 py-2 text-[13.5px] font-medium text-white shadow-sm transition-colors hover:bg-[#232323]"
                        >
                          <Plus size={15} aria-hidden="true" />
                          <span>New matter</span>
                        </button>
                      }
                    />
                  </div>
                ) : (
                  <div className="grid grid-cols-1 gap-3 md:grid-cols-2 xl:grid-cols-3">
                    {mattersOnly.map((ws) => (
                      <button
                        key={ws.workspaceId}
                        type="button"
                        onClick={() => go(view, ws.workspaceId)}
                        className="group flex cursor-pointer items-center justify-between gap-3 rounded-2xl border border-white/85 bg-white/75 p-4 text-left shadow-[0_8px_24px_rgba(150,52,23,0.05)] backdrop-blur-md transition-all hover:-translate-y-0.5 hover:border-[#963417]/25 hover:bg-white/90"
                      >
                        <div className="flex min-w-0 items-center gap-3">
                          <span className="inline-flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-[#FBE4D6]/85 text-[#963417]">
                            <MatterDossierIcon size={18} aria-hidden="true" />
                          </span>
                          <div className="min-w-0">
                            <div className="truncate text-sm font-semibold text-[#111110]">
                              {ws.title || 'Untitled Matter'}
                            </div>
                            <div className="mt-0.5 flex flex-wrap items-center gap-x-2 text-xs text-[#3A3A3A]/70">
                              {ws.primaryDomain && <span>{ws.primaryDomain}</span>}
                              {ws.updatedAt && <span>Updated {formatDateShort(ws.updatedAt)}</span>}
                            </div>
                          </div>
                        </div>
                        <ArrowRight
                          size={15}
                          className="shrink-0 text-[#3A3A3A]/45 transition-transform group-hover:translate-x-0.5 group-hover:text-[#963417]"
                          aria-hidden="true"
                        />
                      </button>
                    ))}
                  </div>
                )}
              </div>
            </div>
          );
        }
        if (detail.error) {
          return (
            <WorkspaceErrorState
              title="This matter could not be loaded"
              text={detail.error}
              onRetry={detail.reload}
            />
          );
        }
        if (!workspace) {
          return <WorkspaceLoading />;
        }
        return (
          <div className="h-full flex-1 overflow-y-auto">
            <MatterDashboard
              key={workspace.workspaceId}
              workspace={workspace}
              onStartChat={() => go('chat')}
              onOpenChat={(id) => go('chat', id)}
              onOpenDocument={(documentId) => go('review', workspaceId, { documentId })}
              onOpenArguments={openArguments}
              onWorkspaceChanged={() => {
                detail.reload();
                reloadWorkspaces();
              }}
            />
          </div>
        );
      }
      case 'drafting': {
        const draftParam = searchParams.get('draftId');
        const blankParam = searchParams.get('blankId');
        const templateParam = searchParams.get('templateId');
        return (
          <div className="flex min-h-0 w-full flex-1 flex-col overflow-hidden">
            <DraftingStudio
              key={workspaceId ?? 'standalone'}
              workspaceId={workspaceId}
              matterContext={
                detail.data
                  ? {
                      workspaceId: detail.data.workspace.workspaceId,
                      title: detail.data.workspace.title,
                      clientName: detail.data.workspace.clientName,
                      domain: detail.data.workspace.primaryDomain,
                      extractedFacts: detail.data.workspace.factLedger?.extractedFacts,
                      documents: detail.data.documents,
                    }
                  : undefined
              }
              matters={workspaces.map((ws) => ({
                workspaceId: ws.workspaceId,
                title: ws.title || 'Untitled Matter',
              }))}
              onCreateMatter={() => openNewMatterDialog(null)}
              selectedDraftId={
                workspaceId && draftParam && UUID_RE.test(draftParam) ? draftParam : null
              }
              selectedBlankId={
                blankParam && /^blank-[\w-]{1,80}$/.test(blankParam) ? blankParam : null
              }
              onSelectDraft={(draftId, targetWorkspaceId) =>
                go('drafting', targetWorkspaceId ?? workspaceId, { draftId })
              }
              onSelectBlank={(blankId) => go('drafting', workspaceId, { blankId })}
              onBackToHub={() => go('drafting', workspaceId)}
              suggestedTemplateId={
                templateParam && /^[\w.-]{1,120}$/.test(templateParam) ? templateParam : null
              }
            />
          </div>
        );
      }
      case 'documents':
        if (workspaceId && detail.error && !workspace) {
          return (
            <WorkspaceErrorState
              title="Documents could not be loaded"
              text={detail.error}
              onRetry={detail.reload}
            />
          );
        }
        if (!workspaceId && !documentsStandalone) {
          if (workspacesError && workspaces.length === 0) {
            return (
              <WorkspaceErrorState
                title="Matters could not be loaded"
                text={workspacesError}
                onRetry={reloadWorkspaces}
              />
            );
          }
          return (
            <WorkspaceEmptyState
              icon={<FileText size={24} aria-hidden="true" />}
              title="Choose a matter for your documents"
              text="Keep uploaded PDFs and OCR reviews inside a matter, or upload into a quick consultation."
              actionLabel="Create new matter"
              onAction={() => openNewMatterDialog(null)}
              secondaryActionLabel="Start without a matter"
              onSecondaryAction={() => setDocumentsStandalone(true)}
              matters={mattersOnly.map((ws) => ({
                id: ws.workspaceId,
                title: ws.title || 'Untitled Matter',
                onOpen: () => go('documents', ws.workspaceId),
              }))}
            />
          );
        }
        return (
          <div className="h-full flex-1 overflow-y-auto">
            <DocumentsStudio
              workspaceId={workspaceId}
              documents={detail.data?.documents ?? []}
              loading={detail.loading}
              onUploaded={(targetId, document) => {
                setDocumentsStandalone(false);
                reloadWorkspaces();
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
              icon={<FileText size={24} aria-hidden="true" />}
              isNavigation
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
          <div className="relative flex h-full w-full flex-1 flex-col overflow-hidden">
            <ArgumentsStudio
              workspaceId={workspaceId}
              workspaceTitle={selectedTitle}
              defaultPerspective={workspace?.partyPerspective ?? null}
              sheetId={sheetParam && UUID_RE.test(sheetParam) ? sheetParam : null}
              suggestGenerate={searchParams.get('generate') === '1'}
              onWorkspaceCreated={(id) => {
                reloadWorkspaces();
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
    <div className="flex h-full min-h-0 flex-1 flex-col overflow-hidden bg-transparent text-[#111110]">
      <input ref={fileInputRef} type="file" accept={PDF_ACCEPT} hidden onChange={handleAttach} />

      {renderMain()}
    </div>
  );
}

function WorkspaceEmptyState({
  icon,
  isNavigation = false,
  title,
  text,
  actionLabel,
  onAction,
  secondaryActionLabel,
  onSecondaryAction,
  matters,
}: {
  icon?: ReactNode;
  isNavigation?: boolean;
  title: string;
  text: string;
  actionLabel: string;
  onAction: () => void;
  secondaryActionLabel?: string;
  onSecondaryAction?: () => void;
  matters?: Array<{ id: string; title: string; onOpen: () => void }>;
}) {
  return (
    <div className="h-full flex-1 overflow-y-auto">
      <div className="mx-auto max-w-[600px] px-4 py-12 sm:px-6">
        <div className="rounded-2xl border border-white/85 bg-white/75 p-2 shadow-[0_10px_30px_rgba(150,52,23,0.05)] backdrop-blur-md">
          <StateView
            kind="empty"
            accentIcon
            icon={icon ?? <MatterDossierIcon size={24} aria-hidden="true" />}
            title={title}
            text={text}
            action={
              <>
                <Button variant="primary" size="md" onClick={onAction}>
                  {isNavigation ? (
                    <>
                      <span>{actionLabel}</span>
                      <ArrowRight size={14} aria-hidden="true" />
                    </>
                  ) : (
                    <>
                      <Plus size={14} aria-hidden="true" />
                      <span>{actionLabel}</span>
                    </>
                  )}
                </Button>
                {secondaryActionLabel && onSecondaryAction && (
                  <Button variant="secondary" size="md" onClick={onSecondaryAction}>
                    <span>{secondaryActionLabel}</span>
                    <ArrowRight size={14} aria-hidden="true" />
                  </Button>
                )}
              </>
            }
          />
        </div>
        {matters && matters.length > 0 && (
          <ul className="mt-4 flex list-none flex-col divide-y divide-[#E7E7E4]/70 overflow-hidden rounded-2xl border border-white/85 bg-white/75 shadow-[0_10px_30px_rgba(150,52,23,0.05)] backdrop-blur-md">
            {matters.map((matter) => (
              <li key={matter.id}>
                <button
                  type="button"
                  className="list-row w-full text-left text-base font-medium text-[#111110]"
                  onClick={matter.onOpen}
                >
                  <span>{matter.title}</span>
                  <ArrowRight size={14} className="text-[#3A3A3A]/50" aria-hidden="true" />
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </div>
  );
}

function WorkspaceErrorState({
  title,
  text,
  onRetry,
}: {
  title: string;
  text: string;
  onRetry: () => void;
}) {
  return (
    <div className="h-full flex-1 overflow-y-auto">
      <div className="mx-auto max-w-[600px] px-4 py-12 sm:px-6">
        <div className="rounded-2xl border border-[#963417]/25 bg-white/75 p-2 shadow-[0_10px_30px_rgba(150,52,23,0.05)] backdrop-blur-md">
          <StateView
            kind="error"
            title={title}
            text={text}
            action={
              <Button variant="secondary" size="md" onClick={onRetry}>
                <RotateCcw size={14} aria-hidden="true" />
                <span>Try again</span>
              </Button>
            }
          />
        </div>
      </div>
    </div>
  );
}
