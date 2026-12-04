'use client';

import {
  AlertCircle,
  ArrowUpRight,
  BookOpen,
  Briefcase,
  ChevronLeft,
  ChevronRight,
  FileText,
  FolderPlus,
  Gavel,
  Menu,
  MessageSquarePlus,
  RotateCcw,
  Scale,
  Search,
  Trash2,
  X,
} from 'lucide-react';
import Link from 'next/link';
import type { ReactNode } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { cn } from '@/lib/cn';
import type { WorkspaceMode } from '@/lib/workspaces/types';
import type { WorkspaceView } from '@/lib/workspaces/view';

export interface SidebarChatItem {
  id: string;
  title: string;
  subtitle: string;
  mode: WorkspaceMode;
  active: boolean;
  /** Independent argument session (not a workspace). */
  isArgumentSession?: boolean;
  hasArgumentSheet?: boolean;
  onOpen: () => void;
  onDelete: () => void;
}

interface WorkspaceSidebarProps {
  collapsed: boolean;
  onCollapsedChange: (collapsed: boolean) => void;
  mobileOpen?: boolean;
  onCloseMobile?: () => void;
  activeView: WorkspaceView;
  onNavigate: (view: WorkspaceView) => void;
  onNewChat: () => void;
  onNewMatter: () => void;
  items: SidebarChatItem[];
  loading: boolean;
  error?: string | null;
  onRetry?: () => void;
  searchQuery: string;
  onSearchChange: (query: string) => void;
}

interface NavEntry {
  key: string;
  label: string;
  icon: ReactNode;
  railIcon: ReactNode;
  view?: WorkspaceView;
  href?: string;
  badge?: string;
  chevron?: boolean;
  externalMark?: boolean;
}

const NAV: readonly NavEntry[] = [
  {
    key: 'matters',
    label: 'Matters',
    icon: <Briefcase size={16} aria-hidden="true" />,
    railIcon: <Briefcase size={18} aria-hidden="true" />,
    view: 'matter',
    chevron: true,
  },
  {
    key: 'documents',
    label: 'Documents',
    icon: <FileText size={16} aria-hidden="true" />,
    railIcon: <FileText size={18} aria-hidden="true" />,
    view: 'documents',
  },
  {
    key: 'drafting',
    label: 'Drafting',
    icon: <Scale size={16} aria-hidden="true" />,
    railIcon: <Scale size={18} aria-hidden="true" />,
    view: 'drafting',
  },
  {
    key: 'arguments',
    label: 'Arguments',
    icon: <Gavel size={16} aria-hidden="true" />,
    railIcon: <Gavel size={18} aria-hidden="true" />,
    view: 'free-arguments',
    badge: 'Studio',
  },
  {
    key: 'judgments',
    label: 'Judgments',
    icon: <BookOpen size={16} aria-hidden="true" />,
    railIcon: <BookOpen size={18} aria-hidden="true" />,
    href: '/judgments',
    externalMark: true,
  },
];

