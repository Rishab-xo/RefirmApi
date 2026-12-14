'use client';

import { useUser } from '@clerk/nextjs';
import {
  ArrowRight,
  BookOpen,
  Calendar,
  ChevronRight,
  ClipboardList,
  FileText,
  Loader2,
  MessageSquare,
  MoreHorizontal,
  Paperclip,
  PenLine,
  Plus,
  SlidersHorizontal,
} from 'lucide-react';
import Link from 'next/link';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useWorkspaceShell } from '@/components/layout/WorkspaceShellContext';
import { AdvocacyIcon, MatterDossierIcon, PrecedentScaleIcon } from '@/components/ui/RefirmIcons';
import { cn } from '@/lib/cn';
import {
  formatDateShort,
  greetingForHour,
  workspaceHref,
  type TaskCard,
  type WorkspaceView,
} from '@/lib/workspaces/view';
import { LanguageMenu, MatterMenu, ModeMenu, TemporaryToggle } from './PromptControls';
import { MAX_PROMPT_LENGTH, type PromptState } from './PromptState';
import { RioMascotAvatar } from './RioMascotAvatar';
import { rioActionFor } from './rio/behavior';

interface WorkspaceHomeProps {
  prompt: PromptState;
  onTask: (task: TaskCard) => void;
  onNavigateView: (view: WorkspaceView) => void;
}

type RecentFilter = 'all' | 'matters';

function formatRelativeAge(iso?: string | null): string {
  if (!iso) return 'Recently updated';
  const ts = Date.parse(iso);
  if (Number.isNaN(ts)) return 'Recently updated';
  const diffMin = Math.max(1, Math.floor((Date.now() - ts) / 60_000));
  if (diffMin < 60) return `${diffMin}m ago`;
  const diffHours = Math.floor(diffMin / 60);
  if (diffHours < 24) return `${diffHours}h ago`;
  const diffDays = Math.floor(diffHours / 24);
  if (diffDays === 1) return 'Yesterday';
  if (diffDays < 7) return `${diffDays}d ago`;
  return formatDateShort(iso);
}

const CIRCLE_BTN_CLS =
  'inline-flex h-12 w-12 items-center justify-center rounded-full border border-[#E7E7E4]/90 bg-white/80 text-[#111110] shadow-[0_6px_18px_rgba(150,52,23,0.06),inset_0_1px_1px_rgba(255,255,255,0.95)] backdrop-blur-md transition-all duration-200 group-hover:-translate-y-0.5 group-hover:border-[#963417]/30 group-hover:bg-white group-hover:text-[#963417] group-hover:shadow-[0_10px_24px_rgba(150,52,23,0.10)] sm:h-[52px] sm:w-[52px] [@media(min-height:820px)]:h-14 [@media(min-height:820px)]:w-14';
const CIRCLE_LABEL_CLS =
  'mt-2 whitespace-nowrap text-xs font-medium text-[#232323]/80 transition-colors group-hover:text-[#111110] [@media(min-height:820px)]:mt-2.5 [@media(min-height:820px)]:text-[12.5px]';

/**
 * Calm, single-column Workspace Home inspired by ultra-minimal accessible layouts:
 * - Larger blinking Rio beside the greeting header
 * - 1-click horizontal row of 6 circular tools (Draft, Intake, Review, Judgments, Acts, More)
 * - Recent list styled as soft frosted pill rows with All chats / Matters filter pills
 * - Pinned bottom composer bar
 */
