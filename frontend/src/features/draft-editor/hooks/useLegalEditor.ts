'use client';

import type { Content, JSONContent } from '@tiptap/core';
import type { TableOfContentData } from '@tiptap/extension-table-of-contents';
import { TextSelection } from '@tiptap/pm/state';
import { useEditor, type Editor } from '@tiptap/react';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { countWords, markdownToEditorHtml } from '@/lib/drafting/markdownBridge';
import type { SlashCommandId } from '../lib/slashCommands';
import type { LegalCollaborationBinding } from './useCollaboration';
import {
  createLegalEditorExtensions,
  DEFAULT_PAGE_CONFIG,
  LEGAL_PAGE_SIZE_OPTIONS,
  type LegalPageConfig,
  type SlashAiCommandPayload,
  type SlashCiteLookupPayload,
} from '../extensions';

export interface LegalEditorSnapshot {
  html: string;
  json: JSONContent;
  text: string;
  wordCount: number;
  characterCount: number;
}

export interface UseLegalEditorOptions {
  /** Initial content as Tiptap JSON, HTML string, or Markdown fallback. */
  initialContent: Content | string;
  /** Change this key when external backend updates replace the draft body. */
  syncKey?: string | number;
  placeholder?: string;
  debounceMs?: number;
  initialPageConfig?: Partial<LegalPageConfig>;
  smartVariableValues?: Record<string, string>;
  collaboration?: LegalCollaborationBinding | null;
  collaborationSynced?: boolean;
  collaborationUser?: { name: string; color: string };
  onChange?: (snapshot: LegalEditorSnapshot) => void;
  onPageConfigChange?: (config: LegalPageConfig) => void;
  onAiCommand?: (payload: SlashAiCommandPayload) => void;
  onOpenClauseLibrary?: (insertPos: number) => void;
  onOpenSmartVariablePicker?: (insertPos: number) => void;
  /** Server drafts: handles `/cite` (omit to hide `/cite` from the slash menu). */
  onCiteLookup?: (payload: SlashCiteLookupPayload) => void;
  /** Slash commands to leave out of the `/` menu (e.g. drawer-only commands on server drafts). */
  hiddenSlashCommands?: readonly SlashCommandId[];
}

function normalizeInitialContent(content: Content | string): Content {
  if (typeof content !== 'string') return content;
  const trimmed = content.trim();
  if (!trimmed) return '<p></p>';
  // HTML starts with a tag; otherwise normalize Markdown/plain text via markdownBridge.
  if (trimmed.startsWith('<')) return trimmed;
  return markdownToEditorHtml(content);
}

export interface UseLegalEditorResult {
  editor: Editor | null;
  isDirty: boolean;
  hasUnsavedChanges: boolean;
  tocItems: TableOfContentData;
  pageConfig: LegalPageConfig;
  updatePageConfig: (patch: Partial<LegalPageConfig>) => void;
  markSaved: () => void;
  getJSON: () => JSONContent | null;
  getHTML: () => string;
  getText: () => string;
}

function buildSnapshot(instance: Editor): LegalEditorSnapshot {
  const text = instance.getText();
  const storageCount = instance.storage.characterCount;
  return {
    html: instance.getHTML(),
    json: instance.getJSON(),
    text,
    wordCount: storageCount ? storageCount.words() : countWords(text),
    characterCount: storageCount ? storageCount.characters() : text.length,
  };
}

/**
 * SSR-safe Tiptap v3 hook for legal drafting (`immediatelyRender: false`).
 * Tracks dirty state, live TOC headings, PaginationPlus settings, SmartVariable resolution,
 * SlashCommand triggers, and flushes pending edits on unload & draft sync transitions.
 */
