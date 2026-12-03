'use client';

import {
  AlignLeft,
  Bold,
  ChevronDown,
  Copy,
  Download,
  Heading1,
  Italic,
  List,
  Lock,
  Scale,
  Search,
  Send,
  Share2,
  Sparkles,
  Strikethrough,
  Underline,
  Unlock,
} from 'lucide-react';
import {
  Children,
  isValidElement,
  useCallback,
  useEffect,
  useRef,
  useState,
  type FormEvent,
  type ReactNode,
} from 'react';
import { DropdownMenu } from '@/components/ui/DropdownMenu';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import { useToast } from '@/components/ui/Toast';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { downloadBlob } from '@/lib/download';
import {
  countOccurrences,
  getTemplate,
  populateAiBlocks,
  refineAiBlock,
  safeFileName,
  updateAiBlock,
  updateDraftParticulars,
} from '@/lib/drafting/api';
import type { WorkspaceDraft } from '@/lib/drafting/types';
import { exportBriefPdf } from '@/lib/intake/api';
import { newMessageId, type ChatMessage } from '@/lib/workspaces/chat';
import { InspectorPane } from '../inspector/InspectorPane';
import { MAX_PROMPT_LENGTH } from '../PromptState';
import { InstructionDialog } from './DraftDialogs';

type SidebarTab = 'PARTICULARS' | 'AUTHORITIES' | 'AI_BLOCKS';

const AI_ACTIONS = [
  { id: 'formal', label: 'Make formal' },
  { id: 'shorten', label: 'Shorten' },
  { id: 'stronger', label: 'Make stronger' },
  { id: 'rewrite', label: 'Rewrite' },
  { id: 'custom', label: 'Ask Refirm' },
] as const;

type AiActionId = (typeof AI_ACTIONS)[number]['id'];

const FORMAT_TOOLS = [
  { label: 'Bold', icon: Bold },
  { label: 'Italic', icon: Italic },
  { label: 'Underline', icon: Underline },
  { label: 'Strikethrough', icon: Strikethrough },
  { label: 'Heading', icon: Heading1 },
  { label: 'List', icon: List },
  { label: 'Align left', icon: AlignLeft },
] as const;

/** Plain text of rendered Markdown children (for detecting placeholder markers). */
function textOf(node: ReactNode): string {
  return Children.toArray(node)
    .map((child) =>
      typeof child === 'string' || typeof child === 'number'
        ? String(child)
        : isValidElement<{ children?: ReactNode }>(child)
          ? textOf(child.props.children)
          : '',
    )
    .join('');
}

interface DraftEditorProps {
  workspaceId: string;
  draft: WorkspaceDraft;
  onDraftChanged: (draft: WorkspaceDraft) => void;
}

