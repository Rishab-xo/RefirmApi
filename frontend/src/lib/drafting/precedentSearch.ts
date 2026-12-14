/**
 * Debounced, abortable precedent lookup shared by the Precedents tab, the `/cite` popup and the
 * Judgments Library. Framework-free so its timing and cancellation rules are unit-testable;
 * `usePrecedentSearch` adapts it to React.
 */

import { isAbortError } from '@/lib/api';
import { MIN_PRECEDENT_QUERY_LENGTH } from './api';
import type { PrecedentSearchHit } from './types';

export const PRECEDENT_SEARCH_DEBOUNCE_MS = 275;

export type PrecedentSearchStatus = 'idle' | 'loading' | 'ready' | 'error';

export interface PrecedentSearchState {
  /** The trimmed query the results belong to. */
  query: string;
  status: PrecedentSearchStatus;
  results: PrecedentSearchHit[];
  error: unknown;
}

export const IDLE_PRECEDENT_SEARCH: PrecedentSearchState = {
  query: '',
  status: 'idle',
  results: [],
  error: null,
};

export type PrecedentSearchFn = (
  query: string,
  signal: AbortSignal,
) => Promise<PrecedentSearchHit[]>;

export interface PrecedentSearchController {
  /** Schedules a search for `rawQuery`; queries under 2 characters reset to idle with no request. */
  update(rawQuery: string): void;
  /** Cancels any pending or in-flight search (no further state is emitted for it). */
  cancel(): void;
}

/** True when a query is long enough for the server to accept it. */
export function isSearchableQuery(rawQuery: string): boolean {
  return rawQuery.trim().length >= MIN_PRECEDENT_QUERY_LENGTH;
}

/**
 * Creates a controller that waits `debounceMs` after the last keystroke, aborts the previous
 * request whenever a new query arrives, and never emits results for a superseded query.
 */
export function createPrecedentSearchController(
  search: PrecedentSearchFn,
  onState: (state: PrecedentSearchState) => void,
  debounceMs = PRECEDENT_SEARCH_DEBOUNCE_MS,
): PrecedentSearchController {
  let timer: ReturnType<typeof setTimeout> | null = null;
  let controller: AbortController | null = null;

  const cancel = () => {
    if (timer !== null) clearTimeout(timer);
    timer = null;
    controller?.abort();
    controller = null;
  };

  const run = (query: string) => {
    const current = new AbortController();
    controller = current;
    search(query, current.signal).then(
      (results) => {
        if (current.signal.aborted) return;
        controller = null;
        onState({ query, status: 'ready', results, error: null });
      },
      (error: unknown) => {
        if (current.signal.aborted || isAbortError(error)) return;
        controller = null;
        onState({ query, status: 'error', results: [], error });
      },
    );
  };

  return {
    update(rawQuery: string) {
      cancel();
      const query = rawQuery.trim();
      if (query.length < MIN_PRECEDENT_QUERY_LENGTH) {
        onState({ ...IDLE_PRECEDENT_SEARCH, query });
        return;
      }
      onState({ query, status: 'loading', results: [], error: null });
      timer = setTimeout(() => {
        timer = null;
        run(query);
      }, debounceMs);
    },
    cancel,
  };
}