export function WorkspaceHome({ prompt, onTask: _onTask, onNavigateView }: WorkspaceHomeProps) {
  void _onTask;
  const { user } = useUser();
  const { activeWorkspaceId, workspaces, openNewMatterDialog, assistantOpen, setAssistantOpen } =
    useWorkspaceShell();

  const [greetingSalutation] = useState(() =>
    greetingForHour(new Date().getHours(), user?.firstName),
  );
  const firstName = user?.firstName?.trim();
  const greetingLine = (
    firstName && !greetingSalutation.includes(firstName)
      ? `${greetingSalutation.replace(/\.$/, '')}, ${firstName}`
      : greetingSalutation.replace(/\.$/, '')
  ).trim();

  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const optionsWrapRef = useRef<HTMLDivElement>(null);
  const moreWrapRef = useRef<HTMLDivElement>(null);

  const [optionsOpen, setOptionsOpen] = useState(false);
  const [moreOpen, setMoreOpen] = useState(false);
  const [recentFilter, setRecentFilter] = useState<RecentFilter>('all');

  const canSend = prompt.input.trim().length > 0 && !prompt.isSending;
  const hasExtraOptions = prompt.temporary;
  const rioAction = rioActionFor({
    surface: 'home',
    uploading: prompt.isUploading,
    sending: prompt.isSending,
    typing: Boolean(prompt.input.trim()),
  });

  const matterWorkspaces = useMemo(
    () => workspaces.filter((ws) => ws.mode === 'CASE_PROJECT'),
    [workspaces],
  );
  const visibleRecent = useMemo(
    () => (recentFilter === 'matters' ? matterWorkspaces : workspaces).slice(0, 4),
    [matterWorkspaces, recentFilter, workspaces],
  );

  useEffect(() => {
    const el = textareaRef.current;
    if (!el) return;
    el.style.height = 'auto';
    el.style.height = `${Math.min(el.scrollHeight, 136)}px`;
  }, [prompt.input]);

  useEffect(() => {
    if (!optionsOpen && !moreOpen) return;
    const onPointerDown = (event: PointerEvent) => {
      if (optionsOpen && !optionsWrapRef.current?.contains(event.target as Node)) {
        setOptionsOpen(false);
      }
      if (moreOpen && !moreWrapRef.current?.contains(event.target as Node)) {
        setMoreOpen(false);
      }
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setOptionsOpen(false);
        setMoreOpen(false);
      }
    };
    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [moreOpen, optionsOpen]);

  return (
    <div className="h-full flex-1 overflow-x-clip overflow-y-auto">
      <div className="mx-auto flex min-h-full w-full max-w-[760px] flex-col justify-between px-4 pt-3 pb-4 sm:px-6 sm:pt-4 sm:pb-5 [@media(min-height:820px)]:pt-7 [@media(min-height:820px)]:pb-6">
        {/* ─── MAIN ACCESSIBLE HUB COLUMN ─── */}
        <div className="flex w-full flex-col">
          {/* 1. Greeting Row with Larger Blinking Rio */}
          <header className="flex items-center gap-3.5 sm:gap-4">
            <button
              type="button"
              onClick={() => setAssistantOpen((open) => !open)}
              aria-label="Open Rio companion"
              title="Ask Rio"
              className="group inline-flex shrink-0 motion-safe:transition-transform motion-safe:hover:scale-105"
            >
              <RioMascotAvatar
                action={assistantOpen ? undefined : rioAction}
                decorative
                blink
                happyOnHover
                className="h-12 w-12 drop-shadow-[0_8px_18px_rgba(180,80,35,0.2)] sm:h-14 sm:w-14 [@media(min-height:820px)]:h-16 [@media(min-height:820px)]:w-16"
              />
            </button>
            <h1 className="font-display text-[21px] leading-tight font-semibold tracking-[-0.02em] text-[#111110] sm:text-[25px] [@media(min-height:820px)]:text-[28px]">
              {greetingLine}
            </h1>
          </header>

          {/* 2. Single Row of 6 Circular Quick-Access Tools flush with rail edges */}
          <nav
            aria-label="Quick workspace tools"
            className="mt-5 grid w-full grid-cols-3 justify-items-center gap-y-4 sm:flex sm:items-start sm:justify-between [@media(min-height:820px)]:mt-8"
          >
            <button
              type="button"
              onClick={() => onNavigateView('drafting')}
              className="group flex w-14 flex-col items-center text-center"
            >
              <span className={CIRCLE_BTN_CLS}>
                <PenLine size={19} strokeWidth={1.65} aria-hidden="true" />
              </span>
              <span className={CIRCLE_LABEL_CLS}>Draft</span>
            </button>

            <Link href="/intake" className="group flex w-14 flex-col items-center text-center">
              <span className={CIRCLE_BTN_CLS}>
                <ClipboardList size={19} strokeWidth={1.65} aria-hidden="true" />
              </span>
              <span className={CIRCLE_LABEL_CLS}>Intake</span>
            </Link>

            <button
              type="button"
              onClick={() => onNavigateView('documents')}
              className="group flex w-14 flex-col items-center text-center"
            >
              <span className={CIRCLE_BTN_CLS}>
                <FileText size={19} strokeWidth={1.65} aria-hidden="true" />
              </span>
              <span className={CIRCLE_LABEL_CLS}>Review</span>
            </button>

            <Link href="/judgments" className="group flex w-14 flex-col items-center text-center">
              <span className={CIRCLE_BTN_CLS}>
                <PrecedentScaleIcon size={19} strokeWidth={1.65} aria-hidden="true" />
              </span>
              <span className={CIRCLE_LABEL_CLS}>Judgments</span>
            </Link>

            <Link href="/acts" className="group flex w-14 flex-col items-center text-center">
              <span className={CIRCLE_BTN_CLS}>
                <BookOpen size={19} strokeWidth={1.65} aria-hidden="true" />
              </span>
              <span className={CIRCLE_LABEL_CLS}>Acts</span>
            </Link>

            <div ref={moreWrapRef} className="relative flex w-14 flex-col items-center">
              <button
                type="button"
                aria-expanded={moreOpen}
                onClick={() => setMoreOpen((open) => !open)}
                className="group flex w-14 flex-col items-center text-center"
              >
                <span
                  className={cn(
                    CIRCLE_BTN_CLS,
                    moreOpen && 'border-[#963417]/30 bg-white text-[#963417]',
                  )}
                >
                  <MoreHorizontal size={19} strokeWidth={1.65} aria-hidden="true" />
                </span>
                <span className={CIRCLE_LABEL_CLS}>More</span>
              </button>

              {moreOpen && (
                <div className="absolute top-[calc(100%+8px)] right-0 z-[120] w-[220px] rounded-2xl border border-white/90 bg-white/95 p-1.5 shadow-xl backdrop-blur-xl">
                  <button
                    type="button"
                    onClick={() => {
                      setMoreOpen(false);
                      onNavigateView('free-arguments');
                    }}
                    className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-left text-xs font-medium text-[#111110] transition-colors hover:bg-[#FAF6F2]"
                  >
                    <AdvocacyIcon size={14} className="text-[#A83814]" aria-hidden="true" />
                    <span>Arguments Studio</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setMoreOpen(false);
                      onNavigateView('case-tracking');
                    }}
                    className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-left text-xs font-medium text-[#111110] transition-colors hover:bg-[#FAF6F2]"
                  >
                    <Calendar size={14} className="text-[#A83814]" aria-hidden="true" />
                    <span>Case Tracking</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setMoreOpen(false);
                      onNavigateView('matter');
                    }}
                    className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-left text-xs font-medium text-[#111110] transition-colors hover:bg-[#FAF6F2]"
                  >
                    <MatterDossierIcon size={14} className="text-[#A83814]" aria-hidden="true" />
                    <span>Matters Hub</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setMoreOpen(false);
                      onNavigateView('chat');
                    }}
                    className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-left text-xs font-medium text-[#111110] transition-colors hover:bg-[#FAF6F2]"
                  >
                    <MessageSquare size={14} className="text-[#A83814]" aria-hidden="true" />
                    <span>Consultations</span>
                  </button>
                  <div className="my-1 border-t border-[#E7E7E4]" />
                  <button
                    type="button"
                    onClick={() => {
                      setMoreOpen(false);
                      openNewMatterDialog(null);
                    }}
                    className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-left text-xs font-semibold text-[#C84B1E] transition-colors hover:bg-[#FDE6D8]/70"
                  >
                    <Plus size={14} aria-hidden="true" />
                    <span>New Matter</span>
                  </button>
                </div>
              )}
            </div>
          </nav>

          {/* 4. Recent Header + All chats / Matters Filter Pills */}
          <section
            aria-labelledby="recent-heading"
            className="mt-5 [@media(min-height:820px)]:mt-8"
          >
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h2
                id="recent-heading"
                className="font-display text-[15px] font-semibold text-[#111110]"
              >
                Recent
              </h2>

              <div className="flex items-center gap-1.5" role="group" aria-label="Filter recent">
                <button
                  type="button"
                  aria-pressed={recentFilter === 'all'}
                  onClick={() => setRecentFilter('all')}
                  className={cn(
                    'inline-flex h-8 items-center rounded-full px-3.5 text-xs font-medium transition-all',
                    recentFilter === 'all'
                      ? 'bg-[#111110] text-white shadow-xs'
                      : 'border border-[#E7E7E4]/80 bg-white/75 text-[#3A3A3A] backdrop-blur-md hover:bg-white hover:text-[#111110]',
                  )}
                >
                  All chats
                </button>
                <button
                  type="button"
                  aria-pressed={recentFilter === 'matters'}
                  onClick={() => setRecentFilter('matters')}
                  className={cn(
                    'inline-flex h-8 items-center gap-1 rounded-full px-3.5 text-xs font-medium transition-all',
                    recentFilter === 'matters'
                      ? 'bg-[#111110] text-white shadow-xs'
                      : 'border border-[#E7E7E4]/80 bg-white/75 text-[#3A3A3A] backdrop-blur-md hover:bg-white hover:text-[#111110]',
                  )}
                >
                  <span>Matters</span>
                  <span className="opacity-70">· {matterWorkspaces.length}</span>
                </button>
              </div>
            </div>

            {visibleRecent.length > 0 ? (
              <div className="mt-3 flex flex-col gap-2">
                {visibleRecent.map((ws) => (
                  <Link
                    key={ws.workspaceId}
                    href={workspaceHref(
                      ws.workspaceId,
                      ws.mode === 'CASE_PROJECT' ? 'matter' : 'chat',
                    )}
                    className="group flex items-center justify-between gap-3 rounded-2xl border border-white/85 bg-white/68 px-4 py-3 shadow-[0_4px_16px_rgba(150,52,23,0.04)] backdrop-blur-md transition-all hover:border-[#963417]/25 hover:bg-white/88 [@media(min-height:820px)]:py-3.5"
                  >
                    <span className="min-w-0 flex-1 truncate text-[14px] font-medium text-[#111110]">
                      {ws.title || 'Untitled session'}
                    </span>
                    <span className="flex shrink-0 items-center gap-2 text-[12.5px] text-[#3A3A3A]/60">
                      <span>{formatRelativeAge(ws.updatedAt)}</span>
                      <ChevronRight
                        size={14}
                        className="text-[#3A3A3A]/45 transition-transform group-hover:translate-x-0.5 group-hover:text-[#963417]"
                        aria-hidden="true"
                      />
                    </span>
                  </Link>
                ))}
              </div>
            ) : (
              <p className="mt-3 rounded-2xl border border-white/85 bg-white/68 px-4 py-3 text-xs text-[#3A3A3A]/75 shadow-[0_4px_16px_rgba(150,52,23,0.04)] backdrop-blur-md [@media(min-height:820px)]:py-3.5">
                {recentFilter === 'matters'
                  ? 'No saved matters yet — create one anytime from the bar below.'
                  : 'Your recent conversations and matters will appear here.'}
              </p>
            )}
          </section>
        </div>

        {/* ─── PINNED BOTTOM PROMPT COMPOSER ─── */}
        <div className="relative mt-auto shrink-0 pt-3 [@media(min-height:820px)]:pt-4">
          <form
            className="relative z-30 flex w-full flex-col rounded-3xl border border-white/90 bg-white/75 px-4 pt-3.5 pb-2.5 shadow-[0_14px_38px_rgba(180,80,35,0.08)] backdrop-blur-2xl transition-all focus-within:border-white focus-within:bg-white/92"
            onSubmit={(event) => {
              event.preventDefault();
              if (canSend) prompt.send();
            }}
          >
            <textarea
              ref={textareaRef}
              rows={1}
              className="min-h-[28px] w-full resize-none bg-transparent text-[14px] leading-relaxed text-[#111110] outline-none placeholder:text-[#3A3A3A]/55 focus:shadow-none focus-visible:shadow-none"
              placeholder="Ask a legal question, research, or draft..."
              aria-label="Ask Refirm"
              maxLength={MAX_PROMPT_LENGTH}
              value={prompt.input}
              onChange={(event) => prompt.setInput(event.target.value)}
              onKeyDown={(event) => {
                if (
                  event.key === 'Enter' &&
                  (!event.shiftKey || event.metaKey || event.ctrlKey) &&
                  !event.nativeEvent.isComposing
                ) {
                  event.preventDefault();
                  if (canSend) prompt.send();
                }
              }}
            />

            <div className="mt-2.5 flex flex-wrap items-center justify-between gap-2">
              <div className="flex flex-wrap items-center gap-1.5">
                <button
                  type="button"
                  className="inline-flex h-8 w-8 items-center justify-center rounded-full border border-white/80 bg-[#FAF6F2]/85 text-[#3A3A3A]/80 transition-colors hover:bg-white hover:text-[#111110] disabled:cursor-not-allowed disabled:opacity-45"
                  onClick={prompt.attachFile ?? undefined}
                  disabled={!prompt.attachFile || prompt.isUploading}
                  aria-label="Attach a PDF to this matter"
                  title={
                    prompt.attachFile
                      ? 'Attach a PDF to this matter'
                      : 'Select a matter to attach PDFs'
                  }
                >
                  {prompt.isUploading ? (
                    <Loader2 size={14} className="spin" aria-hidden="true" />
                  ) : (
                    <Paperclip size={14} aria-hidden="true" />
                  )}
                </button>

                <div ref={optionsWrapRef} className="relative">
                  <button
                    type="button"
                    aria-expanded={optionsOpen}
                    aria-label="Workspace prompt options"
                    title="Temporary mode & language"
                    onClick={() => setOptionsOpen((open) => !open)}
                    className={cn(
                      'relative inline-flex h-8 w-8 items-center justify-center rounded-full border transition-colors',
                      optionsOpen
                        ? 'border-[#C84B1E]/30 bg-[#FDE6D8] text-[#C84B1E]'
                        : 'border-white/80 bg-[#FAF6F2]/85 text-[#3A3A3A]/80 hover:bg-white hover:text-[#111110]',
                    )}
                  >
                    <SlidersHorizontal size={14} aria-hidden="true" />
                    {hasExtraOptions && (
                      <span
                        aria-hidden="true"
                        className="absolute top-1.5 right-1.5 h-1.5 w-1.5 rounded-full bg-[#C84B1E]"
                      />
                    )}
                  </button>

                  {optionsOpen && (
                    <div className="absolute bottom-[calc(100%+10px)] left-0 z-[120] flex w-[250px] flex-col gap-2 rounded-2xl border border-white/90 bg-white/95 p-3 shadow-xl backdrop-blur-xl">
                      <div className="text-xs font-semibold tracking-[0.06em] text-[#3A3A3A]/60 uppercase">
                        Session Controls
                      </div>
                      <TemporaryToggle
                        active={prompt.temporary}
                        onToggle={prompt.toggleTemporary}
                      />
                      <LanguageMenu opensUp />
                    </div>
                  )}
                </div>

                <ModeMenu
                  opensUp
                  mode={prompt.mode}
                  onChange={prompt.setMode}
                  autoLabel="All Tools"
                  triggerClassName="h-8 border-white/85 bg-[#FAF6F2]/90 backdrop-blur-md"
                />

                <MatterMenu
                  opensUp
                  workspaces={prompt.workspaces}
                  selectedId={prompt.selectedWorkspaceId}
                  selectedTitle={prompt.selectedWorkspaceTitle}
                  onSelect={prompt.selectWorkspace}
                  onCreate={prompt.createMatter}
                  triggerClassName="h-8 border-white/85 bg-[#FAF6F2]/90 backdrop-blur-md"
                />

                {prompt.temporary && (
                  <button
                    type="button"
                    onClick={prompt.toggleTemporary}
                    className="inline-flex h-8 items-center gap-1 rounded-full border border-[#C84B1E]/25 bg-[#FBE4D6]/85 px-3 text-xs font-medium text-[#A83814]"
                    title="Click to disable temporary chat"
                  >
                    <span>Temporary</span>
                    <span aria-hidden="true">×</span>
                  </button>
                )}
              </div>

              <button
                type="submit"
                disabled={!canSend && !prompt.input.trim()}
                aria-label="Send"
                className={cn(
                  'inline-flex h-10 w-10 shrink-0 items-center justify-center rounded-full text-white transition-all',
                  canSend
                    ? 'bg-[#111110] shadow-sm hover:bg-[#232323]'
                    : 'bg-[#111110]/30 disabled:cursor-not-allowed',
                )}
              >
                <ArrowRight size={17} strokeWidth={2} aria-hidden="true" />
              </button>
            </div>
          </form>
        </div>
      </div>

      {activeWorkspaceId && (
        <span className="sr-only">{workspaceHref(activeWorkspaceId, 'matter')}</span>
      )}
    </div>
  );
}
