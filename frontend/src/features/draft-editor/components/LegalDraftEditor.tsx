'use client';

import type { Content, Editor } from '@tiptap/core';
import { useEditorState } from '@tiptap/react';
import { HelpCircle, RotateCcw, X } from 'lucide-react';
import {
  useCallback,
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
  type ChangeEvent,
  type ReactNode,
} from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogBody, DialogCard, DialogFooter, DialogHeader } from '@/components/ui/Dialog';
import type { DropdownMenuItem } from '@/components/ui/DropdownMenu';
import { useToast } from '@/components/ui/Toast';
import { countWords } from '@/lib/drafting/markdownBridge';
import type { LegalPageConfig, SlashAiCommandPayload, SlashCiteLookupPayload } from '../extensions';
import { useAiEditorActions, type ServerBlockCommandRunner } from '../hooks/useAiEditorActions';
import { useCollaboration } from '../hooks/useCollaboration';
import { useDraftComments } from '../hooks/useDraftComments';
import { useDraftPersistence } from '../hooks/useDraftPersistence';
import { useLegalEditor, type LegalEditorSnapshot } from '../hooks/useLegalEditor';
import { clauseToTiptapNodes, type LegalClause } from '../lib/clauseLibrary';
import { downloadBlob, exportTiptapToDocx, sanitizeDocxFilename } from '../lib/docxExport';
import { importDocxFile, type DocxImportResult } from '../lib/docxImport';
import {
  loadCustomBundleItems,
  mapMatterToSmartVariables,
  matterDocumentsToBundleItems,
  saveCustomBundleItems,
} from '../lib/draftStorage';
import type { DraftAiCommandId } from '../lib/legalDraftPrompts';
import { buildPrintableHtml, exportToPdf, printHtmlDocument } from '../lib/pdfExport';
import { DRAWER_ONLY_SLASH_COMMAND_IDS } from '../lib/slashCommands';
import type { PendingCommentSelection } from '../types/comments';
import type {
  CaseBundleItem,
  DraftDocumentPayload,
  DraftStatus,
  DraftVersionSnapshot,
  MatterContextInfo,
} from '../types/persistence';
import { ClauseLibraryModal } from './ClauseLibraryModal';
import { DocumentOutline } from './DocumentOutline';
import { EditorCanvas } from './EditorCanvas';
import { EditorErrorBoundary } from './EditorErrorBoundary';
import { FormattingToolbar } from './FormattingToolbar';
import { KeyboardShortcutsDialog } from './KeyboardShortcutsDialog';
import { PageSetupDialog } from './PageSetupDialog';
import { ReviewSuggestionBar } from './ReviewSuggestionBar';
import { SelectionBubbleMenu } from './SelectionBubbleMenu';
import { AiAssistantDrawer } from './SidePanels/AiAssistantDrawer';
import { CaseBundlePanel } from './SidePanels/CaseBundlePanel';
import { CommentsPanel } from './SidePanels/CommentsPanel';
import { VersionHistoryPanel } from './SidePanels/VersionHistoryPanel';
import { SmartVariablePickerDialog } from './SmartVariablePickerDialog';
import { TopActionBar, type RightWorkbenchPanel } from './TopActionBar';
import { VersionDiffDialog } from './VersionDiffDialog';

export type { LegalEditorSnapshot };

