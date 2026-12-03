import { requireUser } from '@/lib/requireUser';

// The UI is rendered by app/workspaces/layout.tsx (WorkspaceApp); this page only guards access.
export default async function WorkspacesPage() {
  await requireUser();
  return null;
}
