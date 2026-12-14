import { getErrorMessage, isApiError } from '@/lib/api';
import type {
  CounselCitationInput,
  WeavePrecedentsPreviewRequest,
  WeavePrecedentsPreviewResponse,
} from '@/lib/drafting/types';

/**
 * One Preview → Apply weave, from the request to its outcome:
 * `loading` (preview running) → `ready` → `applying` → closed on success;
 * `conflict` when apply returned `409` (the preview is kept so the lawyer can refresh it);
 * `error` for any other failure (the preview, if any, is kept so Apply can be retried).
 */
export type WeavePhase = 'loading' | 'ready' | 'applying' | 'conflict' | 'error';

export interface WeaveSession {
  /** Always carries an explicit `targetBlockKey`. */
  request: WeavePrecedentsPreviewRequest & { targetBlockKey: string };
  targetLabel: string;
  phase: WeavePhase;
  preview: WeavePrecedentsPreviewResponse | null;
  /** Conflict / error text, safe to show. */
  message: string | null;
}

export type WeaveAction =
  | { type: 'start'; request: WeaveSession['request']; targetLabel: string }
  | { type: 'refresh' }
  | { type: 'previewLoaded'; preview: WeavePrecedentsPreviewResponse }
  | { type: 'previewFailed'; message: string }
  | { type: 'applyStarted' }
  | { type: 'applyConflict'; message: string }
  | { type: 'applyFailed'; message: string }
  | { type: 'close' };

export function weaveSessionReducer(
  state: WeaveSession | null,
  action: WeaveAction,
): WeaveSession | null {
  if (action.type === 'start') {
    return {
      request: action.request,
      targetLabel: action.targetLabel,
      phase: 'loading',
      preview: null,
      message: null,
    };
  }
  if (action.type === 'close' || state === null) return null;

  switch (action.type) {
    case 'refresh':
      // The stale preview is dropped so nothing from the old base text can be applied.
      return { ...state, phase: 'loading', preview: null, message: null };
    case 'previewLoaded':
      return state.phase === 'loading'
        ? { ...state, phase: 'ready', preview: action.preview, message: null }
        : state;
    case 'previewFailed':
      return state.phase === 'loading'
        ? { ...state, phase: 'error', preview: null, message: action.message }
        : state;
    case 'applyStarted':
      return state.preview && (state.phase === 'ready' || state.phase === 'error')
        ? { ...state, phase: 'applying', message: null }
        : state;
    case 'applyConflict':
      return state.phase === 'applying'
        ? { ...state, phase: 'conflict', message: action.message }
        : state;
    case 'applyFailed':
      return state.phase === 'applying'
        ? { ...state, phase: 'error', message: action.message }
        : state;
    default:
      return state;
  }
}

/** Custom (unpinned) counsel citations requested for this weave, for the apply payload. */
export function requestedCustomCitations(session: WeaveSession): CounselCitationInput[] {
  return session.request.customCitations ?? [];
}

/** Safe text for a failure: API errors carry vetted text; local guard errors carry their own. */
export function weaveErrorMessage(error: unknown): string {
  return error instanceof Error && !isApiError(error) ? error.message : getErrorMessage(error);
}

/**
 * The state change for a failed apply: a `409` (block edited since the preview, locked, or AI
 * population running) becomes a conflict that keeps the preview and offers a refresh; anything
 * else is an error the lawyer can retry.
 */
export function weaveApplyFailureAction(error: unknown): WeaveAction {
  if (isApiError(error) && error.status === 409) {
    return { type: 'applyConflict', message: getErrorMessage(error) };
  }
  return { type: 'applyFailed', message: weaveErrorMessage(error) };
}
/** User-facing text for a weave that changed nothing. */
export function emptyWeaveMessage(mode: WeavePrecedentsPreviewRequest['mode'], label: string) {
  return mode === 'AI_PICK'
    ? `No further verified authority could be woven into “${label}”. Nothing was changed.`
    : `The selected authorities could not be woven into “${label}”. Nothing was changed.`;
}
