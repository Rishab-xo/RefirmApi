'use client';

import {
  AlertTriangle,
  ArrowUp,
  ChevronDown,
  ChevronUp,
  Copy,
  Plus,
  RefreshCw,
  X,
} from 'lucide-react';
import { useCallback, useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { AiProgress } from '@/components/ui/AiProgress';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { DropdownMenu } from '@/components/ui/DropdownMenu';
import { Field, Select, Textarea } from '@/components/ui/Field';
import { AdvocacyIcon } from '@/components/ui/RefirmIcons';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import { StateView } from '@/components/ui/StateView';
import { useToast } from '@/components/ui/Toast';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { getErrorMessage, isAbortError, useApiClient } from '@/lib/api';
import {
  ARGUMENT_DOMAINS,
  appendRebuttal,
  buildArgumentPrompt,
  generateArgumentSheet,
  getArgumentSheet,
  listArgumentSheets,
  type ArgumentDomain,
  type ArgumentSheet,
} from '@/lib/arguments/api';
import { cn } from '@/lib/cn';
import { submitWorkspacePrompt } from '@/lib/workspaces/api';
import { newMessageId, type ChatMessage } from '@/lib/workspaces/chat';
import { PERSPECTIVE_LABELS, type PartyPerspective } from '@/lib/workspaces/types';
import { formatDateShort, formatTime } from '@/lib/workspaces/view';
import { MAX_PROMPT_LENGTH } from '../PromptState';

interface ArgumentsStudioProps {
  /** Matter the session works in; null until the first message creates one. */
  workspaceId: string | null;
  workspaceTitle: string | null;
  defaultPerspective: PartyPerspective | null;
  /** Sheet to show (from `?sheetId=`). */
  sheetId: string | null;
  /** The assistant suggested preparing a sheet (`?generate=1`); shown as a prompt, never automatic. */
  suggestGenerate: boolean;
  onWorkspaceCreated: (workspaceId: string) => void;
  /** `workspaceId` is passed when the sheet belongs to a just-created workspace. */
  onOpenSheet: (sheetId: string | null, workspaceId?: string) => void;
  onNewSession: () => void;
}

/**
 * Courtroom argument preparation. The conversation is saved by the backend in
 * the matter's history and kept in memory here — nothing is written to the browser.
 */
export function ArgumentsStudio({
  workspaceId,
  workspaceTitle,
  defaultPerspective,
  sheetId,
  suggestGenerate,
  onWorkspaceCreated,
  onOpenSheet,
  onNewSession,
}: ArgumentsStudioProps) {
  const client = useApiClient();
  const showToast = useToast();
  const { copy } = useCopyToClipboard();

  const [perspective, setPerspective] = useState<PartyPerspective>(
    defaultPerspective ?? 'CLAIMANT_PETITIONER',
  );
  const [domain, setDomain] = useState<ArgumentDomain>('GENERAL_CIVIL');
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [input, setInput] = useState('');
  const [isThinking, setIsThinking] = useState(false);
  const [isGenerating, setIsGenerating] = useState(false);
  const [localSheet, setLocalSheet] = useState<ArgumentSheet | null>(null);
  const requestRef = useRef<AbortController | null>(null);
  const endRef = useRef<HTMLDivElement>(null);
  const domainId = useId();
  const perspectiveId = useId();

  useEffect(() => () => requestRef.current?.abort(), []);
  useEffect(() => {
    endRef.current?.scrollIntoView({ block: 'end' });
  }, [messages.length, isThinking]);

  // ─── Sheets ─────────────────────────────────────────────────────────────
  const sheetsFetcher = useCallback(
    (signal: AbortSignal) => listArgumentSheets(client, workspaceId as string, signal),
    [client, workspaceId],
  );
  const sheets = useAsyncResource(workspaceId ? sheetsFetcher : null);

  const sheetFetcher = useCallback(
    (signal: AbortSignal) =>
      getArgumentSheet(client, workspaceId as string, sheetId as string, signal),
    [client, workspaceId, sheetId],
  );
  const sheetResource = useAsyncResource(workspaceId && sheetId ? sheetFetcher : null);
  const sheet =
    localSheet && localSheet.sheetId === sheetId ? localSheet : (sheetResource.data ?? null);

  const matterTitle = workspaceTitle || 'Courtroom Arguments Studio';
  const domainLabel = ARGUMENT_DOMAINS.find((d) => d.value === domain)?.label ?? 'General Civil';

  const send = async (event?: FormEvent) => {
    event?.preventDefault();
    const text = input.trim();
    if (!text || requestRef.current) return;

    setInput('');
    setMessages((prev) => [
      ...prev,
      { id: newMessageId('user'), role: 'user', text, timestamp: new Date().toISOString() },
    ]);
    const controller = new AbortController();
    requestRef.current = controller;
    setIsThinking(true);

    try {
      const response = await submitWorkspacePrompt(
        client,
        workspaceId,
        {
          promptText: buildArgumentPrompt(text, {
            domainLabel,
            perspectiveLabel: PERSPECTIVE_LABELS[perspective],
            matterTitle: workspaceTitle || text.slice(0, 60),
          }),
          executionMode: 'ARGUMENTS',
          responseLanguage: 'English',
          partyPerspective: perspective,
          // A standalone session is kept as a temporary consultation until saved as a matter.
          temporary: !workspaceId,
        },
        controller.signal,
      );

      setMessages((prev) => [
        ...prev,
        {
          id: newMessageId('assistant'),
          role: 'assistant',
          title: 'Courtroom Arguments & Bench Grill',
          text: response.answerMarkdown || 'No answer was returned. Please rephrase your question.',
          timestamp: new Date().toISOString(),
        },
      ]);

      const newWorkspaceId =
        response.workspaceId && response.workspaceId !== workspaceId ? response.workspaceId : null;
      if (newWorkspaceId) onWorkspaceCreated(newWorkspaceId);

      const artifact = response.createdArtifact;
      if (artifact?.artifactType === 'ARGUMENT_SHEET') {
        sheets.reload();
        onOpenSheet(artifact.artifactId, response.workspaceId ?? undefined);
      }
    } catch (error) {
      if (controller.signal.aborted || isAbortError(error)) return;
      setMessages((prev) => [
        ...prev,
        {
          id: newMessageId('error'),
          role: 'assistant',
          title: 'Notice',
          isError: true,
          text: `**Unable to process your request.** ${getErrorMessage(error)}`,
          timestamp: new Date().toISOString(),
        },
      ]);
    } finally {
      if (requestRef.current === controller) {
        requestRef.current = null;
        setIsThinking(false);
      }
    }
  };

  const generateSheet = async () => {
    if (!workspaceId) {
      showToast(
        'Ask a question first — the session needs a matter before a sheet can be prepared.',
      );
      return;
    }
    if (isGenerating) return;
    setIsGenerating(true);
    try {
      const created = await generateArgumentSheet(client, workspaceId, {
        partyPerspective: perspective,
        customFocusInstruction: domainLabel,
        title: workspaceTitle ? `${workspaceTitle} — Arguments` : null,
      });
      setLocalSheet(created);
      sheets.reload();
      onOpenSheet(created.sheetId);
      showToast(`Argument sheet v${created.version} is ready`);
    } catch (error) {
      showToast(`Could not prepare the sheet: ${getErrorMessage(error)}`);
    } finally {
      setIsGenerating(false);
    }
  };

  const startNew = () => {
    requestRef.current?.abort();
    requestRef.current = null;
    setIsThinking(false);
    setMessages([]);
    setInput('');
    setLocalSheet(null);
    onNewSession();
  };

  const sheetList = sheets.data ?? [];
  const showSheetPane = Boolean(sheetId);

  return (
    <div className="flex h-full w-full flex-col overflow-hidden bg-transparent">
      <div
        className={cn(
          'grid min-h-0 flex-1 grid-cols-1 overflow-hidden',
          showSheetPane && 'xl:grid-cols-[minmax(0,1fr)_380px] 2xl:grid-cols-[minmax(0,1fr)_440px]',
        )}
      >
        <section
          className="relative flex min-h-0 flex-col overflow-hidden"
          aria-label="Arguments conversation"
        >
          <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[#E7E7E4]/65 bg-white/55 px-4 py-3 backdrop-blur-md sm:px-6">
            <div className="flex min-w-0 items-center gap-3">
              <div
                className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-[#111110] text-white"
                aria-hidden="true"
              >
                <AdvocacyIcon size={15} />
              </div>
              <div className="min-w-0">
                <h1 className="font-display truncate text-md font-semibold text-[#111110]">
                  {matterTitle}
                </h1>
                <div className="mt-1 flex flex-wrap items-center gap-2 text-xs text-[#3A3A3A]/75">
                  <label className="text-xs font-medium text-[#3A3A3A]/75" htmlFor={domainId}>
                    Domain:
                  </label>
                  <Select
                    id={domainId}
                    className="h-7 w-auto px-2 text-xs"
                    value={domain}
                    onChange={(event) => setDomain(event.target.value as ArgumentDomain)}
                  >
                    {ARGUMENT_DOMAINS.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}
                      </option>
                    ))}
                  </Select>
                  <label className="text-xs font-medium text-[#3A3A3A]/75" htmlFor={perspectiveId}>
                    Perspective:
                  </label>
                  <Select
                    id={perspectiveId}
                    className="h-7 w-auto px-2 text-xs"
                    value={perspective}
                    onChange={(event) => setPerspective(event.target.value as PartyPerspective)}
                  >
                    {(Object.keys(PERSPECTIVE_LABELS) as PartyPerspective[]).map((value) => (
                      <option key={value} value={value}>
                        {PERSPECTIVE_LABELS[value]}
                      </option>
                    ))}
                  </Select>
                  <Badge variant="neutral">
                    {workspaceId ? (workspaceTitle ? 'Linked matter' : 'Matter') : 'Standalone'}
                  </Badge>
                </div>
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              {sheetList.length > 0 && (
                <DropdownMenu
                  wrapperClassName="relative"
                  trigger={
                    <>
                      <span>Sheets ({sheetList.length})</span>
                      <ChevronDown size={13} aria-hidden="true" />
                    </>
                  }
                  triggerClassName="btn btn-secondary btn-sm"
                  menuClassName="absolute top-[calc(100%+6px)] right-0 z-50 min-w-[240px] rounded-lg border border-gray-200 bg-white p-1.5 shadow-lg"
                  itemClassName="rounded-md px-3 py-2 text-xs font-medium text-gray-800 hover:bg-gray-100"
                  items={sheetList.map((item) => ({
                    key: item.sheetId,
                    selected: item.sheetId === sheetId,
                    label: `v${item.version} · ${item.title}${item.stale ? ' (needs refresh)' : ''}`,
                    onSelect: () => onOpenSheet(item.sheetId),
                  }))}
                />
              )}
              <Button
                variant="secondary"
                size="sm"
                onClick={() => void generateSheet()}
                disabled={isGenerating}
                title={
                  workspaceId
                    ? 'Prepare a courtroom argument sheet'
                    : 'Ask a question first to start the session'
                }
              >
                {isGenerating ? (
                  <RefreshCw size={14} className="spin" aria-hidden="true" />
                ) : (
                  <AdvocacyIcon size={14} aria-hidden="true" />
                )}
                <span>{isGenerating ? 'Preparing…' : 'Argument Sheet'}</span>
              </Button>
              <Button
                variant="secondary"
                size="sm"
                onClick={startNew}
                title="Start a new argument session"
              >
                <Plus size={14} aria-hidden="true" />
                <span>New</span>
              </Button>
            </div>
          </div>

          {suggestGenerate && workspaceId && !sheetId && (
            <div
              className="flex flex-wrap items-center justify-between gap-3 border-b border-accent-100 bg-accent-50 px-4 py-2.5 text-sm text-gray-900 sm:px-6"
              role="status"
            >
              <span>Prepare a full courtroom argument sheet for this matter?</span>
              <Button
                variant="primary"
                size="sm"
                disabled={isGenerating}
                onClick={() => void generateSheet()}
              >
                <AdvocacyIcon size={14} aria-hidden="true" />
                <span>{isGenerating ? 'Preparing…' : 'Prepare sheet'}</span>
              </Button>
            </div>
          )}

          <div
            className="mx-auto flex w-full max-w-[820px] flex-1 flex-col gap-5 overflow-y-auto px-4 pt-6 pb-8 sm:px-6"
            aria-live="polite"
            aria-busy={isThinking}
          >
            {messages.length === 0 && !isThinking && (
              <div className="my-auto flex flex-col items-center gap-3 rounded-2xl border border-white/85 bg-white/75 px-6 py-10 text-center shadow-[0_10px_30px_rgba(150,52,23,0.05)] backdrop-blur-md">
                <div
                  className="inline-flex h-12 w-12 items-center justify-center rounded-2xl bg-[#963417]/10 text-[#963417]"
                  aria-hidden="true"
                >
                  <AdvocacyIcon size={24} />
                </div>
                <h2 className="font-display text-2xl font-semibold tracking-tight text-[#111110]">
                  Courtroom Arguments Studio
                </h2>
                <p className="max-w-[52ch] text-base text-[#3A3A3A]/75">
                  Formulate courtroom submissions, anticipate questions from the bench, and build
                  statutory counter-rebuttals.
                </p>
                {workspaceId && (
                  <p className="text-xs text-[#3A3A3A]/55">
                    Earlier conversations for this matter are in its chat history.
                  </p>
                )}
                <div className="mt-1 flex flex-wrap justify-center gap-2">
                  <Badge variant="neutral">Senior Counsel Voice</Badge>
                  <Badge variant="accent">Grounded in Bare Acts</Badge>
                </div>
              </div>
            )}

            {messages.map((message) =>
              message.role === 'user' ? (
                <div key={message.id} className="flex w-full justify-end">
                  <div className="max-w-[680px] rounded-2xl border border-[#E7E7E4] bg-white px-5 py-3.5 text-base leading-normal text-[#111110] shadow-xs">
                    <p className="whitespace-pre-wrap">{message.text}</p>
                  </div>
                </div>
              ) : (
                <AssistantCard
                  key={message.id}
                  message={message}
                  onCopy={(text) => void copy(text, 'Copied')}
                />
              ),
            )}

            {isThinking && (
              <div className="flex w-full justify-start">
                <Card className="w-full max-w-[760px] border-dashed bg-white">
                  <AiProgress label="Analyzing statutory grounds…" />
                </Card>
              </div>
            )}
            <div ref={endRef} />
          </div>

          <form
            className="bg-transparent px-4 pt-2 pb-3 sm:px-6"
            onSubmit={(event) => void send(event)}
          >
            <div className="mx-auto flex w-full max-w-[760px] flex-col rounded-2xl border border-white/85 bg-white/78 shadow-[0_12px_36px_rgba(150,52,23,0.07)] backdrop-blur-xl transition-all focus-within:border-[#963417]/40 focus-within:bg-white/92 focus-within:shadow-[0_14px_36px_-10px_rgba(150,52,23,0.14)]">
              <textarea
                rows={2}
                className="min-h-[68px] w-full resize-none bg-transparent px-5 pt-4 pb-2 text-[15px] leading-relaxed text-[#111110] outline-none placeholder:text-[#3A3A3A]/50"
                placeholder="Present an argument, ask a legal question, or submit an adversary contention..."
                aria-label="Message the Arguments assistant"
                maxLength={MAX_PROMPT_LENGTH}
                value={input}
                onChange={(event) => setInput(event.target.value)}
                onKeyDown={(event) => {
                  if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
                    event.preventDefault();
                    void send();
                  }
                }}
              />
              <div className="flex items-center justify-between gap-2 border-t border-[#E7E7E4]/70 px-4 py-2.5">
                <span className="text-xs text-[#3A3A3A]/55">Shift+Enter for new line</span>
                <button
                  type="submit"
                  className={cn(
                    'inline-flex h-8 w-8 items-center justify-center rounded-full transition-colors',
                    input.trim() && !isThinking
                      ? 'bg-[#111110] text-white hover:bg-[#232323]'
                      : 'cursor-not-allowed bg-[#E7E7E4] text-[#9E9D97]',
                  )}
                  disabled={!input.trim() || isThinking}
                  aria-label="Send"
                >
                  <ArrowUp size={15} aria-hidden="true" />
                </button>
              </div>
            </div>
            <div className="mt-2 text-center text-xs text-[#3A3A3A]/55">
              Refirm can make mistakes. Verify important statutory citations independently.
            </div>
          </form>
        </section>

        {showSheetPane && workspaceId && (
          <>
            <div
              className="fixed inset-0 z-30 bg-[#111110]/25 backdrop-blur-[1px] xl:hidden"
              onClick={() => onOpenSheet(null)}
              aria-hidden="true"
            />
            <SheetPane
              workspaceId={workspaceId}
              sheet={sheet}
              loading={sheetResource.loading && !sheet}
              error={sheetResource.error}
              onReload={sheetResource.reload}
              onClose={() => onOpenSheet(null)}
              onUpdated={(updated) => {
                setLocalSheet(updated);
                sheets.reload();
              }}
              onRegenerate={() => void generateSheet()}
              isGenerating={isGenerating}
            />
          </>
        )}
      </div>
    </div>
  );
}

