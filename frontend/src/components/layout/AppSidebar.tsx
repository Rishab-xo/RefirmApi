'use client';

import { useClerk, useUser } from '@clerk/nextjs';
import {
  BookOpen,
  Calendar,
  ChevronLeft,
  ChevronRight,
  FileText,
  Folder,
  FolderPlus,
  Home,
  LogOut,
  Menu,
  Plus,
  Search,
  Settings,
  UserPlus,
  X,
} from 'lucide-react';
import Link from 'next/link';
import { usePathname, useRouter, useSearchParams } from 'next/navigation';
import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { AdvocacyIcon, MatterDossierIcon, StatutePillarIcon } from '@/components/ui/RefirmIcons';
import { RefirmLogo } from '@/components/ui/RefirmLogo';
import { UnlockProCard } from '@/components/ui/UnlockProCard';
import { cn } from '@/lib/cn';
import { formatDateShort, parseWorkspaceView, workspaceHref } from '@/lib/workspaces/view';
import { useWorkspaceShell } from './WorkspaceShellContext';

type SidebarKey =
  | 'home'
  | 'matters'
  | 'case-tracking'
  | 'documents'
  | 'draft'
  | 'intake'
  | 'arguments'
  | 'judgments'
  | 'acts';

interface SidebarNavItem {
  key: SidebarKey;
  label: string;
  href: string;
  icon: ReactNode;
  railIcon: ReactNode;
  badge?: string;
}

interface AppSidebarProps {
  collapsed: boolean;
  onCollapsedChange: (collapsed: boolean) => void;
  mobileOpen: boolean;
  onCloseMobile: () => void;
}

