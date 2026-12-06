'use client';

import {
  Check,
  CheckCheck,
  ChevronLeft,
  ChevronRight,
  Loader2,
  Square,
  X,
  XCircle,
} from 'lucide-react';
import { Button } from '@/components/ui/Button';
import type { PendingSuggestionItem } from '../extensions/TrackChanges';

interface ReviewSuggestionBarProps {
  isStreaming: boolean;
  activeCommandLabel: string | null;
  streamedText: string;
  onStopStreaming: () => void;
  suggestions: PendingSuggestionItem[];
  activeSuggestionId: string | null;
  onNavigate: (direction: 'prev' | 'next') => void;
  onAccept: (id: string) => void;
  onReject: (id: string) => void;
  onAcceptAll: () => void;
  onRejectAll: () => void;
}

/**
 * Sticky review strip for live SSE AI streaming progress and one-click Accept/Reject of tracked redlines.
 */
export function ReviewSuggestionBar({
  isStreaming,
  activeCommandLabel,
  streamedText,
  onStopStreaming,
  suggestions,
  activeSuggestionId,
  onNavigate,
  onAccept,
  onReject,
  onAcceptAll,
  onRejectAll,
}: ReviewSuggestionBarProps) {
  if (!isStreaming && suggestions.length === 0) return null;

  const activeIndex = Math.max(
    0,
    suggestions.findIndex((s) => s.id === activeSuggestionId),
  );
  const current = suggestions[activeIndex] ?? suggestions[0];

  const previewLine = streamedText.replace(/\s+/g, ' ').trim();
  const clippedStream = previewLine.length > 90 ? `${previewLine.slice(-90)}` : previewLine;

  return (
    <div
      role="region"
      aria-label="Tracked changes and AI review bar"
      className="flex flex-wrap items-center justify-between gap-2 border-b border-[#F2D3C2] bg-[#FFF8F4] px-3 py-2 text-xs text-[#111110] sm:px-5"
    >
      {isStreaming ? (
        <>
          <div className="flex min-w-0 flex-1 items-center gap-2">
            <Loader2
              size={14}
              className="shrink-0 animate-spin text-[#963417]"
              aria-hidden="true"
            />
            <span className="shrink-0 font-semibold text-[#963417]">
              AI · {activeCommandLabel || 'Drafting'}…
            </span>
            {clippedStream && (
              <span className="truncate text-[#3A3A3A]/75 italic">{clippedStream}</span>
            )}
          </div>
          <Button variant="secondary" size="sm" onClick={onStopStreaming}>
            <Square size={11} aria-hidden="true" />
            <span>Stop</span>
          </Button>
        </>
      ) : (
        <>
          <div className="flex min-w-0 flex-1 items-center gap-2">
            <span className="inline-flex shrink-0 items-center rounded-full bg-[#963417]/10 px-2 py-0.5 text-[11px] font-semibold text-[#963417]">
              {suggestions.length} pending suggestion{suggestions.length === 1 ? '' : 's'}
            </span>
            {current && (
              <span className="truncate text-[#232323]">
                <strong className="font-semibold">{current.label}</strong>
                {current.preview ? ` — “${current.preview}”` : ''}
              </span>
            )}
          </div>

          <div className="flex flex-wrap items-center gap-1">
            {suggestions.length > 1 && (
              <div className="mr-1 flex items-center gap-0.5 rounded-md border border-[#E7E7E4] bg-white px-1">
                <button
                  type="button"
                  onClick={() => onNavigate('prev')}
                  aria-label="Previous suggestion"
                  className="inline-flex h-6 w-6 items-center justify-center rounded hover:bg-[#FAF8F5]"
                >
                  <ChevronLeft size={13} aria-hidden="true" />
                </button>
                <span className="px-1 text-[11px] font-medium tabular-nums text-[#3A3A3A]/75">
                  {activeIndex + 1}/{suggestions.length}
                </span>
                <button
                  type="button"
                  onClick={() => onNavigate('next')}
                  aria-label="Next suggestion"
                  className="inline-flex h-6 w-6 items-center justify-center rounded hover:bg-[#FAF8F5]"
                >
                  <ChevronRight size={13} aria-hidden="true" />
                </button>
              </div>
            )}

            {current && (
              <>
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={() => onAccept(current.id)}
                  className="border-emerald-300 bg-emerald-50 text-emerald-800 hover:bg-emerald-100"
                >
                  <Check size={13} aria-hidden="true" />
                  <span>Accept</span>
                </Button>
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={() => onReject(current.id)}
                  className="border-rose-300 bg-rose-50 text-rose-800 hover:bg-rose-100"
                >
                  <X size={13} aria-hidden="true" />
                  <span>Reject</span>
                </Button>
              </>
            )}

            {suggestions.length > 1 && (
              <>
                <Button variant="ghost" size="sm" onClick={onAcceptAll}>
                  <CheckCheck size={13} aria-hidden="true" />
                  <span>Accept All</span>
                </Button>
                <Button variant="ghost" size="sm" onClick={onRejectAll}>
                  <XCircle size={13} aria-hidden="true" />
                  <span>Reject All</span>
                </Button>
              </>
            )}
          </div>
        </>
      )}
    </div>
  );
}
