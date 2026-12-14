'use client';

import type { Content } from '@tiptap/core';
import type { Editor } from '@tiptap/react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { countWords } from '@/lib/drafting/markdownBridge';
import { ALLOW_LOCKED_BLOCK_EDIT_META, type LegalPageConfig } from '../extensions';
import {
  appendVersionSnapshot,
  clearRecoveryRecord,
  loadRecoveryRecord,
  loadVersionSnapshots,
  restoreSnapshotWithBackup,
  saveRecoveryRecord,
} from '../lib/draftStorage';
import type {
  DraftDocumentPayload,
  DraftRecoveryRecord,
  DraftStatus,
  DraftVersionSnapshot,
  SaveStatus,
  VersionSnapshotTrigger,
} from '../types/persistence';

const AUTOSAVE_DEBOUNCE_MS = 1500;
const AUTO_SNAPSHOT_INTERVAL_MS = 10 * 60 * 1000;
const AUTO_SNAPSHOT_WORD_DELTA = 40;

export interface UseDraftPersistenceOptions {
  draftId: string;
  matterId?: string | null;
  editor: Editor | null;
  title: string;
  status: DraftStatus;
  pageSetup: LegalPageConfig;
  variableValues: Record<string, string>;
  baselineUpdatedAt?: string | null;
  onPersist?: (payload: DraftDocumentPayload) => Promise<void> | void;
  onRestoreState?: (snapshot: DraftVersionSnapshot) => void;
  onRecoverDraft?: (payload: DraftDocumentPayload) => void;
  onNotify?: (message: string) => void;
}

export type PersistenceMetadataOverrides = Partial<
  Pick<DraftDocumentPayload, 'title' | 'status' | 'pageSetup' | 'variableValues'>
>;

/**
 * Manages debounced Tiptap JSON autosave (1,500ms), concurrency/draft-switch guards, Mod-S flush,
 * localStorage crash-recovery, unmount flush, beforeunload protection, and Version History checkpoints.
 */
