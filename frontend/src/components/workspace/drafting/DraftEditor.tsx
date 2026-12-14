'use client';

import {
  AlertTriangle,
  ArrowUp,
  Copy,
  Lock,
  MessageSquare,
  PanelLeftClose,
  PanelLeftOpen,
  PanelRight,
  Sparkles,
  Unlock,
  X,
} from 'lucide-react';
import {
  useCallback,
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
  type ChangeEvent,
  type FormEvent,
} from 'react';
import { AiProgress } from '@/components/ui/AiProgress';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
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
  executeBlockCommand,
  exportDraftFile,
  getDraft,
  getDraftHealth,
  getTemplate,
  importDocxDraft,
  pinPrecedent,
  refineAiBlock,
  replaceDocumentBlocks,
  safeFileName,
  updateAiBlock,
  updateCourtFormatProfile,
  updateDraftParticulars,
  type DraftExportFormat,
} from '@/lib/drafting/api';
import {
  documentBlocksToEditorHtml,
  editorHtmlToBlockMarkdown,
  editorHtmlToDocumentBlocks,
} from '@/lib/drafting/documentBlocks';
import { markdownToEditorHtml } from '@/lib/drafting/markdownBridge';
import {
  blockDisplayLabel,
  canonicalBlockKey,
  findBlockByKey,
  formatInlineCitation,
  isWeavableBlock,
  mergeWeaveApplyIntoDraft,
  primaryCitationOf,
  resolveDefaultWeaveTarget,
  withReadyToWeaveIds,
} from '@/lib/drafting/precedentWeave';
import type {
  CourtFormatProfile,
  DraftBlockCommandType,
  TemplateParticular,
  WeavePrecedentsApplyResponse,
  WorkspaceDraft,
} from '@/lib/drafting/types';
import { newMessageId, type ChatMessage } from '@/lib/workspaces/chat';
import { InspectorPane } from '../inspector/InspectorPane';
import { MAX_PROMPT_LENGTH } from '../PromptState';
import { BlockCommandPreviewDialog, type BlockCommandPreview } from './BlockCommandPreviewDialog';
import { InstructionDialog } from './DraftDialogs';
import { DraftHealthBadge, DraftHealthPanel } from './DraftHealthPanel';
import { mergeCommandIntoBlock } from './blockCommandMerge';
import { CiteLookupPopover, type CiteChoice } from './precedents/CiteLookupPopover';
import { PrecedentsPanel, type PanelWeaveRequest } from './precedents/PrecedentsPanel';
import { usePrecedentWeave } from './precedents/usePrecedentWeave';
import { WeavePrecedentPreviewDialog } from './precedents/WeavePrecedentPreviewDialog';
import { resolveCursorTarget } from './chatTarget';
import { useCompactPanels } from './useCompactPanels';
import { useDraftPopulation } from './useDraftPopulation';
import type { Editor } from '@tiptap/core';
import { LegalDraftEditor } from '@/features/draft-editor/components/LegalDraftEditor';
import { findDocumentBlockAt } from '@/features/draft-editor/extensions/DocumentBlockNode';
import {
  citeTargetBlockAt,
  type SlashCiteLookupPayload,
} from '@/features/draft-editor/extensions/SlashCommand';
import { replaceDocumentBlockInEditor } from '@/features/draft-editor/lib/documentBlockReplace';
import type { ServerBlockCommandRunner } from '@/features/draft-editor/hooks/useAiEditorActions';
import type { LegalEditorSnapshot } from '@/features/draft-editor/hooks/useLegalEditor';
import type { DraftAiCommandId } from '@/features/draft-editor/lib/legalDraftPrompts';
import type { MatterContextInfo } from '@/features/draft-editor/types/persistence';

type SidebarTab = 'PARTICULARS' | 'AUTHORITIES' | 'HEALTH';

/** The single right-hand panel: the inspector tabs, or a workbench panel in their place. */
type RightPanel = 'inspector' | 'history' | 'comments' | null;

const NO_TEMPLATE_PARTICULARS: readonly TemplateParticular[] = [];

/** Editor AI commands that run on the server (`POST .../blocks/{blockId}/command`). */
const SERVER_BLOCK_COMMANDS: Partial<Record<DraftAiCommandId, DraftBlockCommandType>> = {
  strengthen: 'STRENGTHEN',
  'make-plain': 'MAKE_PLAIN',
  'add-detail': 'ADD_DETAIL',
  'add-precedent': 'ADD_PRECEDENT',
  draft: 'DRAFT_SECTION',
};

/** Editor HTML for a server draft: one wrapper per block, or the legacy rendered Markdown. */
function editorHtmlForDraft(draft: WorkspaceDraft): string {
  return draft.documentBlocks.length > 0
    ? documentBlocksToEditorHtml(draft.documentBlocks)
    : markdownToEditorHtml(draft.renderedMarkdown);
}

interface DraftEditorProps {
  workspaceId: string;
  draft: WorkspaceDraft;
  matterContext?: MatterContextInfo;
  onDraftChanged: (draft: WorkspaceDraft) => void;
  /** Opens another server draft (e.g. the one created by a `.docx` import). */
  onOpenDraft?: (draft: WorkspaceDraft) => void;
  onBackToHub?: () => void;
}

/** Three-pane editor: assistant chat, Tiptap A4 draft editor, and particulars/authorities/AI blocks. */
/**
 * Below xl a side panel becomes a slide-over drawer: fixed to one edge, full height, at most
 * 400px wide (the full width on a phone). Callers add the edge, border and open / closed
 * translate. Sits above the app top bar and below the app's own navigation sheet.
 */
const COMPACT_DRAWER_CLASS =
  'max-xl:fixed max-xl:inset-y-0 max-xl:z-[80] max-xl:flex max-xl:w-[min(400px,100vw)] max-xl:shadow-xl max-xl:transition-[translate,visibility] max-xl:duration-200 motion-reduce:transition-none';

