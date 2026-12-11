'use client';

import {
  ChevronDown,
  ChevronUp,
  Copy,
  Lock,
  PanelLeft,
  PanelRight,
  Send,
  Sparkles,
  Unlock,
  X,
} from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import { AiProgress } from '@/components/ui/AiProgress';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Input, Select } from '@/components/ui/Field';
import { PrecedentScaleIcon } from '@/components/ui/RefirmIcons';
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
import { loadTemplateDraftOverride, saveTemplateDraftOverride } from '@/lib/drafting/blankDrafts';
import { editorHtmlToMarkdown, markdownToEditorHtml } from '@/lib/drafting/markdownBridge';
import type { WorkspaceDraft } from '@/lib/drafting/types';
import { newMessageId, type ChatMessage } from '@/lib/workspaces/chat';
import { InspectorPane } from '../inspector/InspectorPane';
import { MAX_PROMPT_LENGTH } from '../PromptState';
import { InstructionDialog } from './DraftDialogs';
import { LegalDraftEditor } from '@/features/draft-editor/components/LegalDraftEditor';
import {
  appendVersionSnapshot,
  countWordsFromText,
  extractPlainTextFromJson,
} from '@/features/draft-editor/lib/draftStorage';
import type { LegalPageConfig } from '@/features/draft-editor/extensions';
import type { LegalEditorSnapshot } from '@/features/draft-editor/hooks/useLegalEditor';
import type { MatterContextInfo } from '@/features/draft-editor/types/persistence';

type SidebarTab = 'PARTICULARS' | 'AUTHORITIES' | 'AI_BLOCKS';

const AI_ACTIONS = [
  { id: 'formal', label: 'Make formal' },
  { id: 'shorten', label: 'Shorten' },
  { id: 'stronger', label: 'Make stronger' },
  { id: 'rewrite', label: 'Rewrite' },
  { id: 'custom', label: 'Ask Refirm' },
] as const;

type AiActionId = (typeof AI_ACTIONS)[number]['id'];

interface DraftEditorProps {
  workspaceId: string;
  draft: WorkspaceDraft;
  matterContext?: MatterContextInfo;
  onDraftChanged: (draft: WorkspaceDraft) => void;
  onBackToHub?: () => void;
}

