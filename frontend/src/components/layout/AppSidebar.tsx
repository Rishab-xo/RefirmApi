'use client';

import {
  AlertCircle,
  BookOpen,
  Briefcase,
  Calendar,
  ChevronLeft,
  ClipboardList,
  FileText,
  FolderPlus,
  Gavel,
  Menu,
  Plus,
  RotateCcw,
  Scale,
  ScrollText,
  Search,
  Trash2,
  X,
} from 'lucide-react';
import Link from 'next/link';
import { usePathname, useRouter, useSearchParams } from 'next/navigation';
import { useMemo, useState, type ReactNode } from 'react';
import { Button } from '@/components/ui/Button';
import { RefirmLogo } from '@/components/ui/RefirmLogo';
import { useToast } from '@/components/ui/Toast';
import { useApiClient } from '@/lib/api';
import { cn } from '@/lib/cn';
import { deleteWorkspace } from '@/lib/workspaces/api';
import { formatDateShort, parseWorkspaceView, workspaceHref } from '@/lib/workspaces/view';
import { useWorkspaceShell } from './WorkspaceShellContext';

type SidebarKey =
  | 'matters'
  | 'case-tracking'
  | 'documents'
  | 'templates'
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
  const client = useApiClient();
  const showToast = useToast();
  const {
    workspaces,
    workspacesLoading,
    workspacesError,
    reloadWorkspaces,
    isSignedIn,
    activeWorkspaceId,
    openNewMatterDialog,
    confirmDeleteWorkspace,
    notifyDeleted,
    triggerNewChat,
  } = useWorkspaceShell();

  const [chatSearch, setChatSearch] = useState('');

  const activeView = pathname.startsWith('/workspace')
    ? parseWorkspaceView(searchParams.get('tab'))
    : null;

  const activeKey: SidebarKey | null = useMemo(() => {
    if (pathname === '/judgments' || pathname.startsWith('/judgments/')) return 'judgments';
    if (pathname === '/acts' || pathname.startsWith('/acts/')) return 'acts';
    if (pathname === '/intake' || pathname.startsWith('/intake/')) return 'intake';
    if (!activeView) return null;
    switch (activeView) {
      case 'matter':
        return 'matters';
      case 'case-tracking':
        return 'case-tracking';
      case 'documents':
      case 'review':
        return 'documents';
      case 'drafting':
        return 'templates';
      case 'free-arguments':
        return 'arguments';
      default:
        return null;
    }
  }, [pathname, activeView]);

  const workspaceGroups: readonly SidebarNavItem[] = useMemo(
    () => [
      {
        key: 'matters',
        label: 'Matters',
        href: workspaceHref(activeWorkspaceId, 'matter'),
        icon: <Briefcase size={16} aria-hidden="true" />,
        railIcon: <Briefcase size={18} aria-hidden="true" />,
      },
      {
        key: 'case-tracking',
        label: 'Case Tracking',
        href: workspaceHref(activeWorkspaceId, 'case-tracking'),
        icon: <Calendar size={16} aria-hidden="true" />,
        railIcon: <Calendar size={18} aria-hidden="true" />,
      },
      {
        key: 'documents',
        label: 'Documents',
        href: workspaceHref(activeWorkspaceId, 'documents'),
        icon: <FileText size={16} aria-hidden="true" />,
        railIcon: <FileText size={18} aria-hidden="true" />,
      },
      {
        key: 'templates',
        label: 'Templates',
        href: workspaceHref(activeWorkspaceId, 'drafting'),
        icon: <Scale size={16} aria-hidden="true" />,
        railIcon: <Scale size={18} aria-hidden="true" />,
      },
      {
        key: 'intake',
        label: 'Intake',
        href: '/intake',
        icon: <ClipboardList size={16} aria-hidden="true" />,
        railIcon: <ClipboardList size={18} aria-hidden="true" />,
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
        icon: <Gavel size={16} aria-hidden="true" />,
        railIcon: <Gavel size={18} aria-hidden="true" />,
        badge: 'STUDIO',
      },
      {
        key: 'judgments',
        label: 'Judgments',
        href: '/judgments',
        icon: <BookOpen size={16} aria-hidden="true" />,
        railIcon: <BookOpen size={18} aria-hidden="true" />,
      },
      {
        key: 'acts',
        label: 'Acts',
        href: '/acts',
        icon: <ScrollText size={16} aria-hidden="true" />,
        railIcon: <ScrollText size={18} aria-hidden="true" />,
      },
    ],
    [activeWorkspaceId],
  );

  const filteredChats = useMemo(() => {
    const query = chatSearch.trim().toLowerCase();
    if (!query) return workspaces;
    return workspaces.filter((ws) =>
      `${ws.title ?? ''} ${ws.clientName ?? ''}`.toLowerCase().includes(query),
    );
  }, [workspaces, chatSearch]);

  const showRail = collapsed && !mobileOpen;

  if (showRail) {
    const allItems = [...workspaceGroups, ...researchGroups];
    return (
      <aside
        id="app-sidebar"
        className="hidden h-full w-14 min-w-14 flex-col border-r border-[#E7E7E4] bg-white sm:flex"
        aria-label="Primary application navigation"
      >
        <div className="flex h-[58px] items-center justify-center border-b border-[#E7E7E4]">
          <RefirmLogo href="/" ariaLabel="REFIRM home" collapsed />
        </div>
        <nav className="flex flex-1 flex-col items-center gap-1.5 overflow-y-auto py-3">
          <button
            type="button"
            className="mb-1 inline-flex h-9 w-9 items-center justify-center rounded-md text-[#3A3A3A]/75 transition-colors hover:bg-[#F3F2EF] hover:text-[#111110]"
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
                  'inline-flex h-9 w-9 items-center justify-center rounded-md text-[#3A3A3A]/75 transition-colors hover:bg-[#F3F2EF] hover:text-[#111110]',
                  active && 'border border-[#E7E7E4] bg-[#F3F2EF] text-[#963417]',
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
            className="inline-flex h-9 w-9 items-center justify-center rounded-full bg-[#111110] text-white transition-colors hover:bg-[#232323]"
            onClick={triggerNewChat}
            aria-label="New chat"
            title="New chat"
          >
            <Plus size={16} aria-hidden="true" />
          </button>

          {isSignedIn && (
            <button
              type="button"
              className="mt-1 inline-flex h-9 w-9 items-center justify-center rounded-full border border-[#E7E7E4] bg-white text-[#111110] transition-colors hover:bg-[#F3F2EF]"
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
    <div className="mb-4">
      <div className="mb-1.5 px-2.5 text-[11px] font-semibold tracking-[0.08em] text-[#3A3A3A]/60 uppercase">
        {title}
      </div>
      <div className="flex flex-col gap-0.5">
        {items.map((item) => {
          const active = activeKey === item.key;
          return (
            <Link
              key={item.key}
              href={item.href}
              onClick={onCloseMobile}
              aria-current={active ? 'page' : undefined}
              className={cn(
                'flex items-center justify-between rounded-md border border-transparent px-2.5 py-2 text-sm font-medium text-[#3A3A3A] transition-colors hover:bg-[#F3F2EF] hover:text-[#111110]',
                active && 'border-[#E7E7E4] bg-[#F3F2EF] font-semibold text-[#111110]',
              )}
            >
              <span className="flex items-center gap-2.5">
                <span className={active ? 'text-[#963417]' : 'text-[#3A3A3A]/75'}>{item.icon}</span>
                <span>{item.label}</span>
              </span>
              {item.badge && (
                <span className="rounded-full bg-[#963417]/10 px-2 py-0.5 text-[10px] font-semibold tracking-wider text-[#963417] uppercase">
                  {item.badge}
                </span>
              )}
            </Link>
          );
        })}
      </div>
    </div>
  );

  return (
    <aside
      id="app-sidebar"
      className={cn(
        'fixed inset-y-0 left-0 z-[100] flex h-dvh w-[min(296px,86vw)] flex-col border-r border-[#E7E7E4] bg-white shadow-xl transition-transform duration-200 sm:static sm:z-auto sm:h-full sm:w-[264px] sm:min-w-[264px] sm:translate-x-0 sm:shadow-none',
        mobileOpen ? 'translate-x-0' : '-translate-x-full',
      )}
      aria-label="Primary application navigation"
    >
      {/* Top brand bar matching 58px AppTopbar height */}
      <div className="flex h-[58px] shrink-0 items-center justify-between border-b border-[#E7E7E4] px-4">
        <RefirmLogo href="/" ariaLabel="REFIRM home" onClick={onCloseMobile} />
        <div className="flex items-center gap-1">
          <button
            type="button"
            className="hidden h-7 w-7 items-center justify-center rounded-sm text-[#3A3A3A]/70 transition-colors hover:bg-[#F3F2EF] hover:text-[#111110] sm:inline-flex"
            onClick={() => onCollapsedChange(true)}
            aria-label="Collapse sidebar"
            title="Collapse sidebar"
          >
            <ChevronLeft size={16} aria-hidden="true" />
          </button>
          <button
            type="button"
            className="inline-flex h-8 w-8 items-center justify-center rounded-md text-[#3A3A3A] hover:bg-[#F3F2EF] sm:hidden"
            onClick={onCloseMobile}
            aria-label="Close navigation menu"
            title="Close menu"
          >
            <X size={18} aria-hidden="true" />
          </button>
        </div>
      </div>

      {/* Scrollable sidebar body */}
      <div className="flex min-h-0 flex-1 flex-col overflow-y-auto px-3 py-4">
        <nav aria-label="Workspace and research sections">
          {renderGroup('Workspace', workspaceGroups)}
          {renderGroup('Research & Studio', researchGroups)}
        </nav>

        {/* Chats search + New Chat action */}
        <div className="mt-1 border-t border-[#E7E7E4] pt-4">
          <div className="mb-2.5 flex items-center gap-2">
            <div className="relative flex flex-1 items-center">
              <Search
                size={14}
                className="pointer-events-none absolute top-1/2 left-3 -translate-y-1/2 text-[#3A3A3A]/55"
                aria-hidden="true"
              />
              <input
                type="search"
                className="h-9 w-full rounded-full border border-[#E7E7E4] bg-[#F3F2EF] pr-3 pl-8 text-xs text-[#111110] transition-colors placeholder:text-[#3A3A3A]/55 focus:border-[#963417] focus:bg-white focus:outline-none"
                placeholder="Search chats..."
                aria-label="Search chats"
                value={chatSearch}
                maxLength={100}
                onChange={(event) => setChatSearch(event.target.value)}
              />
            </div>
            <button
              type="button"
              onClick={() => {
                triggerNewChat();
                onCloseMobile();
              }}
              aria-label="New chat"
              title="New chat"
              className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-[#111110] text-white transition-colors hover:bg-[#232323]"
            >
              <Plus size={16} aria-hidden="true" />
            </button>
          </div>

          <div className="mb-2 flex items-center justify-between px-1.5">
            <span className="text-[11px] font-semibold tracking-[0.08em] text-[#3A3A3A]/60 uppercase">
              Recent Chats
            </span>
            {isSignedIn && (
              <button
                type="button"
                onClick={() => {
                  openNewMatterDialog(null);
                  onCloseMobile();
                }}
                className="inline-flex items-center gap-1 text-xs font-medium text-[#963417] transition-colors hover:text-[#7A2810]"
              >
                <FolderPlus size={12} aria-hidden="true" />
                <span>New matter</span>
              </button>
            )}
          </div>

          {!isSignedIn ? (
            <div className="rounded-md border border-[#E7E7E4] bg-[#F3F2EF] p-3 text-xs text-[#3A3A3A]">
              <p className="mb-2 leading-relaxed">
                Sign in to save matters, review PDFs, and access your recent chats.
              </p>
              <Link
                href="/sign-in"
                onClick={onCloseMobile}
                className="inline-flex font-semibold text-[#963417] hover:underline"
              >
                Sign In →
              </Link>
            </div>
          ) : workspacesLoading && workspaces.length === 0 ? (
            <div className="px-2 py-4 text-center text-xs text-[#3A3A3A]/65" role="status">
              Loading recent chats…
            </div>
          ) : workspacesError && workspaces.length === 0 ? (
            <div
              className="flex flex-col gap-2 rounded-md border border-[#963417]/25 bg-[#963417]/8 p-3 text-xs text-[#963417]"
              role="alert"
            >
              <div className="flex items-center gap-2 font-medium">
                <AlertCircle size={14} aria-hidden="true" />
                <span>Couldn&apos;t load recent chats</span>
              </div>
              <Button
                variant="secondary"
                size="sm"
                className="self-start"
                onClick={reloadWorkspaces}
              >
                <RotateCcw size={12} aria-hidden="true" />
                <span>Retry</span>
              </Button>
            </div>
          ) : filteredChats.length > 0 ? (
            <ul className="flex list-none flex-col gap-1">
              {filteredChats.map((ws) => {
                const isActive =
                  ws.workspaceId === activeWorkspaceId &&
                  (activeView === 'chat' || activeView === 'matter');
                const title = ws.title || 'Untitled Matter';
                const subtitle = [ws.clientName, formatDateShort(ws.updatedAt)]
                  .filter(Boolean)
                  .join(' · ');
                const targetHref = workspaceHref(
                  ws.workspaceId,
                  ws.mode === 'CASE_PROJECT' ? 'matter' : 'chat',
                );

                return (
                  <li
                    key={ws.workspaceId}
                    className={cn(
                      'group flex items-center justify-between gap-2 rounded-md border border-transparent px-2.5 py-2 transition-colors hover:bg-[#F3F2EF]',
                      isActive && 'border-[#963417]/25 bg-[#963417]/8',
                    )}
                  >
                    <button
                      type="button"
                      className="min-w-0 flex-1 text-left"
                      aria-current={isActive ? 'page' : undefined}
                      onClick={() => {
                        router.push(targetHref);
                        onCloseMobile();
                      }}
                    >
                      <div className="flex min-w-0 items-center gap-1.5">
                        <span
                          className="truncate text-sm font-semibold text-[#111110]"
                          title={title}
                        >
                          {title}
                        </span>
                      </div>
                      <div className="mt-1 flex flex-wrap items-center gap-1.5 text-[11px] text-[#3A3A3A]/70">
                        <span
                          className={cn(
                            'rounded-full px-2 py-0.5 font-semibold',
                            ws.mode === 'CASE_PROJECT'
                              ? 'bg-[#963417]/10 text-[#963417]'
                              : 'bg-[#E7E7E4] text-[#3A3A3A]',
                          )}
                        >
                          {ws.mode === 'CASE_PROJECT' ? 'Matter' : 'Consult'}
                        </span>
                        {ws.hasArgumentSheet && (
                          <span className="rounded-full bg-[#E7E7E4] px-2 py-0.5 font-medium text-[#3A3A3A]">
                            Args
                          </span>
                        )}
                        {subtitle && <span className="truncate">{subtitle}</span>}
                      </div>
                    </button>
                    <button
                      type="button"
                      className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-sm text-[#3A3A3A]/50 opacity-75 transition-opacity hover:bg-[#963417]/10 hover:text-[#963417] focus-visible:opacity-100 sm:opacity-0 sm:group-hover:opacity-100 sm:group-focus-within:opacity-100"
                      aria-label={`Delete ${title}`}
                      title="Delete"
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
                    >
                      <Trash2 size={14} aria-hidden="true" />
                    </button>
                  </li>
                );
              })}
            </ul>
          ) : (
            <div className="px-2 py-4 text-center text-xs text-[#3A3A3A]/60">
              {chatSearch.trim() ? 'No matching chats' : 'No recent chats yet'}
            </div>
          )}
        </div>
      </div>
    </aside>
  );
}
