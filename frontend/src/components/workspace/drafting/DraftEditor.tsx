'use client';

import { ChevronDown, Copy, Download, Lock, Scale, Send, Sparkles, Unlock } from 'lucide-react';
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
import { AiProgress } from '@/components/ui/AiProgress';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { DropdownMenu } from '@/components/ui/DropdownMenu';
import { Input, Select } from '@/components/ui/Field';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import { StateView } from '@/components/ui/StateView';
import { Tab, TabList } from '@/components/ui/Tabs';
import { useToast } from '@/components/ui/Toast';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { cn } from '@/lib/cn';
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
  const [mobilePane, setMobilePane] = useState<'DOC' | 'CHAT' | 'DETAILS'>('DOC');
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
    <Select
      className="h-8 w-auto text-xs"
      aria-label="Block to edit"
      value={activeBlockKey ?? ''}
      onChange={(event) => setTargetBlockKey(event.target.value)}
    >
      {aiBlocks.map((block) => (
        <option key={block.blockKey} value={block.blockKey}>
          {block.title}
        </option>
      ))}
    </Select>
  );

  return (
    <div className="flex min-h-0 flex-1 flex-col overflow-hidden">
      <div className="border-b border-gray-200 bg-gray-50 px-4 py-2 lg:hidden">
        <TabList label="Drafting panes" className="w-full">
          <Tab
            selected={mobilePane === 'DOC'}
            className="flex-1"
            onClick={() => setMobilePane('DOC')}
          >
            Draft
          </Tab>
          <Tab
            selected={mobilePane === 'CHAT'}
            className="flex-1"
            onClick={() => setMobilePane('CHAT')}
          >
            Assistant
          </Tab>
          <Tab
            selected={mobilePane === 'DETAILS'}
            className="flex-1"
            onClick={() => setMobilePane('DETAILS')}
          >
            Details
          </Tab>
        </TabList>
      </div>

      <div className="grid min-h-0 flex-1 grid-cols-1 overflow-hidden lg:grid-cols-[280px_minmax(0,1fr)_300px]">
        {/* ─── LEFT: ASSISTANT ─── */}
        <section
          className={cn(
            'min-h-0 flex-col overflow-hidden border-gray-200 bg-white lg:flex lg:border-r',
            mobilePane === 'CHAT' ? 'flex' : 'hidden',
          )}
          aria-label="Drafting assistant"
        >
          <div className="flex flex-1 flex-col gap-3 overflow-y-auto p-4" aria-live="polite">
            {messages.length === 0 ? (
              <div className="rounded-lg border border-gray-200 bg-gray-50 p-4 text-sm text-gray-600">
                <div className="mb-1.5 flex items-center gap-1.5 font-semibold text-gray-900">
                  <Sparkles size={15} className="text-accent-600" aria-hidden="true" />
                  <span>Drafting Assistant</span>
                </div>
                <p>
                  Working on <strong className="text-gray-900">{draft.title}</strong>.{' '}
                  {activeBlockKey
                    ? `Describe a change and it will be applied to “${activeBlockTitle ?? activeBlockKey}”.`
                    : 'This template has no AI narrative blocks to edit.'}
                </p>
              </div>
            ) : (
              messages.map((message) => (
                <div
                  key={message.id}
                  className={cn('flex items-start gap-2', message.role === 'user' && 'justify-end')}
                >
                  {message.role === 'assistant' && (
                    <div
                      className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-accent-50 text-accent-600"
                      aria-hidden="true"
                    >
                      <Sparkles size={14} />
                    </div>
                  )}
                  <div
                    className={cn(
                      'max-w-[85%] rounded-lg px-3 py-2 text-sm leading-normal',
                      message.role === 'user'
                        ? 'bg-gray-900 text-white'
                        : message.isError
                          ? 'border border-danger-600/20 bg-danger-50 text-danger-700'
                          : 'bg-gray-50 text-gray-800',
                    )}
                    role={message.isError ? 'alert' : undefined}
                  >
                    {message.role === 'user' ? (
                      <p>{message.text}</p>
                    ) : (
                      <SafeMarkdown>{message.text}</SafeMarkdown>
                    )}
                  </div>
                </div>
              ))
            )}
            {busy === 'chat' && (
              <div className="rounded-lg bg-gray-50 px-3 py-2">
                <AiProgress label="Updating the draft…" />
              </div>
            )}
          </div>

          <form
            className="flex items-center gap-2 border-t border-gray-200 p-3"
            onSubmit={sendChat}
          >
            <Input
              type="text"
              placeholder={activeBlockKey ? 'Describe a change…' : 'No editable blocks'}
              aria-label="Describe a change to the draft"
              maxLength={MAX_PROMPT_LENGTH}
              value={chatInput}
              disabled={!activeBlockKey}
              onChange={(event) => setChatInput(event.target.value)}
            />
            <Button
              type="submit"
              variant="primary"
              size="md"
              iconOnly
              disabled={!chatInput.trim() || !activeBlockKey || busy !== null}
              aria-label="Send"
            >
              <Send size={14} aria-hidden="true" />
            </Button>
          </form>
        </section>

        {/* ─── CENTER: DOCUMENT ─── */}
        <section
          className={cn(
            'min-h-0 flex-col overflow-hidden bg-gray-50 lg:flex',
            mobilePane === 'DOC' ? 'flex' : 'hidden',
          )}
          aria-label="Draft document"
        >
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-gray-200 bg-white px-4 py-2.5">
            <h2 className="truncate text-base font-semibold text-gray-900">
              {draft.title} — v{draft.version}
            </h2>
            <div className="flex items-center gap-1.5">
              <Button
                variant={sidebarTab === 'AUTHORITIES' ? 'primary' : 'secondary'}
                size="sm"
                aria-pressed={sidebarTab === 'AUTHORITIES'}
                onClick={() => {
                  setSidebarTab(sidebarTab === 'AUTHORITIES' ? 'PARTICULARS' : 'AUTHORITIES');
                  setMobilePane('DETAILS');
                }}
              >
                <Scale size={14} aria-hidden="true" />
                <span>Authorities</span>
              </Button>
              <Button
                variant="ghost"
                size="sm"
                iconOnly
                onClick={() => void copy(draft.renderedMarkdown, 'Draft copied to the clipboard')}
                aria-label="Copy draft"
                title="Copy draft"
              >
                <Copy size={15} aria-hidden="true" />
              </Button>
              <DropdownMenu
                wrapperClassName="relative"
                trigger={
                  <>
                    <Download size={14} aria-hidden="true" />
                    <span>{busy === 'export' ? 'Preparing…' : 'Download'}</span>
                    <ChevronDown size={13} aria-hidden="true" />
                  </>
                }
                triggerClassName="btn btn-secondary btn-sm"
                menuClassName="absolute top-[calc(100%+6px)] right-0 z-50 min-w-[180px] rounded-lg border border-gray-200 bg-white p-1.5 shadow-lg"
                itemClassName="rounded-md px-3 py-2 text-sm text-gray-800 hover:bg-gray-100"
                items={[
                  { key: 'pdf', label: 'PDF document', onSelect: downloadPdf },
                  { key: 'md', label: 'Markdown (.md)', onSelect: downloadMarkdown },
                ]}
              />
            </div>
          </div>

          {activeBlockKey && (
            <div className="border-b border-gray-200 bg-white px-4 py-2.5">
              <div
                className="mb-2 flex flex-wrap items-center gap-1.5"
                role="group"
                aria-label="AI edit type"
              >
                {AI_ACTIONS.map((action) => {
                  const selected = aiAction === action.id;
                  return (
                    <button
                      key={action.id}
                      type="button"
                      aria-pressed={selected}
                      className={cn(
                        'rounded-full border px-2.5 py-1 text-xs font-medium transition-colors',
                        selected
                          ? 'border-accent-600 bg-accent-50 font-semibold text-accent-700'
                          : 'border-gray-200 bg-white text-gray-600 hover:bg-gray-50',
                      )}
                      onClick={() => setAiAction(action.id)}
                    >
                      {action.label}
                    </button>
                  );
                })}
                {blockSelector}
              </div>
              <form
                className="flex items-center gap-2"
                onSubmit={(event) => {
                  event.preventDefault();
                  applyInline();
                }}
              >
                <Input
                  type="text"
                  className="h-9 flex-1"
                  placeholder="Enter instructions (e.g. 'Add that he joined on 2 September')..."
                  aria-label="Edit instructions"
                  maxLength={MAX_PROMPT_LENGTH}
                  value={inlineInstruction}
                  onChange={(event) => setInlineInstruction(event.target.value)}
                />
                <Button
                  type="submit"
                  variant="primary"
                  size="sm"
                  disabled={busy !== null || !inlineInstruction.trim()}
                >
                  {busy === 'inline' ? 'Applying…' : 'Apply'}
                </Button>
              </form>
            </div>
          )}

          <div className="flex-1 overflow-y-auto p-4 sm:p-6">
            <article className="paper prose mx-auto max-w-[760px] text-base leading-relaxed text-gray-800 [&_h1]:mt-5 [&_h1]:mb-3 [&_h1]:text-xl [&_h1]:font-bold [&_h1]:text-gray-900 [&_h2]:mt-4 [&_h2]:mb-2 [&_h2]:text-lg [&_h2]:font-semibold [&_h2]:text-gray-900 [&_li]:mb-1.5 [&_ol]:mb-3 [&_ol]:list-decimal [&_ol]:pl-5 [&_p]:mb-3 [&_strong]:font-semibold [&_strong]:text-gray-900 [&_ul]:mb-3 [&_ul]:list-disc [&_ul]:pl-5">
              <SafeMarkdown
                components={{
                  p: ({ children }) => {
                    const text = textOf(children);
                    if (text.includes('[AI DRAFT BLOCK:')) {
                      return (
                        <div className="my-4 rounded-lg border border-accent-100 bg-accent-50 p-4">
                          <div className="mb-1.5 flex items-center gap-1.5 text-xs font-semibold text-accent-700 uppercase">
                            <Sparkles size={14} aria-hidden="true" />
                            <span>AI Narrative Block</span>
                          </div>
                          <p className="mb-3 text-sm text-gray-700">{children}</p>
                          <Button variant="primary" size="sm" onClick={() => setPopulateOpen(true)}>
                            Draft this block now
                          </Button>
                        </div>
                      );
                    }
                    return (
                      <p
                        className={cn(
                          'mb-3 leading-relaxed',
                          text.includes('[FILL:') &&
                            'rounded-sm border-l-2 border-warning-700 bg-warning-50/50 pl-3',
                        )}
                      >
                        {children}
                      </p>
                    );
                  },
                }}
              >
                {draft.renderedMarkdown}
              </SafeMarkdown>
            </article>
            <div className="mt-4 text-center text-xs text-gray-400">
              {draft.title} · v{draft.version} · {draft.wordCount.toLocaleString('en-IN')} words ·
              Saved
            </div>
          </div>
        </section>

        {/* ─── RIGHT: SIDEBAR ─── */}
        <aside
          className={cn(
            'min-h-0 flex-col overflow-hidden border-gray-200 bg-white lg:flex lg:border-l',
            mobilePane === 'DETAILS' ? 'flex' : 'hidden',
          )}
          aria-label="Draft details"
        >
          <div className="border-b border-gray-200 p-3">
            <TabList label="Draft sidebar" className="w-full">
              {(
                [
                  ['PARTICULARS', `Particulars (${manifest?.particulars.length ?? 0})`],
                  ['AUTHORITIES', 'Authorities'],
                  ['AI_BLOCKS', `AI Blocks (${aiBlocks.length})`],
                ] as const
              ).map(([id, label]) => (
                <Tab
                  key={id}
                  selected={sidebarTab === id}
                  className="flex-1 text-xs"
                  onClick={() => setSidebarTab(id)}
                >
                  {label}
                </Tab>
              ))}
            </TabList>
          </div>

          {sidebarTab === 'PARTICULARS' && (
            <form
              className="flex min-h-0 flex-1 flex-col overflow-hidden"
              onSubmit={saveParticulars}
            >
              <div className="flex flex-1 flex-col gap-3 overflow-y-auto p-4">
                {manifestResource.loading ? (
                  <StateView kind="loading" compact title="Loading particulars…" />
                ) : manifestResource.error ? (
                  <StateView
                    kind="error"
                    compact
                    title="Particulars unavailable"
                    text={manifestResource.error}
                  />
                ) : (
                  (manifest?.particulars ?? []).map((particular) => {
                    const value = particulars[particular.key] ?? '';
                    const uses = value ? countOccurrences(draft.renderedMarkdown, value) : 0;
                    const missing = draft.missingParticularKeys.includes(particular.key);
                    const inputId = `particular-${particular.key}`;
                    return (
                      <div
                        key={particular.key}
                        className={cn(
                          'rounded-md border p-3 transition-colors',
                          focusParticular === particular.key
                            ? 'border-accent-500 bg-accent-50/40'
                            : 'border-gray-200 bg-white',
                        )}
                      >
                        <div className="mb-1.5 flex items-center justify-between gap-2">
                          <label className="text-xs font-semibold text-gray-700" htmlFor={inputId}>
                            {particular.label}
                            {particular.required && (
                              <span className="ml-0.5 text-danger-600" aria-hidden="true">
                                *
                              </span>
                            )}
                          </label>
                          {missing ? (
                            <Badge variant="warning">Missing</Badge>
                          ) : uses > 0 ? (
                            <Badge variant="accent" title={`Used ${uses} times in the draft`}>
                              {uses}
                            </Badge>
                          ) : null}
                        </div>
                        <input
                          id={inputId}
                          ref={(element) => {
                            if (element) particularRefs.current.set(particular.key, element);
                            else particularRefs.current.delete(particular.key);
                          }}
                          type="text"
                          className="input h-9 text-sm"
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
                  })
                )}
              </div>
              <div className="border-t border-gray-200 bg-gray-50 p-3">
                <Button
                  type="submit"
                  variant="primary"
                  size="sm"
                  className="w-full"
                  disabled={busy !== null || !manifest}
                >
                  {busy === 'particulars' ? 'Saving…' : 'Save particulars'}
                </Button>
              </div>
            </form>
          )}

          {sidebarTab === 'AUTHORITIES' && (
            <div className="min-h-0 flex-1 overflow-y-auto">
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
            </div>
          )}

          {sidebarTab === 'AI_BLOCKS' && (
            <div className="flex flex-1 flex-col gap-3 overflow-y-auto p-4">
              <p className="text-xs text-gray-500">
                AI-drafted narrative sections. Locked blocks are protected from batch re-drafting.
              </p>
              <Button
                variant="primary"
                size="sm"
                className="w-full"
                disabled={busy !== null || aiBlocks.length === 0}
                onClick={() => setPopulateOpen(true)}
              >
                <Sparkles size={13} aria-hidden="true" />
                <span>Draft all unlocked blocks</span>
              </Button>
              <div className="flex flex-col gap-3">
                {aiBlocks.map((block) => {
                  const drafted = Boolean(draft.generatedAiBlocks[block.blockKey]);
                  const locked = draft.lockedAiBlockKeys.includes(block.blockKey);
                  return (
                    <div
                      key={block.blockKey}
                      className={cn(
                        'rounded-md border p-3',
                        locked ? 'border-accent-100 bg-accent-50/40' : 'border-gray-200 bg-white',
                      )}
                    >
                      <div className="mb-1.5 flex items-center justify-between gap-2">
                        <strong className="text-sm font-semibold text-gray-900">
                          {block.title}
                        </strong>
                        <Button
                          variant={locked ? 'secondary' : 'ghost'}
                          size="sm"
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
                        </Button>
                      </div>
                      <p className="mb-2.5 text-xs leading-normal text-gray-500">
                        {block.draftingInstruction}
                      </p>
                      <Button
                        variant="secondary"
                        size="sm"
                        disabled={busy !== null}
                        onClick={() => setRefineKey(block.blockKey)}
                      >
                        <Sparkles size={12} aria-hidden="true" />
                        <span>{drafted ? 'Refine with AI' : 'Draft this block'}</span>
                      </Button>
                    </div>
                  );
                })}
              </div>
            </div>
          )}
        </aside>
      </div>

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
