'use client';

import { Loader2 } from 'lucide-react';
import dynamic from 'next/dynamic';

/** The workspace is fully interactive and user-specific, so it renders on the client only. */
export const WorkspaceClient = dynamic(
  () => import('./WorkspaceApp').then((mod) => mod.WorkspaceApp),
  {
    ssr: false,
    loading: () => (
      <div className="drawer-loading" role="status" style={{ minHeight: '60vh' }}>
        <Loader2 className="spin" size={24} aria-hidden="true" />
        <span>Loading workspace…</span>
      </div>
    ),
  },
);
