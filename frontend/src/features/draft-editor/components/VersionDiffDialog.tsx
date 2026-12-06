'use client';

import { RotateCcw } from 'lucide-react';
import { useId, useMemo, useState } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogBody, DialogCard, DialogFooter, DialogHeader } from '@/components/ui/Dialog';
import { Tab, TabList } from '@/components/ui/Tabs';
import { cn } from '@/lib/cn';
import { computeDocumentVersionDiff } from '../lib/versionDiff';
import type { DraftVersionSnapshot } from '../types/persistence';

interface VersionDiffDialogProps {
  open: boolean;
  snapshot: DraftVersionSnapshot | null;
  previousSnapshot: DraftVersionSnapshot | null;
  currentPlainText: string;
  onClose: () => void;
  onRestore: (snapshotId: string) => void;
}

/**
 * Visual Version Diff & Restore modal built on Refirm's Dialog/Tabs/Button primitives.
 */
export function VersionDiffDialog({
  open,
  snapshot,
  previousSnapshot,
  currentPlainText,
  onClose,
  onRestore,
}: VersionDiffDialogProps) {
  const titleId = useId();

  return (
    <Dialog
      open={open}
      onClose={onClose}
      labelledBy={titleId}
      className="app-dialog !w-[min(860px,calc(100vw-32px))]"
    >
      {snapshot && (
        <VersionDiffCard
          key={snapshot.id}
          titleId={titleId}
          snapshot={snapshot}
          previousSnapshot={previousSnapshot}
          currentPlainText={currentPlainText}
          onClose={onClose}
          onRestore={onRestore}
        />
      )}
    </Dialog>
  );
}