/** Three-pane editor: assistant chat, Tiptap A4 draft editor, and particulars/authorities/AI blocks. */
export function DraftEditor({
  workspaceId,
  draft,
  matterContext,
  onDraftChanged,
  onBackToHub,
}: DraftEditorProps) {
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
  const [desktopAssistantOpen, setDesktopAssistantOpen] = useState(false);
  const [desktopDetailsOpen, setDesktopDetailsOpen] = useState(true);
  const [inlineAiOpen, setInlineAiOpen] = useState(false);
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

  const preserveManualEditsBeforeVersionBump = (updated: WorkspaceDraft) => {
    if (updated.version === draft.version) return;
    const override = loadTemplateDraftOverride(draft.draftId, draft.version);
    const snapshotJson = override?.contentJson;
    if (snapshotJson) {
      const plainText = extractPlainTextFromJson(snapshotJson);
      appendVersionSnapshot(draft.draftId, {
        label: `Canvas edits before v${updated.version}`,
        trigger: 'manual',
        contentJson: snapshotJson,
        plainText,
        wordCount: override.wordCount ?? countWordsFromText(plainText),
      });
    }
  };

  const applyDraft = (updated: WorkspaceDraft, message: string) => {
    preserveManualEditsBeforeVersionBump(updated);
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
        preserveManualEditsBeforeVersionBump(updated);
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

  // ─── Tiptap A4 Document Sync (backend Markdown ↔ editable rich text + refresh persistence) ────
  const savedOverride = useMemo(
    () => loadTemplateDraftOverride(draft.draftId, draft.version),
    [draft.draftId, draft.version],
  );
  const initialEditorHtml = useMemo(
    () => savedOverride?.html ?? markdownToEditorHtml(draft.renderedMarkdown),
    [savedOverride, draft.renderedMarkdown],
  );
  const currentSyncKey = `${draft.draftId}:v${draft.version}`;
  const [localEdit, setLocalEdit] = useState<{
    syncKey: string;
    html: string;
    wordCount: number;
  } | null>(null);
  const activeEdit =
    localEdit && localEdit.syncKey === currentSyncKey
      ? localEdit
      : savedOverride?.html
        ? {
            syncKey: currentSyncKey,
            html: savedOverride.html,
            wordCount: savedOverride.wordCount ?? draft.wordCount,
          }
        : null;

  const currentMarkdown = () =>
    activeEdit ? editorHtmlToMarkdown(activeEdit.html) : draft.renderedMarkdown;

  const unpopulatedBlocksCount = aiBlocks.filter(
    (block) => !draft.generatedAiBlocks[block.blockKey],
  ).length;

  // ─── Export ─────────────────────────────────────────────────────────────
  const downloadMarkdown = () =>
    downloadBlob(
      new Blob([currentMarkdown()], { type: 'text/markdown;charset=utf-8' }),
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

  const desktopGridClass =
    desktopAssistantOpen && desktopDetailsOpen
      ? 'xl:grid-cols-[264px_minmax(0,1fr)_292px] 2xl:grid-cols-[280px_minmax(0,1fr)_308px]'
      : desktopAssistantOpen
        ? 'xl:grid-cols-[276px_minmax(0,1fr)]'
        : desktopDetailsOpen
          ? 'xl:grid-cols-[minmax(0,1fr)_308px]'
          : 'xl:grid-cols-1';

  return (
    <div className="flex min-h-0 flex-1 flex-col overflow-hidden">
      <div className="border-b border-gray-200 bg-gray-50 px-3 py-1.5 xl:hidden">
        <TabList label="Drafting panes" className="w-full">
          <Tab
            selected={mobilePane === 'DOC'}
            className="flex-1 text-xs"
            onClick={() => setMobilePane('DOC')}
          >
            Draft
          </Tab>
          <Tab
            selected={mobilePane === 'CHAT'}
            className="flex-1 text-xs"
            onClick={() => setMobilePane('CHAT')}
          >
            Assistant
          </Tab>
          <Tab
            selected={mobilePane === 'DETAILS'}
            className="flex-1 text-xs"
            onClick={() => setMobilePane('DETAILS')}
          >
            Details
          </Tab>
        </TabList>
      </div>

      <div className={cn('grid min-h-0 flex-1 grid-cols-1 overflow-hidden', desktopGridClass)}>
        {/* ─── LEFT: ASSISTANT ─── */}
        <section
          className={cn(
            'min-h-0 flex-col overflow-hidden border-gray-200 bg-white xl:border-r',
            mobilePane === 'CHAT' ? 'flex' : 'hidden',
            desktopAssistantOpen ? 'xl:flex' : 'xl:hidden',
          )}
          aria-label="Drafting assistant"
        >
          <div className="hidden items-center justify-between border-b border-gray-200 px-3 py-2 xl:flex">
            <span className="inline-flex items-center gap-1.5 text-xs font-semibold text-gray-900">
              <Sparkles size={13} className="text-accent-600" aria-hidden="true" />
              <span>Assistant</span>
            </span>
            <button
              type="button"
              onClick={() => setDesktopAssistantOpen(false)}
              aria-label="Hide drafting assistant"
              title="Hide drafting assistant"
              className="inline-flex h-6 w-6 items-center justify-center rounded-md text-gray-500 hover:bg-gray-100 hover:text-gray-800"
            >
              <X size={14} aria-hidden="true" />
            </button>
          </div>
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
            'min-h-0 flex-col overflow-hidden bg-gray-50 xl:flex',
            mobilePane === 'DOC' ? 'flex' : 'hidden',
          )}
          aria-label="Draft document"
        >
          <LegalDraftEditor
            draftId={draft.draftId}
            title={draft.title}
            statusLabel={`v${draft.version}`}
            initialStatus={savedOverride?.status ?? 'Draft'}
            initialContent={savedOverride?.contentJson ?? initialEditorHtml}
            initialPageConfig={savedOverride?.pageConfig}
            smartVariableValues={savedOverride?.variableValues ?? particulars}
            onSmartVariablesChange={(nextVars) => {
              setParticulars((prev) => ({ ...prev, ...nextVars }));
            }}
            matterContext={matterContext}
            baselineUpdatedAt={savedOverride?.updatedAt ?? draft.updatedAt}
            syncKey={currentSyncKey}
            onBack={onBackToHub}
            onChange={(snapshot: LegalEditorSnapshot) => {
              setLocalEdit({
                syncKey: currentSyncKey,
                html: snapshot.html,
                wordCount: snapshot.wordCount,
              });
              saveTemplateDraftOverride(draft.draftId, draft.version, {
                html: snapshot.html,
                contentJson: snapshot.json,
                wordCount: snapshot.wordCount,
              });
            }}
            onPageConfigChange={(config: LegalPageConfig) => {
              saveTemplateDraftOverride(draft.draftId, draft.version, { pageConfig: config });
            }}
            onPersist={(payload) => {
              setLocalEdit({
                syncKey: currentSyncKey,
                html: payload.html,
                wordCount: payload.wordCount,
              });
              saveTemplateDraftOverride(draft.draftId, draft.version, {
                status: payload.status,
                html: payload.html,
                contentJson: payload.contentJson,
                wordCount: payload.wordCount,
                pageConfig: payload.pageSetup,
                variableValues: payload.variableValues,
              });
            }}
            onSave={(snapshot: LegalEditorSnapshot) => {
              setLocalEdit({
                syncKey: currentSyncKey,
                html: snapshot.html,
                wordCount: snapshot.wordCount,
              });
              saveTemplateDraftOverride(draft.draftId, draft.version, {
                html: snapshot.html,
                contentJson: snapshot.json,
                wordCount: snapshot.wordCount,
              });
              showToast('Draft edits saved locally');
            }}
            extraExportItems={[
              { key: 'md', label: 'Export as Markdown (.md)', onSelect: downloadMarkdown },
            ]}
            extraRightControls={
              <>
                <Button
                  variant={desktopAssistantOpen ? 'primary' : 'ghost'}
                  size="sm"
                  className="hidden xl:inline-flex"
                  aria-pressed={desktopAssistantOpen}
                  title="Toggle Drafting Assistant"
                  onClick={() => setDesktopAssistantOpen((open) => !open)}
                >
                  <PanelLeft size={14} aria-hidden="true" />
                  <span className="hidden 2xl:inline">Assistant</span>
                </Button>
                <Button
                  variant={desktopDetailsOpen ? 'primary' : 'ghost'}
                  size="sm"
                  className="hidden xl:inline-flex"
                  aria-pressed={desktopDetailsOpen}
                  title="Toggle Particulars & Details"
                  onClick={() => setDesktopDetailsOpen((open) => !open)}
                >
                  <PanelRight size={14} aria-hidden="true" />
                  <span className="hidden 2xl:inline">Details</span>
                </Button>
                <Button
                  variant={
                    sidebarTab === 'AUTHORITIES' && desktopDetailsOpen ? 'primary' : 'secondary'
                  }
                  size="sm"
                  aria-pressed={sidebarTab === 'AUTHORITIES' && desktopDetailsOpen}
                  onClick={() => {
                    const nextTab = sidebarTab === 'AUTHORITIES' ? 'PARTICULARS' : 'AUTHORITIES';
                    setSidebarTab(nextTab);
                    setDesktopDetailsOpen(true);
                    setMobilePane('DETAILS');
                  }}
                >
                  <PrecedentScaleIcon size={14} aria-hidden="true" />
                  <span className="hidden sm:inline">Authorities</span>
                </Button>
                <Button
                  variant="ghost"
                  size="sm"
                  iconOnly
                  onClick={() => void copy(currentMarkdown(), 'Draft copied to the clipboard')}
                  aria-label="Copy draft"
                  title="Copy draft"
                >
                  <Copy size={15} aria-hidden="true" />
                </Button>
              </>
            }
            bannerSlot={
              (activeBlockKey || unpopulatedBlocksCount > 0) && (
                <div className="border-b border-[#E7E7E4] bg-[#FFF8F4]">
                  <div className="flex flex-wrap items-center justify-between gap-2 px-3 py-1.5 text-xs sm:px-4">
                    <div className="flex min-w-0 items-center gap-2">
                      {unpopulatedBlocksCount > 0 ? (
                        <>
                          <span className="inline-flex items-center gap-1.5 font-medium text-[#6B2D17]">
                            <Sparkles
                              size={13}
                              className="shrink-0 text-[#963417]"
                              aria-hidden="true"
                            />
                            <span>
                              {unpopulatedBlocksCount} AI{' '}
                              {unpopulatedBlocksCount === 1 ? 'section' : 'sections'} ready
                            </span>
                          </span>
                          <Button
                            variant="primary"
                            size="sm"
                            disabled={busy !== null}
                            onClick={() => setPopulateOpen(true)}
                          >
                            Draft AI blocks
                          </Button>
                        </>
                      ) : (
                        activeBlockTitle && (
                          <span className="truncate text-[#3A3A3A]/75">
                            Section: <strong className="text-[#111110]">{activeBlockTitle}</strong>
                          </span>
                        )
                      )}
                    </div>

                    {activeBlockKey && (
                      <button
                        type="button"
                        aria-expanded={inlineAiOpen}
                        onClick={() => setInlineAiOpen((open) => !open)}
                        className="inline-flex shrink-0 cursor-pointer items-center gap-1 rounded-full border border-[#E7E7E4] bg-white px-2.5 py-1 text-[11.5px] font-medium text-[#111110] transition-colors hover:border-[#963417]/35 hover:text-[#963417]"
                      >
                        <Sparkles size={12} className="text-[#963417]" aria-hidden="true" />
                        <span>Quick AI edit</span>
                        {inlineAiOpen ? (
                          <ChevronUp size={12} aria-hidden="true" />
                        ) : (
                          <ChevronDown size={12} aria-hidden="true" />
                        )}
                      </button>
                    )}
                  </div>

                  {activeBlockKey && inlineAiOpen && (
                    <div className="border-t border-[#E7E7E4]/80 bg-white px-3 py-2 sm:px-4">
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
                                'rounded-full border px-2.5 py-0.5 text-xs font-medium transition-colors',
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
                          className="h-8 flex-1"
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
                </div>
              )
            }
          />
        </section>

        {/* ─── RIGHT: SIDEBAR ─── */}
        <aside
          className={cn(
            'min-h-0 flex-col overflow-hidden border-gray-200 bg-white xl:border-l',
            mobilePane === 'DETAILS' ? 'flex' : 'hidden',
            desktopDetailsOpen ? 'xl:flex' : 'xl:hidden',
          )}
          aria-label="Draft details"
        >
          <div className="border-b border-gray-200 p-2">
            <TabList label="Draft sidebar" className="w-full gap-1">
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
                  className="min-w-0 flex-1 justify-center truncate px-1.5 text-[11px]"
                  onClick={() => setSidebarTab(id)}
                >
                  <span className="truncate">{label}</span>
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