export function WorkspaceSidebar({
  collapsed,
  onCollapsedChange,
  mobileOpen = false,
  onCloseMobile,
  activeView,
  onNavigate,
  onNewChat,
  onNewMatter,
  items,
  loading,
  error,
  onRetry,
  searchQuery,
  onSearchChange,
}: WorkspaceSidebarProps) {
  const isActive = (entry: NavEntry) => entry.view === activeView;
  const showRail = collapsed && !mobileOpen;

  if (showRail) {
    return (
      <aside
        id="workspace-sidebar"
        className="hidden h-full w-14 min-w-14 flex-col border-r border-gray-200 bg-white sm:flex"
        aria-label="Workspace navigation"
      >
        <nav className="flex h-full flex-col items-center gap-3 py-4">
          <button
            type="button"
            className="inline-flex h-9 w-9 items-center justify-center rounded-md text-gray-500 transition-colors hover:bg-gray-100 hover:text-gray-900"
            onClick={() => onCollapsedChange(false)}
            aria-label="Expand sidebar"
            title="Expand sidebar"
          >
            <Menu size={18} aria-hidden="true" />
          </button>
          {NAV.map((entry) =>
            entry.href ? (
              <Link
                key={entry.key}
                href={entry.href}
                className="inline-flex h-9 w-9 items-center justify-center rounded-md text-gray-500 transition-colors hover:bg-gray-100 hover:text-gray-900"
                aria-label={`${entry.label} (opens public library)`}
                title={`${entry.label} ↗`}
              >
                {entry.railIcon}
              </Link>
            ) : (
              <button
                key={entry.key}
                type="button"
                className={cn(
                  'inline-flex h-9 w-9 items-center justify-center rounded-md text-gray-500 transition-colors hover:bg-gray-100 hover:text-gray-900',
                  isActive(entry) && 'bg-gray-100 text-gray-900',
                )}
                aria-label={entry.label}
                aria-current={isActive(entry) ? 'page' : undefined}
                title={entry.label}
                onClick={() => entry.view && onNavigate(entry.view)}
              >
                {entry.railIcon}
              </button>
            ),
          )}
          <div className="flex-1" />
          <button
            type="button"
            className="inline-flex h-9 w-9 items-center justify-center rounded-full bg-accent-50 text-accent-600 transition-colors hover:bg-accent-100"
            onClick={onNewChat}
            aria-label="New chat"
            title="New chat"
          >
            <MessageSquarePlus size={16} aria-hidden="true" />
          </button>
          <button
            type="button"
            className="mb-2 inline-flex h-9 w-9 items-center justify-center rounded-full bg-gray-100 text-gray-700 transition-colors hover:bg-gray-200"
            onClick={onNewMatter}
            aria-label="New matter"
            title="New matter"
          >
            <FolderPlus size={16} aria-hidden="true" />
          </button>
        </nav>
      </aside>
    );
  }

  const filtered = searchQuery.trim()
    ? items.filter((item) =>
        `${item.title} ${item.subtitle}`.toLowerCase().includes(searchQuery.trim().toLowerCase()),
      )
    : items;

  const handleNavigate = (targetView: WorkspaceView) => {
    onNavigate(targetView);
    onCloseMobile?.();
  };

  const handleNewChat = () => {
    onNewChat();
    onCloseMobile?.();
  };

  const handleNewMatter = () => {
    onNewMatter();
    onCloseMobile?.();
  };

  return (
    <aside
      id="workspace-sidebar"
      className={cn(
        'fixed inset-y-0 left-0 z-[100] flex h-dvh w-[min(296px,86vw)] flex-col border-r border-gray-200 bg-white shadow-xl transition-transform duration-200 sm:static sm:z-auto sm:h-full sm:w-[260px] sm:min-w-[260px] sm:translate-x-0 sm:shadow-none',
        mobileOpen ? 'translate-x-0' : '-translate-x-full',
      )}
      aria-label="Workspace navigation"
    >
      <div className="flex h-full flex-col overflow-y-auto px-3.5 py-4">
        <div className="flex items-center justify-between px-1.5 pb-3">
          <span className="text-lg font-bold tracking-tight text-gray-900">Workspace</span>
          <div className="flex items-center gap-1">
            <button
              type="button"
              className="hidden h-7 w-7 items-center justify-center rounded-sm text-gray-500 transition-colors hover:bg-gray-100 hover:text-gray-900 sm:inline-flex"
              onClick={() => onCollapsedChange(true)}
              aria-label="Collapse sidebar"
              title="Collapse sidebar"
            >
              <ChevronLeft size={16} aria-hidden="true" />
            </button>
            {onCloseMobile && (
              <button
                type="button"
                className="inline-flex h-9 w-9 items-center justify-center rounded-md text-gray-500 hover:bg-gray-100 hover:text-gray-900 sm:hidden"
                onClick={onCloseMobile}
                aria-label="Close navigation menu"
                title="Close menu"
              >
                <X size={18} aria-hidden="true" />
              </button>
            )}
          </div>
        </div>

        <div className="mb-4 grid grid-cols-2 gap-2">
          <Button variant="primary" size="sm" onClick={handleNewChat}>
            <MessageSquarePlus size={14} aria-hidden="true" />
            <span>New chat</span>
          </Button>
          <Button variant="secondary" size="sm" onClick={handleNewMatter}>
            <FolderPlus size={14} aria-hidden="true" />
            <span>New matter</span>
          </Button>
        </div>

        <nav className="mb-4 flex flex-col gap-0.5">
          {NAV.map((entry) => {
            const active = isActive(entry);
            const content = (
              <>
                <div className="flex items-center gap-3">
                  {entry.icon}
                  <span>{entry.label}</span>
                </div>
                {entry.badge && (
                  <Badge variant={active ? 'accent' : 'neutral'}>{entry.badge}</Badge>
                )}
                {entry.chevron && (
                  <ChevronRight size={14} className="text-gray-400" aria-hidden="true" />
                )}
                {entry.externalMark && (
                  <ArrowUpRight size={14} className="text-gray-400" aria-hidden="true" />
                )}
              </>
            );
            const itemCls = cn(
              'flex w-full items-center justify-between rounded-md px-3 py-2 text-left text-base font-medium text-gray-700 transition-colors hover:bg-gray-100 hover:text-gray-900',
              active && 'bg-gray-100 font-semibold text-gray-900',
            );
            return entry.href ? (
              <Link
                key={entry.key}
                href={entry.href}
                className={itemCls}
                title="Opens Judgments Library"
                onClick={() => onCloseMobile?.()}
              >
                {content}
              </Link>
            ) : (
              <button
                key={entry.key}
                type="button"
                className={itemCls}
                aria-current={active ? 'page' : undefined}
                onClick={() => entry.view && handleNavigate(entry.view)}
              >
                {content}
              </button>
            );
          })}
        </nav>

        <div className="mb-4 flex items-center gap-2 rounded-full bg-gray-100 px-3 py-1.5">
          <Search size={14} className="shrink-0 text-gray-400" aria-hidden="true" />
          <input
            type="search"
            className="w-full bg-transparent text-sm text-gray-900 outline-none placeholder:text-gray-400"
            placeholder="Search recent..."
            aria-label="Search recent"
            value={searchQuery}
            maxLength={100}
            onChange={(event) => onSearchChange(event.target.value)}
          />
        </div>

        <div className="flex flex-col gap-1.5">
          <div className="px-1.5 text-xs font-semibold tracking-wider text-gray-400 uppercase">
            Recent
          </div>
          {loading && items.length === 0 ? (
            <div className="px-2 py-4 text-center text-xs text-gray-500" role="status">
              Loading…
            </div>
          ) : error && items.length === 0 ? (
            <div
              className="flex flex-col gap-2 rounded-md border border-danger-600/20 bg-danger-50 p-3 text-xs text-danger-700"
              role="alert"
            >
              <div className="flex items-center gap-2 font-medium">
                <AlertCircle size={14} aria-hidden="true" />
                <span>Couldn&apos;t load your matters</span>
              </div>
              {onRetry && (
                <Button variant="secondary" size="sm" className="self-start" onClick={onRetry}>
                  <RotateCcw size={12} aria-hidden="true" />
                  <span>Retry</span>
                </Button>
              )}
            </div>
          ) : filtered.length > 0 ? (
            <ul className="flex list-none flex-col gap-0.5">
              {filtered.map((item) => (
                <li
                  key={item.id}
                  className={cn(
                    'group flex items-center justify-between gap-2 rounded-md px-3 py-2 transition-colors hover:bg-gray-100',
                    item.active && 'bg-accent-50',
                  )}
                >
                  <button
                    type="button"
                    className="min-w-0 flex-1 text-left"
                    aria-current={item.active ? 'page' : undefined}
                    onClick={() => {
                      item.onOpen();
                      onCloseMobile?.();
                    }}
                  >
                    <div className="flex min-w-0 items-center gap-1.5">
                      {item.isArgumentSession && (
                        <span
                          className="inline-flex h-4 w-4 shrink-0 items-center justify-center rounded-sm bg-accent-100 text-accent-700"
                          title="Independent argument session"
                        >
                          <Gavel size={11} aria-hidden="true" />
                        </span>
                      )}
                      <div
                        className="truncate text-sm font-semibold text-gray-900"
                        title={item.title}
                      >
                        {item.title}
                      </div>
                    </div>
                    <div className="mt-1 flex flex-wrap items-center gap-1.5 text-xs text-gray-500">
                      <Badge variant={item.mode === 'CASE_PROJECT' ? 'accent' : 'neutral'}>
                        {item.mode === 'CASE_PROJECT' ? 'Matter' : 'Consult'}
                      </Badge>
                      {item.hasArgumentSheet && <Badge variant="neutral">Args</Badge>}
                      {item.subtitle && <span className="truncate">{item.subtitle}</span>}
                    </div>
                  </button>
                  <button
                    type="button"
                    className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-sm text-gray-400 opacity-70 transition-opacity hover:bg-danger-50 hover:text-danger-600 focus-visible:opacity-100 sm:opacity-0 sm:group-hover:opacity-100 sm:group-focus-within:opacity-100"
                    aria-label={`Delete ${item.title}`}
                    title="Delete"
                    onClick={item.onDelete}
                  >
                    <Trash2 size={14} aria-hidden="true" />
                  </button>
                </li>
              ))}
            </ul>
          ) : (
            <div className="px-2 py-4 text-center text-xs text-gray-400">
              {searchQuery.trim() ? 'No matching items' : 'No recent matters or chats'}
            </div>
          )}
        </div>
      </div>
    </aside>
  );
}