/** Three-pane editor: assistant chat, the rendered draft, and particulars/authorities/AI blocks. */
export function DraftEditor({ workspaceId, draft, onDraftChanged }: DraftEditorProps) {
  const client = useApiClient();
  const showToast = useToast();
  const { copy } = useCopyToClipboard();

  const manifestFetcher = useCallback(
    (signal: AbortSignal) => getTemplate(client, draft.templateId, signal),
    [client, draft.templateId],
  );
  const manifestResource = useAsyncResource(manifestFetcher);
  const manifest = manifestResource.data ?? null;
  const aiBlocks = manifest?.aiBlocks ?? [];

  const [sidebarTab, setSidebarTab] = useState<SidebarTab>('PARTICULARS');
  const [targetBlockKey, setTargetBlockKey] = useState<string | null>(null);
  const activeBlockKey = targetBlockKey ?? aiBlocks[0]?.blockKey ?? null;
  const activeBlockTitle = aiBlocks.find((b) => b.blockKey === activeBlockKey)?.title ?? null;

  const [busy, setBusy] = useState<string | null>(null);
  const [populateOpen, setPopulateOpen] = useState(false);
  const [refineKey, setRefineKey] = useState<string | null>(null);

  // ─── Particulars (initialized once per draft; refreshed after saves) ────
  const [particulars, setParticulars] = useState<Record<string, string>>(draft.filledParticulars);
  const [focusParticular, setFocusParticular] = useState<string | null>(null);
  const particularRefs = useRef(new Map<string, HTMLInputElement>());

  useEffect(() => {
    if (!focusParticular) return;
    const input = particularRefs.current.get(focusParticular);
    input?.scrollIntoView({ block: 'center' });
    input?.focus();
  }, [focusParticular, sidebarTab]);

  const applyDraft = (updated: WorkspaceDraft, message: string) => {
    onDraftChanged(updated);
    showToast(message);
  };

  const run = async (label: string, action: () => Promise<void>) => {
    if (busy) return;
    setBusy(label);
    try {
      await action();
    } catch (error) {
      showToast(getErrorMessage(error));
    } finally {
      setBusy(null);
    }
  };

  const saveParticulars = (event: FormEvent) => {
    event.preventDefault();
    void run('particulars', async () => {
      const updated = await updateDraftParticulars(client, workspaceId, draft.draftId, particulars);
      setParticulars(updated.filledParticulars);
      applyDraft(updated, `Particulars saved — draft v${updated.version}`);
    });
  };

  const refineBlock = (blockKey: string, instruction: string, lockAfter: boolean) =>
    refineAiBlock(client, workspaceId, draft.draftId, blockKey, {
      lawyerInstruction: instruction,
      lockAfterRefine: lockAfter,
    });

  const toggleLock = (blockKey: string) =>
    void run('lock', async () => {
      const locked = draft.lockedAiBlockKeys.includes(blockKey);
      const updated = await updateAiBlock(client, workspaceId, draft.draftId, blockKey, {
        // Always send the current content so toggling the lock never alters the text.
        manualMarkdownContent: draft.generatedAiBlocks[blockKey] ?? '',
        lockBlock: !locked,
      });
      applyDraft(updated, locked ? 'Block unlocked' : 'Block locked');
    });

  // ─── Inline "Edit with AI" ──────────────────────────────────────────────
  const [aiAction, setAiAction] = useState<AiActionId>('formal');
  const [inlineInstruction, setInlineInstruction] = useState('');

  const applyInline = () => {
    const instruction = inlineInstruction.trim();
    if (!instruction || !activeBlockKey) return;
    const actionLabel = AI_ACTIONS.find((a) => a.id === aiAction)?.label ?? '';
    void run('inline', async () => {
      const updated = await refineBlock(
        activeBlockKey,
        aiAction === 'custom' ? instruction : `${actionLabel}. ${instruction}`,
        true,
      );
      setInlineInstruction('');
      applyDraft(updated, `Updated “${activeBlockTitle ?? activeBlockKey}” — v${updated.version}`);
    });
  };

  // ─── Assistant chat (memory only) ───────────────────────────────────────
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [chatInput, setChatInput] = useState('');

  const sendChat = (event: FormEvent) => {
    event.preventDefault();
    const instruction = chatInput.trim();
    if (!instruction || !activeBlockKey || busy) return;
    setChatInput('');
    setMessages((prev) => [
      ...prev,
      {
        id: newMessageId('user'),
        role: 'user',
        text: instruction,
        timestamp: new Date().toISOString(),
      },
    ]);
    setBusy('chat');
    refineBlock(activeBlockKey, instruction, false)
      .then((updated) => {
        onDraftChanged(updated);
        setMessages((prev) => [
          ...prev,
          {
            id: newMessageId('assistant'),
            role: 'assistant',
            text: `Updated **${activeBlockTitle ?? activeBlockKey}** — the draft is now v${updated.version}.${
              updated.versionChangeSummary ? ` ${updated.versionChangeSummary}` : ''
            }`,
            timestamp: new Date().toISOString(),
          },
        ]);
      })
      .catch((error: unknown) => {
        setMessages((prev) => [
          ...prev,
          {
            id: newMessageId('error'),
            role: 'assistant',
            isError: true,
            text: `The draft was not changed. ${getErrorMessage(error)}`,
            timestamp: new Date().toISOString(),
          },
        ]);
      })
      .finally(() => setBusy(null));
  };

  // ─── Export ─────────────────────────────────────────────────────────────
  const downloadPdf = () =>
    void run('export', async () => {
      const pdf = await exportBriefPdf(client, draft.renderedMarkdown);
      downloadBlob(pdf, safeFileName(draft.title, draft.version, 'pdf'));
    });

  const downloadMarkdown = () =>
    downloadBlob(
      new Blob([draft.renderedMarkdown], { type: 'text/markdown;charset=utf-8' }),
      safeFileName(draft.title, draft.version, 'md'),
    );

  const blockSelector = aiBlocks.length > 1 && (
    <select
      className="ai-block-target-select"
      aria-label="Block to edit"
      value={activeBlockKey ?? ''}
      onChange={(event) => setTargetBlockKey(event.target.value)}
    >
      {aiBlocks.map((block) => (
        <option key={block.blockKey} value={block.blockKey}>
          {block.title}
        </option>
      ))}
    </select>
  );

  return (
    <div className="draft-studio-3pane-container">
      {/* ─── LEFT: ASSISTANT ─── */}
      <section className="draft-chat-pane" aria-label="Drafting assistant">
        <div className="draft-chat-messages" aria-live="polite">
          {messages.length === 0 ? (
            <div className="draft-chat-intro">
              <div className="draft-chat-intro-title">
                <Sparkles size={16} color="#4f46e5" aria-hidden="true" />
                <span>Drafting Assistant</span>
              </div>
              <p>
                Working on <strong>{draft.title}</strong>.{' '}
                {activeBlockKey
                  ? `Describe a change and it will be applied to “${activeBlockTitle ?? activeBlockKey}”.`
                  : 'This template has no AI narrative blocks to edit.'}
              </p>
            </div>
          ) : (
            messages.map((message) => (
              <div
                key={message.id}
                className={`draft-chat-msg ${message.role === 'user' ? 'user' : 'ai'}`}
              >
                <div className="msg-row">
                  {message.role === 'assistant' && (
                    <div className="msg-ai-sparkle" aria-hidden="true">
                      <Sparkles size={15} />
                    </div>
                  )}
                  <div
                    className="msg-bubble"
                    role={message.isError ? 'alert' : undefined}
                    style={message.isError ? { color: '#b91c1c' } : undefined}
                  >
                    {message.role === 'user' ? (
                      <p>{message.text}</p>
                    ) : (
                      <SafeMarkdown>{message.text}</SafeMarkdown>
                    )}
                  </div>
                </div>
              </div>
            ))
          )}
          {busy === 'chat' && (
            <div className="draft-chat-msg ai" role="status">
              <div className="msg-row">
                <div className="msg-ai-sparkle" aria-hidden="true">
                  <Sparkles size={15} />
                </div>
                <div className="msg-bubble">
                  <p>Updating the draft…</p>
                </div>
              </div>
            </div>
          )}
        </div>

        <form className="draft-chat-input-bar" onSubmit={sendChat}>
          <input
            type="text"
            placeholder={activeBlockKey ? 'Describe a change…' : 'No editable blocks'}
            aria-label="Describe a change to the draft"
            maxLength={MAX_PROMPT_LENGTH}
            value={chatInput}
            disabled={!activeBlockKey}
            onChange={(event) => setChatInput(event.target.value)}
          />
          <button
            type="submit"
            className="btn-chat-send"
            disabled={!chatInput.trim() || !activeBlockKey || busy !== null}
            aria-label="Send"
          >
            <Send size={14} aria-hidden="true" />
          </button>
        </form>
      </section>

      {/* ─── CENTER: DOCUMENT ─── */}
      <section className="draft-doc-center-pane" aria-label="Draft document">
        <div className="draft-doc-topbar">
          <div className="doc-topbar-left">
            <h2 className="doc-active-title">
              {draft.title} — v{draft.version}
            </h2>
          </div>
          <div className="doc-topbar-right">
            <button
              type="button"
              className="btn-icon-subtle"
              onClick={() => void copy(draft.renderedMarkdown, 'Draft copied to the clipboard')}
              aria-label="Copy draft"
              title="Copy draft"
            >
              <Copy size={15} aria-hidden="true" />
            </button>
            <button
              type="button"
              className="btn-icon-subtle"
              disabled
              title="Search coming soon"
              aria-label="Search (coming soon)"
            >
              <Search size={15} aria-hidden="true" />
            </button>
            <button
              type="button"
              className="btn-icon-subtle"
              disabled
              title="Sharing coming soon"
              aria-label="Share (coming soon)"
            >
              <Share2 size={15} aria-hidden="true" />
            </button>
            <DropdownMenu
              wrapperClassName="download-menu-wrap"
              trigger={
                <>
                  <Download size={14} aria-hidden="true" />
                  <span>{busy === 'export' ? 'Preparing…' : 'Download'}</span>
                  <ChevronDown size={13} aria-hidden="true" />
                </>
              }
              triggerClassName="btn-download-pill"
              menuClassName="download-menu-popover"
              itemClassName="download-menu-item"
              items={[
                { key: 'pdf', label: 'PDF document', onSelect: downloadPdf },
                { key: 'md', label: 'Markdown (.md)', onSelect: downloadMarkdown },
              ]}
            />
          </div>
        </div>

        <div className="doc-formatting-toolbar">
          <div className="toolbar-buttons-left" title="Rich-text editing coming soon">
            {FORMAT_TOOLS.map(({ label, icon: Icon }) => (
              <button
                key={label}
                type="button"
                className="btn-fmt"
                disabled
                aria-label={`${label} (coming soon)`}
              >
                <Icon size={14} aria-hidden="true" />
              </button>
            ))}
          </div>
          <div className="toolbar-buttons-right">
            <button
              type="button"
              className={`btn-authorities-toggle${sidebarTab === 'AUTHORITIES' ? ' active' : ''}`}
              aria-pressed={sidebarTab === 'AUTHORITIES'}
              onClick={() =>
                setSidebarTab(sidebarTab === 'AUTHORITIES' ? 'PARTICULARS' : 'AUTHORITIES')
              }
            >
              <Scale size={13} aria-hidden="true" />
              <span>Authorities</span>
            </button>
          </div>
        </div>

        {activeBlockKey && (
          <div className="floating-edit-ai-bar">
            <div className="ai-pills-row" role="group" aria-label="AI edit type">
              {AI_ACTIONS.map((action) => (
                <button
                  key={action.id}
                  type="button"
                  aria-pressed={aiAction === action.id}
                  className={`pill-ai-action${aiAction === action.id ? ' active' : ''}`}
                  onClick={() => setAiAction(action.id)}
                >
                  {action.label}
                </button>
              ))}
              {blockSelector}
            </div>
            <form
              className="ai-input-row"
              onSubmit={(event) => {
                event.preventDefault();
                applyInline();
              }}
            >
              <input
                type="text"
                placeholder="Enter instructions (e.g. 'Add that he joined on 2 September')..."
                aria-label="Edit instructions"
                maxLength={MAX_PROMPT_LENGTH}
                value={inlineInstruction}
                onChange={(event) => setInlineInstruction(event.target.value)}
              />
              <button
                type="submit"
                className="btn-apply-ai"
                disabled={busy !== null || !inlineInstruction.trim()}
              >
                {busy === 'inline' ? 'Applying…' : 'Apply'}
              </button>
            </form>
          </div>
        )}

        <div className="doc-paper-scroll">
          <article className="doc-paper-sheet">
            <SafeMarkdown
              components={{
                p: ({ children }) => {
                  const text = textOf(children);
                  if (text.includes('[AI DRAFT BLOCK:')) {
                    return (
                      <div className="ai-block-callout">
                        <div className="ai-block-header">
                          <Sparkles size={14} aria-hidden="true" />
                          <span>AI Narrative Block</span>
                        </div>
                        <p>{children}</p>
                        <button
                          type="button"
                          className="btn-trigger-ai-block"
                          onClick={() => setPopulateOpen(true)}
                        >
                          Draft this block now
                        </button>
                      </div>
                    );
                  }
                  return (
                    <p className={`legal-para${text.includes('[FILL:') ? ' has-fill' : ''}`}>
                      {children}
                    </p>
                  );
                },
              }}
            >
              {draft.renderedMarkdown}
            </SafeMarkdown>
          </article>
          <div className="doc-paper-footer">
            <span>
              {draft.title} · v{draft.version} · {draft.wordCount.toLocaleString('en-IN')} words ·
              Saved
            </span>
          </div>
        </div>
      </section>

      {/* ─── RIGHT: SIDEBAR ─── */}
      <aside className="draft-sidebar-pane" aria-label="Draft details">
        <div className="sidebar-top-tabs" role="tablist">
          {(
            [
              ['PARTICULARS', `Particulars (${manifest?.particulars.length ?? 0})`],
              ['AUTHORITIES', 'Authorities'],
              ['AI_BLOCKS', `AI Blocks (${aiBlocks.length})`],
            ] as const
          ).map(([id, label]) => (
            <button
              key={id}
              type="button"
              role="tab"
              aria-selected={sidebarTab === id}
              className={`sidebar-tab-pill${sidebarTab === id ? ' active' : ''}`}
              onClick={() => setSidebarTab(id)}
            >
              {label}
            </button>
          ))}
        </div>

        {sidebarTab === 'PARTICULARS' && (
          <form className="particulars-tab-content" onSubmit={saveParticulars}>
            {manifestResource.loading ? (
              <p className="authorities-meta-sub">Loading particulars…</p>
            ) : manifestResource.error ? (
              <p className="authorities-meta-sub" role="alert">
                {manifestResource.error}
              </p>
            ) : (
              <div className="particulars-items-list">
                {(manifest?.particulars ?? []).map((particular) => {
                  const value = particulars[particular.key] ?? '';
                  const uses = value ? countOccurrences(draft.renderedMarkdown, value) : 0;
                  const missing = draft.missingParticularKeys.includes(particular.key);
                  const inputId = `particular-${particular.key}`;
                  return (
                    <div
                      key={particular.key}
                      className={`particular-item-card${focusParticular === particular.key ? ' selected' : ''}`}
                    >
                      <div className="particular-card-top">
                        <label className="particular-label" htmlFor={inputId}>
                          {particular.label}
                          {particular.required && <span aria-hidden="true"> *</span>}
                        </label>
                        {missing ? (
                          <span className="particular-missing-badge">Missing</span>
                        ) : uses > 0 ? (
                          <span
                            className="particular-count-badge"
                            title={`Used ${uses} times in the draft`}
                          >
                            {uses}
                          </span>
                        ) : null}
                      </div>
                      <input
                        id={inputId}
                        ref={(element) => {
                          if (element) particularRefs.current.set(particular.key, element);
                          else particularRefs.current.delete(particular.key);
                        }}
                        type="text"
                        className="particular-val-input"
                        placeholder={`Enter ${particular.label}…`}
                        maxLength={1000}
                        value={value}
                        onFocus={() => setFocusParticular(particular.key)}
                        onChange={(event) =>
                          setParticulars((prev) => ({
                            ...prev,
                            [particular.key]: event.target.value,
                          }))
                        }
                      />
                    </div>
                  );
                })}
              </div>
            )}
            <div className="particulars-footer-action">
              <button
                type="submit"
                className="btn-save-template-pill"
                disabled={busy !== null || !manifest}
              >
                <span>{busy === 'particulars' ? 'Saving…' : 'Save particulars'}</span>
              </button>
            </div>
          </form>
        )}

        {sidebarTab === 'AUTHORITIES' && (
          <InspectorPane
            workspaceId={workspaceId}
            targetType="DRAFT"
            targetId={draft.draftId}
            onDraftMutated={(updated) => {
              setParticulars(updated.filledParticulars);
              applyDraft(updated, `Authorities updated — draft v${updated.version}`);
            }}
            onParticularSelect={(key) => {
              setSidebarTab('PARTICULARS');
              setFocusParticular(key);
            }}
          />
        )}

        {sidebarTab === 'AI_BLOCKS' && (
          <div className="ai-blocks-tab-content">
            <p className="authorities-meta-sub">
              AI-drafted narrative sections. Locked blocks are protected from batch re-drafting.
            </p>
            <button
              type="button"
              className="btn-refine-trigger btn-draft-all"
              disabled={busy !== null || aiBlocks.length === 0}
              onClick={() => setPopulateOpen(true)}
            >
              <Sparkles size={12} aria-hidden="true" />
              <span>Draft all unlocked blocks</span>
            </button>
            <div className="ai-blocks-stack">
              {aiBlocks.map((block) => {
                const drafted = Boolean(draft.generatedAiBlocks[block.blockKey]);
                const locked = draft.lockedAiBlockKeys.includes(block.blockKey);
                return (
                  <div
                    key={block.blockKey}
                    className={`ai-block-card${locked ? ' is-locked' : ''}`}
                  >
                    <div className="ai-block-card-header">
                      <strong>{block.title}</strong>
                      <button
                        type="button"
                        className={`btn-lock-toggle${locked ? ' locked' : ''}`}
                        aria-pressed={locked}
                        disabled={busy !== null}
                        onClick={() => toggleLock(block.blockKey)}
                      >
                        {locked ? (
                          <Lock size={12} aria-hidden="true" />
                        ) : (
                          <Unlock size={12} aria-hidden="true" />
                        )}
                        <span>{locked ? 'Locked' : 'Unlocked'}</span>
                      </button>
                    </div>
                    <p className="ai-block-desc">{block.draftingInstruction}</p>
                    <button
                      type="button"
                      className="btn-refine-trigger"
                      disabled={busy !== null}
                      onClick={() => setRefineKey(block.blockKey)}
                    >
                      <Sparkles size={12} aria-hidden="true" />
                      <span>{drafted ? 'Refine with AI' : 'Draft this block'}</span>
                    </button>
                  </div>
                );
              })}
            </div>
          </div>
        )}
      </aside>

      <InstructionDialog
        open={populateOpen}
        title="Draft the AI narrative blocks"
        subtitle="Refirm drafts every unlocked block from the matter's facts. Locked blocks are left unchanged."
        label="Additional instructions (optional)"
        placeholder="e.g. Emphasise that the applicant cooperated with every notice and has no criminal antecedents."
        submitLabel="Draft blocks"
        required={false}
        onClose={() => setPopulateOpen(false)}
        onSubmit={async (instruction) => {
          try {
            const updated = await populateAiBlocks(client, workspaceId, draft.draftId, instruction);
            setPopulateOpen(false);
            applyDraft(updated, `AI blocks drafted — v${updated.version}`);
          } catch (error) {
            showToast(getErrorMessage(error));
          }
        }}
      />

      <InstructionDialog
        open={refineKey !== null}
        title={`Refine: ${aiBlocks.find((b) => b.blockKey === refineKey)?.title ?? 'block'}`}
        subtitle="Give specific instructions to re-draft this block."
        label="Instructions"
        placeholder="e.g. Highlight that the dispute is civil in nature arising out of a commercial breach."
        submitLabel="Refine block"
        required
        showLockOption
        onClose={() => setRefineKey(null)}
        onSubmit={async (instruction, lockAfter) => {
          if (!refineKey) return;
          try {
            const updated = await refineBlock(refineKey, instruction, lockAfter);
            setRefineKey(null);
            applyDraft(updated, `Block refined — v${updated.version}`);
          } catch (error) {
            showToast(getErrorMessage(error));
          }
        }}
      />
    </div>
  );
}
