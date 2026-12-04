'use client';

import { FileText, Info, X } from 'lucide-react';
import { useEffect, useId, useMemo, useRef, useState, type FormEvent, type RefObject } from 'react';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { Input } from '@/components/ui/Field';
import { StateView } from '@/components/ui/StateView';
import { locateAnchorInPages, type AnchorMatch } from '@/lib/judgments/anchorLocator';
import { buildFormattedPageBlocks, type PageBlock } from '@/lib/judgments/textFormatter';
import type { DrawerPage, JudgmentAnchor } from '@/lib/judgments/types';

interface JudgmentFullTextPagesViewProps {
  fullTextPages: readonly DrawerPage[] | null | undefined;
  /** Passage to scroll to and highlight. Pass a new object to re-trigger a jump. */
  pendingAnchor?: JudgmentAnchor | null;
  emptyMessage?: string;
}

function scrollBehavior(): ScrollBehavior {
  return window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth';
}

function BlockContent({
  block,
  markRef,
}: {
  block: PageBlock;
  markRef?: RefObject<HTMLElement | null>;
}) {
  if (block.hlStart === null || block.hlEnd === null || block.hlEnd <= block.hlStart) {
    return <>{block.text}</>;
  }
  return (
    <>
      {block.text.slice(0, block.hlStart)}
      <mark
        ref={markRef}
        className="rounded-sm bg-[#963417]/12 px-1 py-0.5 text-[#111110] ring-1 ring-[#963417]/30"
      >
        {block.text.slice(block.hlStart, block.hlEnd)}
      </mark>
      {block.text.slice(block.hlEnd)}
    </>
  );
}

/**
 * Renders judgment pages as cleaned-up text with page jumping and passage
 * highlighting. All judgment text is rendered as React text — never as HTML.
 */
