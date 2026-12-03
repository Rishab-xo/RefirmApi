'use client';

import {
  AlertTriangle,
  ArrowUp,
  ChevronDown,
  ChevronUp,
  Copy,
  Gavel,
  Loader2,
  Plus,
  RefreshCw,
  Scale,
  Sparkles,
  X,
} from 'lucide-react';
import { useCallback, useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { DropdownMenu } from '@/components/ui/DropdownMenu';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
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
import { submitWorkspacePrompt } from '@/lib/workspaces/api';
import { newMessageId, type ChatMessage } from '@/lib/workspaces/chat';
import { PERSPECTIVE_LABELS, type PartyPerspective } from '@/lib/workspaces/types';
import { formatDateShort, formatTime } from '@/lib/workspaces/view';
import { MAX_PROMPT_LENGTH } from '../PromptState';
import '@/styles/FreeArgumentsStudio.css';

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
    <div className="free-args-container">
      <div className={`free-args-chat-layout${showSheetPane ? ' split-view' : ''}`}>
        <section className="free-args-chat-pane" aria-label="Arguments conversation">
          <div className="free-args-chat-topbar">
            <div className="free-args-chat-topbar-left">
              <div className="free-args-chat-badge" aria-hidden="true">
                <Gavel size={14} />
              </div>
              <div>
                <h1 className="free-args-chat-title">{matterTitle}</h1>
                <div className="free-args-chat-meta free-args-settings-row">
                  <label className="visually-hidden" htmlFor={domainId}>
                    Legal domain
                  </label>
                  <select
                    id={domainId}
                    className="free-args-meta-select"
                    value={domain}
                    onChange={(event) => setDomain(event.target.value as ArgumentDomain)}
                  >
                    {ARGUMENT_DOMAINS.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}
                      </option>
                    ))}
                  </select>
                  <span aria-hidden="true">·</span>
                  <label className="visually-hidden" htmlFor={perspectiveId}>
                    Perspective
                  </label>
                  <select
                    id={perspectiveId}
                    className="free-args-meta-select"
                    value={perspective}
                    onChange={(event) => setPerspective(event.target.value as PartyPerspective)}
                  >
                    {(Object.keys(PERSPECTIVE_LABELS) as PartyPerspective[]).map((value) => (
                      <option key={value} value={value}>
                        {PERSPECTIVE_LABELS[value]}
                      </option>
                    ))}
                  </select>
                  <span aria-hidden="true">·</span>
                  <span>
                    {workspaceId
                      ? workspaceTitle
                        ? 'Linked matter'
                        : 'Matter'
                      : 'Standalone session'}
                  </span>
                </div>
              </div>
            </div>

            <div className="free-args-chat-topbar-actions">
              {sheetList.length > 0 && (
                <DropdownMenu
                  wrapperClassName="download-menu-wrap"
                  trigger={
                    <>
                      <span>Sheets ({sheetList.length})</span>
                      <ChevronDown size={13} aria-hidden="true" />
                    </>
                  }
                  triggerClassName="free-args-btn-reset"
                  menuClassName="download-menu-popover"
                  itemClassName="download-menu-item"
                  items={sheetList.map((item) => ({
                    key: item.sheetId,
                    selected: item.sheetId === sheetId,
                    label: `v${item.version} · ${item.title}${item.stale ? ' (needs refresh)' : ''}`,
                    onSelect: () => onOpenSheet(item.sheetId),
                  }))}
                />
              )}
              <button
                type="button"
                className={`free-args-btn-sheet${workspaceId ? '' : ' btn-sheet-dim'}`}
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
                  <Scale size={14} aria-hidden="true" />
                )}
                <span>{isGenerating ? 'Preparing…' : 'Argument Sheet'}</span>
              </button>
              <button
                type="button"
                className="free-args-btn-reset"
                onClick={startNew}
                title="Start a new argument session"
              >
                <Plus size={14} aria-hidden="true" />
                <span>New</span>
              </button>
            </div>
          </div>

          {suggestGenerate && workspaceId && !sheetId && (
            <div className="suggested-template-banner free-args-suggest" role="status">
              <span>Prepare a full courtroom argument sheet for this matter?</span>
              <button
                type="button"
                className="free-args-btn-sheet"
                disabled={isGenerating}
                onClick={() => void generateSheet()}
              >
                <Scale size={14} aria-hidden="true" />
                <span>{isGenerating ? 'Preparing…' : 'Prepare sheet'}</span>
              </button>
            </div>
          )}

          <div className="free-args-messages" aria-live="polite" aria-busy={isThinking}>
            {messages.length === 0 && !isThinking && (
              <div className="free-args-empty-hero">
                <div className="free-args-empty-icon" aria-hidden="true">
                  <Scale size={28} strokeWidth={2} />
                </div>
                <h2>Courtroom Arguments Studio</h2>
                <p>
                  Formulate courtroom submissions, anticipate questions from the bench, and build
                  statutory counter-rebuttals.
                </p>
                {workspaceId && (
                  <p className="free-args-history-note">
                    Earlier conversations for this matter are in its chat history.
                  </p>
                )}
                <div className="free-args-empty-badges">
                  <span className="free-args-pill">Senior Counsel Voice</span>
                  <span className="free-args-pill">Grounded in Bare Acts</span>
                </div>
              </div>
            )}

            {messages.map((message) =>
              message.role === 'user' ? (
                <div key={message.id} className="free-args-msg-row user-row">
                  <div className="free-args-user-bubble">
                    <p style={{ whiteSpace: 'pre-wrap' }}>{message.text}</p>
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
              <div className="free-args-msg-row assistant-row" role="status">
                <div className="free-args-asst-card thinking-state">
                  <div className="free-args-asst-topbar">
                    <span className="free-args-asst-label">
                      <Sparkles size={13} className="sparkle-anim" aria-hidden="true" />
                      Analyzing statutory grounds…
                    </span>
                  </div>
                  <div className="free-args-thinking-dots" aria-hidden="true">
                    <span />
                    <span />
                    <span />
                  </div>
                </div>
              </div>
            )}
            <div ref={endRef} />
          </div>

          <form className="free-args-prompt-dock" onSubmit={(event) => void send(event)}>
            <div className="free-args-dock-card">
              <textarea
                rows={1}
                className="free-args-dock-textarea"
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
              <div className="free-args-dock-actions">
                <span className="free-args-dock-hint">Shift+Enter for new line</span>
                <button
                  type="submit"
                  className={`free-args-dock-send${input.trim() && !isThinking ? ' can-send' : ''}`}
                  disabled={!input.trim() || isThinking}
                  aria-label="Send"
                >
                  <ArrowUp size={15} aria-hidden="true" />
                </button>
              </div>
            </div>
            <div className="free-args-dock-disclaimer">
              Refirm can make mistakes. Verify important statutory citations independently.
            </div>
          </form>
        </section>

        {showSheetPane && workspaceId && (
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
    <div className="free-args-msg-row assistant-row">
      <article
        className={`free-args-asst-card${message.isError ? ' error-card' : ''}`}
        role={message.isError ? 'alert' : undefined}
      >
        <div className="free-args-asst-topbar">
          <span className="free-args-asst-label">
            {message.isError ? (
              <AlertTriangle size={13} color="#ef4444" aria-hidden="true" />
            ) : (
              <Gavel size={13} aria-hidden="true" />
            )}
            {message.title || 'Legal Analysis'}
          </span>
          <div className="free-args-asst-actions">
            <span className="free-args-asst-ts">{formatTime(message.timestamp)}</span>
            {!message.isError && (
              <button
                type="button"
                className="free-args-btn-icon"
                onClick={() => onCopy(message.text)}
                aria-label="Copy"
                title="Copy"
              >
                <Copy size={13} aria-hidden="true" />
              </button>
            )}
            <button
              type="button"
              className="free-args-btn-icon"
              onClick={() => setExpanded((value) => !value)}
              aria-expanded={expanded}
              aria-label={expanded ? 'Collapse' : 'Expand'}
            >
              {expanded ? (
                <ChevronUp size={14} aria-hidden="true" />
              ) : (
                <ChevronDown size={14} aria-hidden="true" />
              )}
            </button>
          </div>
        </div>
        {expanded && (
          <div className="free-args-asst-body">
            <SafeMarkdown>{message.text}</SafeMarkdown>
          </div>
        )}
      </article>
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
    <aside className="free-args-sheet-pane" aria-label="Courtroom argument sheet">
      <div className="free-args-sheet-header">
        <div className="free-args-sheet-title-row">
          <Scale size={16} aria-hidden="true" />
          <span>
            Courtroom Argument Sheet{sheet ? ` · v${sheet.version}` : ''}
            {sheet?.updatedAt ? ` · ${formatDateShort(sheet.updatedAt)}` : ''}
          </span>
        </div>
        <div className="free-args-sheet-header-actions">
          <button
            type="button"
            className="free-args-btn-icon"
            disabled={!sheet?.renderedMarkdown}
            onClick={() => sheet && void copy(sheet.renderedMarkdown, 'Copied the argument sheet')}
            aria-label="Copy sheet"
            title="Copy sheet"
          >
            <Copy size={14} aria-hidden="true" />
          </button>
          <button
            type="button"
            className="free-args-btn-icon"
            onClick={onClose}
            aria-label="Close sheet"
            title="Close sheet"
          >
            <X size={15} aria-hidden="true" />
          </button>
        </div>
      </div>

      <div className="free-args-sheet-body">
        {loading ? (
          <div className="free-args-sheet-empty" role="status">
            <Loader2 size={20} className="spin" aria-hidden="true" />
          </div>
        ) : error || !sheet ? (
          <div className="free-args-sheet-empty" role="alert">
            <p>{error ?? 'This argument sheet could not be found.'}</p>
            <button type="button" className="free-args-btn-reset" onClick={onReload}>
              Retry
            </button>
          </div>
        ) : (
          <>
            {sheet.stale && (
              <div className="free-args-stale-banner" role="status">
                <AlertTriangle size={14} aria-hidden="true" />
                <span>
                  {sheet.staleReasonBanner ||
                    'The matter has changed since this sheet was prepared.'}
                </span>
                <button
                  type="button"
                  className="btn-inline-link"
                  disabled={isGenerating}
                  onClick={onRegenerate}
                >
                  {isGenerating ? 'Refreshing…' : 'Refresh sheet'}
                </button>
              </div>
            )}
            {sheet.renderedMarkdown ? (
              <SafeMarkdown>{sheet.renderedMarkdown}</SafeMarkdown>
            ) : (
              <div className="free-args-sheet-empty">
                <p>This sheet has no content yet. Try refreshing it.</p>
              </div>
            )}
            <form className="free-args-rebuttal-form" onSubmit={addRebuttal}>
              <label htmlFor={contentionId}>Add an opposing contention to rebut</label>
              <textarea
                id={contentionId}
                rows={2}
                maxLength={2000}
                placeholder="e.g. The respondent will argue that the claim is barred by limitation."
                value={contention}
                onChange={(event) => setContention(event.target.value)}
              />
              <button
                type="submit"
                className="free-args-btn-sheet"
                disabled={!contention.trim() || isAdding}
              >
                {isAdding ? 'Adding…' : 'Add rebuttal'}
              </button>
            </form>
          </>
        )}
      </div>
    </aside>
  );
}
