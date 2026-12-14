import { describe, expect, it } from 'vitest';
import { resolveCursorTarget } from './chatTarget';

const BLOCKS = [
  { blockId: 'B01', aiBlockKey: null },
  { blockId: 'B02', aiBlockKey: 'facts' },
  { blockId: 'B03', aiBlockKey: 'grounds' },
  { blockId: 'B04', aiBlockKey: 'retired_key' },
];
const AI_KEYS = ['facts', 'grounds'];

describe('resolveCursorTarget', () => {
  it('targets the AI section the cursor enters', () => {
    expect(resolveCursorTarget('B02', BLOCKS, AI_KEYS, null)).toEqual({
      kind: 'ai',
      blockId: 'B02',
      nextTargetKey: 'facts',
    });
  });

  it('keeps the current target while the cursor stays in the same section', () => {
    expect(resolveCursorTarget('B02', BLOCKS, AI_KEYS, 'B02')).toEqual({
      kind: 'ai',
      blockId: 'B02',
      nextTargetKey: null,
    });
  });

  it('retargets when the cursor moves to another AI section', () => {
    expect(resolveCursorTarget('B03', BLOCKS, AI_KEYS, 'B02').nextTargetKey).toBe('grounds');
  });

  it('retargets when the cursor comes back from template text', () => {
    expect(resolveCursorTarget('B02', BLOCKS, AI_KEYS, 'B01').nextTargetKey).toBe('facts');
  });

  it('reports template text and keeps the target for blocks without an AI key', () => {
    expect(resolveCursorTarget('B01', BLOCKS, AI_KEYS, 'B02')).toEqual({
      kind: 'template',
      blockId: 'B01',
      nextTargetKey: null,
    });
  });

  it('treats an AI key the template no longer has as template text', () => {
    expect(resolveCursorTarget('B04', BLOCKS, AI_KEYS, null).kind).toBe('template');
  });

  it('changes nothing when the cursor is outside every known block', () => {
    const none = { kind: 'none', blockId: null, nextTargetKey: null };
    expect(resolveCursorTarget(null, BLOCKS, AI_KEYS, 'B02')).toEqual(none);
    expect(resolveCursorTarget('B99', BLOCKS, AI_KEYS, 'B02')).toEqual(none);
  });
});