export function useDraftPersistence({
  draftId,
  matterId,
  editor,
  title,
  status,
  pageSetup,
  variableValues,
  baselineUpdatedAt,
  onPersist,
  onRestoreState,
  onRecoverDraft,
  onNotify,
}: UseDraftPersistenceOptions) {
  // Initialize storage-backed state empty so SSR HTML always matches first client hydration.
  const [saveStatus, setSaveStatus] = useState<SaveStatus>('saved');
  const [lastSavedAt, setLastSavedAt] = useState<Date | null>(null);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [versions, setVersions] = useState<DraftVersionSnapshot[]>([]);
  const [recoveryOffer, setRecoveryOffer] = useState<DraftRecoveryRecord | null>(null);

  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const saveSeqRef = useRef(0);
  const editGenerationRef = useRef(0);
  const pendingPayloadRef = useRef<DraftDocumentPayload | null>(null);
  const lastAutoSnapshotRef = useRef<{ time: number; words: number }>({
    time: 0,
    words: 0,
  });

  const latestPropsRef = useRef({
    draftId,
    matterId,
    editor,
    title,
    status,
    pageSetup,
    variableValues,
    baselineUpdatedAt,
    onPersist,
    onNotify,
  });

  useEffect(() => {
    latestPropsRef.current = {
      draftId,
      matterId,
      editor,
      title,
      status,
      pageSetup,
      variableValues,
      baselineUpdatedAt,
      onPersist,
      onNotify,
    };
  }, [
    draftId,
    matterId,
    editor,
    title,
    status,
    pageSetup,
    variableValues,
    baselineUpdatedAt,
    onPersist,
    onNotify,
  ]);

  const buildCurrentPayload = useCallback(
    (overrides?: PersistenceMetadataOverrides): DraftDocumentPayload | null => {
      const {
        draftId: activeId,
        matterId: activeMatterId,
        editor: activeEditor,
        title: activeTitle,
        status: activeStatus,
        pageSetup: activePageSetup,
        variableValues: activeVars,
      } = latestPropsRef.current;

      if (!activeEditor || activeEditor.isDestroyed) return null;
      const plainText = activeEditor.getText();
      const charStorage = activeEditor.storage.characterCount;
      const wordCount = charStorage ? charStorage.words() : countWords(plainText);

      return {
        draftId: activeId,
        matterId: activeMatterId,
        title: overrides?.title ?? activeTitle,
        status: overrides?.status ?? activeStatus,
        contentJson: activeEditor.getJSON(),
        html: activeEditor.getHTML(),
        plainText,
        wordCount,
        pageSetup: overrides?.pageSetup ?? activePageSetup,
        variableValues: overrides?.variableValues ?? activeVars,
        updatedAt: new Date().toISOString(),
      };
    },
    [],
  );

  const performSave = useCallback(
    async (explicitPayload?: DraftDocumentPayload, explicitGeneration?: number) => {
      if (timerRef.current) {
        clearTimeout(timerRef.current);
        timerRef.current = null;
      }

      const payload = explicitPayload ?? buildCurrentPayload() ?? pendingPayloadRef.current;
      if (!payload) return;

      const seq = ++saveSeqRef.current;
      const saveGen = explicitGeneration ?? editGenerationRef.current;
      const isActiveDraft = payload.draftId === latestPropsRef.current.draftId;

      if (isActiveDraft) {
        setSaveStatus('saving');
        setSaveError(null);
      }

      try {
        await latestPropsRef.current.onPersist?.(payload);
        // If another edit happened while saving or user switched drafts, do not clobber newer state/recovery.
        const stillSameDraft = payload.draftId === latestPropsRef.current.draftId;
        if (saveGen === editGenerationRef.current) {
          pendingPayloadRef.current = null;
          clearRecoveryRecord(payload.draftId);
        }
        if (
          !stillSameDraft ||
          seq !== saveSeqRef.current ||
          saveGen !== editGenerationRef.current
        ) {
          return;
        }

        setSaveStatus('saved');
        setLastSavedAt(new Date());

        const now = Date.now();
        const prevAuto = lastAutoSnapshotRef.current;
        if (
          now - prevAuto.time >= AUTO_SNAPSHOT_INTERVAL_MS &&
          Math.abs(payload.wordCount - prevAuto.words) >= AUTO_SNAPSHOT_WORD_DELTA
        ) {
          const { snapshots } = appendVersionSnapshot(payload.draftId, {
            label: 'Auto-saved checkpoint',
            trigger: 'autosave',
            contentJson: payload.contentJson,
            plainText: payload.plainText,
            wordCount: payload.wordCount,
          });
          lastAutoSnapshotRef.current = { time: now, words: payload.wordCount };
          setVersions(snapshots);
        }
      } catch (err) {
        // Only write fallback recovery if no newer local edits superseded this payload.
        if (saveGen === editGenerationRef.current) {
          saveRecoveryRecord(payload.draftId, payload);
        }
        if (
          payload.draftId !== latestPropsRef.current.draftId ||
          seq !== saveSeqRef.current ||
          saveGen !== editGenerationRef.current
        ) {
          return;
        }
        setSaveStatus('error');
        setSaveError(err instanceof Error ? err.message : 'Unable to save draft changes.');
      }
    },
    [buildCurrentPayload],
  );

  // Hydrate versions/recovery after mount & flush/reset cleanly on draftId changes or unmount.
  useEffect(() => {
    saveSeqRef.current += 1;
    editGenerationRef.current += 1;
    lastAutoSnapshotRef.current = { time: Date.now(), words: 0 };

    const loadedVersions = loadVersionSnapshots(draftId);
    const loadedRecovery = loadRecoveryRecord(draftId, latestPropsRef.current.baselineUpdatedAt);

    queueMicrotask(() => {
      if (latestPropsRef.current.draftId !== draftId) return;
      setVersions(loadedVersions);
      setRecoveryOffer(loadedRecovery);
      setSaveStatus('saved');
      setSaveError(null);
      setLastSavedAt(
        latestPropsRef.current.baselineUpdatedAt
          ? new Date(latestPropsRef.current.baselineUpdatedAt)
          : null,
      );
    });

    return () => {
      if (timerRef.current) {
        clearTimeout(timerRef.current);
        timerRef.current = null;
      }
      const pending = pendingPayloadRef.current;
      if (pending && pending.draftId === draftId) {
        saveRecoveryRecord(pending.draftId, pending);
        try {
          void latestPropsRef.current.onPersist?.(pending);
        } catch {
          // Recovery record remains persisted cleanly if sync/async persist throws on teardown.
        }
        pendingPayloadRef.current = null;
      }
    };
  }, [draftId]);

  const scheduleAutosave = useCallback(
    (overrides?: PersistenceMetadataOverrides) => {
      const payload = buildCurrentPayload(overrides);
      const nextGen = ++editGenerationRef.current;
      if (payload) {
        pendingPayloadRef.current = payload;
        saveRecoveryRecord(payload.draftId, payload);
      }
      setSaveStatus('unsaved');
      setSaveError(null);

      if (timerRef.current) clearTimeout(timerRef.current);
      timerRef.current = setTimeout(() => {
        void performSave(payload ?? undefined, nextGen);
      }, AUTOSAVE_DEBOUNCE_MS);
    },
    [buildCurrentPayload, performSave],
  );

  // Listen to editor content edits
  useEffect(() => {
    if (!editor || editor.isDestroyed) return;
    const onUpdate = () => scheduleAutosave();
    editor.on('update', onUpdate);
    return () => {
      editor.off('update', onUpdate);
    };
  }, [editor, scheduleAutosave]);

  // Mod-S immediate flush
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 's') {
        event.preventDefault();
        void performSave();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => {
      window.removeEventListener('keydown', onKeyDown);
    };
  }, [performSave]);

  // Warn before tab close only while unsaved/saving
  useEffect(() => {
    const onBeforeUnload = (event: BeforeUnloadEvent) => {
      if (saveStatus === 'unsaved' || saveStatus === 'saving') {
        event.preventDefault();
      }
    };
    window.addEventListener('beforeunload', onBeforeUnload);
    return () => {
      window.removeEventListener('beforeunload', onBeforeUnload);
    };
  }, [saveStatus]);

  const createVersionSnapshot = useCallback(
    (label: string, trigger: VersionSnapshotTrigger = 'manual') => {
      const payload = buildCurrentPayload();
      if (!payload) return null;
      const { created, snapshots } = appendVersionSnapshot(payload.draftId, {
        label,
        trigger,
        contentJson: payload.contentJson,
        plainText: payload.plainText,
        wordCount: payload.wordCount,
      });
      setVersions(snapshots);
      lastAutoSnapshotRef.current = { time: Date.now(), words: payload.wordCount };
      return created;
    },
    [buildCurrentPayload],
  );

  const restoreVersion = useCallback(
    (snapshotId: string) => {
      const payload = buildCurrentPayload();
      if (!payload || !editor) return false;

      const result = restoreSnapshotWithBackup(payload.draftId, snapshotId, {
        contentJson: payload.contentJson,
        plainText: payload.plainText,
        wordCount: payload.wordCount,
      });
      if (!result) return false;

      setVersions(result.snapshots);
      // A restore is an explicit whole-document replace, so it may replace locked server sections.
      editor
        .chain()
        .setMeta(ALLOW_LOCKED_BLOCK_EDIT_META, true)
        .setContent(result.restored.contentJson as Content, { emitUpdate: true })
        .run();
      onRestoreState?.(result.restored);
      latestPropsRef.current.onNotify?.(
        `Restored v${result.restored.versionNumber} (saved backup checkpoint first)`,
      );
      return true;
    },
    [buildCurrentPayload, editor, onRestoreState],
  );

  const applyRecovery = useCallback(() => {
    if (!recoveryOffer || !editor) return;
    const recovered = recoveryOffer.payload;
    onRecoverDraft?.(recovered);
    clearRecoveryRecord(draftId);
    setRecoveryOffer(null);
    // Apply recovered content quietly, then schedule an autosave using exact recovered metadata.
    editor.commands.setContent(recovered.contentJson as Content, { emitUpdate: false });
    scheduleAutosave({
      title: recovered.title,
      status: recovered.status,
      pageSetup: recovered.pageSetup,
      variableValues: recovered.variableValues,
    });
    latestPropsRef.current.onNotify?.('Restored unsaved changes from recovery cache');
  }, [draftId, editor, onRecoverDraft, recoveryOffer, scheduleAutosave]);

  const discardRecovery = useCallback(() => {
    clearRecoveryRecord(draftId);
    setRecoveryOffer(null);
  }, [draftId]);

  return {
    saveStatus,
    lastSavedAt,
    saveError,
    versions,
    recoveryOffer,
    scheduleAutosave,
    flushSave: () => performSave(),
    createVersionSnapshot,
    restoreVersion,
    applyRecovery,
    discardRecovery,
  };
}
