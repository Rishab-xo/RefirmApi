'use client';

import {
  ArrowUp,
  ChevronDown,
  ChevronUp,
  Copy,
  Download,
  Loader2,
  Paperclip,
  Sparkles,
} from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { AiProgress } from '@/components/ui/AiProgress';
import { Button } from '@/components/ui/Button';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import { StateView } from '@/components/ui/StateView';
import { useToast } from '@/components/ui/Toast';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { cn } from '@/lib/cn';
import { downloadBlob } from '@/lib/download';
import { exportBriefPdf } from '@/lib/intake/api';
import type { ChatMessage } from '@/lib/workspaces/chat';
import type { NextStepSuggestionCard } from '@/lib/workspaces/types';
import { MAX_PROMPT_LENGTH, type PromptState } from './PromptState';
import { LanguageMenu, MatterMenu, ModeMenu, TemporaryToggle } from './PromptControls';
import { WhatIsNextCards } from './WhatIsNextCards';

interface ChatStudioProps {
  messages: readonly ChatMessage[];
  loadingHistory: boolean;
  workspaceTitle: string | null;
  prompt: PromptState;
  onCardAction: (card: NextStepSuggestionCard) => void;
}

const SUGGESTIONS = [
  {
    action: 'Summarize claims',
    text: 'Identify core issues, facts, and statutory provisions',
    prompt: 'Summarize the legal claims and relevant facts in this matter',
  },
  {
    action: 'Draft objection',
    text: 'Formulate arguments and cite binding precedents',
    prompt: 'Draft an objection memorandum citing relevant statutory provisions',
  },
];