export function useLegalEditor({
  initialContent,
  syncKey,
  placeholder,
  debounceMs = 120,
  initialPageConfig,
  smartVariableValues,
  collaboration = null,
  collaborationSynced = false,
  collaborationUser,
  onChange,
  onPageConfigChange,
  onAiCommand,
  onOpenClauseLibrary,
  onOpenSmartVariablePicker,
  onCiteLookup,
  hiddenSlashCommands,
}: UseLegalEditorOptions): UseLegalEditorResult {
  const normalizedContent = useMemo(
    () => normalizeInitialContent(initialContent),
    [initialContent],
  );

  const [tocItems, setTocItems] = useState<TableOfContentData>([]);
  const [pageConfig, setPageConfig] = useState<LegalPageConfig>(() => ({
    ...DEFAULT_PAGE_CONFIG,
    ...initialPageConfig,
  }));
  const pageConfigRef = useRef<LegalPageConfig>(pageConfig);

  const lastAppliedSyncKey = useRef<string | number | undefined>(syncKey);
  const seededCollabDocRef = useRef<unknown>(null);
  const onChangeRef = useRef(onChange);
  const onPageConfigChangeRef = useRef(onPageConfigChange);
  const slashCallbacksRef = useRef({
    onAiCommand,
    onOpenClauseLibrary,
    onOpenSmartVariablePicker,
    onCiteLookup,
    hiddenSlashCommands,
  });
  const debounceTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const hasPendingFlushRef = useRef(false);
  const editorRef = useRef<Editor | null>(null);

  useEffect(() => {
    pageConfigRef.current = pageConfig;
  }, [pageConfig]);

  useEffect(() => {
    onChangeRef.current = onChange;
    onPageConfigChangeRef.current = onPageConfigChange;
  }, [onChange, onPageConfigChange]);

  useEffect(() => {
    slashCallbacksRef.current = {
      onAiCommand,
      onOpenClauseLibrary,
      onOpenSmartVariablePicker,
      onCiteLookup,
      hiddenSlashCommands,
    };
  }, [
    hiddenSlashCommands,
    onAiCommand,
    onCiteLookup,
    onOpenClauseLibrary,
    onOpenSmartVariablePicker,
  ]);

  const [initialSetup] = useState(() => ({
    placeholder,
    pageConfig: { ...DEFAULT_PAGE_CONFIG, ...initialPageConfig },
    smartVariableValues: smartVariableValues ?? {},
  }));

  const extensions = useMemo(
    () =>
      createLegalEditorExtensions({
        placeholder: initialSetup.placeholder,
        pageConfig: initialSetup.pageConfig,
        smartVariableValues: initialSetup.smartVariableValues,
        onTocUpdate: setTocItems,
        collaboration,
      }),
    [collaboration, initialSetup],
  );

  const [dirtyForKey, setDirtyForKey] = useState<string | number | null>(null);
  const resolvedKey = syncKey ?? '__default__';
  const isDirty = dirtyForKey === resolvedKey;

  const flushPendingChanges = useCallback(() => {
    if (!hasPendingFlushRef.current) return;
    if (debounceTimerRef.current) {
      clearTimeout(debounceTimerRef.current);
      debounceTimerRef.current = null;
    }
    const instance = editorRef.current;
    if (!instance || instance.isDestroyed) return;
    hasPendingFlushRef.current = false;
    onChangeRef.current?.(buildSnapshot(instance));
  }, []);

  useEffect(() => {
    const handleBeforeUnload = () => {
      flushPendingChanges();
    };
    window.addEventListener('beforeunload', handleBeforeUnload);
    window.addEventListener('pagehide', handleBeforeUnload);
    return () => {
      window.removeEventListener('beforeunload', handleBeforeUnload);
      window.removeEventListener('pagehide', handleBeforeUnload);
      flushPendingChanges();
    };
  }, [flushPendingChanges]);

  const editor = useEditor(
    {
      immediatelyRender: false,
      shouldRerenderOnTransaction: false,
      extensions,
      content: collaboration ? undefined : normalizedContent,
      editorProps: {
        handleDOMEvents: {
          // Clicking anywhere in empty sheet whitespace focuses and places caret at end of body content.
          mousedown: (view, event) => {
            if (event.target === view.dom) {
              event.preventDefault();
              const { doc } = view.state;
              const lastChild = doc.lastChild;
              const targetPos =
                lastChild?.type.name === 'footnotes' && doc.childCount >= 2
                  ? Math.max(0, doc.content.size - lastChild.nodeSize)
                  : doc.content.size;
              const tr = view.state.tr.setSelection(TextSelection.near(doc.resolve(targetPos), -1));
              view.dispatch(tr);
              view.focus();
              return true;
            }
            return false;
          },
        },
      },
      onUpdate: ({ editor: instance }) => {
        setDirtyForKey(resolvedKey);
        if (debounceMs <= 0) {
          hasPendingFlushRef.current = false;
          onChangeRef.current?.(buildSnapshot(instance));
          return;
        }
        hasPendingFlushRef.current = true;
        if (debounceTimerRef.current) clearTimeout(debounceTimerRef.current);
        debounceTimerRef.current = setTimeout(() => {
          hasPendingFlushRef.current = false;
          debounceTimerRef.current = null;
          onChangeRef.current?.(buildSnapshot(instance));
        }, debounceMs);
      },
    },
    [collaboration],
  );

  // Flush any pending non-collab edits before replacing editor on collaboration state transitions.
  useEffect(() => {
    editorRef.current = editor;
    return () => {
      flushPendingChanges();
    };
  }, [editor, flushPendingChanges]);

  // Register stable forwarding slash command callbacks once per editor instance.
  useEffect(() => {
    if (!editor || editor.isDestroyed) return;
    editor.commands.setSlashCommandCallbacks({
      onAiCommand: (payload) => slashCallbacksRef.current.onAiCommand?.(payload),
      onOpenClauseLibrary: (pos) => slashCallbacksRef.current.onOpenClauseLibrary?.(pos),
      onOpenSmartVariablePicker: (pos) =>
        slashCallbacksRef.current.onOpenSmartVariablePicker?.(pos),
      isCiteLookupEnabled: () => Boolean(slashCallbacksRef.current.onCiteLookup),
      onCiteLookup: (payload) => slashCallbacksRef.current.onCiteLookup?.(payload),
      getHiddenCommandIds: () => slashCallbacksRef.current.hiddenSlashCommands ?? [],
    });
  }, [editor]);

  // Update Clerk user awareness live without recreating Editor or Y.Doc.
  useEffect(() => {
    if (!editor || editor.isDestroyed || !collaboration || !collaborationUser) return;
    editor.commands.updateUser({
      name: collaborationUser.name,
      color: collaborationUser.color,
    });
  }, [collaboration, collaborationUser, editor]);

  // Seed initialContent into an empty Yjs room once synchronized so collaboration never drops content.
  useEffect(() => {
    if (!editor || editor.isDestroyed || !collaboration || !collaborationSynced) return;
    if (seededCollabDocRef.current === collaboration.ydoc) return;
    seededCollabDocRef.current = collaboration.ydoc;

    const fragment = collaboration.ydoc.getXmlFragment('default');
    if (fragment.length === 0) {
      editor.commands.setContent(normalizedContent, { emitUpdate: false });
    }
  }, [collaboration, collaborationSynced, editor, normalizedContent]);

  // Sync dynamic SmartVariable runtime values without recreating the editor.
  useEffect(() => {
    if (!editor || editor.isDestroyed || !smartVariableValues) return;
    editor.commands.setSmartVariableValues(smartVariableValues);
  }, [editor, smartVariableValues]);

  // Reset editor content cleanly when an external syncKey updates (e.g., AI block refine / Particulars save).
  useEffect(() => {
    if (!editor || editor.isDestroyed) return;
    if (lastAppliedSyncKey.current === syncKey) return;
    lastAppliedSyncKey.current = syncKey;

    flushPendingChanges();
    queueMicrotask(() => setDirtyForKey(null));

    if (collaboration) return;
    if (typeof normalizedContent === 'string' && editor.getHTML() === normalizedContent) {
      return;
    }
    editor.commands.setContent(normalizedContent, { emitUpdate: false });
  }, [collaboration, editor, flushPendingChanges, normalizedContent, syncKey]);

  const updatePageConfig = useCallback(
    (patch: Partial<LegalPageConfig>) => {
      const prev = pageConfigRef.current;
      const next: LegalPageConfig = { ...prev, ...patch };
      pageConfigRef.current = next;
      setPageConfig(next);
      onPageConfigChangeRef.current?.(next);

      if (!editor || editor.isDestroyed) return;
      if (patch.pageSize && patch.pageSize !== prev.pageSize) {
        editor.commands.updatePageSize(LEGAL_PAGE_SIZE_OPTIONS[next.pageSize].size);
      }
      if (typeof patch.paginated === 'boolean' && patch.paginated !== prev.paginated) {
        if (next.paginated) editor.commands.enablePagination();
        else editor.commands.disablePagination();
      }
      if (patch.headerLeft !== undefined || patch.headerRight !== undefined) {
        editor.commands.updateHeaderContent(next.headerLeft, next.headerRight);
      }
      if (patch.footerLeft !== undefined || patch.footerRight !== undefined) {
        editor.commands.updateFooterContent(next.footerLeft, next.footerRight);
      }
    },
    [editor],
  );

  const markSaved = useCallback(() => {
    setDirtyForKey(null);
  }, []);

  const getJSON = useCallback(() => (editor ? editor.getJSON() : null), [editor]);
  const getHTML = useCallback(() => (editor ? editor.getHTML() : ''), [editor]);
  const getText = useCallback(() => (editor ? editor.getText() : ''), [editor]);

  return {
    editor,
    isDirty,
    hasUnsavedChanges: isDirty,
    tocItems,
    pageConfig,
    updatePageConfig,
    markSaved,
    getJSON,
    getHTML,
    getText,
  };
}
