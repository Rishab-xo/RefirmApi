import type { DocumentBlock } from '@/lib/drafting/types';

/** Where the cursor sits, as far as the section-scoped chat is concerned. */
export type CursorSectionKind = 'ai' | 'template' | 'none';

export interface CursorTargetResult {
  /** `ai`: an AI section; `template`: any other saved block; `none`: outside every known block. */
  kind: CursorSectionKind;
  /** The block under the cursor (null for `none`). */
  blockId: string | null;
  /**
   * The AI block key the chat should switch to, or null to keep the current target. It is set
   * only when the cursor enters an AI section other than the block it was last in, so a section
   * picked by hand stays picked while the cursor moves within the same section.
   */
  nextTargetKey: string | null;
}

/**
 * Maps the document block under the cursor to the chat target.
 *
 * @param blockId block id from `findDocumentBlockAt`, or null when the cursor is in no block
 * @param documentBlocks the server draft's blocks
 * @param aiBlockKeys the template's AI block keys (only these can be refined)
 * @param lastCursorBlockId the block the cursor was last in (null before the first visit)
 */
export function resolveCursorTarget(
  blockId: string | null,
  documentBlocks: readonly Pick<DocumentBlock, 'blockId' | 'aiBlockKey'>[],
  aiBlockKeys: readonly string[],
  lastCursorBlockId: string | null,
): CursorTargetResult {
  if (!blockId) return { kind: 'none', blockId: null, nextTargetKey: null };
  const block = documentBlocks.find((candidate) => candidate.blockId === blockId);
  if (!block) return { kind: 'none', blockId: null, nextTargetKey: null };

  const aiKey = block.aiBlockKey;
  if (!aiKey || !aiBlockKeys.includes(aiKey)) {
    return { kind: 'template', blockId, nextTargetKey: null };
  }
  return {
    kind: 'ai',
    blockId,
    nextTargetKey: blockId === lastCursorBlockId ? null : aiKey,
  };
}
