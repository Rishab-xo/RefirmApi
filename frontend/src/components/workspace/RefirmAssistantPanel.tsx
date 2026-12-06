'use client';

import {
  ArrowRight,
  FileText,
  History,
  Maximize2,
  MessageSquare,
  Plus,
  ScrollText,
  Trash2,
  X,
} from 'lucide-react';
import { useRouter } from 'next/navigation';
import { useRef, useState, type FormEvent } from 'react';
import { useWorkspaceShell } from '@/components/layout/WorkspaceShellContext';
import { PrecedentScaleIcon } from '@/components/ui/RefirmIcons';
import { useToast } from '@/components/ui/Toast';
import { useApiClient } from '@/lib/api';
import { cn } from '@/lib/cn';
import { deleteWorkspace } from '@/lib/workspaces/api';
import { formatDateShort, workspaceHref } from '@/lib/workspaces/view';
import { MAX_PROMPT_LENGTH, type PromptState } from './PromptState';

const ASSISTANT_PROMPTS = [
  {
    id: 'summarise',
    label: 'Summarise this judgment',
    prefill: 'Summarise this judgment and highlight the ratio decidendi: ',
    icon: FileText,
  },
  {
    id: 'cases',
    label: 'Find relevant cases',
    prefill: 'Find relevant Supreme Court and High Court judgments on: ',
    icon: PrecedentScaleIcon,
  },
  {
    id: 'petition',
    label: 'Draft a petition',
    prefill: 'Draft a structured petition outline for: ',
    icon: ScrollText,
  },
  {
    id: 'notes',
    label: 'Prepare case notes',
    prefill: 'Prepare concise hearing & case notes from these facts: ',
    icon: FileText,
  },
] as const;

interface RefirmAssistantPanelProps {
  prompt: PromptState;
  onExpandChat: () => void;
  onClose?: () => void;
  className?: string;
}

/**
 * Right-docked (and slide-over responsive) frosted-glass REFIRM Assistant panel.
 * Sized to match the Top Row height above WorkspaceGlanceDock on desktop.
 */
