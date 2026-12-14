'use client';

import {
  BookOpen,
  Calendar,
  FileText,
  Folder,
  Home,
  Menu,
  PanelLeftClose,
  PanelLeftOpen,
  SquarePen,
  UserPlus,
  X,
} from 'lucide-react';
import Link from 'next/link';
import { usePathname, useSearchParams } from 'next/navigation';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AdvocacyIcon, MatterDossierIcon, StatutePillarIcon } from '@/components/ui/RefirmIcons';
import { RefirmLogo } from '@/components/ui/RefirmLogo';
import { cn } from '@/lib/cn';
import { parseWorkspaceView, workspaceHref } from '@/lib/workspaces/view';
import { SidebarPanelContent, type SidebarNavItem } from './SidebarPanelContent';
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

/** Delay before the hover panel opens, so a pointer passing over the rail does not flash it. */
const HOVER_OPEN_DELAY_MS = 120;
/** Grace period before it closes, so a brief exit while moving to the panel does not close it. */
const HOVER_CLOSE_DELAY_MS = 180;

interface AppSidebarProps {
  /** true: the thin icon rail (default); false: the full sidebar pinned open beside the page. */
  collapsed: boolean;
  onCollapsedChange: (collapsed: boolean) => void;
  mobileOpen: boolean;
  onCloseMobile: () => void;
}

/**
 * Primary navigation. On desktop it rests as a thin icon rail; hovering the rail slides the full
 * panel (labels, search, recents, account) over the page without moving it, and the ☰ button pins
 * the panel open beside the page. On mobile it is a drawer.
 */
