'use client';

import { Loader2, Sparkles, TextCursorInput, X } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { Button } from '@/components/ui/Button';
import { getErrorMessage, type ApiClient } from '@/lib/api';
import { primaryCitationOf } from '@/lib/drafting/precedentWeave';
import type { CounselCitationInput, PrecedentSearchHit } from '@/lib/drafting/types';
import { CounselCitationForm } from './CounselCitationForm';
import { PrecedentSourceBadge } from './PrecedentBadges';
import { usePrecedentSearch } from './usePrecedentSearch';

export type CiteChoice =
  | { kind: 'verified'; hit: PrecedentSearchHit }
  | { kind: 'counsel'; citation: CounselCitationInput };

interface CiteLookupPopoverProps {
  client: ApiClient;
  /** Viewport position (fixed) just below the cursor. */
  anchor: { top: number; left: number };
  initialQuery: string;
  blockLabel: string;
  /** Non-null when AI weaving is unavailable right now (insert stays available). */
  weaveBlockedReason: string | null;
  onWeave: (choice: CiteChoice) => void;
  onInsert: (choice: CiteChoice) => void;
  onClose: () => void;
}

/**
 * Lightweight `/cite` popup: searches verified judgments (debounced, ≥ 2 characters), with a
 * counsel-supplied fallback. Each choice can be woven into this section by AI (Preview → Apply)
 * or inserted as a plain `Case Title, Citation`.
 */
export function CiteLookupPopover({
  client,
  anchor,
  initialQuery,
  blockLabel,
  weaveBlockedReason,
  onWeave,
  onInsert,
  onClose,
}: CiteLookupPopoverProps) {
  const search = usePrecedentSearch(client, { limit: 6, initialInput: initialQuery });
  const [customOpen, setCustomOpen] = useState(false);
  const rootRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    inputRef.current?.focus();
    const onPointerDown = (event: PointerEvent) => {
      if (rootRef.current && !rootRef.current.contains(event.target as Node)) onClose();
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose();
    };
    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [onClose]);

  const top = Math.max(8, Math.min(anchor.top, window.innerHeight - 380));
  const left = Math.max(8, Math.min(anchor.left, window.innerWidth - 376));
  const showCustomHint = search.status === 'ready' && search.results.length === 0;

  return (
    <div
      ref={rootRef}
      role="dialog"
      aria-label="Cite a judgment"
      className="fixed z-[1500] flex max-h-[360px] w-[360px] flex-col overflow-hidden rounded-lg border border-gray-200 bg-white shadow-lg"
      style={{ top, left }}
    >
      <div className="flex items-center gap-2 border-b border-gray-200 p-2">
        <input
          ref={inputRef}
          type="search"
          className="input h-8 flex-1 text-sm"
          placeholder="Search a judgment to cite…"
          aria-label="Search a judgment to cite"
          maxLength={200}
          value={search.input}
          onChange={(event) => search.setInput(event.target.value)}
        />
        {search.status === 'loading' && (
          <Loader2 size={14} className="animate-spin text-gray-400" aria-label="Searching" />
        )}
        <button
          type="button"
          onClick={onClose}
          aria-label="Close judgment search"
          className="inline-flex h-6 w-6 items-center justify-center rounded-md text-gray-500 hover:bg-gray-100"
        >
          <X size={14} aria-hidden="true" />
        </button>
      </div>

      <div className="flex-1 overflow-y-auto p-2 text-sm">
        <p className="mb-1.5 text-xs text-gray-500">
          Citing in <strong>{blockLabel}</strong>
        </p>
        {search.status === 'idle' && !customOpen && (
          <p className="text-xs text-gray-500">Type at least 2 characters.</p>
        )}
        {search.status === 'error' && (
          <p className="text-xs text-danger-700" role="alert">
            {getErrorMessage(search.error)}
          </p>
        )}
        {showCustomHint && (
          <p className="text-xs text-gray-500">
            No verified judgment matches “{search.query}”. Add it as a counsel-supplied citation
            below.
          </p>
        )}
        <ul className="flex flex-col gap-1.5">
          {search.results.map((hit) => {
            const choice: CiteChoice = { kind: 'verified', hit };
            return (
              <li key={hit.id} className="rounded-md border border-gray-200 p-2">
                <p className="leading-snug font-semibold text-gray-900">{hit.caseTitle}</p>
                <div className="mt-0.5 flex flex-wrap items-center gap-1 text-xs text-gray-600">
                  {primaryCitationOf(hit) && <span>{primaryCitationOf(hit)}</span>}
                  <PrecedentSourceBadge sourceType={hit.sourceType} />
                </div>
                {hit.oneLineRatio && (
                  <p className="mt-0.5 line-clamp-1 text-xs text-gray-600">{hit.oneLineRatio}</p>
                )}
                <CiteActions
                  weaveBlockedReason={weaveBlockedReason}
                  onWeave={() => onWeave(choice)}
                  onInsert={() => onInsert(choice)}
                />
              </li>
            );
          })}
        </ul>

        <button
          type="button"
          className="mt-2 text-xs font-medium text-accent-700 hover:underline"
          aria-expanded={customOpen}
          onClick={() => setCustomOpen((open) => !open)}
        >
          + Custom citation (counsel-supplied)
        </button>
        {customOpen && (
          <div className="mt-1.5 rounded-md border border-gray-200 bg-gray-50 p-2">
            <CounselCitationForm
              initialCaseTitle={search.input.trim()}
              actions={[
                ...(weaveBlockedReason
                  ? []
                  : [
                      {
                        label: 'Weave into this section (AI)',
                        variant: 'primary' as const,
                        onSelect: (citation: CounselCitationInput) =>
                          onWeave({ kind: 'counsel', citation }),
                      },
                    ]),
                {
                  label: 'Insert citation only',
                  onSelect: (citation: CounselCitationInput) =>
                    onInsert({ kind: 'counsel', citation }),
                },
              ]}
            />
          </div>
        )}
      </div>
    </div>
  );
}

function CiteActions({
  weaveBlockedReason,
  onWeave,
  onInsert,
}: {
  weaveBlockedReason: string | null;
  onWeave: () => void;
  onInsert: () => void;
}) {
  return (
    <div className="mt-1.5 flex flex-wrap gap-1.5">
      <Button
        size="sm"
        variant="primary"
        disabled={weaveBlockedReason !== null}
        title={weaveBlockedReason ?? undefined}
        onClick={onWeave}
      >
        <Sparkles size={12} aria-hidden="true" />
        <span>Weave into this section (AI)</span>
      </Button>
      <Button size="sm" variant="secondary" onClick={onInsert}>
        <TextCursorInput size={12} aria-hidden="true" />
        <span>Insert citation only</span>
      </Button>
    </div>
  );
}