export function RefirmAssistantPanel({
  prompt,
  onExpandChat,
  onClose,
  className,
}: RefirmAssistantPanelProps) {
  const router = useRouter();
  const client = useApiClient();
  const showToast = useToast();
  const {
    workspaces,
    isSignedIn,
    activeWorkspaceId,
    reloadWorkspaces,
    confirmDeleteWorkspace,
    notifyDeleted,
    triggerNewChat,
  } = useWorkspaceShell();

  const [assistantInput, setAssistantInput] = useState('');
  const [showHistory, setShowHistory] = useState(false);
  const inputRef = useRef<HTMLInputElement>(null);

  const canSend = assistantInput.trim().length > 0 && !prompt.isSending;

  const handleSubmit = (event: FormEvent) => {
    event.preventDefault();
    const text = assistantInput.trim();
    if (!text || prompt.isSending) return;
    setAssistantInput('');
    if (prompt.submitText) {
      prompt.submitText(text);
    } else {
      prompt.setInput(text);
      prompt.send();
    }
    onClose?.();
  };

  const handlePromptStarter = (prefill: string) => {
    setAssistantInput(prefill);
    inputRef.current?.focus();
  };

  return (
    <aside
      aria-label="REFIRM Assistant"
      className={cn(
        'flex flex-col justify-between rounded-3xl border border-white/80 bg-white/62 p-5 shadow-[0_10px_30px_rgba(180,80,35,0.06)] backdrop-blur-xl',
        className,
      )}
    >
      <div className="flex min-h-0 flex-1 flex-col">
        {/* Header: filled orange 4-point sparkle + REFIRM Assistant + History toggle + Expand */}
        <div className="flex items-center justify-between gap-2 pb-3">
          <div className="flex min-w-0 items-center gap-2">
            <svg
              viewBox="0 0 24 24"
              className="h-4 w-4 shrink-0 text-[#D45B2A]"
              fill="currentColor"
              aria-hidden="true"
            >
              <path d="M12 2L14.4 9.6L22 12L14.4 14.4L12 22L9.6 14.4L2 12L9.6 9.6L12 2Z" />
            </svg>
            <h2 className="font-display truncate text-sm font-semibold tracking-[-0.01em] text-[#111110]">
              REFIRM Assistant
            </h2>
          </div>

          <div className="flex shrink-0 items-center gap-1">
            <button
              type="button"
              onClick={() => setShowHistory((prev) => !prev)}
              aria-pressed={showHistory}
              aria-label={showHistory ? 'Show starter prompts' : 'Show recent chats'}
              title={showHistory ? 'Starter prompts' : `Recent Chats (${workspaces.length})`}
              className={cn(
                'inline-flex h-7 w-7 items-center justify-center rounded-full transition-colors',
                showHistory
                  ? 'bg-[#FDE6D8] text-[#C84B1E]'
                  : 'text-[#3A3A3A]/70 hover:bg-white/80 hover:text-[#111110]',
              )}
            >
              <History size={14} aria-hidden="true" />
            </button>

            <button
              type="button"
              onClick={() => {
                onExpandChat();
                onClose?.();
              }}
              aria-label="Open full assistant chat"
              title="Open full chat"
              className="inline-flex h-7 w-7 items-center justify-center rounded-full text-[#3A3A3A]/70 transition-colors hover:bg-white/80 hover:text-[#111110]"
            >
              <Maximize2 size={14} aria-hidden="true" />
            </button>

            {onClose && (
              <button
                type="button"
                onClick={onClose}
                aria-label="Close assistant panel"
                className="inline-flex h-7 w-7 items-center justify-center rounded-full text-[#3A3A3A]/70 transition-colors hover:bg-white/80 hover:text-[#111110]"
              >
                <X size={15} aria-hidden="true" />
              </button>
            )}
          </div>
        </div>

        {showHistory ? (
          <div className="flex min-h-0 flex-1 flex-col">
            <div className="mb-2 flex items-center justify-between px-1">
              <span className="text-[11px] font-semibold tracking-[0.07em] text-[#3A3A3A]/60 uppercase">
                Recent Chats
              </span>
              <button
                type="button"
                onClick={() => {
                  triggerNewChat();
                  setShowHistory(false);
                  onClose?.();
                }}
                className="inline-flex items-center gap-1 rounded-full bg-[#111110] px-2.5 py-0.5 text-[11px] font-semibold text-white hover:bg-[#232323]"
              >
                <Plus size={11} aria-hidden="true" />
                <span>New</span>
              </button>
            </div>

            {!isSignedIn ? (
              <div className="rounded-2xl border border-white/75 bg-white/55 p-3 text-xs text-[#3A3A3A]">
                Sign in to access saved conversations and matters.
              </div>
            ) : workspaces.length === 0 ? (
              <div className="flex flex-col items-center gap-1.5 rounded-2xl border border-white/75 bg-white/55 p-4 text-center text-xs text-[#3A3A3A]/75">
                <MessageSquare size={15} className="text-[#C84B1E]" aria-hidden="true" />
                <span>No recent chats yet</span>
              </div>
            ) : (
              <ul className="flex min-h-0 flex-1 list-none flex-col gap-1 overflow-y-auto pr-0.5">
                {workspaces.map((ws) => {
                  const title = ws.title || 'Untitled Matter';
                  return (
                    <li
                      key={ws.workspaceId}
                      className="group flex items-center justify-between gap-1.5 rounded-xl px-2 py-1.5 transition-colors hover:bg-white/75"
                    >
                      <button
                        type="button"
                        onClick={() => {
                          router.push(
                            workspaceHref(
                              ws.workspaceId,
                              ws.mode === 'CASE_PROJECT' ? 'matter' : 'chat',
                            ),
                          );
                          onClose?.();
                        }}
                        className="min-w-0 flex-1 text-left"
                      >
                        <div className="truncate text-xs font-semibold text-[#111110]">{title}</div>
                        <div className="flex items-center gap-1.5 text-[10.5px] text-[#3A3A3A]/65">
                          <span>{ws.mode === 'CASE_PROJECT' ? 'Matter' : 'Consult'}</span>
                          {ws.updatedAt && <span>· {formatDateShort(ws.updatedAt)}</span>}
                        </div>
                      </button>
                      <button
                        type="button"
                        aria-label={`Delete ${title}`}
                        onClick={() =>
                          confirmDeleteWorkspace({
                            title,
                            heading: 'Delete Consultation?',
                            warning:
                              'This will permanently delete this conversation and all associated documents, briefs and notes. This cannot be undone.',
                            onConfirm: async () => {
                              await deleteWorkspace(client, ws.workspaceId);
                              notifyDeleted(ws.workspaceId);
                              reloadWorkspaces();
                              showToast(`Deleted “${title}”`);
                              if (ws.workspaceId === activeWorkspaceId) {
                                router.replace('/workspaces?tab=home');
                              }
                            },
                          })
                        }
                        className="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-md text-[#3A3A3A]/45 opacity-75 hover:bg-[#FDE6D8] hover:text-[#C84B1E] lg:opacity-0 lg:group-hover:opacity-100"
                      >
                        <Trash2 size={12} aria-hidden="true" />
                      </button>
                    </li>
                  );
                })}
              </ul>
            )}
          </div>
        ) : (
          <>
            {/* Soft warm peach greeting bubble */}
            <div className="mb-3 rounded-2xl bg-[#FDE6D8]/85 px-3.5 py-2.5 text-[13px] leading-snug font-medium text-[#111110]">
              How can I help you today?
            </div>

            {/* Clickable quick-prompt starters */}
            <div className="flex flex-col gap-3">
              {ASSISTANT_PROMPTS.map((item) => {
                const Icon = item.icon;
                return (
                  <button
                    key={item.id}
                    type="button"
                    onClick={() => handlePromptStarter(item.prefill)}
                    className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-left text-[13px] font-medium text-[#3A3A3A] transition-colors hover:bg-white/75 hover:text-[#111110]"
                  >
                    <Icon size={15} strokeWidth={1.65} className="shrink-0 text-[#3A3A3A]/75" />
                    <span className="truncate">{item.label}</span>
                  </button>
                );
              })}
            </div>
          </>
        )}
      </div>

      {/* Footer sunken frosted input pill with crisp #111110 circular send button */}
      <form
        onSubmit={handleSubmit}
        className="mt-3 flex min-h-[52px] items-center gap-2 rounded-[22px] border border-white/85 bg-[#F7EFE9]/75 py-2 pr-2 pl-4 shadow-inner backdrop-blur-md focus-within:border-white/95 focus-within:bg-white/85"
      >
        <input
          ref={inputRef}
          type="text"
          className="min-w-0 flex-1 bg-transparent text-xs text-[#111110] outline-none placeholder:text-[#3A3A3A]/55 focus:shadow-none focus-visible:shadow-none"
          placeholder="Ask anything..."
          aria-label="Ask REFIRM Assistant"
          maxLength={MAX_PROMPT_LENGTH}
          value={assistantInput}
          onChange={(event) => setAssistantInput(event.target.value)}
        />
        <button
          type="submit"
          disabled={!canSend && !assistantInput.trim()}
          aria-label="Send message to REFIRM Assistant"
          className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-[#111110] text-white shadow-xs transition-colors hover:bg-[#232323]"
        >
          <ArrowRight size={14} aria-hidden="true" />
        </button>
      </form>
    </aside>
  );
}
