'use client';

import {
  Copy,
  FileCheck2,
  Loader2,
  MessageSquareText,
  Plus,
  Send,
  Sparkles,
  Square,
  Trash2,
  X,
} from 'lucide-react';
import { useId, useState, type FormEvent } from 'react';
import { Button } from '@/components/ui/Button';
import { Select } from '@/components/ui/Field';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import type { AiAnalysisCard } from '../../hooks/useAiEditorActions';
import type { DraftAiCommandId, DraftTone, RepresentingRole } from '../../lib/legalDraftPrompts';

interface AiAssistantDrawerProps {
  open: boolean;
  onClose: () => void;
  representingRole: RepresentingRole;
  onRoleChange: (role: RepresentingRole) => void;
  tone: DraftTone;
  onToneChange: (tone: DraftTone) => void;
  groundedFileCount?: number;
  groundedFieldCount?: number;
  isStreaming: boolean;
  analysisCards: AiAnalysisCard[];
  onClearCards: () => void;
  onRunCommand: (options: { command: DraftAiCommandId; customInstruction?: string }) => void;
  onStopStreaming: () => void;
  onInsertAsSuggestion: (text: string, label?: string) => void;
}

/**
 * Collapsible right-side AI Legal Drafting Assistant panel with Role/Tone selectors,
 * quick audit chips, live streamed analysis cards, and custom drafting prompt input.
 */