export function JudgmentFullTextPagesView({
  fullTextPages,
  pendingAnchor,
  emptyMessage = 'The full text of this judgment is not available.',
}: JudgmentFullTextPagesViewProps) {
  const pages = useMemo(() => fullTextPages ?? [], [fullTextPages]);
  const jumpInputId = useId();
  const highlightRef = useRef<HTMLElement | null>(null);
  const firstPageRef = useRef<HTMLDivElement | null>(null);
  const pageRefs = useRef(new Map<number, HTMLDivElement>());

  const hasAnchorRequest = Boolean(pendingAnchor?.anchorQuote || pendingAnchor?.paraRef);

  const anchorMatch: AnchorMatch | null = useMemo(() => {
    if (!hasAnchorRequest || pages.length === 0) return null;
    return locateAnchorInPages(pages, pendingAnchor?.anchorQuote, pendingAnchor?.paraRef);
  }, [hasAnchorRequest, pages, pendingAnchor]);

  // The page-jump input follows the matched page until the user edits it.
  const [jumpDraft, setJumpDraft] = useState<{ anchor: AnchorMatch | null; value: string } | null>(
    null,
  );
  const jumpValue =
    jumpDraft && jumpDraft.anchor === anchorMatch
      ? jumpDraft.value
      : String(anchorMatch?.pageNumber ?? 1);

  const [dismissedAnchor, setDismissedAnchor] = useState<JudgmentAnchor | null>(null);

  useEffect(() => {
    if (anchorMatch && highlightRef.current) {
      highlightRef.current.scrollIntoView({ behavior: scrollBehavior(), block: 'center' });
    } else if (hasAnchorRequest && !anchorMatch && firstPageRef.current) {
      firstPageRef.current.scrollIntoView({ behavior: scrollBehavior(), block: 'start' });
    }
  }, [anchorMatch, hasAnchorRequest, pages]);

  const handleJump = (event: FormEvent) => {
    event.preventDefault();
    const requested = Number.parseInt(jumpValue, 10);
    if (Number.isNaN(requested) || pages.length === 0) return;
    const clamped = Math.max(1, Math.min(pages.length, requested));
    setJumpDraft({ anchor: anchorMatch, value: String(clamped) });
    const target =
      pageRefs.current.get(clamped) ??
      pageRefs.current.get(pages[clamped - 1]?.pageNumber ?? clamped);
    target?.scrollIntoView({ behavior: scrollBehavior(), block: 'start' });
  };

  if (pages.length === 0) {
    return (
      <Card>
        <StateView
          kind="empty"
          icon={<FileText size={24} aria-hidden="true" />}
          title="Full text unavailable"
          text={emptyMessage}
        />
      </Card>
    );
  }

  const showUnmatchedNote = hasAnchorRequest && !anchorMatch && pendingAnchor !== dismissedAnchor;

  return (
    <div className="flex flex-col gap-4">
      {pages.length > 3 && (
        <form
          className="flex flex-wrap items-center justify-between gap-3 rounded-md border border-gray-200 bg-gray-50 px-4 py-2.5"
          onSubmit={handleJump}
        >
          <span className="text-xs font-semibold text-gray-500 uppercase">
            Showing {pages.length} Pages
          </span>
          <div className="flex items-center gap-2 text-sm text-gray-700">
            <label htmlFor={jumpInputId} className="font-medium">
              Go to page
            </label>
            <Input
              id={jumpInputId}
              type="number"
              inputMode="numeric"
              min={1}
              max={pages.length}
              value={jumpValue}
              onChange={(event) => setJumpDraft({ anchor: anchorMatch, value: event.target.value })}
              className="h-8 w-16 text-center"
            />
            <span className="text-gray-500">of {pages.length}</span>
            <Button type="submit" variant="secondary" size="sm">
              Go
            </Button>
          </div>
        </form>
      )}

      {showUnmatchedNote && (
        <div
          className="flex items-center justify-between gap-3 rounded-md border border-accent-100 bg-accent-50 px-4 py-2.5 text-sm text-accent-700"
          role="status"
        >
          <div className="flex items-center gap-2">
            <Info size={16} className="shrink-0" aria-hidden="true" />
            <span>Could not locate the exact passage automatically; showing the full text.</span>
          </div>
          <Button
            variant="ghost"
            size="sm"
            iconOnly
            onClick={() => setDismissedAnchor(pendingAnchor ?? null)}
            aria-label="Dismiss notice"
          >
            <X size={14} aria-hidden="true" />
          </Button>
        </div>
      )}

      {pages.map((page, index) => {
        const text = typeof page.pageMarkdown === 'string' ? page.pageMarkdown : '';
        const isMatchedPage = anchorMatch?.pageNumber === page.pageNumber;
        const matchRange =
          isMatchedPage &&
          anchorMatch.startOffset >= 0 &&
          anchorMatch.endOffset <= text.length &&
          anchorMatch.startOffset < anchorMatch.endOffset
            ? { startOffset: anchorMatch.startOffset, endOffset: anchorMatch.endOffset }
            : null;

        const blocks = buildFormattedPageBlocks(text, matchRange);
        const firstHighlighted = blocks.findIndex(
          (b) => b.hlStart !== null && b.hlEnd !== null && b.hlEnd > b.hlStart,
        );

        return (
          <div
            key={page.pageNumber}
            id={`judgment-page-${page.pageNumber}`}
            ref={(element) => {
              if (index === 0) firstPageRef.current = element;
              if (element) pageRefs.current.set(page.pageNumber, element);
              else pageRefs.current.delete(page.pageNumber);
            }}
            className="paper flex flex-col gap-4"
          >
            <span className="border-b border-gray-100 pb-2 text-xs font-semibold tracking-wider text-gray-400 uppercase">
              Page {page.pageNumber} of {pages.length}
            </span>
            <div className="flex flex-col gap-3 text-base leading-relaxed text-gray-800">
              {blocks.map((block, blockIndex) => {
                const content = (
                  <BlockContent
                    block={block}
                    markRef={blockIndex === firstHighlighted ? highlightRef : undefined}
                  />
                );
                switch (block.type) {
                  case 'h1':
                    return (
                      <h2 key={block.key} className="mt-2 text-xl font-bold text-gray-900">
                        {content}
                      </h2>
                    );
                  case 'h2':
                    return (
                      <h3 key={block.key} className="mt-2 text-lg font-semibold text-gray-900">
                        {content}
                      </h3>
                    );
                  case 'h3':
                    return (
                      <h4 key={block.key} className="mt-1 text-md font-semibold text-gray-900">
                        {content}
                      </h4>
                    );
                  default:
                    return (
                      <p key={block.key} className="text-base leading-relaxed text-gray-800">
                        {content}
                      </p>
                    );
                }
              })}
            </div>
          </div>
        );
      })}
    </div>
  );
}
