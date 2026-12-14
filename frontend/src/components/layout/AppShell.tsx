'use client';

import { Menu } from 'lucide-react';
import { usePathname, useSearchParams } from 'next/navigation';
import { Suspense, useEffect, useState, type ReactNode } from 'react';
import { RefirmLogo } from '@/components/ui/RefirmLogo';
import { ToastProvider } from '@/components/ui/Toast';
import { RioPopup } from '@/components/workspace/RioPopup';
import { cn } from '@/lib/cn';
import { AppSidebar } from './AppSidebar';
import { AppTopbar } from './AppTopbar';
import { Navbar } from './Navbar';
import { WorkspaceAmbientBackground } from './WorkspaceAmbientBackground';
import { WorkspaceShellProvider } from './WorkspaceShellContext';

/** Functional routes render inside the unified App Shell (Shell B: Sidebar + Topbar). */
function isAppShellRoute(pathname: string): boolean {
  return (
    pathname.startsWith('/workspace') ||
    pathname.startsWith('/case-tracking') ||
    pathname === '/input' ||
    pathname === '/judgments' ||
    pathname.startsWith('/judgments/') ||
    pathname === '/acts' ||
    pathname.startsWith('/acts/') ||
    pathname === '/intake' ||
    pathname.startsWith('/intake/')
  );
}

/** Routes whose content fills full height with fixed internal scroll panes (studios/chat). */
function isWorkspaceStudioRoute(pathname: string): boolean {
  return (
    pathname.startsWith('/workspace') ||
    pathname.startsWith('/case-tracking') ||
    pathname === '/input'
  );
}

function AppShellInner({ children }: { children: ReactNode }) {
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const inDraftSection =
    pathname.startsWith('/workspace') && searchParams.get('tab') === 'drafting';

  // The sidebar rests as a thin icon rail (hover shows the full panel); ☰ pins it open.
  const [sidebarCollapsed, setSidebarCollapsed] = useState(true);
  const [sidebarBeforeDraft, setSidebarBeforeDraft] = useState<boolean | null>(null);
  const [mobileSidebarOpen, setMobileSidebarOpen] = useState(false);
  const [prevPathname, setPrevPathname] = useState(pathname);
  const [prevInDraft, setPrevInDraft] = useState(inDraftSection);

  if (pathname !== prevPathname) {
    setPrevPathname(pathname);
    setMobileSidebarOpen(false);
  }

  if (inDraftSection !== prevInDraft) {
    setPrevInDraft(inDraftSection);
    if (inDraftSection) {
      setSidebarBeforeDraft(sidebarCollapsed);
      setSidebarCollapsed(true);
    } else if (sidebarBeforeDraft !== null) {
      setSidebarCollapsed(sidebarBeforeDraft);
      setSidebarBeforeDraft(null);
    }
  }

  useEffect(() => {
    if (!mobileSidebarOpen) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setMobileSidebarOpen(false);
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, [mobileSidebarOpen]);

  const fullHeightStudio = isWorkspaceStudioRoute(pathname);

  return (
    <WorkspaceShellProvider>
      <div className="app-shell-root relative flex h-dvh w-full max-w-[100vw] overflow-hidden bg-transparent text-[#111110]">
        <WorkspaceAmbientBackground />

        {mobileSidebarOpen && (
          <button
            type="button"
            className="fixed inset-0 z-[90] cursor-pointer bg-[#111110]/35 backdrop-blur-xs lg:hidden"
            aria-label="Close navigation menu"
            onClick={() => setMobileSidebarOpen(false)}
          />
        )}

        <AppSidebar
          collapsed={sidebarCollapsed}
          onCollapsedChange={setSidebarCollapsed}
          mobileOpen={mobileSidebarOpen}
          onCloseMobile={() => setMobileSidebarOpen(false)}
        />

        <div className="relative z-10 flex h-full min-w-0 flex-1 flex-col overflow-hidden bg-transparent">
          {!inDraftSection ? (
            <AppTopbar
              mobileSidebarOpen={mobileSidebarOpen}
              onToggleMobileSidebar={() => setMobileSidebarOpen((v) => !v)}
            />
          ) : (
            <div className="flex h-11 shrink-0 items-center justify-between border-b border-white/70 bg-white/75 px-3 backdrop-blur-md lg:hidden">
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setMobileSidebarOpen((v) => !v)}
                  className="inline-flex h-8 w-8 items-center justify-center rounded-lg text-[#111110] hover:bg-white/80"
                  aria-label={mobileSidebarOpen ? 'Close navigation menu' : 'Open navigation menu'}
                  aria-expanded={mobileSidebarOpen}
                  aria-controls="app-sidebar"
                >
                  <Menu size={18} aria-hidden="true" />
                </button>
                <RefirmLogo href="/workspaces?tab=home" ariaLabel="REFIRM home" />
              </div>
              <span className="text-xs font-medium text-[#3A3A3A]/70">Draft</span>
            </div>
          )}

          <main
            id="main-content"
            className={cn(
              'min-h-0 flex-1 bg-transparent',
              fullHeightStudio ? 'flex flex-col overflow-hidden' : 'overflow-y-auto',
            )}
          >
            {children}
          </main>

          <RioPopup />
        </div>
      </div>
    </WorkspaceShellProvider>
  );
}

/**
 * Dual-shell application router:
 * - Shell A: Marketing Navbar for landing (/) and auth (/sign-in, /sign-up) pages
 * - Shell B: Unified App Shell (Sidebar + App Topbar) for all functional product pages
 */
export function AppShell({ children }: { children: ReactNode }) {
  const pathname = usePathname();
  const inAppShell = isAppShellRoute(pathname);

  return (
    <ToastProvider>
      <a href="#main-content" className="skip-link">
        Skip to content
      </a>

      {inAppShell ? (
        <Suspense fallback={<main id="main-content">{children}</main>}>
          <AppShellInner>{children}</AppShellInner>
        </Suspense>
      ) : (
        <div className="min-h-dvh overflow-x-clip bg-[#F3F2EF] text-[#111110]">
          <Navbar />
          <main id="main-content" className="overflow-x-clip">
            {children}
          </main>
        </div>
      )}
    </ToastProvider>
  );
}