export function AiAssistantDrawer({
  open,
  onClose,
  representingRole,
  onRoleChange,
  tone,
  onToneChange,
  groundedFileCount = 0,
  groundedFieldCount = 0,
  isStreaming,
  analysisCards,
  onClearCards,
  onRunCommand,
  onStopStreaming,
  onInsertAsSuggestion,
}: AiAssistantDrawerProps) {
  const { copy } = useCopyToClipboard();
  const [promptInput, setPromptInput] = useState('');
  const roleSelectId = useId();
  const toneSelectId = useId();

  if (!open) return null;

  const handlePromptSubmit = (event: FormEvent) => {
    event.preventDefault();
    const instruction = promptInput.trim();
    if (!instruction || isStreaming) return;
    setPromptInput('');
    const looksLikeQuestion =
      instruction.endsWith('?') ||
      /^(?:what|why|how|when|where|who|which|explain|identify|check|summarize|list|does|is|are|can)\b/i.test(
        instruction,
      );
    onRunCommand({
      command: 'custom',
      customInstruction: instruction,
      ...(looksLikeQuestion ? { interactionKind: 'qa' as const } : {}),
    });
  };

  return (
    <aside
      aria-label="AI Legal Assistant"
      className="fixed inset-y-0 right-0 z-30 flex h-full w-full min-w-0 flex-col border-l border-[#E7E7E4] bg-white shadow-xl sm:static sm:z-auto sm:w-[340px] sm:shrink-0 sm:shadow-none"
    >
      <div className="flex items-center justify-between border-b border-[#E7E7E4]/85 px-4 py-3">
        <div className="flex items-center gap-2">
          <span className="inline-flex h-6 w-6 items-center justify-center rounded-md bg-[#FFF5EF] text-[#963417]">
            <Sparkles size={14} aria-hidden="true" />
          </span>
          <div>
            <h3 className="text-sm font-semibold text-[#111110]">AI Drafting Assistant</h3>
            <p className="text-xs text-[#3A3A3A]/65">Redline-first · Never overwrites</p>
            {(groundedFileCount > 0 || groundedFieldCount > 0) && (
              <p className="mt-0.5 text-[11.5px] font-medium text-emerald-700">
                Grounded in {groundedFileCount} case file{groundedFileCount === 1 ? '' : 's'} +{' '}
                {groundedFieldCount} matter field{groundedFieldCount === 1 ? '' : 's'}
              </p>
            )}
          </div>
        </div>
        <Button
          variant="ghost"
          size="sm"
          iconOnly
          aria-label="Close AI assistant"
          onClick={onClose}
        >
          <X size={15} aria-hidden="true" />
        </Button>
      </div>

      {/* Role & Tone Selectors */}
      <div className="grid grid-cols-2 gap-2 border-b border-[#E7E7E4]/85 bg-[#FAF9F6] px-3.5 py-2.5">
        <div className="flex flex-col gap-1">
          <label
            htmlFor={roleSelectId}
            className="text-[11.5px] font-semibold tracking-wide text-[#3A3A3A]/70 uppercase"
          >
            Representing
          </label>
          <Select
            id={roleSelectId}
            value={representingRole}
            onChange={(e) => onRoleChange(e.target.value as RepresentingRole)}
            className="h-8 bg-white text-xs"
          >
            <option value="neutral">Neutral</option>
            <option value="petitioner">Petitioner / Plaintiff</option>
            <option value="respondent">Respondent / Defendant</option>
            <option value="sender">Notice Sender</option>
            <option value="recipient">Notice Recipient</option>
          </Select>
        </div>

        <div className="flex flex-col gap-1">
          <label
            htmlFor={toneSelectId}
            className="text-[11.5px] font-semibold tracking-wide text-[#3A3A3A]/70 uppercase"
          >
            Tone
          </label>
          <Select
            id={toneSelectId}
            value={tone}
            onChange={(e) => onToneChange(e.target.value as DraftTone)}
            className="h-8 bg-white text-xs"
          >
            <option value="formal-court">Formal Court</option>
            <option value="firm-notice">Firm Notice</option>
            <option value="conciliatory">Conciliatory</option>
            <option value="plain-english">Plain English</option>
          </Select>
        </div>
      </div>

      {/* Quick Action Chips */}
      <div className="flex flex-wrap gap-1.5 border-b border-[#E7E7E4]/85 px-3.5 py-2.5">
        <button
          type="button"
          disabled={isStreaming}
          onClick={() => onRunCommand({ command: 'summarize' })}
          className="inline-flex items-center gap-1 rounded-full border border-[#E7E7E4] bg-white px-2.5 py-1 text-xs font-medium text-[#111110] hover:border-[#963417]/40 hover:bg-[#FFF8F4] disabled:opacity-50"
        >
          <MessageSquareText size={12} aria-hidden="true" />
          <span>Summarize Draft</span>
        </button>

        <button
          type="button"
          disabled={isStreaming}
          onClick={() => onRunCommand({ command: 'review' })}
          className="inline-flex items-center gap-1 rounded-full border border-[#E7E7E4] bg-white px-2.5 py-1 text-xs font-medium text-[#111110] hover:border-[#963417]/40 hover:bg-[#FFF8F4] disabled:opacity-50"
        >
          <FileCheck2 size={12} aria-hidden="true" />
          <span>Review for Risks</span>
        </button>

        <button
          type="button"
          disabled={isStreaming}
          onClick={() =>
            onRunCommand({
              command: 'review',
              customInstruction:
                'Check which standard Indian legal clauses or statutory verification / jurisdictional averments are missing from this draft.',
            })
          }
          className="inline-flex items-center gap-1 rounded-full border border-[#E7E7E4] bg-white px-2.5 py-1 text-xs font-medium text-[#111110] hover:border-[#963417]/40 hover:bg-[#FFF8F4] disabled:opacity-50"
        >
          <Sparkles size={12} aria-hidden="true" />
          <span>Check Missing Clauses</span>
        </button>
      </div>

      {/* Streamed Analysis Cards */}
      <div className="flex-1 space-y-3 overflow-y-auto px-3.5 py-3">
        {analysisCards.length === 0 ? (
          <div className="rounded-xl border border-dashed border-[#E7E7E4] bg-[#FAF9F6] p-4 text-xs leading-relaxed text-[#3A3A3A]/75">
            <p className="font-semibold text-[#111110]">How AI Drafting Works Here</p>
            <ul className="mt-1.5 list-disc space-y-1 pl-4">
              <li>
                Select text or press <kbd className="rounded bg-white px-1 font-mono">/</kbd> for
                redline rewrites (<span className="text-emerald-700">green</span> insertions /{' '}
                <span className="text-rose-700 line-through">red</span> deletions).
              </li>
              <li>Run Summarize or Review above to audit the full draft cleanly here.</li>
              <li>Role and Tone above apply automatically to every AI command.</li>
            </ul>
          </div>
        ) : (
          <>
            <div className="flex items-center justify-between">
              <span className="text-xs font-semibold tracking-wide text-[#3A3A3A]/60 uppercase">
                Analysis & Notes ({analysisCards.length})
              </span>
              <button
                type="button"
                disabled={isStreaming}
                onClick={onClearCards}
                className="inline-flex items-center gap-1 text-xs text-[#3A3A3A]/60 hover:text-[#111110] disabled:pointer-events-none disabled:opacity-40"
              >
                <Trash2 size={11} aria-hidden="true" />
                <span>Clear</span>
              </button>
            </div>
            {analysisCards.map((card) => (
              <div
                key={card.id}
                className="rounded-xl border border-[#E7E7E4] bg-[#FAF9F6] p-3 text-xs text-[#232323]"
              >
                <div className="mb-2 flex items-center justify-between gap-2">
                  <span className="font-semibold text-[#111110]">{card.title}</span>
                  {card.isStreaming && (
                    <Loader2 size={13} className="animate-spin text-[#963417]" aria-hidden="true" />
                  )}
                </div>

                {card.error ? (
                  <p className="rounded-md border border-rose-200 bg-rose-50 px-2.5 py-2 text-rose-800">
                    {card.error}
                  </p>
                ) : card.content ? (
                  <div className="prose prose-xs max-w-none leading-relaxed">
                    <SafeMarkdown>{card.content}</SafeMarkdown>
                  </div>
                ) : (
                  <p className="text-[#3A3A3A]/60 italic">Analyzing draft…</p>
                )}

                {!card.isStreaming && card.content && (
                  <div className="mt-2.5 flex items-center gap-1.5 border-t border-[#E7E7E4]/80 pt-2">
                    <Button
                      variant="ghost"
                      size="sm"
                      onClick={() => void copy(card.content, 'Analysis copied to clipboard')}
                    >
                      <Copy size={12} aria-hidden="true" />
                      <span>Copy</span>
                    </Button>
                    <Button
                      variant="secondary"
                      size="sm"
                      onClick={() => onInsertAsSuggestion(card.content, `AI · ${card.title}`)}
                    >
                      <Plus size={12} aria-hidden="true" />
                      <span>Insert as Suggestion</span>
                    </Button>
                  </div>
                )}
              </div>
            ))}
          </>
        )}
      </div>

      {/* Bottom Prompt Bar */}
      <form
        onSubmit={handlePromptSubmit}
        className="flex flex-col gap-2 border-t border-[#E7E7E4] bg-white p-3"
      >
        <textarea
          rows={2}
          value={promptInput}
          onChange={(e) => setPromptInput(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === 'Enter' && !e.shiftKey) {
              e.preventDefault();
              handlePromptSubmit(e);
            }
          }}
          placeholder="Draft a clause or ask about this document..."
          aria-label="AI drafting instruction"
          className="w-full resize-none rounded-lg border border-[#D4D3CE] bg-[#FAF9F6] px-2.5 py-2 text-xs text-[#111110] outline-none focus:border-[#963417] focus:bg-white"
        />
        <div className="flex items-center justify-between gap-2">
          <span className="text-[11.5px] text-[#3A3A3A]/55">
            {isStreaming ? 'Streaming live…' : 'Enter to send · Shift+Enter newline'}
          </span>
          {isStreaming ? (
            <Button type="button" variant="secondary" size="sm" onClick={onStopStreaming}>
              <Square size={11} aria-hidden="true" />
              <span>Stop</span>
            </Button>
          ) : (
            <Button type="submit" variant="primary" size="sm" disabled={!promptInput.trim()}>
              <Send size={12} aria-hidden="true" />
              <span>Run</span>
            </Button>
          )}
        </div>
      </form>
    </aside>
  );
}
