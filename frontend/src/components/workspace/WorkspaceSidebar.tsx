'use client';

import {
  BookOpen,
  Briefcase,
  ChevronLeft,
  ChevronRight,
  FileText,
  Gavel,
  Landmark,
  Menu,
  Plus,
  Scale,
  Search,
  Trash2,
} from 'lucide-react';
import Link from 'next/link';
import type { ReactNode } from 'react';
import type { WorkspaceView } from '@/lib/workspaces/view';

export interface SidebarChatItem {
  id: string;
  title: string;
  subtitle: string;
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
  activeView: WorkspaceView;
  onNavigate: (view: WorkspaceView) => void;
  onNewTask: () => void;
  items: SidebarChatItem[];
  loading: boolean;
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
    key: 'tracking',
    label: 'Case tracking',
    icon: <Landmark size={16} aria-hidden="true" />,
    railIcon: <Landmark size={18} aria-hidden="true" />,
    view: 'matter',
    badge: 'Soon',
  },
  {
    key: 'documents',
    label: 'Documents',
    icon: <FileText size={16} aria-hidden="true" />,
    railIcon: <FileText size={18} aria-hidden="true" />,
    view: 'documents',
  },
  {
    key: 'templates',
    label: 'Templates',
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
  },
];

export function WorkspaceSidebar({
  collapsed,
  onCollapsedChange,
  activeView,
  onNavigate,
  onNewTask,
  items,
  loading,
  searchQuery,
  onSearchChange,
}: WorkspaceSidebarProps) {
  const isActive = (entry: NavEntry) => entry.key !== 'tracking' && entry.view === activeView;

  if (collapsed) {
    return (
      <aside className="lawgic-sidebar is-collapsed" aria-label="Workspace navigation">
        <nav className="sidebar-rail-icons">
          <button
            type="button"
            className="btn-rail-icon"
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
                className="btn-rail-icon"
                aria-label={entry.label}
                title={entry.label}
              >
                {entry.railIcon}
              </Link>
            ) : (
              <button
                key={entry.key}
                type="button"
                className={`btn-rail-icon${isActive(entry) ? ' active' : ''}`}
                aria-label={entry.label}
                aria-current={isActive(entry) ? 'page' : undefined}
                title={entry.label}
                onClick={() => entry.view && onNavigate(entry.view)}
              >
                {entry.railIcon}
              </button>
            ),
          )}
          <div className="rail-spacer" />
          <button
            type="button"
            className="btn-rail-purple-plus"
            onClick={onNewTask}
            aria-label="Start a new task"
            title="Start a new task"
          >
            <Plus size={16} aria-hidden="true" />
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

  return (
    <aside className="lawgic-sidebar" aria-label="Workspace navigation">
      <div className="sidebar-expanded-content">
        <div className="sidebar-top-title-row">
          <span className="sidebar-workspace-title">Workspace</span>
          <button
            type="button"
            className="btn-collapse-chevron"
            onClick={() => onCollapsedChange(true)}
            aria-label="Collapse sidebar"
            title="Collapse sidebar"
          >
            <ChevronLeft size={16} aria-hidden="true" />
          </button>
        </div>

        <nav className="sidebar-nav-menu">
          {NAV.map((entry) => {
            const content = (
              <>
                <div className="menu-item-left">
                  {entry.icon}
                  <span>{entry.label}</span>
                </div>
                {entry.badge && <span className="sidebar-nav-badge">{entry.badge}</span>}
                {entry.chevron && (
                  <ChevronRight size={14} className="menu-chevron" aria-hidden="true" />
                )}
              </>
            );
            return entry.href ? (
              <Link key={entry.key} href={entry.href} className="nav-menu-item">
                {content}
              </Link>
            ) : (
              <button
                key={entry.key}
                type="button"
                className={`nav-menu-item${isActive(entry) ? ' active' : ''}`}
                aria-current={isActive(entry) ? 'page' : undefined}
                onClick={() => entry.view && onNavigate(entry.view)}
              >
                {content}
              </button>
            );
          })}
        </nav>

        <div className="search-chats-row">
          <div className="search-input-pill">
            <Search size={14} className="search-icon" aria-hidden="true" />
            <input
              type="search"
              placeholder="Search chats..."
              aria-label="Search chats"
              value={searchQuery}
              maxLength={100}
              onChange={(event) => onSearchChange(event.target.value)}
            />
          </div>
          <button
            type="button"
            className="btn-purple-circle-plus"
            onClick={onNewTask}
            aria-label="Start a new task"
            title="Start a new task"
          >
            <Plus size={16} aria-hidden="true" />
          </button>
        </div>

        <div className="sidebar-chats-history">
          <div className="history-group-label">RECENT CHATS</div>
          {loading && items.length === 0 ? (
            <div className="sidebar-empty-chats" role="status">
              <span>Loading…</span>
            </div>
          ) : filtered.length > 0 ? (
            <ul className="sidebar-history-list">
              {filtered.map((item) => (
                <li key={item.id} className={`history-chat-card${item.active ? ' active' : ''}`}>
                  <button
                    type="button"
                    className="history-card-main"
                    aria-current={item.active ? 'page' : undefined}
                    onClick={item.onOpen}
                  >
                    <div className="history-card-title-row">
                      {item.isArgumentSession && (
                        <span className="history-gavel-badge" title="Independent argument session">
                          <Gavel size={11} aria-hidden="true" />
                        </span>
                      )}
                      {item.hasArgumentSheet && (
                        <span className="history-args-badge" title="Has a courtroom argument sheet">
                          Args
                        </span>
                      )}
                      <div className="history-card-title" title={item.title}>
                        {item.title}
                      </div>
                    </div>
                    <div className="history-card-sub">{item.subtitle}</div>
                  </button>
                  <button
                    type="button"
                    className="btn-history-delete"
                    aria-label={`Delete ${item.title}`}
                    title="Delete"
                    onClick={item.onDelete}
                  >
                    <Trash2 size={13} aria-hidden="true" />
                  </button>
                </li>
              ))}
            </ul>
          ) : (
            <div className="sidebar-empty-chats">
              <span>{searchQuery.trim() ? 'No matching chats' : 'No recent chats'}</span>
            </div>
          )}
        </div>
      </div>
    </aside>
  );
}