function AssistantCard({
  message,
  onCopy,
}: {
  message: ChatMessage;
  onCopy: (text: string) => void;
}) {
  const [expanded, setExpanded] = useState(true);
  return (
    <div className="flex w-full justify-start">
      <Card
        className={cn(
          'w-full max-w-[760px]',
          message.isError && 'border-danger-600/25 bg-danger-50',
        )}
        role={message.isError ? 'alert' : undefined}
      >
        <div className="mb-3 flex items-center justify-between gap-2">
          <span className="flex items-center gap-2 text-base font-bold text-gray-900">
            {message.isError ? (
              <AlertTriangle size={14} className="text-danger-600" aria-hidden="true" />
            ) : (
              <AdvocacyIcon size={14} className="text-accent-600" aria-hidden="true" />
            )}
            <span>{message.title || 'Legal Analysis'}</span>
          </span>
          <div className="flex items-center gap-1.5">
            <span className="text-xs text-gray-400">{formatTime(message.timestamp)}</span>
            {!message.isError && (
              <Button
                variant="ghost"
                size="sm"
                iconOnly
                onClick={() => onCopy(message.text)}
                aria-label="Copy"
                title="Copy"
              >
                <Copy size={13} aria-hidden="true" />
              </Button>
            )}
            <Button
              variant="ghost"
              size="sm"
              iconOnly
              onClick={() => setExpanded((value) => !value)}
              aria-expanded={expanded}
              aria-label={expanded ? 'Collapse' : 'Expand'}
            >
              {expanded ? (
                <ChevronUp size={14} aria-hidden="true" />
              ) : (
                <ChevronDown size={14} aria-hidden="true" />
              )}
            </Button>
          </div>
        </div>
        {expanded && (
          <div className="prose max-w-none text-base leading-relaxed text-gray-800 [&_h1]:mt-4 [&_h1]:mb-2 [&_h1]:text-lg [&_h1]:font-bold [&_h2]:mt-4 [&_h2]:mb-2 [&_h2]:text-md [&_h2]:font-bold [&_li]:mb-1.5 [&_ol]:mb-3 [&_ol]:list-decimal [&_ol]:pl-5 [&_p]:mb-3 [&_strong]:font-semibold [&_strong]:text-gray-900 [&_ul]:mb-3 [&_ul]:list-disc [&_ul]:pl-5">
            <SafeMarkdown>{message.text}</SafeMarkdown>
          </div>
        )}
      </Card>
    </div>
  );
}

