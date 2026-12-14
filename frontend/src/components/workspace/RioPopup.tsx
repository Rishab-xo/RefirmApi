'use client';

import { useUser } from '@clerk/nextjs';
import {
  ArrowRight,
  Calendar,
  ChevronLeft,
  History,
  LifeBuoy,
  Loader2,
  MessageSquare,
  Plus,
  Sparkles,
  Trash2,
  X,
} from 'lucide-react';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useWorkspaceShell } from '@/components/layout/WorkspaceShellContext';
import { AdvocacyIcon } from '@/components/ui/RefirmIcons';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import { useToast } from '@/components/ui/Toast';
import { getErrorMessage, isAbortError, useApiClient } from '@/lib/api';
import { cn } from '@/lib/cn';
import { matchRioLocalIntent, RIO_HELP_TOPICS, RIO_NAV_ITEMS } from '@/lib/rio/assistant';
import { deleteWorkspace, submitWorkspacePrompt } from '@/lib/workspaces/api';
import { formatDateShort, workspaceHref } from '@/lib/workspaces/view';
import { RioMascotAvatar } from './RioMascotAvatar';
import { rioActionFor } from './rio/behavior';

const MAX_RIO_PROMPT_LENGTH = 4000;

interface RioMessage {
  answerReady?: boolean;
  id: string;
  role: 'user' | 'rio';
  text: string;
  actionLabel?: string;
  actionHref?: string;
  onAction?: 'new-matter';
  isError?: boolean;
}

function HelpTopicIcon({ id }: { id: string }) {
  switch (id) {
    case 'track-cnr':
      return <Calendar size={14} strokeWidth={1.7} className="shrink-0 text-[#A83814]" />;
    case 'arguments-studio':
      return <AdvocacyIcon size={14} strokeWidth={1.7} className="shrink-0 text-[#A83814]" />;
    case 'credits-pro':
      return <Sparkles size={14} strokeWidth={1.7} className="shrink-0 text-[#A83814]" />;
    default:
      return <LifeBuoy size={14} strokeWidth={1.7} className="shrink-0 text-[#A83814]" />;
  }
}

/**
 * Floating Shopify Sidekick-style Rio AI Companion popup shared across all <AppShell />
 * pages. Always closed by default; combines instant client-side navigation/help with
 * real workspace AI prompt routing.
 */
