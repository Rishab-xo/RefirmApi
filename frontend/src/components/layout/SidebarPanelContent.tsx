'use client';

import { useClerk, useUser } from '@clerk/nextjs';
import { ChevronUp, FolderPlus, Home, LogOut, Search, Settings, SquarePen } from 'lucide-react';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import { useEffect, useMemo, useRef, useState, type ReactNode, type RefObject } from 'react';
import { RefirmLogo } from '@/components/ui/RefirmLogo';
import { cn } from '@/lib/cn';
import type { WorkspaceSummaryItem } from '@/lib/workspaces/types';
import { formatDateShort, workspaceHref } from '@/lib/workspaces/view';
import { useWorkspaceShell } from './WorkspaceShellContext';

/** One primary navigation destination, shared by the icon rail and the expanded panel. */
export interface SidebarNavItem {
  key: string;
  label: string;
  href: string;
  icon: ReactNode;
  railIcon: ReactNode;
  badge?: string;
}

const RECENTS_LIMIT = 8;

/** Where a chat or matter opens: matters land on their dashboard, chats on the conversation. */
function recentHref(ws: WorkspaceSummaryItem): string {
  return workspaceHref(ws.workspaceId, ws.mode === 'CASE_PROJECT' ? 'matter' : 'chat');
}

function recentTitle(ws: WorkspaceSummaryItem): string {
  return ws.title || ws.linkedMatterTitle || 'Untitled chat';
}

/** Newest first; items without an update time sink to the end. */
function byMostRecent(a: WorkspaceSummaryItem, b: WorkspaceSummaryItem): number {
  const at = a.updatedAt ? Date.parse(a.updatedAt) : 0;
  const bt = b.updatedAt ? Date.parse(b.updatedAt) : 0;
  return (Number.isNaN(bt) ? 0 : bt) - (Number.isNaN(at) ? 0 : at);
}

interface SidebarPanelContentProps {
  items: readonly SidebarNavItem[];
  activeKey: string | null;
  /** Button(s) shown beside the logo: pin, collapse or close, depending on where the panel lives. */
  headerAction: ReactNode;
  /** Called after any navigation so the host can close a hover or mobile panel. */
  onNavigate: () => void;
  searchInputRef?: RefObject<HTMLInputElement | null>;
}

/**
 * The expanded sidebar body: new chat, primary navigation, quick search, recent chats and
 * matters, and the account menu. Rendered by the pinned sidebar, the hover panel over the
 * rail, and the mobile drawer, so all three always show the same content.
 */