function SheetPane({
  workspaceId,
  sheet,
  loading,
  error,
  onReload,
  onClose,
  onUpdated,
  onRegenerate,
  isGenerating,
}: {
  workspaceId: string;
  sheet: ArgumentSheet | null;
  loading: boolean;
  error: string | null;
  onReload: () => void;
  onClose: () => void;
  onUpdated: (sheet: ArgumentSheet) => void;
  onRegenerate: () => void;
  isGenerating: boolean;
}) {
  const client = useApiClient();
  const showToast = useToast();
  const { copy } = useCopyToClipboard();
  const [contention, setContention] = useState('');
  const [isAdding, setIsAdding] = useState(false);
  const contentionId = useId();

  const addRebuttal = async (event: FormEvent) => {
    event.preventDefault();
    const text = contention.trim();
    if (!sheet || !text || isAdding) return;
    setIsAdding(true);
    try {
      const updated = await appendRebuttal(client, workspaceId, sheet.sheetId, text);
      setContention('');
      onUpdated(updated);
      showToast(`Rebuttal added — sheet v${updated.version}`);
    } catch (addError) {
      showToast(getErrorMessage(addError));
    } finally {
      setIsAdding(false);
    }
  };

  return (
    <aside
      className="fixed inset-y-0 right-0 z-40 flex min-h-0 w-[min(440px,100vw)] flex-col border-l border-[#E7E7E4] bg-[#FAF9F6] shadow-2xl xl:static xl:z-auto xl:w-auto xl:shadow-none"
      aria-label="Courtroom argument sheet"
    >
      <div className="flex items-center justify-between gap-2 border-b border-[#E7E7E4] bg-white px-4 py-3">
        <div className="flex min-w-0 items-center gap-2 text-sm font-semibold text-gray-900">
          <AdvocacyIcon size={15} className="shrink-0 text-accent-600" aria-hidden="true" />
          <span className="truncate">
            Courtroom Argument Sheet{sheet ? ` · v${sheet.version}` : ''}
            {sheet?.updatedAt ? ` · ${formatDateShort(sheet.updatedAt)}` : ''}
          </span>
        </div>
        <div className="flex items-center gap-1">
          <Button
            variant="ghost"
            size="sm"
            iconOnly
            disabled={!sheet?.renderedMarkdown}
            onClick={() => sheet && void copy(sheet.renderedMarkdown, 'Copied the argument sheet')}
            aria-label="Copy sheet"
            title="Copy sheet"
          >
            <Copy size={14} aria-hidden="true" />
          </Button>
          <Button
            variant="ghost"
            size="sm"
            iconOnly
            onClick={onClose}
            aria-label="Close sheet"
            title="Close sheet"
          >
            <X size={15} aria-hidden="true" />
          </Button>
        </div>
      </div>

      <div className="flex-1 overflow-y-auto p-4">
        {loading ? (
          <StateView kind="loading" compact title="Loading argument sheet…" />
        ) : error || !sheet ? (
          <StateView
            kind="error"
            compact
            title="Argument sheet unavailable"
            text={error ?? 'This argument sheet could not be found.'}
            action={
              <Button variant="secondary" size="sm" onClick={onReload}>
                Retry
              </Button>
            }
          />
        ) : (
          <div className="flex flex-col gap-4">
            {sheet.stale && (
              <div
                className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-warning-700/25 bg-warning-50 p-3 text-xs text-warning-700"
                role="status"
              >
                <span className="flex items-center gap-1.5">
                  <AlertTriangle size={14} aria-hidden="true" />
                  <span>
                    {sheet.staleReasonBanner ||
                      'The matter has changed since this sheet was prepared.'}
                  </span>
                </span>
                <Button
                  variant="secondary"
                  size="sm"
                  disabled={isGenerating}
                  onClick={onRegenerate}
                >
                  {isGenerating ? 'Refreshing…' : 'Refresh sheet'}
                </Button>
              </div>
            )}
            {sheet.renderedMarkdown ? (
              <div className="paper prose max-w-none p-5 text-sm leading-relaxed text-gray-800 [&_h1]:mt-4 [&_h1]:mb-2 [&_h1]:text-lg [&_h1]:font-bold [&_h2]:mt-4 [&_h2]:mb-2 [&_h2]:text-md [&_h2]:font-bold [&_li]:mb-1 [&_ol]:mb-3 [&_ol]:list-decimal [&_ol]:pl-5 [&_p]:mb-2.5 [&_strong]:font-semibold [&_strong]:text-gray-900 [&_ul]:mb-3 [&_ul]:list-disc [&_ul]:pl-5">
                <SafeMarkdown>{sheet.renderedMarkdown}</SafeMarkdown>
              </div>
            ) : (
              <StateView
                kind="empty"
                compact
                title="Empty argument sheet"
                text="This sheet has no content yet. Try refreshing it."
              />
            )}
            <form className="card flex flex-col gap-3 p-4" onSubmit={addRebuttal}>
              <Field label="Add an opposing contention to rebut" htmlFor={contentionId}>
                <Textarea
                  id={contentionId}
                  rows={2}
                  maxLength={2000}
                  placeholder="e.g. The respondent will argue that the claim is barred by limitation."
                  value={contention}
                  onChange={(event) => setContention(event.target.value)}
                />
              </Field>
              <Button
                type="submit"
                variant="primary"
                size="sm"
                className="self-end"
                disabled={!contention.trim() || isAdding}
              >
                {isAdding ? 'Adding…' : 'Add rebuttal'}
              </Button>
            </form>
          </div>
        )}
      </div>
    </aside>
  );
}