export function RioPopup() {
  const router = useRouter();
  const { user } = useUser();
  const client = useApiClient();
  const showToast = useToast();

  const {
    assistantOpen,
    setAssistantOpen,
    workspaces,
    isSignedIn,
    activeWorkspaceId,
    reloadWorkspaces,
    openNewMatterDialog,
    confirmDeleteWorkspace,
    notifyDeleted,
    triggerNewChat,
  } = useWorkspaceShell();

  const [input, setInput] = useState('');
  const [showHistory, setShowHistory] = useState(false);
  const [messages, setMessages] = useState<RioMessage[]>([]);
  const [isThinking, setIsThinking] = useState(false);

  const inputRef = useRef<HTMLInputElement>(null);
  const bodyEndRef = useRef<HTMLDivElement>(null);
  const abortRef = useRef<AbortController | null>(null);

  const firstName = user?.firstName?.trim();
  const greetingName = firstName ? firstName : 'there';

  useEffect(() => {
    return () => abortRef.current?.abort();
  }, []);

  useEffect(() => {
    if (!assistantOpen) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setAssistantOpen(false);
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, [assistantOpen, setAssistantOpen]);

  useEffect(() => {
    if (assistantOpen && messages.length > 0 && !showHistory) {
      bodyEndRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
    }
  }, [assistantOpen, messages.length, isThinking, showHistory]);

  if (!assistantOpen) return null;

  const navigateAndClose = (href: string) => {
    setAssistantOpen(false);
    router.push(href);
  };

  const resetToMenu = () => {
    abortRef.current?.abort();
    abortRef.current = null;
    setIsThinking(false);
    setShowHistory(false);
    setMessages([]);
  };

  const sendQuery = async (rawText: string) => {
    const query = rawText.trim();
    if (!query || isThinking) return;

    setShowHistory(false);
    setInput('');
    const userMsgId = `u-${Date.now()}`;
    setMessages((prev) => [...prev, { id: userMsgId, role: 'user', text: query }]);

    const localMatch = matchRioLocalIntent(query, activeWorkspaceId);
    if (localMatch) {
      if (localMatch.kind === 'new-matter') {
        setMessages((prev) => [
          ...prev,
          {
            id: `r-${Date.now()}`,
            role: 'rio',
            text: localMatch.description,
            actionLabel: localMatch.actionLabel,
            onAction: 'new-matter',
          },
        ]);
        return;
      }

      if (localMatch.kind === 'nav') {
        setMessages((prev) => [
          ...prev,
          {
            id: `r-${Date.now()}`,
            role: 'rio',
            text: `Sure — jump straight to **${localMatch.title}**. ${localMatch.description}`,
            actionLabel: localMatch.actionLabel,
            actionHref: localMatch.href,
          },
        ]);
        return;
      }

      setMessages((prev) => [
        ...prev,
        {
          id: `r-${Date.now()}`,
          role: 'rio',
          text: localMatch.answer,
          actionLabel: localMatch.actionLabel,
          actionHref: localMatch.actionHref,
        },
      ]);
      return;
    }

    if (!isSignedIn) {
      setMessages((prev) => [
        ...prev,
        {
          id: `r-${Date.now()}`,
          role: 'rio',
          text: 'Sign in to ask Rio open-ended legal research and drafting questions across your matters.',
          actionLabel: 'Sign In',
          actionHref: '/sign-in',
        },
      ]);
      return;
    }

    const controller = new AbortController();
    abortRef.current?.abort();
    abortRef.current = controller;
    setIsThinking(true);

    try {
      const response = await submitWorkspacePrompt(
        client,
        activeWorkspaceId,
        {
          promptText: query,
          executionMode: 'AUTO',
          responseLanguage: 'English',
          temporary: false,
        },
        controller.signal,
      );
      if (controller.signal.aborted) return;
      const targetId = response.workspaceId ?? activeWorkspaceId;
      if (targetId) reloadWorkspaces();

      setMessages((prev) => [
        ...prev,
        {
          id: `r-${Date.now()}`,
          role: 'rio',
          answerReady: true,
          text:
            response.answerMarkdown ||
            'Your request has been processed. Open full chat to inspect the complete output.',
          actionLabel: targetId ? 'Continue in full chat' : undefined,
          actionHref: targetId ? workspaceHref(targetId, 'chat') : undefined,
        },
      ]);
    } catch (error) {
      if (controller.signal.aborted || isAbortError(error)) return;
      setMessages((prev) => [
        ...prev,
        {
          id: `r-${Date.now()}`,
          role: 'rio',
          isError: true,
          text: `Unable to reach the assistant right now: ${getErrorMessage(error)}`,
        },
      ]);
    } finally {
      if (abortRef.current === controller) {
        abortRef.current = null;
        setIsThinking(false);
      }
    }
  };

  const handleSubmit = (event: FormEvent) => {
    event.preventDefault();
    void sendQuery(input);
  };

  const canSend = input.trim().length > 0 && !isThinking;
  const lastMessage = messages.at(-1);
  const rioAction = rioActionFor({
    surface: 'popup',
    sending: isThinking,
    history: showHistory,
    typing: Boolean(input.trim()),
    reply: lastMessage,
  });

  return (
    <section
      role="dialog"
      aria-label="Rio AI Companion"
      className="fixed inset-x-4 bottom-4 z-50 flex h-[min(480px,calc(100dvh-5.5rem))] w-auto flex-col overflow-hidden rounded-3xl border border-white/90 bg-[#FCF8F5]/85 shadow-[0_24px_60px_rgba(150,52,23,0.15)] backdrop-blur-2xl sm:inset-x-auto sm:right-6 sm:bottom-6 sm:h-[min(480px,calc(100dvh-6.25rem))] sm:w-[360px]"
    >
      {/* Compact Header */}
      <header className="flex shrink-0 items-center justify-between gap-2 border-b border-[#111110]/[0.06] px-4 py-3.5">
        <div className="flex min-w-0 items-center gap-2.5">
          <RioMascotAvatar
            alt="Rio"
            action={rioAction}
            actionKey={lastMessage?.id}
            blink
            className="h-11 w-11 drop-shadow-sm"
          />
          <div className="min-w-0">
            <div className="font-display text-sm leading-tight font-semibold text-[#111110]">
              Rio
            </div>
            <div className="truncate text-xs leading-tight text-[#3A3A3A]/65">
              Navigator &amp; Help
            </div>
          </div>
        </div>

        <div className="flex shrink-0 items-center gap-1">
          <button
            type="button"
            onClick={() => setShowHistory((prev) => !prev)}
            aria-pressed={showHistory}
            aria-label={showHistory ? 'Back to Rio' : 'Recent Chats'}
            title={showHistory ? 'Back to Rio' : `Recent Chats (${workspaces.length})`}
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
            onClick={() => setAssistantOpen(false)}
            aria-label="Close Rio"
            title="Close"
            className="inline-flex h-7 w-7 items-center justify-center rounded-full text-[#3A3A3A]/70 transition-colors hover:bg-white/80 hover:text-[#111110]"
          >
            <X size={15} aria-hidden="true" />
          </button>
        </div>
      </header>

      {/* Scrollable Body */}
      <div className="flex-1 space-y-3 overflow-y-auto px-4 py-3">
        {showHistory ? (
          <div className="flex flex-col gap-2">
            <div className="flex items-center justify-between px-0.5">
              <span className="text-xs font-semibold tracking-[0.07em] text-[#3A3A3A]/60 uppercase">
                Recent Chats
              </span>
              <button
                type="button"
                onClick={() => {
                  setAssistantOpen(false);
                  triggerNewChat();
                }}
                className="inline-flex items-center gap-1 text-xs font-semibold text-[#C84B1E] hover:underline"
              >
                <Plus size={12} aria-hidden="true" />
                New chat
              </button>
            </div>

            {!isSignedIn ? (
              <p className="rounded-2xl border border-white/80 bg-white/60 p-3 text-xs leading-relaxed text-[#3A3A3A]/80">
                Sign in to view your saved chats and case matters.
              </p>
            ) : workspaces.length === 0 ? (
              <p className="rounded-2xl border border-white/80 bg-white/60 p-3 text-xs leading-relaxed text-[#3A3A3A]/80">
                No saved conversations yet. Ask Rio below or start a matter.
              </p>
            ) : (
              <ul className="flex list-none flex-col gap-1.5">
                {workspaces.slice(0, 12).map((ws) => {
                  const isActive = ws.workspaceId === activeWorkspaceId;
                  return (
                    <li
                      key={ws.workspaceId}
                      className={cn(
                        'group flex items-center justify-between gap-2 rounded-xl border px-2.5 py-2 transition-colors',
                        isActive
                          ? 'border-[#C84B1E]/25 bg-[#FDE6D8]/70 text-[#111110]'
                          : 'border-white/80 bg-white/65 text-[#3A3A3A] hover:bg-white/90 hover:text-[#111110]',
                      )}
                    >
                      <button
                        type="button"
                        onClick={() =>
                          navigateAndClose(
                            workspaceHref(
                              ws.workspaceId,
                              ws.mode === 'CASE_PROJECT' ? 'matter' : 'chat',
                            ),
                          )
                        }
                        className="flex min-w-0 flex-1 items-center gap-2 text-left"
                      >
                        <MessageSquare
                          size={13}
                          className="shrink-0 text-[#C84B1E]/75"
                          aria-hidden="true"
                        />
                        <div className="min-w-0 flex-1">
                          <div className="truncate text-xs font-medium text-[#111110]">
                            {ws.title || 'Untitled session'}
                          </div>
                          <div className="text-[11.5px] text-[#3A3A3A]/65">
                            {ws.mode === 'CASE_PROJECT' ? 'Matter' : 'Chat'}
                            {ws.updatedAt ? ` · ${formatDateShort(ws.updatedAt)}` : ''}
                          </div>
                        </div>
                      </button>

                      <button
                        type="button"
                        aria-label={`Delete ${ws.title || 'session'}`}
                        onClick={() => {
                          const title = ws.title || 'Untitled session';
                          const isMatter = ws.mode === 'CASE_PROJECT';
                          confirmDeleteWorkspace({
                            title,
                            heading: isMatter ? 'Delete Matter?' : 'Delete Consultation?',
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
                          });
                        }}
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
        ) : messages.length > 0 ? (
          <div className="flex flex-col gap-3">
            <div className="flex items-center justify-between">
              <button
                type="button"
                onClick={resetToMenu}
                className="inline-flex items-center gap-1 text-xs font-medium text-[#3A3A3A]/75 transition-colors hover:text-[#111110]"
              >
                <ChevronLeft size={13} aria-hidden="true" />
                <span>Back to menu</span>
              </button>
              <button
                type="button"
                onClick={resetToMenu}
                className="text-xs font-semibold text-[#C84B1E] hover:underline"
              >
                New chat
              </button>
            </div>

            {messages.map((msg) =>
              msg.role === 'user' ? (
                <div
                  key={msg.id}
                  className="ml-auto max-w-[85%] rounded-2xl bg-[#111110] px-3.5 py-2 text-[12.5px] leading-snug text-white shadow-xs"
                >
                  {msg.text}
                </div>
              ) : (
                <div key={msg.id} className="flex items-start gap-2">
                  <RioMascotAvatar
                    decorative
                    blink={false}
                    className="mt-0.5 h-5 w-5 rounded-full border border-white/85 bg-white/80 p-0.5"
                  />
                  <div
                    className={cn(
                      'min-w-0 flex-1 rounded-2xl border px-3.5 py-2.5 text-[12.5px] leading-relaxed',
                      msg.isError
                        ? 'border-[#C84B1E]/30 bg-[#FDE6D8]/70 text-[#8F3214]'
                        : 'border-white/90 bg-white/80 text-[#111110] shadow-[0_2px_10px_rgba(180,80,35,0.04)]',
                    )}
                  >
                    <SafeMarkdown>{msg.text}</SafeMarkdown>

                    {msg.actionLabel && msg.onAction === 'new-matter' && (
                      <button
                        type="button"
                        onClick={() => {
                          setAssistantOpen(false);
                          openNewMatterDialog(null);
                        }}
                        className="mt-2.5 inline-flex items-center gap-1.5 rounded-full bg-[#111110] px-3 py-1.5 text-xs font-semibold text-white transition-colors hover:bg-[#232323]"
                      >
                        <span>{msg.actionLabel}</span>
                        <ArrowRight size={12} aria-hidden="true" />
                      </button>
                    )}

                    {msg.actionLabel && msg.actionHref && (
                      <Link
                        href={msg.actionHref}
                        onClick={() => setAssistantOpen(false)}
                        className="mt-2.5 inline-flex items-center gap-1.5 rounded-full border border-[#C84B1E]/25 bg-[#FDE6D8]/80 px-3 py-1.5 text-xs font-semibold text-[#8F3214] transition-colors hover:bg-[#FDE6D8]"
                      >
                        <span>{msg.actionLabel}</span>
                        <ArrowRight size={12} aria-hidden="true" />
                      </Link>
                    )}
                  </div>
                </div>
              ),
            )}

            {isThinking && (
              <div className="flex items-center gap-2 text-xs text-[#3A3A3A]/75">
                <Loader2 size={14} className="spin text-[#C84B1E]" aria-hidden="true" />
                <span>Rio is thinking…</span>
              </div>
            )}
            <div ref={bodyEndRef} />
          </div>
        ) : (
          <>
            {/* Warm Peach Greeting Bubble */}
            <div className="rounded-2xl bg-[#F7DDD0]/75 px-3.5 py-2.5 text-sm leading-snug text-[#111110]">
              Hi {greetingName}! I&apos;m Rio — where can I take you, or what can I help with?
            </div>

            {/* JUMP TO Navigation Pills */}
            <div className="space-y-2">
              <div className="px-0.5 text-[11.5px] font-semibold tracking-[0.08em] text-[#3A3A3A]/55 uppercase">
                Jump to
              </div>
              <div className="flex flex-wrap gap-1.5">
                {RIO_NAV_ITEMS.map((item) => (
                  <button
                    key={item.id}
                    type="button"
                    onClick={() => navigateAndClose(item.href(activeWorkspaceId))}
                    className="inline-flex h-7 items-center rounded-full border border-white/90 bg-white/75 px-3 text-xs font-medium text-[#111110] shadow-[0_2px_8px_rgba(180,80,35,0.04)] transition-all hover:border-[#C84B1E]/30 hover:bg-white"
                  >
                    {item.label}
                  </button>
                ))}
              </div>
            </div>

            {/* QUICK HELP Doubt & Support Rows */}
            <div className="space-y-1">
              <div className="px-0.5 text-[11.5px] font-semibold tracking-[0.08em] text-[#3A3A3A]/55 uppercase">
                Quick help
              </div>
              <div className="flex flex-col gap-0.5">
                {RIO_HELP_TOPICS.map((topic) => (
                  <button
                    key={topic.id}
                    type="button"
                    onClick={() => void sendQuery(topic.question)}
                    className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-1.5 text-left text-[12.5px] font-medium text-[#3A3A3A] transition-colors hover:bg-white/80 hover:text-[#111110]"
                  >
                    <HelpTopicIcon id={topic.id} />
                    <span className="min-w-0 flex-1 truncate">{topic.question}</span>
                  </button>
                ))}
              </div>
            </div>
          </>
        )}
      </div>

      {/* Footer — EXACT PRESERVED Ask anything... frosted pill + #111110 circular send button */}
      <div className="shrink-0 px-3.5 pt-2 pb-3.5">
        <form
          onSubmit={handleSubmit}
          className="flex min-h-[50px] items-center gap-2 rounded-full border border-white/90 bg-[#F7EFE9]/80 pr-1.5 pl-4 shadow-inner backdrop-blur-md focus-within:border-white/95 focus-within:bg-white/90"
        >
          <input
            ref={inputRef}
            type="text"
            className="min-w-0 flex-1 bg-transparent text-xs text-[#111110] outline-none placeholder:text-[#3A3A3A]/55 focus:shadow-none focus-visible:shadow-none"
            placeholder="Ask anything..."
            aria-label="Ask Rio anything"
            maxLength={MAX_RIO_PROMPT_LENGTH}
            value={input}
            onChange={(event) => setInput(event.target.value)}
          />
          <button
            type="submit"
            disabled={!canSend && !input.trim()}
            aria-label="Send message to Rio"
            className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-[#111110] text-white shadow-xs transition-colors hover:bg-[#232323]"
          >
            <ArrowRight size={15} aria-hidden="true" />
          </button>
        </form>
      </div>
    </section>
  );
}
