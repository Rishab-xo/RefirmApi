'use client';

import { Bell, ChevronDown, ChevronRight, Lock, Menu, X } from 'lucide-react';
import Link from 'next/link';
import { usePathname, useSearchParams } from 'next/navigation';
import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { Button, buttonClassName } from '@/components/ui/Button';
import { RioMascotAvatar } from '@/components/workspace/RioMascotAvatar';
import { cn } from '@/lib/cn';
import { parseWorkspaceView } from '@/lib/workspaces/view';
import { useWorkspaceShell } from './WorkspaceShellContext';

type OpenMenu = 'credits' | 'upgrade' | 'help' | null;

interface AppTopbarProps {
  mobileSidebarOpen: boolean;
  onToggleMobileSidebar: () => void;
}

export function AppTopbar({ mobileSidebarOpen, onToggleMobileSidebar }: AppTopbarProps) {
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const {
    isSignedIn,
    activeMatterTitle,
    temporaryBanner,
    assistantOpen,
    setAssistantOpen,
    upgradeOpen,
    setUpgradeOpen,
  } = useWorkspaceShell();

  const [openMenu, setOpenMenu] = useState<OpenMenu>(null);
  const wrapRef = useRef<HTMLDivElement>(null);
  const creditsMenuId = useId();

  useEffect(() => {
    if (!openMenu && !upgradeOpen) return;
    const onPointerDown = (event: PointerEvent) => {
      if (!wrapRef.current?.contains(event.target as Node)) {
        setOpenMenu(null);
        setUpgradeOpen(false);
      }
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setOpenMenu(null);
        setUpgradeOpen(false);
      }
    };
    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [openMenu, setUpgradeOpen, upgradeOpen]);

  const activeView = pathname.startsWith('/workspace')
    ? parseWorkspaceView(searchParams.get('tab'))
    : null;

  const breadcrumb = useMemo<{ section: string; page: string; context?: string | null }>(() => {
    if (pathname === '/judgments') {
      return { section: 'Research', page: 'Judgments' };
    }
    if (pathname.startsWith('/judgments/')) {
      return { section: 'Research', page: 'Judgments / Judgment Reader' };
    }
    if (pathname.startsWith('/acts')) {
      return { section: 'Research', page: 'Indian Acts & Sections' };
    }
    if (pathname.startsWith('/intake')) {
      return { section: 'Workspace', page: 'Intake' };
    }

    switch (activeView) {
      case 'matter':
        return { section: 'Workspace', page: 'Matters', context: activeMatterTitle };
      case 'case-tracking':
        return { section: 'Workspace', page: 'Case Tracking', context: activeMatterTitle };
      case 'documents':
        return { section: 'Workspace', page: 'Documents', context: activeMatterTitle };
      case 'review':
        return { section: 'Workspace', page: 'Document Review', context: activeMatterTitle };
      case 'drafting':
        return { section: 'Workspace', page: 'Templates & Drafting', context: activeMatterTitle };
      case 'free-arguments':
        return {
          section: 'Studio',
          page: 'Courtroom Arguments',
          context: activeMatterTitle,
        };
      case 'chat':
        return { section: 'Workspace', page: 'Consultations', context: activeMatterTitle };
      default:
        return { section: 'Workspace', page: 'Home' };
    }
  }, [pathname, activeView, activeMatterTitle]);

  return (
    <div ref={wrapRef} className="z-40 flex shrink-0 flex-col">
      <header className="flex min-h-[68px] items-center justify-between gap-3 bg-transparent px-4 pt-5 pb-3 sm:px-6 lg:px-8 xl:px-10">
        {/* Left: Mobile/tablet drawer toggle + Dynamic route breadcrumb */}
        <div className="flex min-w-0 items-center gap-3">
          <Button
            variant="secondary"
            size="sm"
            iconOnly
            className="border-white/80 bg-white/75 backdrop-blur-md lg:hidden"
            onClick={onToggleMobileSidebar}
            aria-expanded={mobileSidebarOpen}
            aria-controls="app-sidebar"
            aria-label={mobileSidebarOpen ? 'Close navigation menu' : 'Open navigation menu'}
          >
            {mobileSidebarOpen ? (
              <X size={18} aria-hidden="true" />
            ) : (
              <Menu size={18} aria-hidden="true" />
            )}
          </Button>

          <div className="flex min-w-0 items-center gap-1.5 text-sm" aria-label="Current location">
            <span className="font-medium text-[#3A3A3A]/70">{breadcrumb.section}</span>
            <ChevronRight size={14} className="shrink-0 text-[#3A3A3A]/45" aria-hidden="true" />
            <span className="font-display truncate font-semibold text-[#111110]">
              {breadcrumb.page}
            </span>
            {breadcrumb.context && (
              <>
                <ChevronRight
                  size={14}
                  className="hidden shrink-0 text-[#3A3A3A]/45 md:inline"
                  aria-hidden="true"
                />
                <span className="hidden max-w-[220px] truncate text-xs font-medium text-[#963417] md:inline">
                  {breadcrumb.context}
                </span>
              </>
            )}
          </div>
        </div>

        {/* Right: Credits left, Upgrade to Pro, Bell, Sign In (when guest), Rio at far right */}
        <div className="flex items-center gap-2 sm:gap-2.5">
          {/* Credits left dropdown */}
          <div className="relative hidden md:block">
            <button
              type="button"
              aria-expanded={openMenu === 'credits'}
              aria-controls={creditsMenuId}
              onClick={() => {
                setUpgradeOpen(false);
                setOpenMenu((m) => (m === 'credits' ? null : 'credits'));
              }}
              className="relative inline-flex h-9 shrink-0 items-center gap-1.5 rounded-full border border-white/55 bg-[#FFF6F0]/35 px-3.5 py-1.5 text-[13px] font-medium whitespace-nowrap text-[#3A3A3A] shadow-[0_6px_20px_rgba(190,90,45,0.08),inset_0_1.5px_2px_rgba(255,255,255,0.95),inset_0_0_10px_rgba(255,255,255,0.65)] backdrop-blur-md transition-all hover:bg-[#FFF6F0]/50 hover:text-[#111110]"
            >
              <span>Credits left</span>
              <ChevronDown size={13} aria-hidden="true" />
            </button>
            {openMenu === 'credits' && (
              <div
                id={creditsMenuId}
                className="absolute top-full right-0 z-100 mt-1.5 w-[240px] rounded-xl border border-white/90 bg-white/95 p-3.5 text-xs shadow-xl backdrop-blur-xl"
              >
                <div className="font-semibold text-[#111110]">Workspace credits</div>
                <p className="mt-1 leading-normal text-[#3A3A3A]/80">
                  Trial preview access active. Usage metering and billing controls are coming soon.
                </p>
              </div>
            )}
          </div>

          {/* Upgrade to Pro */}
          <div className="relative hidden sm:block">
            <button
              type="button"
              aria-expanded={openMenu === 'upgrade' || upgradeOpen}
              onClick={() => {
                setOpenMenu(null);
                setUpgradeOpen(!upgradeOpen);
              }}
              className="relative inline-flex h-9 shrink-0 items-center gap-2 rounded-full border border-white/55 bg-[#FFF6F0]/35 px-4 py-1.5 text-[13.5px] font-semibold tracking-[-0.01em] whitespace-nowrap text-[#8F3214] shadow-[0_6px_20px_rgba(190,90,45,0.08),inset_0_1.5px_2px_rgba(255,255,255,0.95),inset_0_0_10px_rgba(255,255,255,0.65)] backdrop-blur-md transition-all hover:bg-[#FFF6F0]/50"
            >
              <svg
                viewBox="0 0 24 24"
                className="h-4 w-4 shrink-0 text-[#EB5017] drop-shadow-[0_0_4px_rgba(235,80,23,0.25)]"
                fill="none"
                aria-hidden="true"
              >
                <path
                  d="M13.2 4.4L15.1 10L20.6 12L15.1 14L13.2 19.6L11.3 14L5.8 12L11.3 10L13.2 4.4Z"
                  stroke="currentColor"
                  strokeWidth="2.2"
                  strokeLinejoin="round"
                />
                <circle cx="5.2" cy="5.8" r="1.6" fill="currentColor" />
              </svg>
              <span>Upgrade to Pro</span>
            </button>
            {(openMenu === 'upgrade' || upgradeOpen) && (
              <div className="absolute top-full right-0 z-100 mt-1.5 w-[260px] rounded-xl border border-white/90 bg-white/95 p-3.5 text-xs shadow-xl backdrop-blur-xl">
                <div className="font-semibold text-[#111110]">REFIRM Pro</div>
                <p className="mt-1 leading-normal text-[#3A3A3A]/80">
                  Team chambers, priority research quotas, and court tracking plans are coming soon.
                </p>
              </div>
            )}
          </div>

          {/* Subtle vertical hairline divider */}
          <span aria-hidden="true" className="hidden h-5 w-px bg-[#111110]/10 sm:block" />

          {/* Notifications / Help bell rendered directly on translucent topbar */}
          <div className="relative">
            <button
              type="button"
              aria-label="Help and workspace notifications"
              aria-expanded={openMenu === 'help'}
              onClick={() => {
                setUpgradeOpen(false);
                setOpenMenu((m) => (m === 'help' ? null : 'help'));
              }}
              className="relative inline-flex h-8 w-8 items-center justify-center rounded-full text-[#3A3A3A] transition-colors hover:bg-white/45 hover:text-[#111110]"
              title="Notifications & help"
            >
              <Bell size={16} strokeWidth={1.75} aria-hidden="true" />
              <span
                aria-hidden="true"
                className="absolute top-1.5 right-1.5 h-1.5 w-1.5 rounded-full bg-[#D94E24]"
              />
            </button>
            {openMenu === 'help' && (
              <div className="absolute top-full right-0 z-100 mt-1.5 w-[250px] rounded-xl border border-white/90 bg-white/95 p-3.5 text-xs shadow-xl backdrop-blur-xl">
                <div className="font-semibold text-[#111110]">Workspace tips</div>
                <ul className="mt-1.5 flex list-none flex-col gap-1 text-[#3A3A3A]/80">
                  <li>· Press ⌘K to search recent chats &amp; matters.</li>
                  <li>· Select a Matter first to organize PDFs &amp; drafts.</li>
                  <li>· Citation badges open full Supreme Court text.</li>
                </ul>
              </div>
            )}
          </div>

          {!isSignedIn && (
            <div className="flex items-center gap-2">
              <Link
                href="/"
                className={buttonClassName({
                  variant: 'ghost',
                  size: 'sm',
                  className: 'hidden sm:inline-flex',
                })}
              >
                Back to Home
              </Link>
              <Link href="/sign-in" className={buttonClassName({ variant: 'primary', size: 'sm' })}>
                Sign In
              </Link>
            </div>
          )}

          {/* Global Rio AI Companion anchored at far top-right */}
          <button
            type="button"
            aria-expanded={assistantOpen}
            aria-label={assistantOpen ? 'Close Rio' : 'Ask Rio'}
            title="Ask Rio"
            onClick={() => {
              setOpenMenu(null);
              setUpgradeOpen(false);
              setAssistantOpen((open) => !open);
            }}
            className={cn(
              'relative inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-full border backdrop-blur-md transition-all',
              assistantOpen
                ? 'border-[#C84B1E]/35 bg-[#FDE6D8]/85 shadow-[0_6px_18px_rgba(190,90,45,0.12)]'
                : 'border-white/55 bg-[#FFF6F0]/35 shadow-[0_6px_20px_rgba(190,90,45,0.08),inset_0_1.5px_2px_rgba(255,255,255,0.95),inset_0_0_10px_rgba(255,255,255,0.65)] hover:bg-[#FFF6F0]/55',
            )}
          >
            <RioMascotAvatar decorative blink className="h-6 w-6" />
          </button>
        </div>
      </header>

      {temporaryBanner?.isTemporary && (
        <div
          className="flex flex-wrap items-center justify-between gap-2 border-y border-[#963417]/15 bg-[#963417]/10 px-4 py-1.5 text-xs font-medium text-[#963417] backdrop-blur-md sm:px-6"
          role="status"
        >
          <span className="inline-flex items-center gap-1.5">
            <Lock size={12} aria-hidden="true" />
            <span>Temporary session — not saved to history</span>
          </span>
          {temporaryBanner.onSaveTemporary && (
            <button
              type="button"
              className="rounded-full bg-[#963417] px-2.5 py-0.5 text-xs font-semibold text-white transition-opacity hover:opacity-90"
              onClick={temporaryBanner.onSaveTemporary}
              title="Save this consultation as a permanent Matter"
            >
              Save as matter
            </button>
          )}
        </div>
      )}
    </div>
  );
}
