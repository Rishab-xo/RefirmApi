'use client';

import { useCallback, useEffect, useRef, useState } from 'react';
import type { ApiClient } from '@/lib/api';
import { searchPrecedents } from '@/lib/drafting/api';
import {
  createPrecedentSearchController,
  IDLE_PRECEDENT_SEARCH,
  type PrecedentSearchController,
  type PrecedentSearchState,
} from '@/lib/drafting/precedentSearch';

export interface UsePrecedentSearchResult extends PrecedentSearchState {
  /** The raw text in the search box. */
  input: string;
  setInput: (value: string) => void;
  clear: () => void;
}

/**
 * Debounced (`275ms`), abortable `GET /precedents/search` for a search box. Queries shorter
 * than 2 characters never reach the server; pending requests are aborted on every keystroke
 * and on unmount (StrictMode-safe: the controller is created inside the effect).
 */
export function usePrecedentSearch(
  client: ApiClient,
  options: { limit?: number; initialInput?: string } = {},
): UsePrecedentSearchResult {
  const { limit = 10, initialInput = '' } = options;
  const [input, setInputState] = useState(initialInput);
  const [state, setState] = useState<PrecedentSearchState>(IDLE_PRECEDENT_SEARCH);
  const controllerRef = useRef<PrecedentSearchController | null>(null);
  const initialInputRef = useRef(initialInput);

  useEffect(() => {
    const controller = createPrecedentSearchController(
      (query, signal) => searchPrecedents(client, query, limit, signal),
      setState,
    );
    controllerRef.current = controller;
    if (initialInputRef.current) controller.update(initialInputRef.current);
    return () => {
      controller.cancel();
      if (controllerRef.current === controller) controllerRef.current = null;
    };
  }, [client, limit]);

  const setInput = useCallback((value: string) => {
    initialInputRef.current = value;
    setInputState(value);
    controllerRef.current?.update(value);
  }, []);

  const clear = useCallback(() => setInput(''), [setInput]);

  return { ...state, input, setInput, clear };
}
