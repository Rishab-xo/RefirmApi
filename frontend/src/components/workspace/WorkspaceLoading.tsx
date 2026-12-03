import { Loader2 } from 'lucide-react';

export function WorkspaceLoading() {
  return (
    <div className="workspace-empty-state" role="status">
      <Loader2 size={24} className="spin" aria-hidden="true" />
      <p className="workspace-empty-text">Loading…</p>
    </div>
  );
}