export interface LegalDraftEditorProps {
  draftId?: string;
  title: string;
  onTitleChange?: (title: string) => void;
  statusLabel?: string;
  initialStatus?: DraftStatus;
  onStatusChange?: (status: DraftStatus) => void;
  initialContent: Content | string;
  initialPageConfig?: Partial<LegalPageConfig>;
  smartVariableValues?: Record<string, string>;
  onSmartVariablesChange?: (values: Record<string, string>) => void;
  matterContext?: MatterContextInfo;
  baselineUpdatedAt?: string | null;
  syncKey?: string | number;
  placeholder?: string;
  isSaving?: boolean;
  onBack?: () => void;
  onSave?: (snapshot: LegalEditorSnapshot) => void;
  onPersist?: (payload: DraftDocumentPayload) => Promise<void> | void;
  onChange?: (snapshot: LegalEditorSnapshot) => void;
  onPageConfigChange?: (config: LegalPageConfig) => void;
  onAiCommand?: (payload: SlashAiCommandPayload) => void;
  onImport?: () => void;
  onExport?: () => void;
  extraExportItems?: DropdownMenuItem[];
  onAskAi?: () => void;
  /** Header controls rendered before the Export menu (e.g. Copy). */
  extraRightControls?: ReactNode;
  /** Menu versions of `extraRightControls`, listed in More when the header is narrow. */
  extraRightMenuItems?: DropdownMenuItem[];
  /** Header slot rendered after the save status (e.g. a health pill). */
  headerStatusSlot?: ReactNode;
  /** Header slot rendered after the More menu (e.g. a side panel toggle). */
  headerTrailingSlot?: ReactNode;
  /** Extra items appended to the header's More menu. */
  moreMenuItems?: DropdownMenuItem[];
  /** Lists `Case bundle` in the header's More menu (default true). */
  showCaseBundle?: boolean;
  /**
   * Controlled right workbench panel. When omitted the editor keeps its own state, so callers
   * such as the blank-draft editor are unaffected.
   */
  rightPanel?: RightWorkbenchPanel;
  /** Receives every right-panel change when `rightPanel` is controlled. */
  onRightPanelChange?: (panel: RightWorkbenchPanel) => void;
  /** Shows a "Back" button at the top of History and Comments that calls this. */
  onWorkbenchBack?: () => void;
  bannerSlot?: ReactNode;
  /** Blocks all canvas edits (e.g. while the server is populating AI sections). */
  readOnly?: boolean;
  /** Server drafts: routes supported AI rewrite commands to the backend block command API. */
  serverBlockCommands?: ServerBlockCommandRunner | null;
  /** Server drafts: replaces client-side PDF / Word export with the server court export. */
  serverExport?: {
    onExportDocx: () => void;
    onExportPdf: () => void;
    isExporting: boolean;
  } | null;
  /** Shows the import action as busy when `onImport` is handled by the parent. */
  isImportingExternal?: boolean;
  /**
   * Shows the client-side AI Assistant drawer, its `Ask AI` toolbar button, the selection
   * bubble's free-form `Ask AI…` prompt and the drawer-only `/summarize` / `/review` slash
   * commands (default true). Server drafts pass false: those surfaces call the local
   * `/api/drafts/ai-command` route, while server block commands and `/cite` stay available.
   */
  showAiDrawer?: boolean;
  /** Server drafts: handles `/cite` (omit to keep `/cite` out of the slash menu). */
  onCiteLookup?: (payload: SlashCiteLookupPayload) => void;
  /**
   * Receives the editor instance (null on teardown) so a server draft can update one block in
   * place after a server-side change, without reloading the canvas.
   */
  onEditorReady?: (editor: Editor | null) => void;
}

interface PendingDocxImport extends DocxImportResult {
  filename: string;
}

/**
 * Full Refirm Legal Draft Editor (Phases 1–6):
 * Tiptap v3 paginated A4 canvas, `/` Slash Commands, `.docx`/Gotenberg PDF Import/Export,
 * Redline-First Tracked Changes + SSE AI Assistant, Case Bundle Smart Variables & Grounding,
 * 1.5s Debounced Tiptap JSON Autosave + Crash Recovery, and Version History Diff Viewer.
 */
