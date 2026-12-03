import type { Metadata } from 'next';
import { Suspense, type ReactNode } from 'react';
import { WorkspaceClient } from '@/components/workspace/WorkspaceClient';
import { requireUser } from '@/lib/requireUser';

export const metadata: Metadata = {
  title: 'Workspace',
  // Private, signed-in area.
  robots: { index: false, follow: false },
};

/**
 * The workspace app lives in this layout (not the pages) so its state persists
 * while moving between `/workspaces` and `/workspaces/[workspaceId]`.
 * Sign-in is required (checked here and in each page) and enforced again by the API.
 */
export default async function WorkspacesLayout({ children }: { children: ReactNode }) {
  await requireUser();
  return (
    <>
      <Suspense>
        <WorkspaceClient />
      </Suspense>
      {children}
    </>
  );
}