export function AppSidebar({
  collapsed,
  onCollapsedChange,
  mobileOpen,
  onCloseMobile,
}: AppSidebarProps) {
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const router = useRouter();
  const { user } = useUser();
  const { openUserProfile, signOut } = useClerk();

  const {
    workspaces,
    isSignedIn,
    activeWorkspaceId,
    openNewMatterDialog,
    triggerNewChat,
    setUpgradeOpen,
  } = useWorkspaceShell();

  const [chatSearch, setChatSearch] = useState('');
  const [profileMenuOpen, setProfileMenuOpen] = useState(false);
  const searchInputRef = useRef<HTMLInputElement>(null);
  const profileWrapRef = useRef<HTMLDivElement>(null);

  // Cmd+K / Ctrl+K shortcut focuses the sidebar Quick Search input.
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        if (collapsed) onCollapsedChange(false);
        setTimeout(() => searchInputRef.current?.focus(), 0);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [collapsed, onCollapsedChange]);

  useEffect(() => {
    if (!profileMenuOpen) return;
    const onPointerDown = (event: PointerEvent) => {
      if (!profileWrapRef.current?.contains(event.target as Node)) setProfileMenuOpen(false);
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setProfileMenuOpen(false);
    };
    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [profileMenuOpen]);

  const activeView = pathname.startsWith('/workspace')
    ? parseWorkspaceView(searchParams.get('tab'))
    : null;

  const activeKey: SidebarKey | null = useMemo(() => {
    if (pathname === '/judgments' || pathname.startsWith('/judgments/')) return 'judgments';
    if (pathname === '/acts' || pathname.startsWith('/acts/')) return 'acts';
    if (pathname === '/intake' || pathname.startsWith('/intake/')) return 'intake';
    if (pathname === '/case-tracking' || pathname.startsWith('/case-tracking/')) {
      return 'case-tracking';
    }
    if (!activeView) return null;
    switch (activeView) {
      case 'home':
        return 'home';
      case 'matter':
        return 'matters';
      case 'case-tracking':
        return 'case-tracking';
      case 'documents':
      case 'review':
        return 'documents';
      case 'drafting':
        return 'draft';
      case 'free-arguments':
        return 'arguments';
      default:
        return null;
    }
  }, [pathname, activeView]);

  const workspaceGroups: readonly SidebarNavItem[] = useMemo(
    () => [
      {
        key: 'home',
        label: 'Home',
        href: '/workspaces?tab=home',
        icon: <Home size={16} strokeWidth={1.65} aria-hidden="true" />,
        railIcon: <Home size={18} strokeWidth={1.65} aria-hidden="true" />,
      },
      {
        key: 'matters',
        label: 'Matters',
        href: workspaceHref(activeWorkspaceId, 'matter'),
        icon: <MatterDossierIcon size={16} aria-hidden="true" />,
        railIcon: <MatterDossierIcon size={18} aria-hidden="true" />,
      },
      {
        key: 'case-tracking',
        label: 'Case Tracking',
        href: workspaceHref(activeWorkspaceId, 'case-tracking'),
        icon: <Calendar size={16} strokeWidth={1.65} aria-hidden="true" />,
        railIcon: <Calendar size={18} strokeWidth={1.65} aria-hidden="true" />,
      },
      {
        key: 'documents',
        label: 'Documents',
        href: workspaceHref(activeWorkspaceId, 'documents'),
        icon: <Folder size={16} strokeWidth={1.65} aria-hidden="true" />,
        railIcon: <Folder size={18} strokeWidth={1.65} aria-hidden="true" />,
      },
      {
        key: 'draft',
        label: 'Draft',
        href: workspaceHref(activeWorkspaceId, 'drafting'),
        icon: <FileText size={16} strokeWidth={1.65} aria-hidden="true" />,
        railIcon: <FileText size={18} strokeWidth={1.65} aria-hidden="true" />,
      },
      {
        key: 'intake',
        label: 'Intake',
        href: '/intake',
        icon: <UserPlus size={16} strokeWidth={1.65} aria-hidden="true" />,
        railIcon: <UserPlus size={18} strokeWidth={1.65} aria-hidden="true" />,
      },
    ],
    [activeWorkspaceId],
  );

  const researchGroups: readonly SidebarNavItem[] = useMemo(
    () => [
      {
        key: 'arguments',
        label: 'Arguments',
        href: workspaceHref(activeWorkspaceId, 'free-arguments'),
        icon: <AdvocacyIcon size={16} aria-hidden="true" />,
        railIcon: <AdvocacyIcon size={18} aria-hidden="true" />,
        badge: 'Studio',
      },
      {
        key: 'judgments',
        label: 'Judgments',
        href: '/judgments',
        icon: <BookOpen size={16} strokeWidth={1.65} aria-hidden="true" />,
        railIcon: <BookOpen size={18} strokeWidth={1.65} aria-hidden="true" />,
      },
      {
        key: 'acts',
        label: 'Acts',
        href: '/acts',
        icon: <StatutePillarIcon size={16} aria-hidden="true" />,
        railIcon: <StatutePillarIcon size={18} aria-hidden="true" />,
      },
    ],
    [activeWorkspaceId],
  );

  const searchMatches = useMemo(() => {
    const query = chatSearch.trim().toLowerCase();
    if (!query) return [];
    return workspaces
      .filter((ws) => `${ws.title ?? ''} ${ws.clientName ?? ''}`.toLowerCase().includes(query))
      .slice(0, 6);
  }, [workspaces, chatSearch]);

  const initials = useMemo(() => {
    const first = user?.firstName?.[0] ?? '';
    const last = user?.lastName?.[0] ?? '';
    const email = user?.primaryEmailAddress?.emailAddress?.[0] ?? '';
    return (first + last || email || 'U').toUpperCase();
  }, [user]);

  const displayName =
    user?.fullName || user?.primaryEmailAddress?.emailAddress || 'Signed-in Advocate';

  const showRail = collapsed && !mobileOpen;

  if (showRail) {
    const allItems = [...workspaceGroups, ...researchGroups];
    return (
      <aside
        id="app-sidebar"
        className="relative z-20 hidden h-full w-14 min-w-14 flex-col border-r border-white/60 bg-[#FAF6F2]/58 backdrop-blur-xl lg:flex"
        aria-label="Primary application navigation"
      >
        <div className="flex h-[54px] items-center justify-center">
          <RefirmLogo href="/workspaces?tab=home" ariaLabel="REFIRM home" collapsed />
        </div>
        <nav className="flex flex-1 flex-col items-center gap-1.5 overflow-y-auto py-3">
          <button
            type="button"
            className="mb-1 inline-flex h-9 w-9 items-center justify-center rounded-lg text-[#3A3A3A]/75 transition-colors hover:bg-white/75 hover:text-[#111110]"
            onClick={() => onCollapsedChange(false)}
            aria-label="Expand sidebar"
            title="Expand sidebar"
          >
            <Menu size={18} aria-hidden="true" />
          </button>

          {allItems.map((item) => {
            const active = activeKey === item.key;
            return (
              <Link
                key={item.key}
                href={item.href}
                className={cn(
                  'inline-flex h-9 w-9 items-center justify-center rounded-xl transition-colors hover:bg-white/70 hover:text-[#111110]',
                  active ? 'bg-[#FBE4D6]/85 text-[#A83814]' : 'text-[#3A3A3A]/75',
                )}
                aria-label={item.label}
                aria-current={active ? 'page' : undefined}
                title={item.label}
              >
                {item.railIcon}
              </Link>
            );
          })}

          <div className="flex-1" />

          <button
            type="button"
            className="inline-flex h-9 w-9 items-center justify-center rounded-full bg-[#111110] text-white shadow-xs transition-colors hover:bg-[#232323]"
            onClick={triggerNewChat}
            aria-label="New chat"
            title="New chat"
          >
            <Plus size={16} aria-hidden="true" />
          </button>

          {isSignedIn && (
            <button
              type="button"
              className="mt-1 inline-flex h-9 w-9 items-center justify-center rounded-full border border-white/80 bg-white/75 text-[#111110] shadow-xs backdrop-blur-md transition-colors hover:bg-white"
              onClick={() => openNewMatterDialog(null)}
              aria-label="New matter"
              title="New matter"
            >
              <FolderPlus size={16} aria-hidden="true" />
            </button>
          )}
        </nav>
      </aside>
    );
  }

  const renderGroup = (title: string, items: readonly SidebarNavItem[]) => (
    <div>
      <div className="mb-1.5 px-2.5 text-[10.5px] font-semibold tracking-[0.09em] text-[#3A3A3A]/55 uppercase">
        {title}
      </div>
      <div className="flex flex-col gap-0.5">
        {items.map((item) => {
          const active = activeKey === item.key;
          const showCreateMatter = item.key === 'matters' && isSignedIn;
          return (
            <div
              key={item.key}
              className={cn(
                'group flex items-center gap-1 rounded-xl transition-colors',
                active
                  ? 'bg-[#FBE4D6]/85 text-[#A83814]'
                  : 'text-[#3A3A3A] hover:bg-white/55 hover:text-[#111110]',
              )}
            >
              <Link
                href={item.href}
                onClick={onCloseMobile}
                aria-current={active ? 'page' : undefined}
                className={cn(
                  'flex min-w-0 flex-1 items-center justify-between px-2.5 py-1.5 text-[13px] font-medium transition-colors [@media(min-height:820px)]:py-2 [@media(min-height:820px)]:text-[13.5px]',
                  active && 'font-semibold text-[#A83814]',
                )}
              >
                <span className="flex min-w-0 items-center gap-2.5">
                  <span className={active ? 'text-[#A83814]' : 'text-[#3A3A3A]/65'}>
                    {item.icon}
                  </span>
                  <span className="truncate">{item.label}</span>
                </span>
                {item.badge && (
                  <span className="rounded-full bg-[#FBE4D6]/90 px-2 py-0.5 text-[10.5px] font-semibold text-[#A83814]">
                    {item.badge}
                  </span>
                )}
              </Link>
              {showCreateMatter && (
                <button
                  type="button"
                  onClick={() => {
                    openNewMatterDialog(null);
                    onCloseMobile();
                  }}
                  aria-label="New matter"
                  title="New matter"
                  className="mr-1.5 inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-md text-[#3A3A3A]/55 transition-colors hover:bg-[#FDE6D8] hover:text-[#C84B1E]"
                >
                  <Plus size={14} aria-hidden="true" />
                </button>
              )}
            </div>
          );
        })}
      </div>
    </div>
  );

  return (
    <aside
      id="app-sidebar"
      className={cn(
        'fixed inset-y-0 left-0 z-[100] flex h-dvh w-[min(288px,86vw)] flex-col border-r border-white/60 bg-[#FAF6F2]/58 px-4 pt-4 pb-4 shadow-xl backdrop-blur-xl transition-transform duration-200 lg:static lg:z-20 lg:h-full lg:w-[228px] lg:min-w-[228px] lg:translate-x-0 lg:px-4 lg:shadow-none xl:w-[248px] xl:min-w-[248px] xl:px-5 [@media(min-height:820px)]:pt-6 [@media(min-height:820px)]:pb-6',
        mobileOpen ? 'translate-x-0' : '-translate-x-full',
      )}
      aria-label="Primary application navigation"
    >
      {/* Top brand bar */}
      <div className="mb-3.5 flex shrink-0 items-center justify-between px-1 [@media(min-height:820px)]:mb-7">
        <RefirmLogo href="/workspaces?tab=home" ariaLabel="REFIRM home" onClick={onCloseMobile} />
        <div className="flex items-center gap-1">
          <button
            type="button"
            className="hidden h-7 w-7 items-center justify-center rounded-md text-[#3A3A3A]/65 transition-colors hover:bg-white/70 hover:text-[#111110] lg:inline-flex"
            onClick={() => onCollapsedChange(true)}
            aria-label="Collapse sidebar"
            title="Collapse sidebar"
          >
            <ChevronLeft size={16} aria-hidden="true" />
          </button>
          <button
            type="button"
            className="inline-flex h-8 w-8 items-center justify-center rounded-md text-[#3A3A3A] hover:bg-white/70 lg:hidden"
            onClick={onCloseMobile}
            aria-label="Close navigation menu"
            title="Close menu"
          >
            <X size={18} aria-hidden="true" />
          </button>
        </div>
      </div>

      {/* Navigation + Quick Search */}
      <div className="flex min-h-0 flex-1 flex-col overflow-y-auto">
        <nav
          className="space-y-3 [@media(min-height:820px)]:space-y-6"
          aria-label="Workspace and research sections"
        >
          {renderGroup('Workspace', workspaceGroups)}
          {renderGroup('Research & Studio', researchGroups)}
        </nav>

        {/* Global Quick Search pill (Cmd/Ctrl+K) */}
        <div className="mt-3 [@media(min-height:820px)]:mt-6">
          <div className="relative flex items-center">
            <Search
              size={14}
              className="pointer-events-none absolute top-1/2 left-3.5 z-10 -translate-y-1/2 text-[#3A3A3A]/70"
              aria-hidden="true"
            />
            <input
              ref={searchInputRef}
              type="search"
              className="h-9 w-full rounded-full border border-white/75 bg-white/55 pr-11 pl-9 text-xs text-[#111110] shadow-[0_2px_10px_rgba(17,17,16,0.03)] backdrop-blur-md transition-colors placeholder:text-[#3A3A3A]/60 focus:border-white/95 focus:bg-white/85 focus:shadow-[0_2px_10px_rgba(17,17,16,0.03)] focus:outline-none focus-visible:shadow-[0_2px_10px_rgba(17,17,16,0.03)]"
              placeholder="Search anything..."
              aria-label="Search chats and matters"
              value={chatSearch}
              maxLength={100}
              onChange={(event) => setChatSearch(event.target.value)}
            />
            {!chatSearch && (
              <kbd className="pointer-events-none absolute top-1/2 right-3 z-10 -translate-y-1/2 font-sans text-[11px] font-medium text-[#3A3A3A]/55">
                ⌘K
              </kbd>
            )}
          </div>

          {chatSearch.trim().length > 0 && (
            <div className="mt-2 rounded-2xl border border-white/80 bg-white/82 p-2 shadow-lg backdrop-blur-xl">
              {searchMatches.length > 0 ? (
                <ul className="flex list-none flex-col gap-0.5">
                  {searchMatches.map((ws) => (
                    <li key={ws.workspaceId}>
                      <button
                        type="button"
                        onClick={() => {
                          router.push(
                            workspaceHref(
                              ws.workspaceId,
                              ws.mode === 'CASE_PROJECT' ? 'matter' : 'chat',
                            ),
                          );
                          setChatSearch('');
                          onCloseMobile();
                        }}
                        className="flex w-full items-center justify-between gap-2 rounded-xl px-2.5 py-1.5 text-left text-xs transition-colors hover:bg-[#FDE6D8]/60"
                      >
                        <span className="truncate font-medium text-[#111110]">
                          {ws.title || 'Untitled Matter'}
                        </span>
                        {ws.updatedAt && (
                          <span className="shrink-0 text-[10px] text-[#3A3A3A]/55">
                            {formatDateShort(ws.updatedAt)}
                          </span>
                        )}
                      </button>
                    </li>
                  ))}
                </ul>
              ) : (
                <p className="px-2 py-2 text-center text-xs text-[#3A3A3A]/70">
                  No matching chats or matters
                </p>
              )}
            </div>
          )}
        </div>
      </div>

      {/* Bottom Utility Stack floating cleanly over luminous bottom-left peach-orange glow */}
      <div className="mt-auto flex shrink-0 flex-col gap-2.5 pt-2.5 [@media(min-height:820px)]:gap-4 [@media(min-height:820px)]:pt-4">
        <UnlockProCard compact onUpgrade={() => setUpgradeOpen(true)} />

        <div ref={profileWrapRef} className="relative">
          {profileMenuOpen && (
            <div
              role="menu"
              className="absolute bottom-[calc(100%+8px)] left-0 z-[120] w-full overflow-hidden rounded-xl border border-white/90 bg-white/95 p-1.5 shadow-xl backdrop-blur-xl"
            >
              <Link
                href="/"
                role="menuitem"
                onClick={() => {
                  setProfileMenuOpen(false);
                  onCloseMobile();
                }}
                className="flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-xs font-medium text-[#111110] transition-colors hover:bg-[#FAF6F2]"
              >
                <Home size={14} className="text-[#3A3A3A]" aria-hidden="true" />
                <span>Back to Home</span>
              </Link>
              {isSignedIn ? (
                <>
                  <button
                    type="button"
                    role="menuitem"
                    onClick={() => {
                      setProfileMenuOpen(false);
                      openUserProfile();
                    }}
                    className="flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-left text-xs font-medium text-[#111110] transition-colors hover:bg-[#FAF6F2]"
                  >
                    <Settings size={14} className="text-[#3A3A3A]" aria-hidden="true" />
                    <span>Manage Account</span>
                  </button>
                  <div className="my-1 border-t border-[#E7E7E4]" />
                  <button
                    type="button"
                    role="menuitem"
                    onClick={() => {
                      setProfileMenuOpen(false);
                      void signOut({ redirectUrl: '/' });
                    }}
                    className="flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-left text-xs font-semibold text-[#C84B1E] transition-colors hover:bg-[#FDE6D8]/70"
                  >
                    <LogOut size={14} aria-hidden="true" />
                    <span>Sign Out</span>
                  </button>
                </>
              ) : (
                <Link
                  href="/sign-in"
                  role="menuitem"
                  onClick={() => {
                    setProfileMenuOpen(false);
                    onCloseMobile();
                  }}
                  className="flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-xs font-semibold text-[#C84B1E] transition-colors hover:bg-[#FDE6D8]/70"
                >
                  <span>Sign In</span>
                </Link>
              )}
            </div>
          )}

          {/* Profile row floats seamlessly directly over the glowing sidebar footer */}
          <button
            type="button"
            aria-expanded={profileMenuOpen}
            onClick={() => setProfileMenuOpen((open) => !open)}
            className="flex w-full items-center justify-between gap-2 rounded-xl border border-transparent bg-transparent px-2 py-1.5 text-left transition-colors hover:bg-white/30"
          >
            <span className="flex min-w-0 items-center gap-2.5">
              {isSignedIn && user?.imageUrl ? (
                // eslint-disable-next-line @next/next/no-img-element
                <img
                  src={user.imageUrl}
                  alt={displayName}
                  className="h-8 w-8 shrink-0 rounded-full object-cover"
                />
              ) : (
                <span className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-[#2B2725] text-xs font-semibold text-white">
                  {isSignedIn ? initials : 'R'}
                </span>
              )}
              <span className="min-w-0">
                <span className="block truncate text-xs font-semibold text-[#111110]">
                  {isSignedIn ? displayName : 'Guest Advocate'}
                </span>
                <span className="block text-[11px] text-[#3A3A3A]/80">
                  {isSignedIn ? 'Advocate' : 'Sign in to sync'}
                </span>
              </span>
            </span>
            <ChevronRight size={14} className="shrink-0 text-[#3A3A3A]/65" aria-hidden="true" />
          </button>
        </div>
      </div>
    </aside>
  );
}
