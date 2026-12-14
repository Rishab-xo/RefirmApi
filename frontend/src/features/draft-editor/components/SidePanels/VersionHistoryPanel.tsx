'use client';

import { ArrowLeft, BookmarkPlus, Clock, History, X } from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Input } from '@/components/ui/Field';
import type { DraftVersionSnapshot, VersionSnapshotTrigger } from '../../types/persistence';

interface VersionHistoryPanelProps {
  open: boolean;
  onClose: () => void;
  versions: DraftVersionSnapshot[];
  onCreateCheckpoint: (label: string) => void;
  onSelectVersion: (snapshot: DraftVersionSnapshot) => void;
  /** Shows a Back button that returns to the host's own side panel. */
  onBack?: () => void;
}

const TRIGGER_LABELS: Record<VersionSnapshotTrigger, string> = {
  manual: 'Manual',
  autosave: 'Auto',
  'pre-import': 'Pre-Import',
  'pre-restore': 'Pre-Restore',
};

function formatRelativeTime(iso: string): string {
  const ts = Date.parse(iso);
  if (!Number.isFinite(ts)) return '';
  const diffSec = Math.max(0, Math.round((Date.now() - ts) / 1000));
  if (diffSec < 60) return 'Just now';
  const diffMin = Math.round(diffSec / 60);
  if (diffMin < 60) return `${diffMin}m ago`;
  const diffHr = Math.round(diffMin / 60);
  if (diffHr < 24) return `${diffHr}h ago`;
  const diffDays = Math.round(diffHr / 24);
  return `${diffDays}d ago`;
}

/**
 * Right-side Version History panel: manual checkpoints, automatic milestones, and diff viewer trigger.
 */
export function VersionHistoryPanel({
  open,
  onClose,
  versions,
  onCreateCheckpoint,
  onSelectVersion,
  onBack,
}: VersionHistoryPanelProps) {
  const [checkpointLabel, setCheckpointLabel] = useState('');

  if (!open) return null;

  const handleSaveCheckpoint = (event: FormEvent) => {
    event.preventDefault();
    const label = checkpointLabel.trim() || `Checkpoint v${(versions[0]?.versionNumber ?? 0) + 1}`;
    setCheckpointLabel('');
    onCreateCheckpoint(label);
  };

  return (
    <aside
      aria-label="Draft Version History"
      className="fixed inset-y-0 right-0 z-30 flex h-full w-full min-w-0 flex-col border-l border-[#E7E7E4] bg-white shadow-xl sm:static sm:z-auto sm:w-[340px] sm:shrink-0 sm:shadow-none"
    >
      <div className="flex items-center justify-between border-b border-[#E7E7E4]/85 px-4 py-3">
        <div className="flex items-center gap-2">
          {onBack && (
            <Button
              variant="ghost"
              size="sm"
              onClick={onBack}
              aria-label="Back to the side panel"
              title="Back"
            >
              <ArrowLeft size={14} aria-hidden="true" />
              <span>Back</span>
            </Button>
          )}
          <span className="inline-flex h-6 w-6 items-center justify-center rounded-md bg-[#FFF5EF] text-[#963417]">
            <History size={14} aria-hidden="true" />
          </span>
          <div>
            <h3 className="text-sm font-semibold text-[#111110]">Version History</h3>
            <p className="text-xs text-[#3A3A3A]/65">
              {versions.length} saved snapshot{versions.length === 1 ? '' : 's'}
            </p>
          </div>
        </div>
        <Button variant="ghost" size="sm" iconOnly aria-label="Close history" onClick={onClose}>
          <X size={15} aria-hidden="true" />
        </Button>
      </div>

      {/* Save Checkpoint Bar */}
      <form
        onSubmit={handleSaveCheckpoint}
        className="flex flex-col gap-2 border-b border-[#E7E7E4]/85 bg-[#FAF9F6] px-3.5 py-3"
      >
        <Input
          value={checkpointLabel}
          onChange={(e) => setCheckpointLabel(e.target.value)}
          placeholder="Label (e.g. Final review before filing)"
          aria-label="Checkpoint label"
          className="h-8 bg-white text-xs"
        />
        <Button type="submit" variant="primary" size="sm" className="w-full">
          <BookmarkPlus size={13} aria-hidden="true" />
          <span>Save Checkpoint</span>
        </Button>
      </form>

      {/* Chronological Snapshot List */}
      <div className="flex-1 overflow-y-auto px-3.5 py-3">
        {versions.length === 0 ? (
          <div className="rounded-xl border border-dashed border-[#E7E7E4] bg-[#FAF9F6] p-4 text-xs leading-relaxed text-[#3A3A3A]/70">
            No version checkpoints yet. Click <strong>Save Checkpoint</strong> above to snapshot
            this draft anytime, or checkpoints will auto-save every 10 minutes on substantial edits.
          </div>
        ) : (
          <ul className="space-y-2">
            {versions.map((snap) => (
              <li key={snap.id}>
                <button
                  type="button"
                  onClick={() => onSelectVersion(snap)}
                  className="flex w-full flex-col gap-1.5 rounded-xl border border-[#E7E7E4] bg-white p-3 text-left transition-colors hover:border-[#963417]/40 hover:bg-[#FFF9F5]"
                >
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex min-w-0 items-center gap-1.5">
                      <span className="inline-flex shrink-0 items-center rounded bg-[#111110] px-1.5 py-0.5 text-[11.5px] font-bold text-white tabular-nums">
                        v{snap.versionNumber}
                      </span>
                      <span className="truncate text-xs font-semibold text-[#111110]">
                        {snap.label}
                      </span>
                    </div>
                    <Badge variant="neutral" className="shrink-0 text-[11px]">
                      {TRIGGER_LABELS[snap.trigger]}
                    </Badge>
                  </div>
                  <div className="flex items-center justify-between text-xs text-[#3A3A3A]/65">
                    <span className="inline-flex items-center gap-1">
                      <Clock size={11} aria-hidden="true" />
                      <span>{formatRelativeTime(snap.createdAt)}</span>
                    </span>
                    <span className="tabular-nums">
                      {snap.wordCount.toLocaleString('en-IN')} words
                    </span>
                  </div>
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </aside>
  );
}
