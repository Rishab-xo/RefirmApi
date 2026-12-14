import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '@/lib/api';
import { ApiError } from '@/lib/api/errors';
import { searchPrecedents } from './api';
import {
  createPrecedentSearchController,
  isSearchableQuery,
  PRECEDENT_SEARCH_DEBOUNCE_MS,
  type PrecedentSearchState,
} from './precedentSearch';
import type { PrecedentSearchHit } from './types';

function hit(id: string): PrecedentSearchHit {
  return {
    id,
    caseTitle: `Case ${id}`,
    neutralCitation: null,
    reportedCitation: '(2014) 8 SCC 273',
    decisionDate: null,
    oneLineRatio: null,
    sourceType: 'SC_VERIFIED',
  };
}

describe('searchPrecedents guard', () => {
  it('never calls the server for queries shorter than 2 trimmed characters', async () => {
    const get = vi.fn();
    const client = { get } as unknown as ApiClient;
    await expect(searchPrecedents(client, '')).resolves.toEqual([]);
    await expect(searchPrecedents(client, ' a ')).resolves.toEqual([]);
    expect(get).not.toHaveBeenCalled();
  });

  it('sends the trimmed query, limit and abort signal', async () => {
    const get = vi.fn().mockResolvedValue([hit('a')]);
    const client = { get } as unknown as ApiClient;
    const signal = new AbortController().signal;
    await searchPrecedents(client, '  arnesh ', 5, signal);
    expect(get).toHaveBeenCalledWith('/precedents/search', {
      query: { q: 'arnesh', limit: 5 },
      signal,
    });
  });

  it('isSearchableQuery mirrors the 2-character rule', () => {
    expect(isSearchableQuery(' x ')).toBe(false);
    expect(isSearchableQuery('xy')).toBe(true);
  });
});

describe('createPrecedentSearchController', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('debounces keystrokes into one request for the latest query', async () => {
    const search = vi.fn().mockResolvedValue([hit('a')]);
    const states: PrecedentSearchState[] = [];
    const controller = createPrecedentSearchController(search, (s) => states.push(s));

    controller.update('ar');
    controller.update('arn');
    controller.update('arnesh');
    expect(search).not.toHaveBeenCalled();

    await vi.advanceTimersByTimeAsync(PRECEDENT_SEARCH_DEBOUNCE_MS);
    expect(search).toHaveBeenCalledTimes(1);
    expect(search.mock.calls[0]?.[0]).toBe('arnesh');
    expect(states.at(-1)).toMatchObject({ query: 'arnesh', status: 'ready' });
  });

  it('skips short queries and resets to idle without a request', async () => {
    const search = vi.fn().mockResolvedValue([]);
    const states: PrecedentSearchState[] = [];
    const controller = createPrecedentSearchController(search, (s) => states.push(s));
    controller.update('a');
    await vi.advanceTimersByTimeAsync(PRECEDENT_SEARCH_DEBOUNCE_MS * 2);
    expect(search).not.toHaveBeenCalled();
    expect(states.at(-1)?.status).toBe('idle');
  });

  it('aborts the in-flight request when the query changes and ignores its late result', async () => {
    let resolveFirst: (value: PrecedentSearchHit[]) => void = () => undefined;
    const signals: AbortSignal[] = [];
    const search = vi.fn((query: string, signal: AbortSignal) => {
      signals.push(signal);
      if (query === 'first') {
        return new Promise<PrecedentSearchHit[]>((resolve) => {
          resolveFirst = resolve;
        });
      }
      return Promise.resolve([hit('second')]);
    });
    const states: PrecedentSearchState[] = [];
    const controller = createPrecedentSearchController(search, (s) => states.push(s));

    controller.update('first');
    await vi.advanceTimersByTimeAsync(PRECEDENT_SEARCH_DEBOUNCE_MS);
    controller.update('second');
    expect(signals[0]?.aborted).toBe(true);

    await vi.advanceTimersByTimeAsync(PRECEDENT_SEARCH_DEBOUNCE_MS);
    resolveFirst([hit('stale')]);
    await Promise.resolve();

    const ready = states.filter((s) => s.status === 'ready');
    expect(ready).toHaveLength(1);
    expect(ready[0]?.results.map((r) => r.id)).toEqual(['second']);
  });

  it('reports server errors but swallows aborts', async () => {
    const search = vi
      .fn()
      .mockRejectedValueOnce(new ApiError('aborted', 'cancelled'))
      .mockRejectedValueOnce(new ApiError('server', 'down', 500));
    const states: PrecedentSearchState[] = [];
    const controller = createPrecedentSearchController(search, (s) => states.push(s));

    controller.update('aa');
    await vi.advanceTimersByTimeAsync(PRECEDENT_SEARCH_DEBOUNCE_MS);
    expect(states.at(-1)?.status).toBe('loading');

    controller.update('bb');
    await vi.advanceTimersByTimeAsync(PRECEDENT_SEARCH_DEBOUNCE_MS);
    expect(states.at(-1)).toMatchObject({ query: 'bb', status: 'error' });
  });

  it('cancel() stops a pending debounce', async () => {
    const search = vi.fn().mockResolvedValue([]);
    const controller = createPrecedentSearchController(search, () => undefined);
    controller.update('arnesh');
    controller.cancel();
    await vi.advanceTimersByTimeAsync(PRECEDENT_SEARCH_DEBOUNCE_MS * 2);
    expect(search).not.toHaveBeenCalled();
  });
});
