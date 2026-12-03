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
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import { useToast } from '@/components/ui/Toast';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { downloadBlob } from '@/lib/download';
import { exportBriefPdf } from '@/lib/intake/api';
import type { ChatMessage } from '@/lib/workspaces/chat';
import type { NextStepSuggestionCard } from '@/lib/workspaces/types';
import { MAX_PROMPT_LENGTH, type PromptState } from './PromptState';
import { LanguageBadge, MatterMenu, ModeMenu, TemporaryToggle } from './PromptControls';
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
    <div className="chat-studio-container">
      <div className="chat-messages-thread" aria-live="polite" aria-busy={prompt.isSending}>
        {messages.length === 0 && !prompt.isSending ? (
          loadingHistory ? (
            <div className="chat-empty-thread-canvas" role="status">
              <Loader2 size={24} className="spin" aria-hidden="true" />
              <p className="chat-empty-subheading">Loading conversation…</p>
            </div>
          ) : (
            <div className="chat-empty-thread-canvas">
              <div className="chat-empty-icon-circle" aria-hidden="true">
                <Sparkles size={24} color="#9333ea" />
              </div>
              <h1 className="chat-empty-heading">
                {workspaceTitle ? `Chat with ${workspaceTitle}` : 'Legal Workspace Chat'}
              </h1>
              <p className="chat-empty-subheading">
                Ask legal questions, prepare rebuttal arguments, or draft pleadings using Refirm AI.
              </p>
              <div className="chat-empty-suggestions-grid">
                {SUGGESTIONS.map((suggestion) => (
                  <button
                    key={suggestion.action}
                    type="button"
                    className="chat-empty-suggestion-card"
                    onClick={() => {
                      prompt.setInput(suggestion.prompt);
                      textareaRef.current?.focus();
                    }}
                  >
                    <span className="suggestion-action">{suggestion.action}</span>
                    <span className="suggestion-text">{suggestion.text}</span>
                  </button>
                ))}
              </div>
            </div>
          )
        ) : (
          messages.map((message) =>
            message.role === 'user' ? (
              <div key={message.id} className="chat-message-row user-row">
                <div className="user-bubble-card">
                  <p style={{ whiteSpace: 'pre-wrap' }}>{message.text}</p>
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
          <div className="chat-message-row assistant-row" role="status">
            <div className="assistant-response-card thinking-card">
              <div className="assistant-card-top-bar">
                <span
                  className="card-section-label"
                  style={{ display: 'flex', alignItems: 'center', gap: '6px' }}
                >
                  <Sparkles size={13} color="#4f46e5" aria-hidden="true" />
                  <span>Refirm AI</span>
                </span>
              </div>
              <div className="assistant-card-markdown-body thinking-body">
                <div className="thinking-dots" aria-hidden="true">
                  <span />
                  <span />
                  <span />
                </div>
                <span className="thinking-label">
                  Analyzing matter facts and statutory grounds…
                </span>
              </div>
            </div>
          </div>
        )}
        <div ref={endRef} />
      </div>

      <div className="floating-prompt-dock-container">
        <form
          className="prompt-dock-card"
          onSubmit={(event) => {
            event.preventDefault();
            if (canSend) prompt.send();
          }}
        >
          <textarea
            ref={textareaRef}
            rows={1}
            className="dock-textarea"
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

          <div className="dock-bottom-toolbar">
            <div className="dock-left-controls">
              <ModeMenu
                mode={prompt.mode}
                onChange={prompt.setMode}
                triggerClassName="btn-dock-selector"
                opensUp
              />
              <MatterMenu
                workspaces={prompt.workspaces}
                selectedId={prompt.selectedWorkspaceId}
                selectedTitle={prompt.selectedWorkspaceTitle}
                onSelect={prompt.selectWorkspace}
                onCreate={prompt.createMatter}
                triggerClassName="btn-dock-selector"
              />
              <TemporaryToggle
                active={prompt.temporary}
                onToggle={prompt.toggleTemporary}
                className="btn-dock-temp-toggle"
                iconSize={12}
              />
            </div>

            <div className="dock-right-controls">
              <button
                type="button"
                className="btn-dock-icon"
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
              <LanguageBadge className="btn-dock-lang" />
              <button
                type="submit"
                className={`btn-dock-send-circle${canSend ? ' can-send' : ''}`}
                disabled={!canSend}
                aria-label="Send"
              >
                <ArrowUp size={16} aria-hidden="true" />
              </button>
            </div>
          </div>
        </form>

        <div className="dock-footer-disclaimer">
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
    <div className="chat-message-row assistant-row">
      <article
        className={`assistant-response-card${message.isError ? ' is-error' : ''}`}
        role={message.isError ? 'alert' : undefined}
      >
        <div className="assistant-card-top-bar">
          <span className="card-section-label">{message.title || 'Response'}</span>
          {!message.isError && (
            <div className="card-top-actions">
              <button
                type="button"
                className="btn-card-action"
                onClick={() => copy(message.text, 'Copied the response')}
                aria-label="Copy response"
                title="Copy response"
              >
                <Copy size={15} aria-hidden="true" />
              </button>
              <button
                type="button"
                className="btn-card-action"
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
              </button>
              <button
                type="button"
                className="btn-card-action"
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
              </button>
            </div>
          )}
        </div>

        {expanded && (
          <div className="assistant-card-markdown-body">
            <SafeMarkdown>{message.text}</SafeMarkdown>
            {message.nextCards && message.nextCards.length > 0 && (
              <div style={{ marginTop: '16px' }}>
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