export function SidebarPanelContent({
  items,
  activeKey,
  headerAction,
  onNavigate,
  searchInputRef,
}: SidebarPanelContentProps) {
  const router = useRouter();
  const { workspaces, isSignedIn, activeWorkspaceId, openNewMatterDialog, triggerNewChat } =
    useWorkspaceShell();

  const [query, setQuery] = useState('');

  const searchMatches = useMemo(() => {
    const needle = query.trim().toLowerCase();
    if (!needle) return [];
    return workspaces
      .filter((ws) => `${ws.title ?? ''} ${ws.clientName ?? ''}`.toLowerCase().includes(needle))
      .slice(0, 6);
  }, [workspaces, query]);

  const recents = useMemo(
    () => [...workspaces].sort(byMostRecent).slice(0, RECENTS_LIMIT),
    [workspaces],
  );

  return (
    <div className="flex h-full min-h-0 flex-col">
      {/* Brand row */}
      <div className="flex h-[54px] shrink-0 items-center justify-between px-3">
        <RefirmLogo href="/workspaces?tab=home" ariaLabel="REFIRM home" onClick={onNavigate} />
        <div className="flex items-center gap-1">{headerAction}</div>
      </div>

      {/* New chat / new matter */}
      <div className="flex shrink-0 items-center gap-1.5 px-3 pb-2">
        <button
          type="button"
          onClick={() => {
            triggerNewChat();
            onNavigate();
          }}
          className="inline-flex h-9 min-w-0 flex-1 items-center gap-2 rounded-xl px-2.5 text-sm font-medium text-[#111110] transition-colors hover:bg-white/70"
        >
          <SquarePen size={16} strokeWidth={1.75} className="shrink-0" aria-hidden="true" />
          <span className="truncate">New chat</span>
        </button>
        {isSignedIn && (
          <button
            type="button"
            onClick={() => {
              openNewMatterDialog(null);
              onNavigate();
            }}
            aria-label="New matter"
            title="New matter"
            className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-xl text-[#3A3A3A]/75 transition-colors hover:bg-white/70 hover:text-[#111110]"
          >
            <FolderPlus size={16} strokeWidth={1.75} aria-hidden="true" />
          </button>
        )}
      </div>

      <div className="flex min-h-0 flex-1 flex-col overflow-y-auto px-3 pb-2">
        {/* Primary navigation */}
        <nav className="flex flex-col gap-0.5" aria-label="Workspace and research sections">
          {items.map((item) => {
            const active = activeKey === item.key;
            return (
              <Link
                key={item.key}
                href={item.href}
                onClick={onNavigate}
                aria-current={active ? 'page' : undefined}
                className={cn(
                  'flex items-center justify-between gap-2 rounded-xl px-2.5 py-[7px] text-sm transition-colors',
                  active
                    ? 'bg-[#FBE4D6]/85 font-semibold text-[#A83814]'
                    : 'font-medium text-[#3A3A3A] hover:bg-white/60 hover:text-[#111110]',
                )}
              >
                <span className="flex min-w-0 items-center gap-2.5">
                  <span className={active ? 'text-[#A83814]' : 'text-[#3A3A3A]/65'}>
                    {item.icon}
                  </span>
                  <span className="truncate">{item.label}</span>
                </span>
                {item.badge && (
                  <span className="rounded-full bg-[#FBE4D6]/90 px-2 py-0.5 text-xs font-semibold text-[#A83814]">
                    {item.badge}
                  </span>
                )}
              </Link>
            );
          })}
        </nav>

        {/* Quick search (Cmd/Ctrl+K) */}
        <div className="relative mt-3 flex items-center">
          <Search
            size={14}
            className="pointer-events-none absolute top-1/2 left-3 z-10 -translate-y-1/2 text-[#3A3A3A]/65"
            aria-hidden="true"
          />
          <input
            ref={searchInputRef}
            type="search"
            className="h-9 w-full rounded-xl border border-white/75 bg-white/55 pr-10 pl-8 text-sm text-[#111110] transition-colors placeholder:text-[#3A3A3A]/55 focus:border-white/95 focus:bg-white/85 focus:outline-none"
            placeholder="Search…"
            aria-label="Search chats and matters"
            value={query}
            maxLength={100}
            onChange={(event) => setQuery(event.target.value)}
          />
          {!query && (
            <kbd className="pointer-events-none absolute top-1/2 right-3 z-10 -translate-y-1/2 font-sans text-xs font-medium text-[#3A3A3A]/50">
              ⌘K
            </kbd>
          )}
        </div>

        {query.trim().length > 0 && (
          <div className="mt-2 rounded-xl border border-white/80 bg-white/85 p-1.5 shadow-lg backdrop-blur-xl">
            {searchMatches.length > 0 ? (
              <ul className="flex list-none flex-col gap-0.5">
                {searchMatches.map((ws) => (
                  <li key={ws.workspaceId}>
                    <button
                      type="button"
                      onClick={() => {
                        router.push(recentHref(ws));
                        setQuery('');
                        onNavigate();
                      }}
                      className="flex w-full items-center justify-between gap-2 rounded-lg px-2.5 py-1.5 text-left text-sm transition-colors hover:bg-[#FDE6D8]/60"
                    >
                      <span className="truncate font-medium text-[#111110]">
                        {ws.title || 'Untitled Matter'}
                      </span>
                      {ws.updatedAt && (
                        <span className="shrink-0 text-xs text-[#3A3A3A]/55">
                          {formatDateShort(ws.updatedAt)}
                        </span>
                      )}
                    </button>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="px-2 py-2 text-center text-sm text-[#3A3A3A]/70">
                No matching chats or matters
              </p>
            )}
          </div>
        )}

        {/* Recent chats and matters */}
        {isSignedIn && recents.length > 0 && (
          <section className="mt-5" aria-labelledby="sidebar-recents-heading">
            <h2
              id="sidebar-recents-heading"
              className="mb-1 px-2.5 font-sans text-xs font-semibold tracking-[0.06em] text-[#3A3A3A]/50 uppercase"
            >
              Recents
            </h2>
            <ul className="flex list-none flex-col gap-0.5">
              {recents.map((ws) => {
                const active = ws.workspaceId === activeWorkspaceId;
                return (
                  <li key={ws.workspaceId}>
                    <Link
                      href={recentHref(ws)}
                      onClick={onNavigate}
                      aria-current={active ? 'page' : undefined}
                      title={recentTitle(ws)}
                      className={cn(
                        'block truncate rounded-xl px-2.5 py-1.5 text-sm transition-colors',
                        active
                          ? 'bg-white/75 font-medium text-[#111110]'
                          : 'text-[#3A3A3A] hover:bg-white/60 hover:text-[#111110]',
                      )}
                    >
                      {recentTitle(ws)}
                    </Link>
                  </li>
                );
              })}
            </ul>
          </section>
        )}
      </div>

      <SidebarAccountMenu onNavigate={onNavigate} />
    </div>
  );
}

/** Account row pinned to the bottom of the panel, with its pop-up menu. */
function SidebarAccountMenu({ onNavigate }: { onNavigate: () => void }) {
  const { user } = useUser();
  const { openUserProfile, signOut } = useClerk();
  const { isSignedIn } = useWorkspaceShell();
  const [open, setOpen] = useState(false);
  const wrapRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const onPointerDown = (event: PointerEvent) => {
      if (!wrapRef.current?.contains(event.target as Node)) setOpen(false);
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setOpen(false);
    };
    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [open]);

  const initials = useMemo(() => {
    const first = user?.firstName?.[0] ?? '';
    const last = user?.lastName?.[0] ?? '';
    const email = user?.primaryEmailAddress?.emailAddress?.[0] ?? '';
    return (first + last || email || 'U').toUpperCase();
  }, [user]);

  const displayName =
    user?.fullName || user?.primaryEmailAddress?.emailAddress || 'Signed-in Advocate';

  const menuItemClass =
    'flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-left text-sm font-medium text-[#111110] transition-colors hover:bg-[#FAF6F2]';

  return (
    <div ref={wrapRef} className="relative shrink-0 border-t border-white/70 px-3 py-2.5">
      {open && (
        <div
          role="menu"
          className="absolute bottom-[calc(100%+4px)] left-3 right-3 z-[120] overflow-hidden rounded-xl border border-white/90 bg-white/95 p-1.5 shadow-xl backdrop-blur-xl"
        >
          <Link
            href="/"
            role="menuitem"
            onClick={() => {
              setOpen(false);
              onNavigate();
            }}
            className={menuItemClass}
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
                  setOpen(false);
                  openUserProfile();
                }}
                className={menuItemClass}
              >
                <Settings size={14} className="text-[#3A3A3A]" aria-hidden="true" />
                <span>Manage Account</span>
              </button>
              <div className="my-1 border-t border-[#E7E7E4]" />
              <button
                type="button"
                role="menuitem"
                onClick={() => {
                  setOpen(false);
                  void signOut({ redirectUrl: '/' });
                }}
                className={cn(menuItemClass, 'font-semibold text-[#C84B1E] hover:bg-[#FDE6D8]/70')}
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
                setOpen(false);
                onNavigate();
              }}
              className={cn(menuItemClass, 'font-semibold text-[#C84B1E] hover:bg-[#FDE6D8]/70')}
            >
              <span>Sign In</span>
            </Link>
          )}
        </div>
      )}

      <button
        type="button"
        aria-expanded={open}
        aria-haspopup="menu"
        onClick={() => setOpen((value) => !value)}
        className="flex w-full items-center justify-between gap-2 rounded-xl px-1.5 py-1.5 text-left transition-colors hover:bg-white/50"
      >
        <span className="flex min-w-0 items-center gap-2.5">
          {isSignedIn && user?.imageUrl ? (
            // eslint-disable-next-line @next/next/no-img-element
            <img
              src={user.imageUrl}
              alt=""
              className="h-8 w-8 shrink-0 rounded-full object-cover"
            />
          ) : (
            <span className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-[#2B2725] text-xs font-semibold text-white">
              {isSignedIn ? initials : 'R'}
            </span>
          )}
          <span className="min-w-0">
            <span className="block truncate text-sm font-semibold text-[#111110]">
              {isSignedIn ? displayName : 'Guest Advocate'}
            </span>
            <span className="block text-xs text-[#3A3A3A]/70">
              {isSignedIn ? 'Advocate' : 'Sign in to sync'}
            </span>
          </span>
        </span>
        <ChevronUp size={14} className="shrink-0 text-[#3A3A3A]/60" aria-hidden="true" />
      </button>
    </div>
  );
}
