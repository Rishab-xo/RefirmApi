import { describe, expect, it } from 'vitest';
import { ApiError } from '@/lib/api/errors';
import type { WeavePrecedentsPreviewResponse } from '@/lib/drafting/types';
import {
  emptyWeaveMessage,
  weaveApplyFailureAction,
  weaveSessionReducer,
  type WeaveSession,
} from './weaveSession';

const PREVIEW: WeavePrecedentsPreviewResponse = {
  targetBlockKey: 'GROUNDS',
  baseBlockHash: 'hash-1',
  originalContent: 'A.',
  proposedContent: 'A. Woven.',
  wovenAuthorities: [
    { id: 'sc_1', title: 'T', citation: 'C', sourceType: 'SC_VERIFIED', excerpt: null },
  ],
  crossReferenceWarning: null,
  firewallWarnings: [],
};

function started(): WeaveSession | null {
  return weaveSessionReducer(null, {
    type: 'start',
    request: { mode: 'SELECTED', precedentIds: ['sc_1'], targetBlockKey: 'GROUNDS' },
    targetLabel: 'Grounds',
  });
}

describe('weaveSessionReducer', () => {
  it('runs loading → ready → applying → closed', () => {
    let state = started();
    expect(state?.phase).toBe('loading');
    state = weaveSessionReducer(state, { type: 'previewLoaded', preview: PREVIEW });
    expect(state?.phase).toBe('ready');
    state = weaveSessionReducer(state, { type: 'applyStarted' });
    expect(state?.phase).toBe('applying');
    expect(weaveSessionReducer(state, { type: 'close' })).toBeNull();
  });

  it('on 409 keeps the preview, shows the conflict and blocks a second apply of stale text', () => {
    let state = weaveSessionReducer(started(), { type: 'previewLoaded', preview: PREVIEW });
    state = weaveSessionReducer(state, { type: 'applyStarted' });
    state = weaveSessionReducer(
      state,
      weaveApplyFailureAction(new ApiError('conflict', 'Target block was modified', 409)),
    );
    expect(state).toMatchObject({ phase: 'conflict', message: 'Target block was modified' });
    expect(state?.preview).toBe(PREVIEW);
    // Apply is not allowed again from a conflict: only a refreshed preview can be applied.
    expect(weaveSessionReducer(state, { type: 'applyStarted' })?.phase).toBe('conflict');
  });

  it('refresh drops the stale preview and reloads on the latest text', () => {
    let state = weaveSessionReducer(started(), { type: 'previewLoaded', preview: PREVIEW });
    state = weaveSessionReducer(state, { type: 'applyStarted' });
    state = weaveSessionReducer(state, { type: 'applyConflict', message: 'changed' });
    state = weaveSessionReducer(state, { type: 'refresh' });
    expect(state).toMatchObject({ phase: 'loading', preview: null, message: null });
    state = weaveSessionReducer(state, {
      type: 'previewLoaded',
      preview: { ...PREVIEW, baseBlockHash: 'hash-2' },
    });
    expect(state?.preview?.baseBlockHash).toBe('hash-2');
    expect(state?.request.targetBlockKey).toBe('GROUNDS');
  });

  it('other apply failures are retryable errors, not conflicts', () => {
    let state = weaveSessionReducer(started(), { type: 'previewLoaded', preview: PREVIEW });
    state = weaveSessionReducer(state, { type: 'applyStarted' });
    state = weaveSessionReducer(
      state,
      weaveApplyFailureAction(new ApiError('server', 'Something went wrong', 500)),
    );
    expect(state?.phase).toBe('error');
    expect(weaveSessionReducer(state, { type: 'applyStarted' })?.phase).toBe('applying');
  });

  it('ignores a preview that arrives after the session was closed', () => {
    const closed = weaveSessionReducer(started(), { type: 'close' });
    expect(weaveSessionReducer(closed, { type: 'previewLoaded', preview: PREVIEW })).toBeNull();
  });

  it('words an empty AI pick as a no-op', () => {
    expect(emptyWeaveMessage('AI_PICK', 'Grounds')).toContain('Nothing was changed');
  });
});
