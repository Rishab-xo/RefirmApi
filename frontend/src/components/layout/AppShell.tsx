'use client';

import { usePathname } from 'next/navigation';
import type { ReactNode } from 'react';
import { ToastProvider } from '@/components/ui/Toast';
import { Navbar } from './Navbar';

/** Workspace screens are full-height tools with their own chrome, so they hide the marketing navbar. */
function isWorkspaceRoute(pathname: string): boolean {
  return pathname.startsWith('/workspace') || pathname === '/input';
}

export function AppShell({ children }: { children: ReactNode }) {
  const pathname = usePathname();
  const isWorkspace = isWorkspaceRoute(pathname);

  return (
    <ToastProvider>
      <div className={`app-layout${isWorkspace ? ' is-workspace-layout' : ''}`}>
        <a href="#main-content" className="skip-link">
          Skip to content
        </a>
        {!isWorkspace && <Navbar />}
        <main id="main-content" className={isWorkspace ? 'workspace-main-wrapper' : undefined}>
          {children}
        </main>
      </div>
    </ToastProvider>
  );
}