export function DraftEditor({
  workspaceId,
  draft,
  matterContext,
  onDraftChanged,
  onOpenDraft,
  onBackToHub,
}: DraftEditorProps) {
  const client = useApiClient();
  const showToast = useToast();
  const { copy } = useCopyToClipboard();

  const templateId = draft.templateId;
  const manifestFetcher = useCallback(
    (signal: AbortSignal) => getTemplate(client, templateId as string, signal),
    [client, templateId],
  );
  // Blank and imported drafts have no template manifest.
  const manifestResource = useAsyncResource(templateId ? manifestFetcher : null);
  const manifest = manifestResource.data ?? null;
  const aiBlocks = manifest?.aiBlocks ?? [];

  const [sidebarTab, setSidebarTab] = useState<SidebarTab>('PARTICULARS');
  // Below xl the chat and the details panel slide over the page instead of sitting beside it.
  const chatPanelRef = useRef<HTMLElement>(null);
  const detailsPanelRef = useRef<HTMLElement>(null);
  const compactPanels = useCompactPanels(chatPanelRef, detailsPanelRef);
  const showCompactPanel = compactPanels.show;
  const [desktopAssistantOpen, setDesktopAssistantOpen] = useState(true);
  const [rightPanel, setRightPanel] = useState<RightPanel>('inspector');
  const desktopDetailsOpen = rightPanel === 'inspector';
  const showInspector = useCallback(() => setRightPanel('inspector'), []);
  /** Mirrors the editor's workbench panel; closing History or Comments returns to the inspector. */
  const handleWorkbenchPanelChange = useCallback((panel: string | null) => {
    setRightPanel(panel === 'history' || panel === 'comments' ? panel : 'inspector');
  }, []);
  const [targetBlockKey, setTargetBlockKey] = useState<string | null>(null);
  const activeBlockKey = targetBlockKey ?? aiBlocks[0]?.blockKey ?? null;
  const activeBlockTitle = aiBlocks.find((b) => b.blockKey === activeBlockKey)?.title ?? null;
  const activeBlockLocked =
    activeBlockKey !== null && draft.lockedAiBlockKeys.includes(activeBlockKey);

  const [busy, setBusy] = useState<string | null>(null);
  const [populateOpen, setPopulateOpen] = useState(false);
  const [refineKey, setRefineKey] = useState<string | null>(null);

  // ─── Particulars (initialized once per draft; refreshed after saves) ────
  const [particulars, setParticulars] = useState<Record<string, string>>(draft.filledParticulars);
  const [focusParticular, setFocusParticular] = useState<string | null>(null);
  const particularRefs = useRef(new Map<string, HTMLInputElement>());
  const pinnedStatutesHeadingId = useId();
  const requiredParticularCount = (manifest?.particulars ?? []).filter((p) => p.required).length;

  /** Health chips: switch to Fields and focus that particular's input. */
  const openParticularField = useCallback(
    (key: string) => {
      setSidebarTab('PARTICULARS');
      setFocusParticular(key);
      showInspector();
      showCompactPanel('details');
    },
    [showInspector, showCompactPanel],
  );

  useEffect(() => {
    if (!focusParticular) return;
    const input = particularRefs.current.get(focusParticular);
    input?.scrollIntoView({ block: 'center' });
    input?.focus();
  }, [focusParticular, sidebarTab]);

  // ─── Server draft = single source of truth for the canvas (Pillar 3A) ─────
  // The canvas is loaded from `documentBlocks`; it is reloaded only when the server changes
  // content (AI population, commands, refine, particulars, lock), never after our own saves,
  // so typing is never interrupted by an autosave round trip.
  const draftRef = useRef(draft);
  useEffect(() => {
    draftRef.current = draft;
  }, [draft]);

  /** Pre-3A drafts with rendered text but no blocks can't be saved without losing placeholders. */
  const isLegacyDraft =
    draft.documentBlocks.length === 0 && draft.renderedMarkdown.trim().length > 0;

  const [editorLoad, setEditorLoad] = useState(() => ({
    key: 0,
    html: editorHtmlForDraft(draft),
  }));
  /** Latest canvas HTML since the last load; null when the canvas has no edits since loading. */
  const latestHtmlRef = useRef<string | null>(null);

  const reloadEditorFrom = useCallback((source: WorkspaceDraft) => {
    latestHtmlRef.current = null;
    setEditorLoad((prev) => ({ key: prev.key + 1, html: editorHtmlForDraft(source) }));
  }, []);

  /** Adopts a server response unless it is older than what we already hold. */
  const acceptServerDraft = useCallback(
    (updated: WorkspaceDraft, options: { reloadEditor: boolean }) => {
      const current = draftRef.current;
      if (updated.draftId !== current.draftId || updated.version < current.version) return;
      draftRef.current = updated;
      onDraftChanged(updated);
      if (options.reloadEditor) reloadEditorFrom(updated);
    },
    [onDraftChanged, reloadEditorFrom],
  );

  // Saves are serialized so every save diffs against the blocks returned by the previous one.
  const saveQueueRef = useRef<Promise<void>>(Promise.resolve());

  const saveCanvasNow = useCallback(
    async (html: string) => {
      const current = draftRef.current;
      if (isLegacyDraft) {
        throw new Error(
          'This draft predates section-based saving. Save particulars once to upgrade it, then edit.',
        );
      }
      if (current.populationStatus === 'POPULATING') {
        throw new Error('AI is drafting sections — edits can be saved once it finishes.');
      }
      const result = editorHtmlToDocumentBlocks(html, current.documentBlocks);
      if (!result.dirty) return;
      const saved = await replaceDocumentBlocks(client, workspaceId, current.draftId, {
        blocks: result.blocks,
      });
      // New or restored sections need wrappers with server ids, so reload in those cases only.
      acceptServerDraft(saved, {
        reloadEditor: result.createdCount > 0 || result.restoredLockedBlockIds.length > 0,
      });
      if (result.restoredLockedBlockIds.length > 0) {
        showToast('Locked sections cannot be removed — they were kept.');
      }
    },
    [acceptServerDraft, client, isLegacyDraft, showToast, workspaceId],
  );

  const enqueueSave = useCallback(
    (html: string) => {
      const next = saveQueueRef.current.catch(() => undefined).then(() => saveCanvasNow(html));
      saveQueueRef.current = next;
      return next;
    },
    [saveCanvasNow],
  );

  /** Pushes unsaved canvas edits to the server before any server-side operation on the draft. */
  const flushCanvasToServer = useCallback(async () => {
    const html = latestHtmlRef.current;
    if (html === null || isLegacyDraft) {
      await saveQueueRef.current.catch(() => undefined);
      return;
    }
    await enqueueSave(html);
  }, [enqueueSave, isLegacyDraft]);

  const applyDraft = (updated: WorkspaceDraft, message: string) => {
    acceptServerDraft(updated, { reloadEditor: true });
    showToast(message);
  };

  const run = async (label: string, action: () => Promise<void>) => {
    if (busy) return;
    setBusy(label);
    try {
      await flushCanvasToServer();
      await action();
    } catch (error) {
      showToast(getErrorMessage(error));
    } finally {
      setBusy(null);
    }
  };

  // ─── Async AI population (Pillar 3A) ────────────────────────────────────
  const handlePopulationUpdate = useCallback(
    (fresh: WorkspaceDraft) => acceptServerDraft(fresh, { reloadEditor: false }),
    [acceptServerDraft],
  );
  const handlePopulationSettled = useCallback(
    (fresh: WorkspaceDraft) => {
      reloadEditorFrom(fresh);
      showToast(
        fresh.populationStatus === 'COMPLETED'
          ? `AI sections drafted — v${fresh.version}`
          : `AI drafting failed: ${fresh.populationError ?? 'unknown error'}`,
      );
    },
    [reloadEditorFrom, showToast],
  );
  const population = useDraftPopulation({
    client,
    workspaceId,
    draft,
    onDraftUpdated: handlePopulationUpdate,
    onSettled: handlePopulationSettled,
  });
  const isPopulating = population.isPopulating;

  // ─── Draft health (refreshed on load and after every new server version) ──
  const healthTarget = useMemo(
    () => ({ draftId: draft.draftId, version: draft.version }),
    [draft.draftId, draft.version],
  );
  const healthFetcher = useCallback(
    (signal: AbortSignal) => getDraftHealth(client, workspaceId, healthTarget.draftId, signal),
    [client, healthTarget, workspaceId],
  );
  const healthResource = useAsyncResource(isPopulating ? null : healthFetcher);
  const healthReport = healthResource.data ?? null;

  // ─── Precedents: surgical weave (Preview → Apply) & `/cite` ─────────────
  const editorRef = useRef<Editor | null>(null);
  const [editorInstance, setEditorInstance] = useState<Editor | null>(null);
  const handleEditorReady = useCallback((instance: Editor | null) => {
    editorRef.current = instance;
    setEditorInstance(instance);
  }, []);

  // ─── Section-scoped chat: the cursor picks the AI section the chat rewrites ──
  const [cursorInTemplateText, setCursorInTemplateText] = useState(false);
  const lastCursorBlockIdRef = useRef<string | null>(null);
  const aiBlockKeysRef = useRef<string[]>([]);
  useEffect(() => {
    aiBlockKeysRef.current = (manifest?.aiBlocks ?? []).map((block) => block.blockKey);
  }, [manifest]);
  useEffect(() => {
    const editor = editorInstance;
    if (!editor || editor.isDestroyed) return;
    const syncTargetToCursor = () => {
      // Only while the editor has focus: clicking into the chat never changes the target.
      if (editor.isDestroyed || !editor.isFocused) return;
      const found = findDocumentBlockAt(editor.state, editor.state.selection.from);
      const result = resolveCursorTarget(
        found?.blockId ?? null,
        draftRef.current.documentBlocks,
        aiBlockKeysRef.current,
        lastCursorBlockIdRef.current,
      );
      if (result.kind === 'none') return;
      lastCursorBlockIdRef.current = result.blockId;
      if (result.nextTargetKey) setTargetBlockKey(result.nextTargetKey);
      setCursorInTemplateText(result.kind === 'template');
    };
    editor.on('selectionUpdate', syncTargetToCursor);
    editor.on('focus', syncTargetToCursor);
    return () => {
      editor.off('selectionUpdate', syncTargetToCursor);
      editor.off('focus', syncTargetToCursor);
    };
  }, [editorInstance]);
  const [precedentsRefreshKey, setPrecedentsRefreshKey] = useState(0);
  const getCurrentDraft = useCallback(() => draftRef.current, []);

  /** Merges an applied weave into the draft and swaps only the target block on the canvas. */
  const handleWeaveApplied = useCallback(
    (response: WeavePrecedentsApplyResponse) => {
      setPrecedentsRefreshKey((key) => key + 1);
      const current = draftRef.current;
      const merged = mergeWeaveApplyIntoDraft(current, response);
      if (!merged) {
        // The block is not in our copy of the draft: reload the whole draft from the server.
        getDraft(client, workspaceId, current.draftId)
          .then((fresh) => acceptServerDraft(fresh, { reloadEditor: true }))
          .catch((error: unknown) => showToast(getErrorMessage(error)));
        return;
      }
      acceptServerDraft(merged, { reloadEditor: false });
      const editor = editorRef.current;
      if (editor && replaceDocumentBlockInEditor(editor, response.updatedBlock)) {
        // The canvas now equals the server blocks; later saves diff against the merged draft.
        latestHtmlRef.current = editor.getHTML();
      } else {
        reloadEditorFrom(merged);
      }
    },
    [acceptServerDraft, client, reloadEditorFrom, showToast, workspaceId],
  );

  const weave = usePrecedentWeave({
    client,
    workspaceId,
    getDraft: getCurrentDraft,
    flushCanvas: flushCanvasToServer,
    onApplied: handleWeaveApplied,
    notify: showToast,
  });

  const weaveBlockedReason = isLegacyDraft
    ? 'This draft predates section-based editing. Save particulars once to upgrade it.'
    : isPopulating
      ? 'AI is drafting sections. Weave precedents once it finishes.'
      : null;

  const weaveTargets = useMemo(
    () => draft.documentBlocks.filter((b) => b.type === 'AI_SECTION' && isWeavableBlock(draft, b)),
    [draft],
  );
  const [chosenWeaveTargetKey, setChosenWeaveTargetKey] = useState<string | null>(null);
  const sidebarWeaveTarget = useMemo(() => {
    const chosen = findBlockByKey(draft.documentBlocks, chosenWeaveTargetKey);
    return chosen && isWeavableBlock(draft, chosen) ? chosen : resolveDefaultWeaveTarget(draft);
  }, [chosenWeaveTargetKey, draft]);
  const sidebarWeaveOptions =
    weaveTargets.length > 0 ? weaveTargets : sidebarWeaveTarget ? [sidebarWeaveTarget] : [];
  const sidebarWeaveBlockedReason =
    weaveBlockedReason ??
    (sidebarWeaveTarget ? null : 'No unlocked narrative section to weave precedents into.');

  const queuedPrecedentCount = draft.verificationReport?.readyToWeaveAuthorityIds.length ?? 0;

  const weaveFromSidebar = (request: PanelWeaveRequest) => {
    if (!sidebarWeaveTarget) return;
    void weave.startWeave({ ...request, targetBlockKey: canonicalBlockKey(sidebarWeaveTarget) });
  };

  const handleQueueChanged = useCallback(
    (ids: string[]) => {
      const updated = withReadyToWeaveIds(draftRef.current, ids);
      draftRef.current = updated;
      onDraftChanged(updated);
    },
    [onDraftChanged],
  );

  // `/cite`: the trigger text is already removed; the popup searches and then weaves or inserts.
  const [citeLookup, setCiteLookup] = useState<{
    payload: SlashCiteLookupPayload;
    anchor: { top: number; left: number };
    loadKey: number;
  } | null>(null);
  const editorLoadKeyRef = useRef(0);
  useEffect(() => {
    editorLoadKeyRef.current = editorLoad.key;
  }, [editorLoad.key]);

  const handleCiteLookup = useCallback((payload: SlashCiteLookupPayload) => {
    let anchor = { top: 120, left: 120 };
    const editor = editorRef.current;
    if (editor && !editor.isDestroyed) {
      try {
        const coords = editor.view.coordsAtPos(payload.insertPos);
        anchor = { top: coords.bottom + 6, left: coords.left };
      } catch {
        // Position no longer in the view; keep the fallback anchor.
      }
    }
    setCiteLookup({ payload, anchor, loadKey: editorLoadKeyRef.current });
  }, []);

  const closeCiteLookup = useCallback(() => setCiteLookup(null), []);

  const weaveFromCite = (choice: CiteChoice) => {
    const lookup = citeLookup;
    setCiteLookup(null);
    if (!lookup) return;
    void weave.startWeave({
      mode: 'SELECTED',
      targetBlockKey: lookup.payload.blockId,
      ...(choice.kind === 'verified'
        ? { precedentIds: [choice.hit.id] }
        : { customCitations: [choice.citation] }),
    });
  };

  const insertFromCite = (choice: CiteChoice) => {
    const lookup = citeLookup;
    setCiteLookup(null);
    const editor = editorRef.current;
    if (!lookup || !editor || editor.isDestroyed) return;
    const target = citeTargetBlockAt(editor.state, lookup.payload.insertPos);
    if (!target || target.blockId !== lookup.payload.blockId) {
      showToast('That section changed, so the citation was not inserted.');
      return;
    }
    const text =
      choice.kind === 'verified'
        ? formatInlineCitation(choice.hit.caseTitle, primaryCitationOf(choice.hit))
        : formatInlineCitation(choice.citation.caseTitle, choice.citation.citation);
    editor.chain().focus().insertContentAt(lookup.payload.insertPos, { type: 'text', text }).run();
    // Best effort: pin it so the citation firewall treats it as counsel-approved.
    pinPrecedent(
      client,
      workspaceId,
      choice.kind === 'verified'
        ? { authorityId: choice.hit.id }
        : {
            caseTitle: choice.citation.caseTitle,
            citation: choice.citation.citation,
            twoLineRatio: choice.citation.twoLineRatio ?? null,
          },
    )
      .then(() => setPrecedentsRefreshKey((key) => key + 1))
      .catch(() => showToast('Citation inserted, but it could not be pinned to the matter.'));
  };

  // ─── Court format profile (Pillar 3B) ───────────────────────────────────
  const [formatBusy, setFormatBusy] = useState(false);
  const changeCourtFormat = (profile: CourtFormatProfile) => {
    if (formatBusy || profile === draft.courtFormatProfile) return;
    setFormatBusy(true);
    updateCourtFormatProfile(client, workspaceId, draft.draftId, profile)
      .then((updated) => {
        acceptServerDraft(updated, { reloadEditor: false });
        showToast('Court format updated');
      })
      .catch((error: unknown) => showToast(`Court format not changed: ${getErrorMessage(error)}`))
      .finally(() => setFormatBusy(false));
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

  // ─── Assistant chat (memory only) ───────────────────────────────────────
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [chatInput, setChatInput] = useState('');

  /** Why the chat cannot send right now (shown as the input placeholder), or null. */
  const chatBlockedReason = isPopulating
    ? 'Wait for AI drafting to finish'
    : isLegacyDraft
      ? 'This draft predates section-based editing. Save particulars once to upgrade it.'
      : !activeBlockKey
        ? 'This template has no AI sections'
        : activeBlockLocked
          ? `${activeBlockTitle ?? 'This section'} is locked. Unlock it to let AI change it.`
          : null;

  const sendChat = (event: FormEvent) => {
    event.preventDefault();
    const instruction = chatInput.trim();
    if (!instruction || !activeBlockKey || busy || chatBlockedReason) return;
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
    flushCanvasToServer()
      .then(() => refineBlock(activeBlockKey, instruction, false))
      .then((updated) => {
        acceptServerDraft(updated, { reloadEditor: true });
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

  // ─── Canvas ↔ server blocks ─────────────────────────────────────────────
  const editorSyncKey = `${draft.draftId}:load-${editorLoad.key}`;
  const pageSize = draft.courtFormatProfile === 'HC_LEGAL' ? 'LEGAL' : 'A4';

  /** Draft text for copy / .md: the canvas when edited (placeholders kept), else the server render. */
  const currentMarkdown = () =>
    latestHtmlRef.current !== null
      ? editorHtmlToBlockMarkdown(latestHtmlRef.current)
      : draft.renderedMarkdown;

  const unpopulatedBlocksCount = aiBlocks.filter(
    (block) => !draft.generatedAiBlocks[block.blockKey],
  ).length;

  // ─── Export ─────────────────────────────────────────────────────────────
  const downloadMarkdown = () =>
    downloadBlob(
      new Blob([currentMarkdown()], { type: 'text/markdown;charset=utf-8' }),
      safeFileName(draft.title, draft.version, 'md'),
    );

  const [exporting, setExporting] = useState(false);
  const exportFromServer = async (format: DraftExportFormat) => {
    if (exporting) return;
    setExporting(true);
    try {
      // The server renders the saved blocks, so unsaved canvas edits must be saved first.
      await flushCanvasToServer();
      const current = draftRef.current;
      const { blob, filename } = await exportDraftFile(
        client,
        workspaceId,
        current.draftId,
        format,
        safeFileName(current.title, current.version, format),
      );
      downloadBlob(blob, filename);
      showToast(
        format === 'pdf'
          ? 'Exported court PDF — pending AI suggestions are not included'
          : 'Exported Word document — pending AI suggestions are not included',
      );
    } catch (error) {
      showToast(`Export failed: ${getErrorMessage(error)}`);
    } finally {
      setExporting(false);
    }
  };

  // ─── .docx import → new server draft (Pillar 3B) ────────────────────────
  const importInputRef = useRef<HTMLInputElement>(null);
  const [importing, setImporting] = useState(false);
  const handleImportFile = async (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file || importing) return;
    if (!file.name.toLowerCase().endsWith('.docx')) {
      showToast('Only Word (.docx) files can be imported.');
      return;
    }
    setImporting(true);
    try {
      const imported = await importDocxDraft(client, workspaceId, file, {
        courtFormatProfile: draft.courtFormatProfile,
      });
      showToast(
        `Imported “${imported.title}” as a new draft (${imported.documentBlocks.length} sections)`,
      );
      onOpenDraft?.(imported);
    } catch (error) {
      showToast(`Import failed: ${getErrorMessage(error)}`);
    } finally {
      setImporting(false);
    }
  };

  // ─── Ask AI → server block commands: preview, then apply (Pillar 3B) ────
  const [commandPreview, setCommandPreview] = useState<BlockCommandPreview | null>(null);
  const serverBlockCommands = useMemo<ServerBlockCommandRunner | null>(() => {
    if (isLegacyDraft) return null;
    return {
      supports: (command) => Object.hasOwn(SERVER_BLOCK_COMMANDS, command),
      run: async ({
        command,
        label,
        blockId,
        blockTitle,
        selectedText,
        customInstruction,
        signal,
      }) => {
        const serverCommand = SERVER_BLOCK_COMMANDS[command];
        if (!serverCommand) return;
        if (draftRef.current.populationStatus === 'POPULATING') {
          throw new Error('AI is still drafting sections. Try again when it finishes.');
        }
        await flushCanvasToServer();
        const current = draftRef.current;
        const block = current.documentBlocks.find((b) => b.blockId === blockId);
        if (!block) throw new Error('This section is not saved yet. Save the draft and try again.');
        if (block.locked) {
          throw new Error('This section is locked. Unlock it before using AI on it.');
        }
        const response = await executeBlockCommand(
          client,
          workspaceId,
          current.draftId,
          blockId,
          {
            command: serverCommand,
            instruction: customInstruction?.trim() || null,
            selectedText: selectedText.trim() || null,
            applyImmediately: false,
          },
          signal,
        );
        if (signal.aborted) return;
        setCommandPreview({ response, blockTitle: blockTitle ?? block.title, commandLabel: label });
      },
    };
  }, [client, flushCanvasToServer, isLegacyDraft, workspaceId]);

  const applyCommandPreview = async ({ response, blockTitle }: BlockCommandPreview) => {
    try {
      await flushCanvasToServer();
      const current = draftRef.current;
      const block = current.documentBlocks.find((b) => b.blockId === response.blockId);
      if (!block || block.locked) {
        showToast('That section is no longer editable. Nothing was changed.');
        setCommandPreview(null);
        return;
      }
      if (block.rawContent !== response.originalContent) {
        showToast('That section changed after the preview. Run the command again.');
        setCommandPreview(null);
        return;
      }
      const blocks = current.documentBlocks.map((b) =>
        b.blockId === block.blockId ? mergeCommandIntoBlock(b, response) : b,
      );
      const saved = await replaceDocumentBlocks(client, workspaceId, current.draftId, { blocks });
      acceptServerDraft(saved, { reloadEditor: true });
      setCommandPreview(null);
      showToast(`Applied to “${blockTitle ?? 'section'}” — v${saved.version}`);
    } catch (error) {
      showToast(`Not applied: ${getErrorMessage(error)}`);
    }
  };

  const blockSelector = aiBlocks.length > 1 && (
    <Select
      className="h-6 min-w-0 flex-1 truncate border-0 bg-transparent py-0 pr-6 pl-0 text-xs font-medium text-gray-900 shadow-none focus:ring-0"
      aria-label="Section the chat edits"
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
      ? 'xl:grid-cols-[260px_minmax(0,1fr)_336px] 2xl:grid-cols-[276px_minmax(0,1fr)_360px]'
      : desktopAssistantOpen
        ? 'xl:grid-cols-[276px_minmax(0,1fr)]'
        : desktopDetailsOpen
          ? 'xl:grid-cols-[minmax(0,1fr)_356px]'
          : 'xl:grid-cols-1';

  return (
    <div className="flex min-h-0 flex-1 flex-col overflow-hidden">
      {compactPanels.openPanel && (
        <button
          type="button"
          tabIndex={-1}
          aria-label="Close panel"
          className="fixed inset-0 z-[70] cursor-default bg-[#111110]/25 xl:hidden"
          onClick={compactPanels.close}
        />
      )}

      <div className={cn('grid min-h-0 flex-1 grid-cols-1 overflow-hidden', desktopGridClass)}>
        {/* ─── LEFT: CHAT ─── */}
        <section
          ref={chatPanelRef}
          tabIndex={-1}
          className={cn(
            'min-h-0 flex-col overflow-hidden border-[#e5e7eb] bg-white outline-none',
            COMPACT_DRAWER_CLASS,
            'max-xl:left-0 max-xl:border-r',
            compactPanels.openPanel === 'chat'
              ? 'max-xl:translate-x-0'
              : 'max-xl:invisible max-xl:-translate-x-full',
            'xl:border-r',
            desktopAssistantOpen ? 'xl:flex' : 'xl:hidden',
          )}
          aria-label="Chat"
        >
          <div className="flex h-[50px] shrink-0 items-center justify-between border-b border-[#e5e7eb] px-4">
            <span className="text-sm font-semibold text-gray-900">Chat</span>
            <Button
              variant="ghost"
              size="sm"
              iconOnly
              className="hidden xl:inline-flex"
              onClick={() => setDesktopAssistantOpen(false)}
              aria-label="Collapse chat"
              title="Collapse chat"
            >
              <PanelLeftClose size={15} aria-hidden="true" />
            </Button>
            <Button
              variant="ghost"
              size="sm"
              iconOnly
              className="xl:hidden"
              onClick={compactPanels.close}
              aria-label="Close chat"
              title="Close chat"
            >
              <X size={16} aria-hidden="true" />
            </Button>
          </div>
          <div className="flex flex-1 flex-col gap-4 overflow-y-auto px-4 py-4" aria-live="polite">
            {messages.length === 0 ? (
              <p className="text-sm leading-relaxed text-gray-500">
                Put your cursor in a section and describe the change. Only that section is
                rewritten. Everything else stays as it is.
              </p>
            ) : (
              messages.map((message) =>
                message.role === 'user' ? (
                  <div key={message.id} className="flex justify-end">
                    <p className="max-w-[85%] rounded-2xl bg-gray-100 px-3.5 py-2 text-sm leading-normal text-gray-900">
                      {message.text}
                    </p>
                  </div>
                ) : message.isError ? (
                  <div
                    key={message.id}
                    className="rounded-lg border border-danger-600/20 bg-danger-50 px-3 py-2 text-sm leading-normal text-danger-700"
                    role="alert"
                  >
                    <SafeMarkdown>{message.text}</SafeMarkdown>
                  </div>
                ) : (
                  <div key={message.id} className="text-sm leading-normal text-gray-800">
                    <SafeMarkdown>{message.text}</SafeMarkdown>
                  </div>
                ),
              )
            )}
            {busy === 'chat' && <AiProgress label="Updating the draft…" />}
          </div>

          <div className="flex flex-col gap-2 border-t border-[#e5e7eb] px-3 pt-3 pb-3">
            {activeBlockKey && cursorInTemplateText && (
              <p className="px-1 text-xs text-gray-500">
                This part is template text. Edit it directly on the page.
              </p>
            )}
            {activeBlockKey && (
              <div className="flex items-center gap-1.5">
                <div className="inline-flex h-7 min-w-0 flex-1 items-center gap-1 rounded-full border border-[#e5e7eb] bg-[#f8f9fa] px-3 text-xs text-gray-600">
                  <span className="shrink-0">Editing:</span>
                  {blockSelector || (
                    <span className="truncate font-medium text-gray-900">
                      {activeBlockTitle ?? activeBlockKey}
                    </span>
                  )}
                </div>
                <Button
                  variant={activeBlockLocked ? 'secondary' : 'ghost'}
                  size="sm"
                  iconOnly
                  className="rounded-full pointer-coarse:size-10"
                  aria-pressed={activeBlockLocked}
                  aria-label={
                    activeBlockLocked
                      ? `Unlock ${activeBlockTitle ?? 'this section'}`
                      : `Lock ${activeBlockTitle ?? 'this section'}`
                  }
                  title={activeBlockLocked ? 'Locked: click to unlock' : 'Unlocked: click to lock'}
                  disabled={busy !== null}
                  onClick={() => toggleLock(activeBlockKey)}
                >
                  {activeBlockLocked ? (
                    <Lock size={13} aria-hidden="true" />
                  ) : (
                    <Unlock size={13} aria-hidden="true" />
                  )}
                </Button>
              </div>
            )}
            <form
              className="flex items-center gap-1 rounded-full border border-[#e5e7eb] bg-white py-1 pr-1 pl-4 focus-within:border-gray-300"
              onSubmit={sendChat}
            >
              <Input
                type="text"
                className="h-8 min-w-0 flex-1 border-0 bg-transparent px-0 text-sm shadow-none focus:ring-0"
                placeholder={
                  chatBlockedReason ?? `Describe a change to ${activeBlockTitle ?? 'this section'}…`
                }
                aria-label="Describe a change to the section"
                maxLength={MAX_PROMPT_LENGTH}
                value={chatInput}
                disabled={chatBlockedReason !== null}
                onChange={(event) => setChatInput(event.target.value)}
              />
              <Button
                type="submit"
                variant="primary"
                size="sm"
                iconOnly
                className="shrink-0 rounded-full pointer-coarse:size-10"
                disabled={!chatInput.trim() || chatBlockedReason !== null || busy !== null}
                aria-label="Send"
              >
                <ArrowUp size={15} aria-hidden="true" />
              </Button>
            </form>
          </div>
        </section>

        {/* ─── CENTER: DOCUMENT ─── */}
        <section
          className="relative flex min-h-0 flex-col overflow-hidden bg-gray-50"
          aria-label="Draft document"
        >
          {!desktopAssistantOpen && (
            <button
              type="button"
              onClick={() => setDesktopAssistantOpen(true)}
              aria-label="Open chat"
              title="Open chat"
              className="absolute top-1/2 left-0 z-30 hidden h-14 w-5 -translate-y-1/2 items-center justify-center rounded-r-md border border-l-0 border-[#e5e7eb] bg-white text-gray-500 shadow-sm hover:bg-gray-50 hover:text-gray-900 xl:inline-flex"
            >
              <PanelLeftOpen size={13} aria-hidden="true" />
            </button>
          )}
          <LegalDraftEditor
            draftId={draft.draftId}
            title={draft.title}
            statusLabel={`v${draft.version}`}
            initialContent={editorLoad.html}
            initialPageConfig={{ pageSize }}
            smartVariableValues={particulars}
            onSmartVariablesChange={(nextVars) => {
              setParticulars((prev) => ({ ...prev, ...nextVars }));
            }}
            matterContext={matterContext}
            baselineUpdatedAt={draft.updatedAt}
            syncKey={editorSyncKey}
            onBack={onBackToHub}
            readOnly={isPopulating || isLegacyDraft || weave.applying}
            onChange={(snapshot: LegalEditorSnapshot) => {
              latestHtmlRef.current = snapshot.html;
            }}
            // Autosave and Mod-S both land here; failures surface in the save status indicator.
            onPersist={async (payload) => {
              latestHtmlRef.current = payload.html;
              await enqueueSave(payload.html);
            }}
            onImport={() => importInputRef.current?.click()}
            isImportingExternal={importing}
            serverExport={{
              onExportDocx: () => void exportFromServer('docx'),
              onExportPdf: () => void exportFromServer('pdf'),
              isExporting: exporting,
            }}
            serverBlockCommands={serverBlockCommands}
            showAiDrawer={false}
            onCiteLookup={isLegacyDraft ? undefined : handleCiteLookup}
            onEditorReady={handleEditorReady}
            extraExportItems={[
              { key: 'md', label: 'Export as Markdown (.md)', onSelect: downloadMarkdown },
            ]}
            showCaseBundle={false}
            rightPanel={rightPanel === 'history' || rightPanel === 'comments' ? rightPanel : null}
            onRightPanelChange={handleWorkbenchPanelChange}
            onWorkbenchBack={showInspector}
            moreMenuItems={
              busy !== null || aiBlocks.length === 0 || isPopulating || population.isStarting
                ? []
                : [
                    {
                      key: 'redraft-ai-sections',
                      separatorBefore: true,
                      label: (
                        <span className="inline-flex items-center gap-2">
                          <Sparkles size={14} className="text-[#6b7280]" aria-hidden="true" />
                          <span>Re-draft AI sections</span>
                        </span>
                      ),
                      onSelect: () => setPopulateOpen(true),
                    },
                  ]
            }
            headerStatusSlot={
              healthReport && (
                <button
                  type="button"
                  className="inline-flex shrink-0 items-center"
                  title="Open draft health"
                  onClick={() => {
                    setSidebarTab('HEALTH');
                    showInspector();
                    compactPanels.show('details');
                  }}
                >
                  <DraftHealthBadge report={healthReport} />
                </button>
              )
            }
            extraRightMenuItems={[
              {
                key: 'copy-draft',
                label: (
                  <span className="inline-flex items-center gap-2">
                    <Copy size={14} className="text-[#6b7280]" aria-hidden="true" />
                    <span>Copy draft</span>
                  </span>
                ),
                onSelect: () => void copy(currentMarkdown(), 'Draft copied to the clipboard'),
              },
            ]}
            extraRightControls={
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
            }
            headerTrailingSlot={
              <>
                <Button
                  variant={desktopDetailsOpen ? 'secondary' : 'ghost'}
                  size="sm"
                  iconOnly
                  className="hidden xl:inline-flex"
                  aria-pressed={desktopDetailsOpen}
                  aria-label="Toggle side panel"
                  title="Toggle side panel"
                  onClick={() =>
                    setRightPanel((current) => (current === 'inspector' ? null : 'inspector'))
                  }
                >
                  <PanelRight size={15} aria-hidden="true" />
                </Button>
                <Button
                  variant={compactPanels.openPanel === 'chat' ? 'secondary' : 'ghost'}
                  size="sm"
                  iconOnly
                  className="xl:hidden"
                  aria-pressed={compactPanels.openPanel === 'chat'}
                  aria-label="Open chat"
                  title="Chat"
                  onClick={() => compactPanels.toggle('chat')}
                >
                  <MessageSquare size={15} aria-hidden="true" />
                </Button>
                <Button
                  variant={compactPanels.openPanel === 'details' ? 'secondary' : 'ghost'}
                  size="sm"
                  iconOnly
                  className="xl:hidden"
                  aria-pressed={compactPanels.openPanel === 'details'}
                  aria-label="Open fields, authorities and health"
                  title="Fields, authorities and health"
                  onClick={() => {
                    showInspector();
                    compactPanels.toggle('details');
                  }}
                >
                  <PanelRight size={15} aria-hidden="true" />
                </Button>
              </>
            }
            bannerSlot={
              isPopulating ? (
                <div
                  className="border-b border-[#E7E7E4] bg-[#FFF8F4] px-3 py-2 sm:px-4"
                  role="status"
                >
                  <AiProgress label="Refirm is drafting the AI sections — the canvas is read-only until it finishes…" />
                </div>
              ) : isLegacyDraft ? (
                <div
                  className="flex items-center gap-2 border-b border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-950 sm:px-4"
                  role="status"
                >
                  <AlertTriangle size={13} aria-hidden="true" />
                  <span>
                    This draft predates section-based editing and is read-only. Save particulars
                    once to upgrade it.
                  </span>
                </div>
              ) : draft.populationStatus === 'FAILED' ? (
                <div
                  className="flex flex-wrap items-center justify-between gap-2 border-b border-danger-600/20 bg-danger-50 px-3 py-2 text-xs text-danger-700 sm:px-4"
                  role="alert"
                >
                  <span className="inline-flex items-center gap-1.5">
                    <AlertTriangle size={13} aria-hidden="true" />
                    <span>
                      AI drafting failed: {draft.populationError ?? 'unknown error'}. Your saved
                      text is unchanged.
                    </span>
                  </span>
                  <Button
                    variant="secondary"
                    size="sm"
                    disabled={busy !== null || population.isStarting}
                    onClick={() => setPopulateOpen(true)}
                  >
                    Retry
                  </Button>
                </div>
              ) : (
                unpopulatedBlocksCount > 0 && (
                  <div className="border-b border-[#E7E7E4] bg-[#FFF8F4]">
                    <div className="flex flex-wrap items-center gap-2 px-3 py-1.5 text-xs sm:px-4">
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
                        disabled={busy !== null || population.isStarting}
                        onClick={() => setPopulateOpen(true)}
                      >
                        Draft AI blocks
                      </Button>
                    </div>
                  </div>
                )
              )
            }
          />
        </section>

        {/* ─── RIGHT: SIDEBAR ─── */}
        <aside
          ref={detailsPanelRef}
          tabIndex={-1}
          className={cn(
            'min-h-0 flex-col overflow-hidden border-gray-200 bg-white outline-none',
            COMPACT_DRAWER_CLASS,
            'max-xl:right-0 max-xl:border-l',
            compactPanels.openPanel === 'details'
              ? 'max-xl:translate-x-0'
              : 'max-xl:invisible max-xl:translate-x-full',
            'xl:border-l',
            desktopDetailsOpen ? 'xl:flex' : 'xl:hidden',
          )}
          aria-label="Draft details"
        >
          <div className="flex items-center gap-1.5 border-b border-[#e5e7eb] px-3 py-2.5">
            <TabList label="Draft sidebar" className="w-full min-w-0 gap-1.5 bg-transparent p-0">
              {(
                [
                  ['PARTICULARS', 'Fields'],
                  [
                    'AUTHORITIES',
                    queuedPrecedentCount > 0
                      ? `Authorities (${queuedPrecedentCount})`
                      : 'Authorities',
                  ],
                  ['HEALTH', 'Health'],
                ] as const
              ).map(([id, label]) => (
                <Tab
                  key={id}
                  selected={sidebarTab === id}
                  className={cn(
                    'h-7 flex-auto justify-center border px-3 text-xs whitespace-nowrap shadow-none',
                    sidebarTab === id
                      ? 'border-[#111827] bg-[#111827] text-white'
                      : 'border-[#e5e7eb] bg-white text-gray-700 hover:bg-gray-50',
                  )}
                  onClick={() => setSidebarTab(id)}
                >
                  <span>{label}</span>
                </Tab>
              ))}
            </TabList>
            <Button
              variant="ghost"
              size="sm"
              iconOnly
              className="shrink-0 xl:hidden"
              onClick={compactPanels.close}
              aria-label="Close panel"
              title="Close"
            >
              <X size={16} aria-hidden="true" />
            </Button>
          </div>

          {sidebarTab === 'PARTICULARS' && (
            <form
              className="flex min-h-0 flex-1 flex-col overflow-hidden"
              onSubmit={saveParticulars}
            >
              <div className="flex flex-1 flex-col gap-5 overflow-y-auto px-4 py-4">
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
                  <>
                    {manifest && (
                      <p className="text-xs text-gray-500">
                        {requiredParticularCount}{' '}
                        {requiredParticularCount === 1 ? 'particular' : 'particulars'} required
                      </p>
                    )}
                    {(manifest?.particulars ?? []).map((particular) => {
                      const value = particulars[particular.key] ?? '';
                      const uses = value ? countOccurrences(draft.renderedMarkdown, value) : 0;
                      const missing = draft.missingParticularKeys.includes(particular.key);
                      const inputId = `particular-${particular.key}`;
                      return (
                        <div key={particular.key} className="flex flex-col gap-1.5">
                          <div className="flex items-center justify-between gap-2">
                            <label className="text-xs font-medium text-gray-700" htmlFor={inputId}>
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
                              <Badge variant="neutral" title={`Used ${uses} times in the draft`}>
                                {uses}× in draft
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
                            className="h-9 w-full rounded-lg border border-transparent bg-neutral-100 px-3 text-sm text-gray-900 outline-none placeholder:text-gray-400 focus:border-neutral-300 focus:bg-white"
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
                  </>
                )}
              </div>
              <div className="border-t border-[#e5e7eb] bg-white p-3">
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
            <div className="flex min-h-0 flex-1 flex-col overflow-y-auto">
              <div className="flex shrink-0 flex-col">
                <PrecedentsPanel
                  client={client}
                  workspaceId={workspaceId}
                  draft={draft}
                  refreshKey={precedentsRefreshKey}
                  weaveBlockedReason={sidebarWeaveBlockedReason}
                  weaveBusy={weave.session !== null}
                  weaveTargets={sidebarWeaveOptions}
                  weaveTargetKey={sidebarWeaveTarget ? canonicalBlockKey(sidebarWeaveTarget) : null}
                  onWeaveTargetChange={setChosenWeaveTargetKey}
                  onWeave={weaveFromSidebar}
                  onQueueChanged={handleQueueChanged}
                  notify={showToast}
                />
              </div>
              <section
                className="border-t border-[#e5e7eb]"
                aria-labelledby={pinnedStatutesHeadingId}
              >
                <h3
                  id={pinnedStatutesHeadingId}
                  className="px-4 pt-4 text-xs font-semibold text-gray-900"
                >
                  Pinned statutes
                </h3>
                <InspectorPane
                  workspaceId={workspaceId}
                  targetType="DRAFT"
                  targetId={draft.draftId}
                  statutesOnly
                />
              </section>
            </div>
          )}

          {sidebarTab === 'HEALTH' && (
            <DraftHealthPanel
              report={healthReport}
              loading={healthResource.loading}
              error={healthResource.error}
              onRetry={healthResource.reload}
              verificationReport={draft.verificationReport}
              courtFormatProfile={draft.courtFormatProfile}
              formatBusy={formatBusy}
              formatDisabled={isPopulating}
              onCourtFormatChange={changeCourtFormat}
              particulars={manifest?.particulars ?? NO_TEMPLATE_PARTICULARS}
              onFocusParticular={openParticularField}
            />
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
            // Save canvas edits first: population re-drafts only unlocked AI sections.
            await flushCanvasToServer();
            await population.start(instruction);
            setPopulateOpen(false);
            showToast('AI drafting started — this can take a minute');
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
            await flushCanvasToServer();
            const updated = await refineBlock(refineKey, instruction, lockAfter);
            setRefineKey(null);
            applyDraft(updated, `Block refined — v${updated.version}`);
          } catch (error) {
            showToast(getErrorMessage(error));
          }
        }}
      />

      <BlockCommandPreviewDialog
        preview={commandPreview}
        onClose={() => setCommandPreview(null)}
        onApply={applyCommandPreview}
      />

      <WeavePrecedentPreviewDialog
        session={weave.session}
        onClose={weave.close}
        onApply={(content) => void weave.applyWeave(content)}
        onRefresh={() => void weave.refreshPreview()}
      />

      {citeLookup && citeLookup.loadKey === editorLoad.key && (
        <CiteLookupPopover
          client={client}
          anchor={citeLookup.anchor}
          initialQuery={citeLookup.payload.query}
          blockLabel={blockDisplayLabel(
            findBlockByKey(draft.documentBlocks, citeLookup.payload.blockId),
          )}
          weaveBlockedReason={weaveBlockedReason}
          onWeave={weaveFromCite}
          onInsert={insertFromCite}
          onClose={closeCiteLookup}
        />
      )}

      <input
        ref={importInputRef}
        type="file"
        accept=".docx,application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        aria-label="Import Word (.docx) file as a new draft"
        className="hidden"
        onChange={(event) => void handleImportFile(event)}
      />
    </div>
  );
}
