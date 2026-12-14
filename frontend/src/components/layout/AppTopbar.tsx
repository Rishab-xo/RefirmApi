'use client';

import { Bell, Check, ChevronDown, ChevronRight, Lock, Menu, Plus, X } from 'lucide-react';
import Link from 'next/link';
import { usePathname, useRouter, useSearchParams } from 'next/navigation';
import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { Button, buttonClassName } from '@/components/ui/Button';
import { MatterDossierIcon } from '@/components/ui/RefirmIcons';
import { RioMascotAvatar } from '@/components/workspace/RioMascotAvatar';
import { cn } from '@/lib/cn';
import { parseWorkspaceView, workspaceHref, type WorkspaceView } from '@/lib/workspaces/view';
import { useWorkspaceShell } from './WorkspaceShellContext';

type OpenMenu = 'credits' | 'upgrade' | 'help' | 'matter' | null;

interface AppTopbarProps {
  mobileSidebarOpen: boolean;
  onToggleMobileSidebar: () => void;
}

export function AppTopbar({ mobileSidebarOpen, onToggleMobileSidebar }: AppTopbarProps) {
  const pathname = usePathname();
  const router = useRouter();
  const searchParams = useSearchParams();
  const {
    isSignedIn,
    workspaces,
    activeWorkspaceId,
    activeMatterTitle,
    temporaryBanner,
    assistantOpen,
    setAssistantOpen,
    upgradeOpen,
    setUpgradeOpen,
    openNewMatterDialog,
  } = useWorkspaceShell();

  const [openMenu, setOpenMenu] = useState<OpenMenu>(null);
  const wrapRef = useRef<HTMLDivElement>(null);
  const creditsMenuId = useId();
  const matterMenuId = useId();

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

  const resolvedMatterTitle = useMemo(
    () =>
      activeMatterTitle ??
      workspaces.find((ws) => ws.workspaceId === activeWorkspaceId)?.title ??
      null,
    [activeMatterTitle, activeWorkspaceId, workspaces],
  );

  const switcherMatters = useMemo(() => {
    const matters = workspaces.filter((ws) => ws.mode === 'CASE_PROJECT');
    if (activeView === 'chat') return workspaces;
    if (activeWorkspaceId && !matters.some((ws) => ws.workspaceId === activeWorkspaceId)) {
      const current = workspaces.find((ws) => ws.workspaceId === activeWorkspaceId);
      return current ? [current, ...matters] : matters;
    }
    return matters;
  }, [activeView, activeWorkspaceId, workspaces]);

  const breadcrumb = useMemo<{
    section: string;
    page: string;
    overviewView?: WorkspaceView;
    showMatterSwitcher?: boolean;
    detailLabel?: string | null;
  }>(() => {
    if (pathname.startsWith('/case-tracking/')) {
      const rawSlug = pathname.slice('/case-tracking/'.length).split('/')[0] ?? '';
      let decodedSlug = rawSlug;
      try {
        decodedSlug = decodeURIComponent(rawSlug);
      } catch {
        decodedSlug = rawSlug;
      }
      return {
        section: 'Workspace',
        page: 'Case Tracking',
        overviewView: 'case-tracking',
        showMatterSwitcher: false,
        detailLabel: decodedSlug || 'Case Details',
      };
    }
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
        return {
          section: 'Workspace',
          page: 'Matters',
          overviewView: 'matter',
          showMatterSwitcher: true,
        };
      case 'case-tracking':
        return {
          section: 'Workspace',
          page: 'Case Tracking',
          overviewView: 'case-tracking',
          showMatterSwitcher: true,
        };
      case 'documents':
        return {
          section: 'Workspace',
          page: 'Documents',
          overviewView: 'documents',
          showMatterSwitcher: true,
        };
      case 'review':
        return {
          section: 'Workspace',
          page: 'Document Review',
          overviewView: 'documents',
          showMatterSwitcher: true,
        };
      case 'drafting':
        return {
          section: 'Workspace',
          page: 'Draft',
          overviewView: 'drafting',
          showMatterSwitcher: true,
        };
      case 'free-arguments':
        return {
          section: 'Studio',
          page: 'Courtroom Arguments',
          overviewView: 'free-arguments',
          showMatterSwitcher: true,
        };
      case 'chat':
        return {
          section: 'Workspace',
          page: 'Consultations',
          overviewView: 'chat',
          showMatterSwitcher: true,
        };
      default:
        return { section: 'Workspace', page: 'Home' };
    }
  }, [pathname, activeView]);

  return (
    <div ref={wrapRef} className="z-40 flex shrink-0 flex-col">
      <header className="flex min-h-[60px] items-center justify-between gap-3 bg-transparent px-4 pt-3.5 pb-2.5 sm:px-6 lg:min-h-[68px] lg:px-8 lg:pt-5 lg:pb-3 xl:px-10">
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

          <nav className="flex min-w-0 items-center gap-1.5 text-sm" aria-label="Current location">
            <span
              className={cn(
                'shrink-0 font-medium text-[#3A3A3A]/70',
                (breadcrumb.showMatterSwitcher || breadcrumb.detailLabel) && 'hidden sm:inline',
              )}
            >
              {breadcrumb.section}
            </span>
            <ChevronRight
              size={14}
              className={cn(
                'shrink-0 text-[#3A3A3A]/45',
                (breadcrumb.showMatterSwitcher || breadcrumb.detailLabel) && 'hidden sm:inline',
              )}
              aria-hidden="true"
            />
            {breadcrumb.overviewView ? (
              <Link
                href={workspaceHref(null, breadcrumb.overviewView)}
                onClick={() => setOpenMenu(null)}
                className="font-display shrink-0 truncate font-semibold text-[#111110] transition-colors hover:text-[#963417]"
              >
                {breadcrumb.page}
              </Link>
            ) : (
              <span className="font-display truncate font-semibold text-[#111110]">
                {breadcrumb.page}
              </span>
            )}
            {breadcrumb.detailLabel && (
              <>
                <ChevronRight size={14} className="shrink-0 text-[#3A3A3A]/45" aria-hidden="true" />
                <span
                  className="max-w-[160px] truncate font-mono text-xs font-medium text-[#963417] sm:max-w-[260px]"
                  title={breadcrumb.detailLabel}
                >
                  {breadcrumb.detailLabel}
                </span>
              </>
            )}
            {breadcrumb.showMatterSwitcher && activeView && (
              <>
                <ChevronRight size={14} className="shrink-0 text-[#3A3A3A]/45" aria-hidden="true" />
                <div className="relative min-w-0">
                  <button
                    type="button"
                    aria-haspopup="menu"
                    aria-expanded={openMenu === 'matter'}
                    aria-controls={matterMenuId}
                    aria-label={
                      resolvedMatterTitle
                        ? `Active matter: ${resolvedMatterTitle}. Switch matter`
                        : activeView === 'case-tracking'
                          ? 'All matters. Filter by matter'
                          : 'Select matter'
                    }
                    onClick={() => {
                      setUpgradeOpen(false);
                      setOpenMenu((m) => (m === 'matter' ? null : 'matter'));
                    }}
                    className="inline-flex h-8 max-w-full cursor-pointer items-center gap-1.5 rounded-full border border-white/85 bg-white/65 px-3 text-sm font-medium text-[#111110] shadow-xs backdrop-blur-md transition-all hover:bg-white/85"
                  >
                    <MatterDossierIcon
                      size={13}
                      className="shrink-0 text-[#963417]"
                      aria-hidden="true"
                    />
                    <span className="max-w-[115px] truncate sm:max-w-[180px] md:max-w-[230px]">
                      {resolvedMatterTitle ||
                        (activeView === 'case-tracking' ? 'All matters' : 'Select matter')}
                    </span>
                    <ChevronDown
                      size={13}
                      className={cn(
                        'shrink-0 text-[#3A3A3A]/70 transition-transform duration-150',
                        openMenu === 'matter' && 'rotate-180',
                      )}
                      aria-hidden="true"
                    />
                  </button>

                  {openMenu === 'matter' && (
                    <div
                      id={matterMenuId}
                      role="menu"
                      aria-label="Switch matter"
                      className="absolute top-full left-0 z-100 mt-1.5 min-w-[240px] max-w-[min(320px,calc(100vw-2rem))] rounded-2xl border border-white/90 bg-[#FCF8F5]/95 p-1.5 shadow-[0_16px_40px_rgba(150,52,23,0.12)] backdrop-blur-xl"
                    >
                      {activeWorkspaceId && breadcrumb.overviewView && (
                        <>
                          <button
                            type="button"
                            role="menuitem"
                            onClick={() => {
                              setOpenMenu(null);
                              router.push(workspaceHref(null, breadcrumb.overviewView!));
                            }}
                            className="flex w-full cursor-pointer items-center justify-between gap-2 rounded-xl px-2.5 py-2 text-left text-sm font-medium text-[#3A3A3A] transition-colors hover:bg-white/80 hover:text-[#111110]"
                          >
                            <span>All matters / Overview</span>
                          </button>
                          <div className="my-1 h-px bg-[#111110]/8" />
                        </>
                      )}

                      <div className="flex max-h-[250px] flex-col gap-0.5 overflow-y-auto">
                        {switcherMatters.length === 0 ? (
                          <div className="px-2.5 py-2 text-xs text-[#3A3A3A]/65">
                            No matters created yet.
                          </div>
                        ) : (
                          switcherMatters.map((ws) => {
                            const isSelected = ws.workspaceId === activeWorkspaceId;
                            const targetView = activeView === 'review' ? 'documents' : activeView;
                            return (
                              <button
                                key={ws.workspaceId}
                                type="button"
                                role="menuitemradio"
                                aria-checked={isSelected}
                                onClick={() => {
                                  setOpenMenu(null);
                                  router.push(workspaceHref(ws.workspaceId, targetView));
                                }}
                                className={cn(
                                  'flex w-full cursor-pointer items-center justify-between gap-2 rounded-xl px-2.5 py-2 text-left text-sm transition-colors',
                                  isSelected
                                    ? 'bg-[#FBE4D6]/80 font-semibold text-[#963417]'
                                    : 'font-medium text-[#111110] hover:bg-white/80',
                                )}
                              >
                                <span className="flex min-w-0 items-center gap-2">
                                  <MatterDossierIcon
                                    size={13}
                                    className={cn(
                                      'shrink-0',
                                      isSelected ? 'text-[#963417]' : 'text-[#3A3A3A]/55',
                                    )}
                                    aria-hidden="true"
                                  />
                                  <span className="truncate">{ws.title || 'Untitled Matter'}</span>
                                </span>
                                {isSelected && (
                                  <Check
                                    size={14}
                                    className="shrink-0 text-[#963417]"
                                    aria-hidden="true"
                                  />
                                )}
                              </button>
                            );
                          })
                        )}
                      </div>

                      <div className="my-1.5 h-px bg-[#111110]/8" />
                      <button
                        type="button"
                        role="menuitem"
                        onClick={() => {
                          setOpenMenu(null);
                          openNewMatterDialog(null);
                        }}
                        className="flex w-full cursor-pointer items-center gap-2 rounded-xl px-2.5 py-2 text-left text-sm font-semibold text-[#963417] transition-colors hover:bg-[#FBE4D6]/55"
                      >
                        <Plus size={14} className="shrink-0" aria-hidden="true" />
                        <span>New matter</span>
                      </button>
                    </div>
                  )}
                </div>
              </>
            )}
          </nav>
        </div>

        {/* Right: Credits left, Upgrade to Pro, Bell, Sign In (when guest), Rio at far right */}
        <div className="flex items-center gap-2 sm:gap-2.5">
          {/* Credits left dropdown */}
          <div className="relative hidden lg:block">
            <button
              type="button"
              aria-expanded={openMenu === 'credits'}
              aria-controls={creditsMenuId}
              onClick={() => {
                setUpgradeOpen(false);
                setOpenMenu((m) => (m === 'credits' ? null : 'credits'));
              }}
              className="relative inline-flex h-9 shrink-0 items-center gap-1.5 rounded-full border border-white/55 bg-[#FFF6F0]/35 px-3.5 py-1.5 text-sm font-medium whitespace-nowrap text-[#3A3A3A] shadow-[0_6px_20px_rgba(190,90,45,0.08),inset_0_1.5px_2px_rgba(255,255,255,0.95),inset_0_0_10px_rgba(255,255,255,0.65)] backdrop-blur-md transition-all hover:bg-[#FFF6F0]/50 hover:text-[#111110]"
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
              className="relative inline-flex h-9 shrink-0 items-center gap-2 rounded-full border border-white/55 bg-[#FFF6F0]/35 px-4 py-1.5 text-sm font-semibold tracking-[-0.01em] whitespace-nowrap text-[#8F3214] shadow-[0_6px_20px_rgba(190,90,45,0.08),inset_0_1.5px_2px_rgba(255,255,255,0.95),inset_0_0_10px_rgba(255,255,255,0.65)] backdrop-blur-md transition-all hover:bg-[#FFF6F0]/50"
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
            <Link href="/sign-in" className={buttonClassName({ variant: 'primary', size: 'sm' })}>
              Sign In
            </Link>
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
              'relative inline-flex h-9 w-9 shrink-0 items-center justify-center motion-safe:transition-transform duration-150 motion-safe:hover:scale-105 focus-visible:outline-none',
              assistantOpen && 'motion-safe:scale-105',
            )}
          >
            <RioMascotAvatar
              decorative
              blink
              happyOnHover
              className={cn(
                'h-9 w-9 drop-shadow-[0_4px_10px_rgba(180,80,35,0.22)]',
                assistantOpen && 'drop-shadow-[0_6px_14px_rgba(200,75,30,0.35)]',
              )}
            />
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