function VersionDiffCard({
  titleId,
  snapshot,
  previousSnapshot,
  currentPlainText,
  onClose,
  onRestore,
}: {
  titleId: string;
  snapshot: DraftVersionSnapshot;
  previousSnapshot: DraftVersionSnapshot | null;
  currentPlainText: string;
  onClose: () => void;
  onRestore: (snapshotId: string) => void;
}) {
  const [viewMode, setViewMode] = useState<'diff' | 'preview'>('diff');
  const [compareTarget, setCompareTarget] = useState<'current' | 'previous'>('current');
  const [collapseUnchanged, setCollapseUnchanged] = useState(true);
  const [confirmRestore, setConfirmRestore] = useState(false);

  const effectiveTarget = compareTarget === 'previous' && previousSnapshot ? 'previous' : 'current';

  const diffResult = useMemo(() => {
    if (effectiveTarget === 'previous' && previousSnapshot) {
      return computeDocumentVersionDiff(previousSnapshot.plainText, snapshot.plainText);
    }
    return computeDocumentVersionDiff(snapshot.plainText, currentPlainText);
  }, [currentPlainText, effectiveTarget, previousSnapshot, snapshot]);

  const handleClose = () => {
    setConfirmRestore(false);
    onClose();
  };

  return (
    <DialogCard className="flex max-h-[90dvh] max-w-3xl flex-col overflow-hidden">
      <DialogHeader
        title={`Version v${snapshot.versionNumber} · ${snapshot.label}`}
        titleId={titleId}
        onClose={handleClose}
      />
      <DialogBody className="flex max-h-[70vh] flex-col gap-3 overflow-hidden">
        {/* View Controls & Diff Summary */}
        <div className="flex flex-wrap items-center justify-between gap-2 border-b border-[#E7E7E4] pb-2.5">
          <div className="flex flex-wrap items-center gap-2">
            <TabList label="Version view mode">
              <Tab selected={viewMode === 'diff'} onClick={() => setViewMode('diff')}>
                Diff View
              </Tab>
              <Tab selected={viewMode === 'preview'} onClick={() => setViewMode('preview')}>
                Clean Preview
              </Tab>
            </TabList>

            {viewMode === 'diff' && previousSnapshot && (
              <select
                aria-label="Compare against"
                value={effectiveTarget}
                onChange={(e) => setCompareTarget(e.target.value as 'current' | 'previous')}
                className="h-8 rounded-lg border border-[#D4D3CE] bg-white px-2 text-xs text-[#111110]"
              >
                <option value="current">Snapshot → Current Draft</option>
                <option value="previous">
                  v{previousSnapshot.versionNumber} → v{snapshot.versionNumber}
                </option>
              </select>
            )}
          </div>

          <div className="flex items-center gap-2 text-xs">
            <Badge variant="neutral" className="bg-emerald-50 text-emerald-800">
              +{diffResult.stats.wordsAdded} words
            </Badge>
            <Badge variant="neutral" className="bg-rose-50 text-rose-800">
              -{diffResult.stats.wordsRemoved} words
            </Badge>
            {viewMode === 'diff' && diffResult.stats.unchangedParagraphs > 0 && (
              <label className="inline-flex cursor-pointer items-center gap-1.5 text-[11.5px] text-[#3A3A3A]">
                <input
                  type="checkbox"
                  checked={collapseUnchanged}
                  onChange={(e) => setCollapseUnchanged(e.target.checked)}
                  className="h-3.5 w-3.5 accent-[#963417]"
                />
                <span>Collapse unchanged ({diffResult.stats.unchangedParagraphs})</span>
              </label>
            )}
          </div>
        </div>

        {/* Body */}
        <div className="flex-1 overflow-y-auto rounded-xl border border-[#E7E7E4] bg-[#FAF9F6] p-4 font-serif text-[13px] leading-relaxed text-[#111110]">
          {viewMode === 'preview' ? (
            <div className="space-y-3 whitespace-pre-wrap">
              {snapshot.plainText.trim() || '(Empty snapshot)'}
            </div>
          ) : (
            <div className="space-y-2.5">
              {diffResult.paragraphs.length === 0 ? (
                <p className="text-center font-sans text-xs text-[#3A3A3A]/65 italic">
                  No text content to compare.
                </p>
              ) : (
                diffResult.paragraphs.map((para, idx) => {
                  if (para.status === 'unchanged' && collapseUnchanged) {
                    const prevWasCollapsed =
                      idx > 0 && diffResult.paragraphs[idx - 1]?.status === 'unchanged';
                    if (prevWasCollapsed) return null;
                    return (
                      <div
                        key={`${effectiveTarget}-collapse-${idx}`}
                        className="rounded border border-dashed border-[#E7E7E4] bg-white/60 px-3 py-1 font-sans text-[11px] text-[#3A3A3A]/55 italic"
                      >
                        … unchanged section(s) collapsed …
                      </div>
                    );
                  }

                  return (
                    <p
                      key={`${effectiveTarget}-${para.status}-${idx}`}
                      className={cn(
                        'rounded-md px-2.5 py-1.5',
                        para.status === 'added' && 'bg-emerald-50/70',
                        para.status === 'removed' && 'bg-rose-50/70',
                        para.status === 'modified' && 'bg-white',
                        para.status === 'unchanged' && 'text-[#3A3A3A]/85',
                      )}
                    >
                      {para.segments.map((seg, sIdx) => {
                        const segKey = `${idx}-${seg.type}-${sIdx}`;
                        if (seg.type === 'insert') {
                          return (
                            <ins
                              key={segKey}
                              className="rounded bg-emerald-100 px-0.5 text-emerald-900 underline decoration-emerald-500"
                            >
                              {seg.text}
                            </ins>
                          );
                        }
                        if (seg.type === 'delete') {
                          return (
                            <del
                              key={segKey}
                              className="rounded bg-rose-100 px-0.5 text-rose-800 line-through"
                            >
                              {seg.text}
                            </del>
                          );
                        }
                        return <span key={segKey}>{seg.text}</span>;
                      })}
                    </p>
                  );
                })
              )}
            </div>
          )}
        </div>
      </DialogBody>

      <DialogFooter className="items-center justify-between gap-2">
        <span className="text-xs text-[#3A3A3A]/65">
          Restoring automatically creates a pre-restore backup checkpoint first.
        </span>
        <div className="flex items-center gap-2">
          <Button variant="ghost" size="sm" onClick={handleClose}>
            Close
          </Button>
          {!confirmRestore ? (
            <Button variant="secondary" size="sm" onClick={() => setConfirmRestore(true)}>
              <RotateCcw size={13} aria-hidden="true" />
              <span>Restore This Version</span>
            </Button>
          ) : (
            <Button
              variant="primary"
              size="sm"
              onClick={() => {
                setConfirmRestore(false);
                onRestore(snapshot.id);
                handleClose();
              }}
            >
              Confirm Restore v{snapshot.versionNumber}
            </Button>
          )}
        </div>
      </DialogFooter>
    </DialogCard>
  );
}
