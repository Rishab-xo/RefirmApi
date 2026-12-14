'use client';

import { useCallback, useEffect, useRef, useState } from 'react';
import { isAbortError, isApiError, type ApiClient } from '@/lib/api';
import { getDraft, populateAiBlocksAsync } from '@/lib/drafting/api';
import type { WorkspaceDraft } from '@/lib/drafting/types';

export const POPULATION_POLL_INTERVAL_MS = 3_000;

export interface UseDraftPopulationOptions {
  client: ApiClient;
  workspaceId: string;
  draft: WorkspaceDraft;
  /** Receives every fresher server copy of the draft seen while populating. */
  onDraftUpdated: (draft: WorkspaceDraft) => void;
  /** Called once when a run this view watched reaches COMPLETED or FAILED. */
  onSettled?: (draft: WorkspaceDraft) => void;
}

export interface DraftPopulation {
  /** True while the server reports `POPULATING` (including runs found on reload). */
  isPopulating: boolean;
  /** True while the queue request itself is in flight. */
  isStarting: boolean;
  /** Queues a run; resolves once queued (or attached to an existing run). Throws on failure. */
  start: (customLawyerInstruction: string) => Promise<void>;
}

/** Client errors that mean polling can never succeed (draft gone / no access). */
function isTerminalPollError(error: unknown): boolean {
  return isApiError(error) && [401, 403, 404].includes(error.status);
}

/**
 * Async AI population (`POST .../ai-populate-async` → `202`) with 3-second polling of
 * `GET .../drafts/{draftId}` until `populationStatus` leaves `POPULATING`.
 *
 * - Polling is driven by the server status, so a draft that loads mid-run (page reload, another
 *   tab) resumes polling automatically.
 * - Each tick is its own request, so the API client fetches a fresh Clerk token every time and
 *   long runs never fail with a stale-token 401.
 * - StrictMode-safe: every effect run owns its AbortController and timer and cleans both up.
 * - A synchronous in-flight lock blocks double submits; a `409` (already populating) attaches to
 *   the running job instead of failing.
 */
export function useDraftPopulation({
  client,
  workspaceId,
  draft,
  onDraftUpdated,
  onSettled,
}: UseDraftPopulationOptions): DraftPopulation {
  const [isStarting, setIsStarting] = useState(false);
  const startLockRef = useRef(false);
  const callbacksRef = useRef({ onDraftUpdated, onSettled });
  useEffect(() => {
    callbacksRef.current = { onDraftUpdated, onSettled };
  }, [onDraftUpdated, onSettled]);

  const isPopulating = draft.populationStatus === 'POPULATING';
  const draftId = draft.draftId;

  useEffect(() => {
    if (!isPopulating) return;
    const controller = new AbortController();
    let timer: ReturnType<typeof setTimeout> | null = null;

    const tick = async () => {
      try {
        const fresh = await getDraft(client, workspaceId, draftId, controller.signal);
        if (controller.signal.aborted) return;
        callbacksRef.current.onDraftUpdated(fresh);
        if (fresh.populationStatus !== 'POPULATING') {
          callbacksRef.current.onSettled?.(fresh);
          return; // The status change re-renders with isPopulating=false and ends this effect.
        }
      } catch (error) {
        if (controller.signal.aborted || isAbortError(error)) return;
        if (isTerminalPollError(error)) return;
        // Transient (network / 5xx / timeout): keep polling; the server watchdog ends stuck runs.
      }
      timer = setTimeout(() => void tick(), POPULATION_POLL_INTERVAL_MS);
    };

    timer = setTimeout(() => void tick(), POPULATION_POLL_INTERVAL_MS);
    return () => {
      controller.abort();
      if (timer) clearTimeout(timer);
    };
  }, [client, draftId, isPopulating, workspaceId]);

  const start = useCallback(
    async (customLawyerInstruction: string) => {
      if (startLockRef.current || isPopulating) return;
      startLockRef.current = true;
      setIsStarting(true);
      try {
        const queued = await populateAiBlocksAsync(
          client,
          workspaceId,
          draftId,
          customLawyerInstruction,
        );
        callbacksRef.current.onDraftUpdated(queued);
      } catch (error) {
        if (isApiError(error) && error.status === 409) {
          // A run is already in progress (double click, another tab): attach to it.
          const current = await getDraft(client, workspaceId, draftId);
          callbacksRef.current.onDraftUpdated(current);
          return;
        }
        throw error;
      } finally {
        startLockRef.current = false;
        setIsStarting(false);
      }
    },
    [client, draftId, isPopulating, workspaceId],
  );

  return { isPopulating, isStarting, start };
}
