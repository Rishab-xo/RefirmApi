'use client';

import { useClerk, useUser } from '@clerk/nextjs';
import {
  ChevronDown,
  ChevronRight,
  HelpCircle,
  Home,
  Lock,
  LogOut,
  Menu,
  Settings,
  Sparkles,
  X,
} from 'lucide-react';
import Link from 'next/link';
import { usePathname, useSearchParams } from 'next/navigation';
import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { Button, buttonClassName } from '@/components/ui/Button';
import { parseWorkspaceView } from '@/lib/workspaces/view';
import { useWorkspaceShell } from './WorkspaceShellContext';

type OpenMenu = 'credits' | 'upgrade' | 'help' | 'user' | null;

interface AppTopbarProps {
  mobileSidebarOpen: boolean;
  onToggleMobileSidebar: () => void;
}

export function AppTopbar({ mobileSidebarOpen, onToggleMobileSidebar }: AppTopbarProps) {
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const { user } = useUser();
  const { openUserProfile, signOut } = useClerk();
  const { isSignedIn, activeMatterTitle, temporaryBanner } = useWorkspaceShell();

  const [openMenu, setOpenMenu] = useState<OpenMenu>(null);
  const wrapRef = useRef<HTMLDivElement>(null);
  const creditsMenuId = useId();
  const userMenuId = useId();

  useEffect(() => {
    if (!openMenu) return;
    const onPointerDown = (event: PointerEvent) => {
      if (!wrapRef.current?.contains(event.target as Node)) setOpenMenu(null);
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setOpenMenu(null);
    };
    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [openMenu]);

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

    const view = parseWorkspaceView(searchParams.get('tab'));
    switch (view) {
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
  }, [pathname, searchParams, activeMatterTitle]);

  const initials = useMemo(() => {
    const first = user?.firstName?.[0] ?? '';
    const last = user?.lastName?.[0] ?? '';
    const email = user?.primaryEmailAddress?.emailAddress?.[0] ?? '';
    return (first + last || email || 'U').toUpperCase();
  }, [user]);

  const displayName =
    user?.fullName || user?.primaryEmailAddress?.emailAddress || 'Signed-in Advocate';

  return (
    <div ref={wrapRef} className="z-40 flex shrink-0 flex-col">
      <header className="flex h-[58px] items-center justify-between gap-3 border-b border-[#E7E7E4] bg-white px-4 sm:px-6">
        {/* Left: Mobile drawer toggle + Dynamic route breadcrumb */}
        <div className="flex min-w-0 items-center gap-3">
          <Button
            variant="secondary"
            size="sm"
            iconOnly
            className="sm:hidden"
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

        {/* Right: Credits left, Upgrade to Pro, Help (?), User Profile Dropdown */}
        <div className="flex items-center gap-2 sm:gap-2.5">
          {/* Credits left dropdown */}
          <div className="relative hidden md:block">
            <button
              type="button"
              aria-expanded={openMenu === 'credits'}
              aria-controls={creditsMenuId}
              onClick={() => setOpenMenu((m) => (m === 'credits' ? null : 'credits'))}
              className="inline-flex h-8 items-center gap-1.5 rounded-full border border-[#E7E7E4] bg-[#F3F2EF] px-3 text-xs font-medium text-[#3A3A3A] transition-colors hover:border-[#D4D3CE] hover:text-[#111110]"
            >
              <span>Credits left</span>
              <ChevronDown size={12} aria-hidden="true" />
            </button>
            {openMenu === 'credits' && (
              <div
                id={creditsMenuId}
                className="absolute top-full right-0 z-100 mt-1.5 w-[240px] rounded-lg border border-[#E7E7E4] bg-white p-3.5 text-xs shadow-lg"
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
              aria-expanded={openMenu === 'upgrade'}
              onClick={() => setOpenMenu((m) => (m === 'upgrade' ? null : 'upgrade'))}
              className="inline-flex h-8 items-center gap-1.5 rounded-full border border-[#963417]/25 bg-[#963417]/10 px-3 text-xs font-semibold text-[#963417] transition-colors hover:bg-[#963417]/15"
            >
              <Sparkles size={12} aria-hidden="true" />
              <span>Upgrade to Pro</span>
            </button>
            {openMenu === 'upgrade' && (
              <div className="absolute top-full right-0 z-100 mt-1.5 w-[250px] rounded-lg border border-[#E7E7E4] bg-white p-3.5 text-xs shadow-lg">
                <div className="font-semibold text-[#111110]">REFIRM Pro</div>
                <p className="mt-1 leading-normal text-[#3A3A3A]/80">
                  Team chambers, priority research quotas, and court tracking plans are coming soon.
                </p>
              </div>
            )}
          </div>

          {/* Help (?) button */}
          <div className="relative">
            <button
              type="button"
              aria-label="Help and shortcuts"
              aria-expanded={openMenu === 'help'}
              onClick={() => setOpenMenu((m) => (m === 'help' ? null : 'help'))}
              className="inline-flex h-8 w-8 items-center justify-center rounded-full border border-[#E7E7E4] bg-white text-[#3A3A3A] transition-colors hover:bg-[#F3F2EF] hover:text-[#111110]"
              title="Help"
            >
              <HelpCircle size={15} aria-hidden="true" />
            </button>
            {openMenu === 'help' && (
              <div className="absolute top-full right-0 z-100 mt-1.5 w-[250px] rounded-lg border border-[#E7E7E4] bg-white p-3.5 text-xs shadow-lg">
                <div className="font-semibold text-[#111110]">Workspace help</div>
                <ul className="mt-1.5 flex list-none flex-col gap-1 text-[#3A3A3A]/80">
                  <li>· Select a Matter first to organize PDFs &amp; drafts.</li>
                  <li>· Press Esc to close dialogs and drawers.</li>
                  <li>· Citation badges open full Supreme Court text.</li>
                </ul>
              </div>
            )}
          </div>

          {/* User Profile Avatar dropdown or Sign In */}
          {isSignedIn ? (
            <div className="relative">
              <button
                type="button"
                aria-label="Account menu"
                aria-expanded={openMenu === 'user'}
                aria-controls={userMenuId}
                onClick={() => setOpenMenu((m) => (m === 'user' ? null : 'user'))}
                className="inline-flex h-8 items-center gap-1.5 rounded-full border border-[#E7E7E4] bg-white pr-2 pl-1 text-xs font-semibold text-[#111110] transition-colors hover:bg-[#F3F2EF]"
              >
                <span className="inline-flex h-6 w-6 items-center justify-center rounded-full bg-[#111110] text-[11px] font-semibold text-white">
                  {initials}
                </span>
                <ChevronDown size={12} className="text-[#3A3A3A]/70" aria-hidden="true" />
              </button>

              {openMenu === 'user' && (
                <div
                  id={userMenuId}
                  role="menu"
                  className="absolute top-full right-0 z-100 mt-1.5 w-[220px] overflow-hidden rounded-lg border border-[#E7E7E4] bg-white shadow-lg"
                >
                  <div className="border-b border-[#E7E7E4] bg-[#F3F2EF] px-3.5 py-2.5">
                    <div className="truncate text-xs font-semibold text-[#111110]">
                      {displayName}
                    </div>
                    <div className="text-[11px] text-[#3A3A3A]/70">REFIRM Advocate Account</div>
                  </div>
                  <div className="p-1.5">
                    <Link
                      href="/"
                      role="menuitem"
                      onClick={() => setOpenMenu(null)}
                      className="flex w-full items-center gap-2 rounded-sm px-2.5 py-2 text-xs font-medium text-[#111110] transition-colors hover:bg-[#F3F2EF]"
                    >
                      <Home size={14} className="text-[#3A3A3A]" aria-hidden="true" />
                      <span>Back to Home</span>
                    </Link>
                    <button
                      type="button"
                      role="menuitem"
                      onClick={() => {
                        setOpenMenu(null);
                        openUserProfile();
                      }}
                      className="flex w-full items-center gap-2 rounded-sm px-2.5 py-2 text-left text-xs font-medium text-[#111110] transition-colors hover:bg-[#F3F2EF]"
                    >
                      <Settings size={14} className="text-[#3A3A3A]" aria-hidden="true" />
                      <span>Manage Account</span>
                    </button>
                    <div className="my-1 border-t border-[#E7E7E4]" />
                    <button
                      type="button"
                      role="menuitem"
                      onClick={() => {
                        setOpenMenu(null);
                        void signOut({ redirectUrl: '/' });
                      }}
                      className="flex w-full items-center gap-2 rounded-sm px-2.5 py-2 text-left text-xs font-semibold text-[#963417] transition-colors hover:bg-[#963417]/10"
                    >
                      <LogOut size={14} aria-hidden="true" />
                      <span>Sign Out</span>
                    </button>
                  </div>
                </div>
              )}
            </div>
          ) : (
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
        </div>
      </header>

      {temporaryBanner?.isTemporary && (
        <div
          className="flex flex-wrap items-center justify-between gap-2 border-b border-[#963417]/20 bg-[#963417]/8 px-4 py-1.5 text-xs font-medium text-[#963417] sm:px-6"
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