export function ChatStudio({
  messages,
  loadingHistory,
  workspaceTitle,
  prompt,
  onCardAction,
}: ChatStudioProps) {
  const endRef = useRef<HTMLDivElement>(null);
  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const canSend = prompt.input.trim().length > 0 && !prompt.isSending;

  useEffect(() => {
    const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    endRef.current?.scrollIntoView({ behavior: reduce ? 'auto' : 'smooth' });
  }, [messages.length, prompt.isSending]);

  return (
    <div className="relative flex h-full flex-col overflow-hidden">
      <div
        className="mx-auto flex w-full max-w-[860px] flex-1 flex-col gap-6 overflow-y-auto px-4 pt-6 pb-52 sm:px-12 sm:pt-9"
        aria-live="polite"
        aria-busy={prompt.isSending}
      >
        {messages.length === 0 && !prompt.isSending ? (
          loadingHistory ? (
            <StateView kind="loading" title="Loading conversation…" />
          ) : (
            <div className="my-auto flex flex-col items-center py-8 text-center">
              <div
                className="mb-4 inline-flex h-12 w-12 items-center justify-center rounded-full bg-accent-50 text-accent-600"
                aria-hidden="true"
              >
                <Sparkles size={24} />
              </div>
              <h1 className="mb-2 text-2xl font-bold tracking-tight text-gray-900">
                {workspaceTitle ? `Chat with ${workspaceTitle}` : 'Legal Workspace Chat'}
              </h1>
              <p className="mb-6 max-w-[52ch] text-base text-gray-500">
                Ask legal questions, prepare rebuttal arguments, or draft pleadings using Refirm AI.
              </p>
              <div className="grid w-full max-w-[600px] grid-cols-1 gap-3 sm:grid-cols-2">
                {SUGGESTIONS.map((suggestion) => (
                  <button
                    key={suggestion.action}
                    type="button"
                    className="card card-interactive flex flex-col gap-1.5 p-4 text-left"
                    onClick={() => {
                      prompt.setInput(suggestion.prompt);
                      textareaRef.current?.focus();
                    }}
                  >
                    <span className="text-sm font-semibold text-accent-600">
                      {suggestion.action}
                    </span>
                    <span className="text-sm text-gray-600">{suggestion.text}</span>
                  </button>
                ))}
              </div>
            </div>
          )
        ) : (
          messages.map((message) =>
            message.role === 'user' ? (
              <div key={message.id} className="flex w-full justify-end">
                <div className="max-w-[680px] rounded-lg bg-gray-100 px-5 py-3.5 text-base leading-normal text-gray-900">
                  <p className="whitespace-pre-wrap">{message.text}</p>
                </div>
              </div>
            ) : (
              <AssistantMessage
                key={message.id}
                message={message}
                disabled={prompt.isSending}
                onCardAction={onCardAction}
              />
            ),
          )
        )}

        {prompt.isSending && (
          <div className="flex w-full justify-start">
            <div className="card w-full max-w-[780px] border-dashed bg-gray-50">
              <div className="mb-3 flex items-center gap-2 text-base font-semibold text-gray-900">
                <Sparkles size={14} className="text-accent-600" aria-hidden="true" />
                <span>Refirm AI</span>
              </div>
              <AiProgress label="Analyzing matter facts and statutory grounds…" />
            </div>
          </div>
        )}
        <div ref={endRef} />
      </div>

      <div className="pointer-events-none absolute right-0 bottom-0 left-0 z-40 flex flex-col items-center bg-transparent px-3 pb-3 sm:px-6 sm:pb-4">
        <form
          className="pointer-events-auto flex w-full max-w-[760px] flex-col rounded-2xl border border-white/85 bg-white/78 px-4 pt-3.5 pb-2.5 shadow-[0_12px_36px_rgba(150,52,23,0.07)] backdrop-blur-xl focus-within:border-white/95 focus-within:bg-white/92 focus-within:shadow-[0_14px_36px_-10px_rgba(150,52,23,0.14)]"
          onSubmit={(event) => {
            event.preventDefault();
            if (canSend) prompt.send();
          }}
        >
          <textarea
            ref={textareaRef}
            rows={1}
            className="min-h-6 w-full resize-none bg-transparent text-base leading-normal text-[#111110] outline-none placeholder:text-[#3A3A3A]/50 focus:shadow-none focus-visible:shadow-none"
            placeholder="Ask a follow-up or start something new..."
            aria-label="Message Refirm"
            maxLength={MAX_PROMPT_LENGTH}
            value={prompt.input}
            onChange={(event) => prompt.setInput(event.target.value)}
            onKeyDown={(event) => {
              if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
                event.preventDefault();
                if (canSend) prompt.send();
              }
            }}
          />

          <div className="mt-2.5 flex flex-wrap items-center justify-between gap-2 border-t border-[#E7E7E4]/65 pt-2">
            <div className="flex flex-wrap items-center gap-1.5">
              <ModeMenu mode={prompt.mode} onChange={prompt.setMode} opensUp />
              <MatterMenu
                workspaces={prompt.workspaces}
                selectedId={prompt.selectedWorkspaceId}
                selectedTitle={prompt.selectedWorkspaceTitle}
                onSelect={prompt.selectWorkspace}
                onCreate={prompt.createMatter}
                opensUp
              />
              <LanguageMenu opensUp />
            </div>

            <div className="flex items-center gap-2">
              <TemporaryToggle
                active={prompt.temporary}
                onToggle={prompt.toggleTemporary}
                iconSize={12}
              />
              <button
                type="button"
                className="inline-flex h-8 w-8 items-center justify-center rounded-full text-[#3A3A3A]/75 transition-colors hover:bg-[#F3F2EF] hover:text-[#111110] disabled:cursor-not-allowed disabled:opacity-40"
                onClick={prompt.attachFile ?? undefined}
                disabled={!prompt.attachFile || prompt.isUploading}
                aria-label="Attach a PDF to this matter"
                title={
                  prompt.attachFile
                    ? 'Attach a PDF to this matter'
                    : 'Select a matter to attach files'
                }
              >
                {prompt.isUploading ? (
                  <Loader2 size={15} className="spin" aria-hidden="true" />
                ) : (
                  <Paperclip size={15} aria-hidden="true" />
                )}
              </button>
              <button
                type="submit"
                className={cn(
                  'inline-flex h-8 w-8 items-center justify-center rounded-full transition-colors',
                  canSend
                    ? 'bg-[#111110] text-white hover:bg-[#232323]'
                    : 'cursor-not-allowed bg-[#E7E7E4] text-[#9E9D97]',
                )}
                disabled={!canSend}
                aria-label="Send"
              >
                <ArrowUp size={15} aria-hidden="true" />
              </button>
            </div>
          </div>
        </form>

        <div className="pointer-events-auto mt-2 text-xs text-[#3A3A3A]/55">
          Refirm can make mistakes. Check important info.
        </div>
      </div>
    </div>
  );
}

