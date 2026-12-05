'use client';

import { Briefcase, ChevronRight, Plus } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Select } from '@/components/ui/Field';
import type { WorkspaceSummaryItem } from '@/lib/workspaces/types';
import type { WorkspaceView } from '@/lib/workspaces/view';

const VIEW_LABELS: Record<WorkspaceView, string> = {
  home: 'Home',
  matter: 'Matter overview',
  'case-tracking': 'Case tracking',
  chat: 'Chat',
  documents: 'Documents',
  review: 'Document review',
  drafting: 'Drafting',
  'free-arguments': 'Arguments',
};

/** Slim breadcrumb and matter-switcher bar shown across workspace studios (F7). */
export function WorkspaceContextBar({
  view,
  workspaces,
  selectedWorkspaceId,
  selectedWorkspaceTitle,
  onSelectWorkspace,
  onCreateMatter,
}: {
  view: WorkspaceView;
  workspaces: readonly WorkspaceSummaryItem[];
  selectedWorkspaceId: string | null;
  selectedWorkspaceTitle: string | null;
  onSelectWorkspace: (workspaceId: string) => void;
  onCreateMatter: () => void;
}) {
  if (view === 'home') return null;

  return (
    <div className="flex flex-wrap items-center justify-between gap-2 border-b border-[#E7E7E4]/65 bg-white/55 px-4 py-2 text-xs backdrop-blur-md sm:px-6">
      <div className="flex min-w-0 items-center gap-1.5 text-[#3A3A3A]/75">
        <Briefcase size={13} className="shrink-0 text-[#963417]" aria-hidden="true" />
        <span className="truncate font-medium text-[#3A3A3A]">
          {selectedWorkspaceTitle || 'No matter selected'}
        </span>
        <ChevronRight size={13} className="shrink-0 text-[#3A3A3A]/45" aria-hidden="true" />
        <span className="font-semibold text-[#111110]">{VIEW_LABELS[view]}</span>
      </div>

      <div className="flex items-center gap-2">
        {workspaces.length > 0 && (
          <Select
            aria-label="Switch active workspace"
            className="h-7 w-auto max-w-[200px] px-2 text-xs"
            value={selectedWorkspaceId ?? ''}
            onChange={(event) => {
              if (event.target.value) onSelectWorkspace(event.target.value);
            }}
          >
            <option value="" disabled>
              Switch matter…
            </option>
            {workspaces.map((ws) => (
              <option key={ws.workspaceId} value={ws.workspaceId}>
                {ws.title || 'Untitled Matter'}
              </option>
            ))}
          </Select>
        )}
        <Button variant="secondary" size="sm" onClick={onCreateMatter}>
          <Plus size={12} aria-hidden="true" />
          <span>New matter</span>
        </Button>
      </div>
    </div>
  );
}