export function AppSidebar({
  collapsed,
  onCollapsedChange,
  mobileOpen,
  onCloseMobile,
}: AppSidebarProps) {
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const { activeWorkspaceId, triggerNewChat } = useWorkspaceShell();
  const searchInputRef = useRef<HTMLInputElement>(null);

  const [hoverOpen, setHoverOpen] = useState(false);
  const hoverTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  const clearHoverTimer = useCallback(() => {
    if (hoverTimerRef.current) clearTimeout(hoverTimerRef.current);
    hoverTimerRef.current = null;
  }, []);
  const scheduleHover = (open: boolean) => {
    clearHoverTimer();
    hoverTimerRef.current = setTimeout(
      () => setHoverOpen(open),
      open ? HOVER_OPEN_DELAY_MS : HOVER_CLOSE_DELAY_MS,
    );
  };
  const closeHover = useCallback(() => {
    clearHoverTimer();
    setHoverOpen(false);
  }, [clearHoverTimer]);

  useEffect(() => clearHoverTimer, [clearHoverTimer]);

  // Cmd+K / Ctrl+K pins the sidebar open and focuses its search.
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
    if (!hoverOpen) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') closeHover();
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, [hoverOpen, closeHover]);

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

  const navItems: readonly SidebarNavItem[] = useMemo(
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

  const showRail = collapsed && !mobileOpen;
  const iconButtonClass =
    'inline-flex h-8 w-8 items-center justify-center rounded-lg text-[#3A3A3A]/70 transition-colors hover:bg-white/70 hover:text-[#111110]';

  if (showRail) {
    return (
      <div
        className="relative z-30 hidden h-full shrink-0 lg:block"
        onMouseEnter={() => scheduleHover(true)}
        onMouseLeave={() => scheduleHover(false)}
      >
        <aside
          id="app-sidebar"
          className="flex h-full w-14 flex-col border-r border-white/60 bg-[#FAF6F2]/58 backdrop-blur-xl"
          aria-label="Primary application navigation"
        >
          <div className="flex h-[54px] shrink-0 items-center justify-center">
            <RefirmLogo href="/workspaces?tab=home" ariaLabel="REFIRM home" collapsed />
          </div>
          <nav className="flex flex-1 flex-col items-center gap-1 overflow-y-auto py-2">
            <button
              type="button"
              className="mb-1 inline-flex h-9 w-9 items-center justify-center rounded-lg text-[#3A3A3A]/75 transition-colors hover:bg-white/75 hover:text-[#111110]"
              onClick={() => {
                closeHover();
                onCollapsedChange(false);
              }}
              aria-label="Keep sidebar open"
              title="Keep sidebar open"
            >
              <Menu size={18} aria-hidden="true" />
            </button>

            {navItems.map((item) => {
              const active = activeKey === item.key;
              return (
                <Link
                  key={item.key}
                  href={item.href}
                  onClick={closeHover}
                  className={cn(
                    'inline-flex h-9 w-9 items-center justify-center rounded-xl transition-colors hover:bg-white/70 hover:text-[#111110]',
                    active ? 'bg-[#FBE4D6]/85 text-[#A83814]' : 'text-[#3A3A3A]/75',
                  )}
                  aria-label={item.label}
                  aria-current={active ? 'page' : undefined}
                >
                  {item.railIcon}
                </Link>
              );
            })}

            <div className="flex-1" />

            <button
              type="button"
              className="inline-flex h-9 w-9 items-center justify-center rounded-full bg-[#111110] text-white shadow-xs transition-colors hover:bg-[#232323]"
              onClick={() => {
                closeHover();
                triggerNewChat();
              }}
              aria-label="New chat"
            >
              <SquarePen size={15} aria-hidden="true" />
            </button>
          </nav>
        </aside>

        {/* Hover panel: slides over the page, so opening it never shifts the layout. */}
        <div
          inert={!hoverOpen}
          aria-hidden={!hoverOpen}
          className={cn(
            'absolute inset-y-0 left-0 w-[264px] border-r border-white/70 bg-[#FAF6F2]/95 shadow-[8px_0_32px_rgba(17,17,16,0.10)] backdrop-blur-xl transition-[opacity,transform] duration-150 ease-out',
            hoverOpen
              ? 'translate-x-0 opacity-100'
              : 'pointer-events-none -translate-x-3 opacity-0',
          )}
        >
          <SidebarPanelContent
            items={navItems}
            activeKey={activeKey}
            onNavigate={closeHover}
            headerAction={
              <button
                type="button"
                className={iconButtonClass}
                onClick={() => {
                  closeHover();
                  onCollapsedChange(false);
                }}
                aria-label="Keep sidebar open"
                title="Keep sidebar open"
              >
                <PanelLeftOpen size={16} aria-hidden="true" />
              </button>
            }
          />
        </div>
      </div>
    );
  }

  return (
    <aside
      id="app-sidebar"
      className={cn(
        'fixed inset-y-0 left-0 z-[100] flex h-dvh w-[min(280px,86vw)] flex-col border-r border-white/60 bg-[#FAF6F2]/90 shadow-xl backdrop-blur-xl transition-transform duration-200 lg:static lg:z-20 lg:h-full lg:w-[248px] lg:min-w-[248px] lg:translate-x-0 lg:bg-[#FAF6F2]/58 lg:shadow-none',
        mobileOpen ? 'translate-x-0' : '-translate-x-full',
      )}
      aria-label="Primary application navigation"
    >
      <SidebarPanelContent
        items={navItems}
        activeKey={activeKey}
        onNavigate={onCloseMobile}
        searchInputRef={searchInputRef}
        headerAction={
          <>
            <button
              type="button"
              className={cn(iconButtonClass, 'hidden lg:inline-flex')}
              onClick={() => onCollapsedChange(true)}
              aria-label="Collapse sidebar"
              title="Collapse sidebar"
            >
              <PanelLeftClose size={16} aria-hidden="true" />
            </button>
            <button
              type="button"
              className={cn(iconButtonClass, 'lg:hidden')}
              onClick={onCloseMobile}
              aria-label="Close navigation menu"
              title="Close menu"
            >
              <X size={18} aria-hidden="true" />
            </button>
          </>
        }
      />
    </aside>
  );
}