export function LegalDraftEditor({
  draftId = 'default-draft',
  title,
  onTitleChange,
  statusLabel = 'Draft',
  initialStatus = 'Draft',
  onStatusChange,
  initialContent,
  initialPageConfig,
  smartVariableValues,
  onSmartVariablesChange,
  matterContext,
  baselineUpdatedAt,
  syncKey,
  placeholder,
  isSaving = false,
  onBack,
  onSave,
  onPersist,
  onChange,
  onPageConfigChange,
  onAiCommand,
  onImport,
  onExport,
  extraExportItems,
  onAskAi,
  extraRightControls,
  extraRightMenuItems,
  headerStatusSlot,
  headerTrailingSlot,
  moreMenuItems,
  showCaseBundle = true,
  rightPanel,
  onRightPanelChange,
  onWorkbenchBack,
  bannerSlot,
  readOnly = false,
  serverBlockCommands = null,
  serverExport = null,
  isImportingExternal = false,
  showAiDrawer = true,
  onCiteLookup,
  onEditorReady,
}: LegalDraftEditorProps) {
  const showToast = useToast();
  const importDialogTitleId = useId();

  const [outlineOpen, setOutlineOpen] = useState(false);
  const [internalRightPanel, setInternalRightPanel] = useState<RightWorkbenchPanel>(null);
  const isRightPanelControlled = rightPanel !== undefined;
  const activeRightPanel: RightWorkbenchPanel = isRightPanelControlled
    ? rightPanel
    : internalRightPanel;
  const setActiveRightPanel = useCallback(
    (next: RightWorkbenchPanel | ((current: RightWorkbenchPanel) => RightWorkbenchPanel)) => {
      if (isRightPanelControlled) {
        onRightPanelChange?.(typeof next === 'function' ? next(rightPanel) : next);
      } else {
        setInternalRightPanel(next);
      }
    },
    [isRightPanelControlled, onRightPanelChange, rightPanel],
  );
  const [pageSetupOpen, setPageSetupOpen] = useState(false);
  const [clauseModalOpen, setClauseModalOpen] = useState(false);
  const [variableModalOpen, setVariableModalOpen] = useState(false);
  const [isImporting, setIsImporting] = useState(false);
  const [isExporting, setIsExporting] = useState(false);
  const [pendingImport, setPendingImport] = useState<PendingDocxImport | null>(null);
  const [inspectingVersion, setInspectingVersion] = useState<DraftVersionSnapshot | null>(null);
  const [pendingComment, setPendingComment] = useState<PendingCommentSelection | null>(null);
  const [shortcutsOpen, setShortcutsOpen] = useState(false);
  const [editorResetCount, setEditorResetCount] = useState(0);

  const collab = useCollaboration(draftId);

  const [draftStatus, setDraftStatus] = useState<DraftStatus>(initialStatus);
  const [variableValues, setVariableValues] = useState<Record<string, string>>(() =>
    mapMatterToSmartVariables(matterContext, smartVariableValues ?? {}),
  );
  const [customBundleItems, setCustomBundleItems] = useState<CaseBundleItem[]>([]);
  const [disabledMatterIds, setDisabledMatterIds] = useState<string[]>([]);

  useEffect(() => {
    const loaded = loadCustomBundleItems(draftId);
    queueMicrotask(() => {
      setCustomBundleItems(loaded);
      setDisabledMatterIds([]);
      setDraftStatus(initialStatus);
    });
  }, [draftId, initialStatus]);

  useEffect(() => {
    const mapped = mapMatterToSmartVariables(matterContext, smartVariableValues ?? {});
    queueMicrotask(() => {
      setVariableValues(mapped);
    });
  }, [matterContext, smartVariableValues]);

  const fileInputRef = useRef<HTMLInputElement>(null);
  const clauseInsertPosRef = useRef<number | null>(null);
  const variableInsertPosRef = useRef<number | null>(null);
  const aiCommandHandlerRef = useRef<((payload: SlashAiCommandPayload) => void) | null>(null);

  const mergedBundleItems = useMemo<CaseBundleItem[]>(() => {
    const disabledSet = new Set(disabledMatterIds);
    const matterItems = matterDocumentsToBundleItems(matterContext).map((item) => ({
      ...item,
      includedInAi: disabledSet.has(item.id) ? false : item.includedInAi,
    }));
    return [...customBundleItems, ...matterItems];
  }, [customBundleItems, disabledMatterIds, matterContext]);

  const handleDefaultAiCommand = useCallback((payload: SlashAiCommandPayload) => {
    aiCommandHandlerRef.current?.(payload);
  }, []);

  const openClauseModalAt = useCallback((insertPos: number | null) => {
    clauseInsertPosRef.current = insertPos;
    setClauseModalOpen(true);
  }, []);

  const openVariableModalAt = useCallback((insertPos: number | null) => {
    variableInsertPosRef.current = insertPos;
    setVariableModalOpen(true);
  }, []);

  const { editor, isDirty, tocItems, pageConfig, updatePageConfig, markSaved } = useLegalEditor({
    initialContent,
    initialPageConfig,
    smartVariableValues: variableValues,
    collaboration: collab.binding,
    collaborationSynced: collab.synced,
    collaborationUser: collab.currentUser,
    syncKey,
    placeholder,
    onChange,
    onPageConfigChange,
    onAiCommand: handleDefaultAiCommand,
    onOpenClauseLibrary: (pos) => openClauseModalAt(pos),
    onOpenSmartVariablePicker: (pos) => openVariableModalAt(pos),
    onCiteLookup,
    // Summarize / Review render only in the AI Assistant drawer, so hide them with it.
    hiddenSlashCommands: showAiDrawer ? undefined : DRAWER_ONLY_SLASH_COMMAND_IDS,
  });

  const onEditorReadyRef = useRef(onEditorReady);
  useEffect(() => {
    onEditorReadyRef.current = onEditorReady;
  }, [onEditorReady]);
  useEffect(() => {
    onEditorReadyRef.current?.(editor ?? null);
    return () => onEditorReadyRef.current?.(null);
  }, [editor]);

  const comments = useDraftComments({
    draftId,
    editor,
    onFocusCommentsPanel: () => setActiveRightPanel('comments'),
  });

  const persistence = useDraftPersistence({
    draftId,
    matterId: matterContext?.workspaceId,
    editor,
    title,
    status: draftStatus,
    pageSetup: pageConfig,
    variableValues,
    baselineUpdatedAt,
    onPersist: async (payload) => {
      if (onPersist) {
        await onPersist(payload);
      } else if (onSave) {
        onSave({
          html: payload.html,
          json: payload.contentJson,
          text: payload.plainText,
          wordCount: payload.wordCount,
          characterCount: payload.plainText.length,
        });
      }
      markSaved();
    },
    onRestoreState: () => {
      setInspectingVersion(null);
    },
    onRecoverDraft: (payload) => {
      if (payload.title && onTitleChange) onTitleChange(payload.title);
      if (payload.status) {
        setDraftStatus(payload.status);
        onStatusChange?.(payload.status);
      }
      if (payload.variableValues) {
        setVariableValues(payload.variableValues);
        onSmartVariablesChange?.(payload.variableValues);
      }
      if (payload.pageSetup) {
        updatePageConfig(payload.pageSetup);
      }
    },
    onNotify: showToast,
  });

  // Keep the canvas read-only while the parent forbids edits (server population in progress).
  useEffect(() => {
    if (!editor || editor.isDestroyed) return;
    if (editor.isEditable === !readOnly) return;
    editor.setEditable(!readOnly, false);
  }, [editor, readOnly]);

  const ai = useAiEditorActions({
    draftId,
    editor,
    serverBlockCommands,
    matterVariables: variableValues,
    caseBundle: mergedBundleItems,
    onOpenAiDrawer: showAiDrawer ? () => setActiveRightPanel('ai') : undefined,
    onNotify: showToast,
  });

  useEffect(() => {
    aiCommandHandlerRef.current = (payload: SlashAiCommandPayload) => {
      if (onAiCommand) {
        onAiCommand(payload);
        return;
      }
      void ai.runCommand({
        command: payload.commandId as DraftAiCommandId,
        label: payload.label,
      });
    };
  }, [ai, onAiCommand]);

  useEffect(() => {
    const handleGlobalShortcuts = (event: KeyboardEvent) => {
      if (
        (event.metaKey || event.ctrlKey) &&
        !event.altKey &&
        !event.shiftKey &&
        event.key === '/'
      ) {
        event.preventDefault();
        setShortcutsOpen((open) => !open);
      }
    };
    window.addEventListener('keydown', handleGlobalShortcuts);
    return () => window.removeEventListener('keydown', handleGlobalShortcuts);
  }, []);

  const getEmergencySnapshot = useCallback(() => {
    if (!editor || editor.isDestroyed) return null;
    try {
      return {
        contentJson: editor.getJSON(),
        plainText: editor.getText(),
        html: editor.getHTML(),
      };
    } catch {
      return null;
    }
  }, [editor]);

  const counts = useEditorState({
    editor,
    selector: (ctx) => {
      const instance = ctx.editor;
      if (!instance) return { words: 0, characters: 0 };
      const storageCount = instance.storage.characterCount;
      const text = instance.getText();
      return {
        words: storageCount ? storageCount.words() : countWords(text),
        characters: storageCount ? storageCount.characters() : text.length,
      };
    },
  }) ?? { words: 0, characters: 0 };

  const toggleRightPanel = useCallback(
    (panel: Exclude<RightWorkbenchPanel, null>) => {
      if (panel === 'ai' && onAskAi) {
        onAskAi();
        return;
      }
      setActiveRightPanel((current) => (current === panel ? null : panel));
    },
    [onAskAi, setActiveRightPanel],
  );

  const handleTitleChangeWithAutosave = useCallback(
    (nextTitle: string) => {
      onTitleChange?.(nextTitle);
      persistence.scheduleAutosave({ title: nextTitle });
    },
    [onTitleChange, persistence],
  );

  const handleStatusChange = useCallback(
    (nextStatus: DraftStatus) => {
      setDraftStatus(nextStatus);
      onStatusChange?.(nextStatus);
      persistence.scheduleAutosave({ status: nextStatus });
    },
    [onStatusChange, persistence],
  );

  const handleVariableChange = useCallback(
    (key: string, value: string) => {
      const next = { ...variableValues, [key]: value };
      setVariableValues(next);
      editor?.commands.setSmartVariableValues(next);
      onSmartVariablesChange?.(next);
      persistence.scheduleAutosave({ variableValues: next });
    },
    [editor, onSmartVariablesChange, persistence, variableValues],
  );

  const handleSyncToCauseTitle = useCallback(() => {
    if (!editor) return;
    editor.commands.syncCauseTitle({
      ...(variableValues.court_name?.trim()
        ? { courtName: variableValues.court_name.trim().toUpperCase() }
        : {}),
      ...(variableValues.case_number?.trim()
        ? { caseNumber: variableValues.case_number.trim().toUpperCase() }
        : {}),
      ...(variableValues.client_name?.trim()
        ? { petitionerName: variableValues.client_name.trim() }
        : {}),
      ...(variableValues.opposite_party?.trim()
        ? { respondentName: variableValues.opposite_party.trim() }
        : {}),
    });
    showToast('Synced matter fields into Cause Title');
  }, [editor, showToast, variableValues]);

  const handleToggleBundleItem = useCallback(
    (id: string) => {
      if (id.startsWith('matter-doc-')) {
        setDisabledMatterIds((prev) =>
          prev.includes(id) ? prev.filter((item) => item !== id) : [...prev, id],
        );
        return;
      }
      setCustomBundleItems((prev) => {
        const next = prev.map((item) =>
          item.id === id ? { ...item, includedInAi: !item.includedInAi } : item,
        );
        saveCustomBundleItems(draftId, next);
        return next;
      });
    },
    [draftId],
  );

  const handleAddBundleItem = useCallback(
    (item: Omit<CaseBundleItem, 'id' | 'charCount'>) => {
      const id =
        typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
          ? `bundle-${crypto.randomUUID()}`
          : `bundle-${Date.now()}`;
      const fullItem: CaseBundleItem = {
        ...item,
        id,
        charCount: item.excerpt.length,
      };
      setCustomBundleItems((prev) => {
        const next = [fullItem, ...prev];
        saveCustomBundleItems(draftId, next);
        return next;
      });
    },
    [draftId],
  );

  const handleDeleteBundleItem = useCallback(
    (id: string) => {
      setCustomBundleItems((prev) => {
        const next = prev.filter((item) => item.id !== id);
        saveCustomBundleItems(draftId, next);
        return next;
      });
    },
    [draftId],
  );

  const focusEditorAfterDialogClose = useCallback(() => {
    requestAnimationFrame(() => {
      requestAnimationFrame(() => {
        if (editor && !editor.isDestroyed) {
          editor.commands.focus();
        }
      });
    });
  }, [editor]);

  const handleInsertClause = (clause: LegalClause) => {
    setClauseModalOpen(false);
    if (!editor) return;
    const nodes = clauseToTiptapNodes(clause);
    const savedPos = clauseInsertPosRef.current;
    clauseInsertPosRef.current = null;
    if (savedPos !== null && savedPos >= 0 && savedPos <= editor.state.doc.content.size) {
      editor.chain().insertContentAt(savedPos, nodes).run();
    } else {
      editor.chain().insertContent(nodes).run();
    }
    focusEditorAfterDialogClose();
    showToast(`Inserted "${clause.title}"`);
  };

  const applyDocxImport = (imported: PendingDocxImport, mode: 'replace' | 'insert') => {
    setPendingImport(null);
    if (!editor) return;

    if (mode === 'replace') {
      persistence.createVersionSnapshot(`Before importing ${imported.filename}`, 'pre-import');
      for (const thread of comments.threads) {
        comments.deleteThread(thread.id);
      }
      editor.commands.setContent(imported.html, { emitUpdate: true });
      const currentTitle = title.trim();
      if (
        onTitleChange &&
        (!currentTitle || currentTitle === 'Untitled Document' || currentTitle === 'Untitled Draft')
      ) {
        onTitleChange(imported.suggestedTitle);
      }
    } else {
      editor.chain().insertContent(imported.html).run();
    }

    const warningNote =
      imported.warnings.length > 0
        ? ` (${imported.warnings.length} formatting note${imported.warnings.length === 1 ? '' : 's'})`
        : '';
    showToast(`Imported "${imported.filename}"${warningNote}`);
    focusEditorAfterDialogClose();
  };

  const handleImportClick = () => {
    if (onImport) {
      onImport();
      return;
    }
    fileInputRef.current?.click();
  };

  const handleDocxFileSelected = async (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file || !editor) return;

    setIsImporting(true);
    try {
      const result = await importDocxFile(file);
      const pending: PendingDocxImport = { ...result, filename: file.name };
      const hasContent =
        editor.getText().trim().length > 0 ||
        Boolean(
          editor
            .getJSON()
            .content?.some(
              (node) =>
                node.type === 'causeTitle' ||
                node.type === 'table' ||
                node.type === 'tableOfContentsBlock' ||
                node.type === 'pageBreak' ||
                node.type === 'horizontalRule',
            ),
        );

      if (hasContent) {
        setPendingImport(pending);
      } else {
        applyDocxImport(pending, 'replace');
      }
    } catch (error) {
      showToast(error instanceof Error ? error.message : 'Unable to import Word (.docx) file.');
    } finally {
      setIsImporting(false);
    }
  };

  const handleExportDocx = async () => {
    if (!editor || isExporting) return;
    setIsExporting(true);
    try {
      const blob = await exportTiptapToDocx({
        json: editor.getJSON(),
        title,
        pageSize: pageConfig.pageSize,
        headerLeft: pageConfig.headerLeft,
        headerRight: pageConfig.headerRight,
        footerLeft: pageConfig.footerLeft,
        footerRight: pageConfig.footerRight,
        variableValues,
      });
      downloadBlob(blob, sanitizeDocxFilename(title));
      const pendingCount = ai.pendingSuggestions.length;
      showToast(
        pendingCount > 0
          ? `Exported .docx with ${pendingCount} unresolved suggestion(s) — resolve redlines before final filing.`
          : 'Exported Word document (.docx)',
      );
    } catch (error) {
      showToast(error instanceof Error ? error.message : 'Failed to export Word (.docx) file.');
    } finally {
      setIsExporting(false);
    }
  };

  const handleExportPdf = async () => {
    if (!editor || isExporting) return;
    setIsExporting(true);
    try {
      const result = await exportToPdf({
        html: editor.getHTML(),
        title,
        pageSize: pageConfig.pageSize,
        headerLeft: pageConfig.headerLeft,
        headerRight: pageConfig.headerRight,
        footerLeft: pageConfig.footerLeft,
        footerRight: pageConfig.footerRight,
        variableValues,
      });
      const pendingCount = ai.pendingSuggestions.length;
      if (pendingCount > 0) {
        showToast(
          `Exported PDF with ${pendingCount} unresolved suggestion(s) — accept or reject redlines before final filing.`,
        );
      } else {
        showToast(
          result.mode === 'gotenberg'
            ? 'Exported court-ready PDF (.pdf)'
            : 'Opened print dialog (Gotenberg offline — choose Save as PDF)',
        );
      }
    } catch (error) {
      showToast(error instanceof Error ? error.message : 'Failed to export PDF.');
    } finally {
      setIsExporting(false);
    }
  };

  const handlePrintPreview = () => {
    if (!editor) return;
    const html = buildPrintableHtml({
      html: editor.getHTML(),
      title,
      pageSize: pageConfig.pageSize,
      headerLeft: pageConfig.headerLeft,
      headerRight: pageConfig.headerRight,
      footerLeft: pageConfig.footerLeft,
      footerRight: pageConfig.footerRight,
      variableValues,
    });
    void printHtmlDocument(html);
  };

  const activeBundleCount = mergedBundleItems.filter((item) => item.includedInAi).length;
  const filledFieldCount = Object.values(variableValues).filter((v) => v.trim().length > 0).length;

  const inspectingIndex = inspectingVersion
    ? persistence.versions.findIndex((v) => v.id === inspectingVersion.id)
    : -1;
  const previousSnapshot =
    inspectingIndex >= 0 && inspectingIndex + 1 < persistence.versions.length
      ? (persistence.versions[inspectingIndex + 1] ?? null)
      : null;

  return (
    <div className="flex h-full min-h-0 flex-1 flex-col overflow-hidden bg-white">
      <input
        ref={fileInputRef}
        type="file"
        accept=".docx,application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        aria-label="Import Word (.docx) file"
        className="hidden"
        onChange={handleDocxFileSelected}
      />

      <TopActionBar
        title={title}
        onTitleChange={onTitleChange ? handleTitleChangeWithAutosave : undefined}
        statusLabel={statusLabel}
        draftStatus={draftStatus}
        onDraftStatusChange={handleStatusChange}
        saveStatus={persistence.saveStatus}
        lastSavedAt={persistence.lastSavedAt}
        saveError={persistence.saveError}
        onRetrySave={() => void persistence.flushSave()}
        isDirty={isDirty}
        isSaving={isSaving}
        isImporting={isImporting || isImportingExternal}
        isExporting={serverExport ? serverExport.isExporting : isExporting}
        onBack={onBack}
        onSave={() => void persistence.flushSave()}
        onImport={handleImportClick}
        onExportDocx={serverExport ? serverExport.onExportDocx : () => void handleExportDocx()}
        onExportPdf={serverExport ? serverExport.onExportPdf : () => void handleExportPdf()}
        onPrintPreview={handlePrintPreview}
        extraExportItems={extraExportItems}
        onExport={onExport}
        activeRightPanel={activeRightPanel}
        onToggleRightPanel={toggleRightPanel}
        showAskAi={showAiDrawer}
        caseBundleCount={activeBundleCount}
        showCaseBundle={showCaseBundle}
        versionCount={persistence.versions.length}
        openCommentCount={comments.openCount}
        collabEnabled={collab.enabled}
        collabStatus={collab.status}
        collabUsers={collab.activeUsers}
        suggestingMode={ai.suggestingMode}
        onToggleSuggestingMode={ai.toggleSuggestingMode}
        pendingSuggestionCount={ai.pendingSuggestions.length}
        outlineOpen={outlineOpen}
        onToggleOutline={() => setOutlineOpen((open) => !open)}
        onOpenPageSetup={() => setPageSetupOpen(true)}
        moreMenuItems={moreMenuItems}
        statusSlot={headerStatusSlot}
        extraRightControls={extraRightControls}
        extraRightMenuItems={extraRightMenuItems}
        trailingSlot={headerTrailingSlot}
      />

      {persistence.recoveryOffer && (
        <div
          role="status"
          className="flex flex-wrap items-center justify-between gap-2 border-b border-amber-200 bg-amber-50/90 px-4 py-2 text-xs text-amber-950"
        >
          <span>Unsaved edits from a previous session were found in local recovery storage.</span>
          <div className="flex items-center gap-1.5">
            <Button variant="primary" size="sm" onClick={persistence.applyRecovery}>
              <RotateCcw size={12} aria-hidden="true" />
              <span>Restore unsaved changes</span>
            </Button>
            <Button variant="ghost" size="sm" onClick={persistence.discardRecovery}>
              <X size={12} aria-hidden="true" />
              <span>Discard</span>
            </Button>
          </div>
        </div>
      )}

      {bannerSlot}

      <FormattingToolbar
        editor={editor}
        onOpenPageSetup={() => setPageSetupOpen(true)}
        onOpenClauseLibrary={() => openClauseModalAt(editor?.state.selection.from ?? null)}
        onOpenSmartVariablePicker={() => openVariableModalAt(editor?.state.selection.from ?? null)}
      />

      <EditorErrorBoundary
        key={editorResetCount}
        draftId={draftId}
        title={title}
        getEmergencySnapshot={getEmergencySnapshot}
        onReset={() => setEditorResetCount((count) => count + 1)}
      >
        <ReviewSuggestionBar
          isStreaming={ai.isStreaming}
          activeCommandLabel={ai.activeCommandLabel}
          streamedText={ai.streamedText}
          onStopStreaming={ai.stopStreaming}
          suggestions={ai.pendingSuggestions}
          activeSuggestionId={ai.activeSuggestionId}
          onNavigate={ai.navigateSuggestion}
          onAccept={ai.acceptSuggestion}
          onReject={ai.rejectSuggestion}
          onAcceptAll={ai.acceptAllSuggestions}
          onRejectAll={ai.rejectAllSuggestions}
        />

        <SelectionBubbleMenu
          editor={editor}
          isStreaming={ai.isStreaming}
          onRunCommand={(opts) => void ai.runCommand(opts)}
          showAskAi={showAiDrawer}
          onComment={(sel) => {
            setPendingComment(sel);
            setActiveRightPanel('comments');
          }}
        />

        <div className="relative flex min-h-0 flex-1 overflow-hidden">
          {outlineOpen && (
            <DocumentOutline
              editor={editor}
              items={tocItems}
              onClose={() => setOutlineOpen(false)}
            />
          )}
          <EditorCanvas editor={editor} />

          {showAiDrawer && (
            <AiAssistantDrawer
              open={activeRightPanel === 'ai'}
              onClose={() => setActiveRightPanel(null)}
              representingRole={ai.representingRole}
              onRoleChange={ai.setRepresentingRole}
              tone={ai.tone}
              onToneChange={ai.setTone}
              groundedFileCount={activeBundleCount}
              groundedFieldCount={filledFieldCount}
              isStreaming={ai.isStreaming}
              analysisCards={ai.analysisCards}
              onClearCards={ai.clearAnalysisCards}
              onRunCommand={(opts) => void ai.runCommand(opts)}
              onStopStreaming={ai.stopStreaming}
              onInsertAsSuggestion={ai.insertTextAsSuggestion}
            />
          )}

          <CaseBundlePanel
            open={activeRightPanel === 'bundle'}
            onClose={() => setActiveRightPanel(null)}
            matterTitle={matterContext?.title}
            editor={editor}
            variableValues={variableValues}
            onVariableChange={handleVariableChange}
            onSyncToCauseTitle={handleSyncToCauseTitle}
            bundleItems={mergedBundleItems}
            onToggleBundleItem={handleToggleBundleItem}
            onAddBundleItem={handleAddBundleItem}
            onDeleteBundleItem={handleDeleteBundleItem}
          />

          <VersionHistoryPanel
            open={activeRightPanel === 'history'}
            onClose={() => setActiveRightPanel(null)}
            versions={persistence.versions}
            onCreateCheckpoint={(label) => {
              const snap = persistence.createVersionSnapshot(label, 'manual');
              if (snap) showToast(`Saved checkpoint v${snap.versionNumber}`);
            }}
            onSelectVersion={(snap) => setInspectingVersion(snap)}
            onBack={onWorkbenchBack}
          />

          <CommentsPanel
            open={activeRightPanel === 'comments'}
            onClose={() => {
              setPendingComment(null);
              setActiveRightPanel(null);
            }}
            threads={comments.threads}
            activeThreadId={comments.activeThreadId}
            anchoredThreadIds={comments.anchoredThreadIds}
            currentAuthorId={comments.currentAuthor.id}
            pendingSelection={pendingComment}
            onCancelPending={() => setPendingComment(null)}
            onCreateThread={(input) => {
              const created = comments.addThread(input);
              setPendingComment(null);
              if (created) showToast('Comment added');
            }}
            onFocusThread={comments.focusThreadInEditor}
            onAddReply={comments.addReply}
            onEditReply={comments.editReply}
            onToggleResolve={comments.toggleResolveThread}
            onUpdateVisibility={comments.updateThreadVisibility}
            onDeleteThread={comments.deleteThread}
            onBack={
              onWorkbenchBack
                ? () => {
                    setPendingComment(null);
                    onWorkbenchBack();
                  }
                : undefined
            }
          />
        </div>
      </EditorErrorBoundary>

      <footer className="flex items-center justify-between gap-3 border-t border-[#E7E7E4]/85 bg-white px-3 py-1.5 text-xs text-[#3A3A3A]/70 sm:px-4">
        <span className="min-w-0 truncate">
          {title || 'Untitled Document'} · {pageConfig.pageSize}
          <span className="hidden sm:inline">
            {' '}
            · {pageConfig.paginated ? 'Paginated' : 'Continuous'}
          </span>
        </span>
        <div className="flex shrink-0 items-center gap-2 tabular-nums sm:gap-3">
          <span>{counts.words.toLocaleString('en-IN')} words</span>
          <span aria-hidden="true" className="hidden sm:inline">
            ·
          </span>
          <span className="hidden sm:inline">
            {counts.characters.toLocaleString('en-IN')} characters
          </span>
          <button
            type="button"
            title="Keyboard shortcuts (Ctrl+/)"
            aria-label="Keyboard shortcuts"
            onClick={() => setShortcutsOpen(true)}
            className="inline-flex h-5 w-5 items-center justify-center rounded-md border border-[#E7E7E4] text-[#3A3A3A] transition-colors hover:border-[#D4D3CE] hover:bg-[#FAF6F2] hover:text-[#111110]"
          >
            <HelpCircle size={12} aria-hidden="true" />
          </button>
        </div>
      </footer>

      <KeyboardShortcutsDialog
        open={shortcutsOpen}
        onClose={() => {
          setShortcutsOpen(false);
          requestAnimationFrame(() => editor?.commands.focus());
        }}
      />

      <PageSetupDialog
        open={pageSetupOpen}
        config={pageConfig}
        onChange={(patch) => {
          updatePageConfig(patch);
          persistence.scheduleAutosave({ pageSetup: { ...pageConfig, ...patch } });
        }}
        onClose={() => {
          setPageSetupOpen(false);
          requestAnimationFrame(() => editor?.commands.focus());
        }}
      />

      <ClauseLibraryModal
        open={clauseModalOpen}
        onClose={() => {
          setClauseModalOpen(false);
          requestAnimationFrame(() => editor?.commands.focus());
        }}
        onInsertClause={handleInsertClause}
      />

      <SmartVariablePickerDialog
        open={variableModalOpen}
        values={variableValues}
        onClose={() => {
          setVariableModalOpen(false);
          focusEditorAfterDialogClose();
        }}
        onSelect={(variable) => {
          setVariableModalOpen(false);
          if (!editor) return;
          const savedPos = variableInsertPosRef.current;
          variableInsertPosRef.current = null;
          if (savedPos !== null && savedPos >= 0 && savedPos <= editor.state.doc.content.size) {
            editor.chain().setTextSelection(savedPos).insertSmartVariable(variable).run();
          } else {
            editor.commands.insertSmartVariable(variable);
          }
          focusEditorAfterDialogClose();
        }}
      />

      <VersionDiffDialog
        open={inspectingVersion !== null}
        snapshot={inspectingVersion}
        previousSnapshot={previousSnapshot}
        currentPlainText={editor?.getText() ?? ''}
        onClose={() => {
          setInspectingVersion(null);
          focusEditorAfterDialogClose();
        }}
        onRestore={(snapId) => {
          persistence.restoreVersion(snapId);
        }}
      />

      <Dialog
        open={pendingImport !== null}
        onClose={() => {
          setPendingImport(null);
          focusEditorAfterDialogClose();
        }}
        labelledBy={importDialogTitleId}
        className="app-dialog"
      >
        {pendingImport && (
          <DialogCard className="max-w-md">
            <DialogHeader
              title="Import Word Document (.docx)"
              titleId={importDialogTitleId}
              onClose={() => setPendingImport(null)}
            />
            <DialogBody className="flex flex-col gap-3 text-sm text-[#3A3A3A]">
              <p>
                Your current draft already has content. Would you like to replace it with{' '}
                <strong className="font-semibold text-[#111110]">{pendingImport.filename}</strong>{' '}
                or insert the imported sections at your cursor?
              </p>
              {pendingImport.warnings.length > 0 && (
                <div className="rounded-lg border border-amber-200 bg-amber-50/80 px-3 py-2 text-xs text-amber-900">
                  <p className="font-semibold">
                    Conversion notes ({pendingImport.warnings.length}):
                  </p>
                  <ul className="mt-1 list-disc space-y-0.5 pl-4">
                    {pendingImport.warnings.slice(0, 3).map((warning, idx) => (
                      <li key={idx}>{warning}</li>
                    ))}
                  </ul>
                </div>
              )}
            </DialogBody>
            <DialogFooter>
              <Button variant="ghost" size="sm" onClick={() => setPendingImport(null)}>
                Cancel
              </Button>
              <Button
                variant="secondary"
                size="sm"
                onClick={() => applyDocxImport(pendingImport, 'insert')}
              >
                Insert at cursor
              </Button>
              <Button
                variant="primary"
                size="sm"
                onClick={() => applyDocxImport(pendingImport, 'replace')}
              >
                Replace current draft
              </Button>
            </DialogFooter>
          </DialogCard>
        )}
      </Dialog>
    </div>
  );
}
