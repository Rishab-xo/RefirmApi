'use client';

import { useCallback, useEffect, useState } from 'react';
import { getErrorMessage, isAbortError } from '@/lib/api';

export type AsyncFetcher<T> = (signal: AbortSignal) => Promise<T>;

export interface AsyncResource<T> {
  data: T | undefined;
  /** User-safe error message, or null. */
  error: string | null;
  loading: boolean;
  reload: () => void;
}

interface SettledState<T> {
  fetcher: AsyncFetcher<T>;
  token: number;
  data?: T;
  error: string | null;
}

/**
 * Loads data for the given fetcher and re-runs when the fetcher identity
 * changes (wrap it in `useCallback` with its inputs as dependencies).
 *
 * - The previous in-flight request is aborted on every change and on unmount.
 * - Results of superseded requests are ignored, so fast typing can never show
 *   stale results.
 * - Pass `null` to skip loading.
 */
export function useAsyncResource<T>(fetcher: AsyncFetcher<T> | null): AsyncResource<T> {
  const [reloadToken, setReloadToken] = useState(0);
  const [settled, setSettled] = useState<SettledState<T> | null>(null);

  useEffect(() => {
    if (!fetcher) return;
    const controller = new AbortController();

    fetcher(controller.signal).then(
      (data) => {
        if (!controller.signal.aborted) {
          setSettled({ fetcher, token: reloadToken, data, error: null });
        }
      },
      (error: unknown) => {
        if (controller.signal.aborted || isAbortError(error)) return;
        setSettled({ fetcher, token: reloadToken, error: getErrorMessage(error) });
      },
    );

    return () => controller.abort();
  }, [fetcher, reloadToken]);

  const reload = useCallback(() => setReloadToken((token) => token + 1), []);

  const isCurrent =
    settled !== null && settled.fetcher === fetcher && settled.token === reloadToken;

  return {
    data: isCurrent ? settled.data : undefined,
    error: isCurrent ? settled.error : null,
    loading: fetcher !== null && !isCurrent,
    reload,
  };
}