function AssistantMessage({
  message,
  disabled,
  onCardAction,
}: {
  message: ChatMessage;
  disabled: boolean;
  onCardAction: (card: NextStepSuggestionCard) => void;
}) {
  const client = useApiClient();
  const showToast = useToast();
  const { copy } = useCopyToClipboard();
  const [expanded, setExpanded] = useState(true);
  const [isExporting, setIsExporting] = useState(false);

  const handleDownload = async () => {
    setIsExporting(true);
    try {
      const pdf = await exportBriefPdf(client, message.text);
      downloadBlob(pdf, `Refirm_Response_${new Date().toISOString().slice(0, 10)}.pdf`);
    } catch (error) {
      showToast(`PDF export failed: ${getErrorMessage(error)}`);
    } finally {
      setIsExporting(false);
    }
  };

  return (
    <div className="flex w-full justify-start">
      <article
        className={cn(
          'card w-full max-w-[780px]',
          message.isError && 'border-danger-600/25 bg-danger-50',
        )}
        role={message.isError ? 'alert' : undefined}
      >
        <div className="mb-3.5 flex items-center justify-between gap-2">
          <span className="text-lg font-bold tracking-tight text-gray-900">
            {message.title || 'Response'}
          </span>
          {!message.isError && (
            <div className="flex items-center gap-1">
              <Button
                variant="ghost"
                size="sm"
                iconOnly
                onClick={() => copy(message.text, 'Copied the response')}
                aria-label="Copy response"
                title="Copy response"
              >
                <Copy size={15} aria-hidden="true" />
              </Button>
              <Button
                variant="ghost"
                size="sm"
                iconOnly
                onClick={handleDownload}
                disabled={isExporting}
                aria-label="Download as PDF"
                title="Download as PDF"
              >
                {isExporting ? (
                  <Loader2 size={15} className="spin" aria-hidden="true" />
                ) : (
                  <Download size={15} aria-hidden="true" />
                )}
              </Button>
              <Button
                variant="ghost"
                size="sm"
                iconOnly
                onClick={() => setExpanded((value) => !value)}
                aria-expanded={expanded}
                aria-label={expanded ? 'Collapse response' : 'Expand response'}
                title={expanded ? 'Collapse' : 'Expand'}
              >
                {expanded ? (
                  <ChevronUp size={16} aria-hidden="true" />
                ) : (
                  <ChevronDown size={16} aria-hidden="true" />
                )}
              </Button>
            </div>
          )}
        </div>

        {expanded && (
          <div className="prose max-w-none text-base leading-relaxed text-gray-800 [&_h1]:mt-4 [&_h1]:mb-2 [&_h1]:text-lg [&_h1]:font-bold [&_h2]:mt-4 [&_h2]:mb-2 [&_h2]:text-md [&_h2]:font-bold [&_h3]:mt-3 [&_h3]:mb-1.5 [&_h3]:text-base [&_h3]:font-semibold [&_li]:mb-1.5 [&_ol]:mb-3 [&_ol]:list-decimal [&_ol]:pl-5 [&_p]:mb-3 [&_strong]:font-semibold [&_strong]:text-gray-900 [&_ul]:mb-3 [&_ul]:list-disc [&_ul]:pl-5">
            <SafeMarkdown>{message.text}</SafeMarkdown>
            {message.nextCards && message.nextCards.length > 0 && (
              <div className="mt-4">
                <WhatIsNextCards
                  cards={message.nextCards}
                  onAction={onCardAction}
                  disabled={disabled}
                />
              </div>
            )}
          </div>
        )}
      </article>
    </div>
  );
}
