'use client';

import { useCallback, useEffect, useReducer, useRef } from 'react';
import { isAbortError, type ApiClient } from '@/lib/api';
import { applyWeavePrecedents, previewWeavePrecedents } from '@/lib/drafting/api';
import {
  blockDisplayLabel,
  buildWeaveApplyRequest,
  findBlockByKey,
  isEmptyWeavePreview,
  isWeavableBlock,
} from '@/lib/drafting/precedentWeave';
import type {
  WeavePrecedentsApplyResponse,
  WeavePrecedentsPreviewRequest,
  WorkspaceDraft,
} from '@/lib/drafting/types';
import {
  emptyWeaveMessage,
  requestedCustomCitations,
  weaveApplyFailureAction,
  weaveErrorMessage,
  weaveSessionReducer,
  type WeaveSession,
} from './weaveSession';

export interface StartWeaveInput extends Omit<WeavePrecedentsPreviewRequest, 'targetBlockKey'> {
  /** `blockId` or `aiBlockKey` of an unlocked AI_SECTION / PARAGRAPH block. */
  targetBlockKey: string;
}

interface UsePrecedentWeaveOptions {
  client: ApiClient;
  workspaceId: string;
  /** The latest server draft (read at call time, after any flush). */
  getDraft: () => WorkspaceDraft;
  /** Saves unsaved canvas edits so the preview's base text matches the canvas. */
  flushCanvas: () => Promise<void>;
  /** Merges a successful apply into the draft and the canvas (target block only). */
  onApplied: (response: WeavePrecedentsApplyResponse) => void;
  notify: (message: string) => void;
}

export interface UsePrecedentWeaveResult {
  session: WeaveSession | null;
  /** True while an apply is in flight (the canvas should be read-only). */
  applying: boolean;
  startWeave: (input: StartWeaveInput) => Promise<void>;
  refreshPreview: () => Promise<void>;
  applyWeave: (approvedContent: string) => Promise<void>;
  close: () => void;
}

/**
 * Preview → Apply for surgical precedent weaving. Unsaved canvas edits are flushed before every
 * preview and apply, so the server's base hash always matches what the lawyer sees; a `409` on
 * apply keeps the canvas untouched and offers a refreshed preview instead.
 */
export function usePrecedentWeave({
  client,
  workspaceId,
  getDraft,
  flushCanvas,
  onApplied,
  notify,
}: UsePrecedentWeaveOptions): UsePrecedentWeaveResult {
  const [session, dispatch] = useReducer(weaveSessionReducer, null);
  const sessionRef = useRef<WeaveSession | null>(null);
  const previewAbortRef = useRef<AbortController | null>(null);

  useEffect(() => {
    sessionRef.current = session;
  }, [session]);

  useEffect(() => () => previewAbortRef.current?.abort(), []);

  const runPreview = useCallback(
    async (request: WeaveSession['request'], targetLabel: string) => {
      previewAbortRef.current?.abort();
      const controller = new AbortController();
      previewAbortRef.current = controller;
      try {
        await flushCanvas();
        const draft = getDraft();
        const preview = await previewWeavePrecedents(
          client,
          workspaceId,
          draft.draftId,
          request,
          controller.signal,
        );
        if (controller.signal.aborted) return;
        if (isEmptyWeavePreview(preview)) {
          dispatch({ type: 'close' });
          notify(emptyWeaveMessage(request.mode, targetLabel));
          return;
        }
        dispatch({ type: 'previewLoaded', preview });
      } catch (error) {
        if (controller.signal.aborted || isAbortError(error)) return;
        dispatch({ type: 'previewFailed', message: weaveErrorMessage(error) });
      } finally {
        if (previewAbortRef.current === controller) previewAbortRef.current = null;
      }
    },
    [client, flushCanvas, getDraft, notify, workspaceId],
  );

  const startWeave = useCallback(
    async ({ targetBlockKey, ...rest }: StartWeaveInput) => {
      if (sessionRef.current?.phase === 'applying') return;
      const draft = getDraft();
      if (draft.populationStatus === 'POPULATING') {
        notify('AI is still drafting sections. Weave precedents once it finishes.');
        return;
      }
      const block = findBlockByKey(draft.documentBlocks, targetBlockKey);
      if (!block || !isWeavableBlock(draft, block)) {
        notify('Precedents can only be woven into an unlocked narrative or paragraph section.');
        return;
      }
      const request = { ...rest, targetBlockKey };
      const targetLabel = blockDisplayLabel(block);
      dispatch({ type: 'start', request, targetLabel });
      await runPreview(request, targetLabel);
    },
    [getDraft, notify, runPreview],
  );

  const refreshPreview = useCallback(async () => {
    const current = sessionRef.current;
    if (!current || current.phase === 'applying' || current.phase === 'loading') return;
    dispatch({ type: 'refresh' });
    await runPreview(current.request, current.targetLabel);
  }, [runPreview]);

  const applyWeave = useCallback(
    async (approvedContent: string) => {
      const current = sessionRef.current;
      if (!current?.preview || (current.phase !== 'ready' && current.phase !== 'error')) return;
      if (!approvedContent.trim()) {
        notify('The woven text is empty. Edit it or discard the preview.');
        return;
      }
      dispatch({ type: 'applyStarted' });
      try {
        await flushCanvas();
        const response = await applyWeavePrecedents(
          client,
          workspaceId,
          getDraft().draftId,
          buildWeaveApplyRequest(
            current.preview,
            approvedContent,
            requestedCustomCitations(current),
          ),
        );
        onApplied(response);
        dispatch({ type: 'close' });
        notify(`Precedents woven into “${current.targetLabel}” — v${response.version}`);
      } catch (error) {
        dispatch(weaveApplyFailureAction(error));
      }
    },
    [client, flushCanvas, getDraft, notify, onApplied, workspaceId],
  );

  const close = useCallback(() => {
    if (sessionRef.current?.phase === 'applying') return;
    previewAbortRef.current?.abort();
    dispatch({ type: 'close' });
  }, []);

  return {
    session,
    applying: session?.phase === 'applying',
    startWeave,
    refreshPreview,
    applyWeave,
    close,
  };
}
