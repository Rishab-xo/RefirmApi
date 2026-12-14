'use client';

import { AlertTriangle, RefreshCw, Sparkles } from 'lucide-react';
import { useId, useState } from 'react';
import { AiProgress } from '@/components/ui/AiProgress';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogBody, DialogCard, DialogFooter, DialogHeader } from '@/components/ui/Dialog';
import { Textarea } from '@/components/ui/Field';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import { PrecedentSourceBadge } from './PrecedentBadges';
import type { WeaveSession } from './weaveSession';

interface WeavePrecedentPreviewDialogProps {
  session: WeaveSession | null;
  onClose: () => void;
  /** Applies exactly the (optionally edited) previewed text to the target block. */
  onApply: (approvedContent: string) => void;
  onRefresh: () => void;
}

/**
 * Preview → Apply for a surgical precedent weave. Cancel changes nothing on the server; Apply
 * stores exactly what the lawyer approved. A `409` keeps the canvas intact and offers a preview
 * rebuilt on the latest saved text.
 */
export function WeavePrecedentPreviewDialog({
  session,
  onClose,
  onApply,
  onRefresh,
}: WeavePrecedentPreviewDialogProps) {
  const titleId = useId();
  const busy = session?.phase === 'applying';
  return (
    <Dialog
      open={session !== null}
      onClose={busy ? () => undefined : onClose}
      labelledBy={titleId}
      className="app-dialog w-[min(820px,calc(100vw-32px))]"
    >
      {session && (
        <PreviewCard
          // A fresh preview (new base text) resets any edits made to the previous one.
          key={session.preview?.baseBlockHash ?? 'loading'}
          session={session}
          titleId={titleId}
          onClose={onClose}
          onApply={onApply}
          onRefresh={onRefresh}
        />
      )}
    </Dialog>
  );
}

function PreviewCard({
  session,
  titleId,
  onClose,
  onApply,
  onRefresh,
}: {
  session: WeaveSession;
  titleId: string;
  onClose: () => void;
  onApply: (approvedContent: string) => void;
  onRefresh: () => void;
}) {
  const { preview, phase, message } = session;
  const [editing, setEditing] = useState(false);
  const [draftText, setDraftText] = useState(preview?.proposedContent ?? '');
  const applying = phase === 'applying';
  const approved = editing ? draftText : (preview?.proposedContent ?? '');

  return (
    <DialogCard>
      <DialogHeader
        title={
          <span className="flex items-center gap-2.5">
            <Sparkles size={16} className="text-accent-600" aria-hidden="true" />
            <span>Weave precedents · {session.targetLabel}</span>
          </span>
        }
        titleId={titleId}
        onClose={applying ? undefined : onClose}
      />
      <DialogBody className="flex max-h-[64vh] flex-col gap-3 overflow-y-auto">
        {phase === 'conflict' && (
          <div
            className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-amber-300 bg-amber-50 p-2.5 text-xs text-amber-950"
            role="alert"
          >
            <span className="inline-flex items-center gap-1.5">
              <AlertTriangle size={13} aria-hidden="true" />
              <span>
                {message ?? 'This section changed since the preview.'} Your canvas was not changed.
              </span>
            </span>
            <Button size="sm" variant="secondary" onClick={onRefresh}>
              <RefreshCw size={12} aria-hidden="true" />
              <span>Refresh preview on latest text</span>
            </Button>
          </div>
        )}
        {phase === 'error' && message && (
          <div
            className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-danger-600/20 bg-danger-50 p-2.5 text-xs text-danger-700"
            role="alert"
          >
            <span>{message}</span>
            {!preview && (
              <Button size="sm" variant="secondary" onClick={onRefresh}>
                <RefreshCw size={12} aria-hidden="true" />
                <span>Try again</span>
              </Button>
            )}
          </div>
        )}

        {phase === 'loading' && (
          <div className="rounded-md bg-gray-50 px-3 py-4">
            <AiProgress label="Weaving the selected authorities into this section…" />
          </div>
        )}

        {preview && (
          <>
            {preview.crossReferenceWarning && (
              <p
                className="flex items-start gap-1.5 rounded-md border border-amber-300 bg-amber-50 p-2.5 text-xs text-amber-950"
                role="note"
              >
                <AlertTriangle size={13} className="mt-0.5 shrink-0" aria-hidden="true" />
                <span>{preview.crossReferenceWarning}</span>
              </p>
            )}

            <div className="grid gap-3 md:grid-cols-2">
              <section>
                <h3 className="mb-1 text-xs font-semibold text-gray-500">Current</h3>
                <div className="rounded-md border border-gray-200 bg-gray-50 p-3 text-sm">
                  <SafeMarkdown>{preview.originalContent || '_(empty)_'}</SafeMarkdown>
                </div>
              </section>
              <section>
                <div className="mb-1 flex items-center justify-between gap-2">
                  <h3 className="text-xs font-semibold text-accent-700">
                    {editing ? 'Your edited version' : 'Proposed'}
                  </h3>
                  <button
                    type="button"
                    className="text-xs font-medium text-accent-700 hover:underline disabled:opacity-50"
                    disabled={applying}
                    onClick={() => {
                      if (!editing) setDraftText(preview.proposedContent);
                      setEditing((value) => !value);
                    }}
                  >
                    {editing ? 'Show proposed' : 'Edit before applying'}
                  </button>
                </div>
                {editing ? (
                  <Textarea
                    className="min-h-[220px] font-mono text-xs"
                    aria-label="Edit the woven text before applying"
                    value={draftText}
                    disabled={applying}
                    onChange={(event) => setDraftText(event.target.value)}
                  />
                ) : (
                  <div className="rounded-md border border-accent-100 bg-accent-50/40 p-3 text-sm">
                    <SafeMarkdown>{preview.proposedContent}</SafeMarkdown>
                  </div>
                )}
              </section>
            </div>

            {preview.wovenAuthorities.length > 0 && (
              <section className="text-xs text-gray-700">
                <h3 className="mb-1 font-semibold">Authorities woven in</h3>
                <ul className="flex flex-col gap-1.5">
                  {preview.wovenAuthorities.map((authority) => (
                    <li key={authority.id} className="rounded-md border border-gray-200 p-2">
                      <div className="flex flex-wrap items-center gap-1.5">
                        <strong className="text-gray-900">{authority.title}</strong>
                        {authority.citation && <span>{authority.citation}</span>}
                        <PrecedentSourceBadge sourceType={authority.sourceType} />
                      </div>
                      {authority.excerpt && (
                        <p className="mt-1 line-clamp-3 text-gray-600">{authority.excerpt}</p>
                      )}
                    </li>
                  ))}
                </ul>
              </section>
            )}

            {preview.firewallWarnings.length > 0 && (
              <div className="text-xs text-amber-800" role="note">
                <h3 className="mb-1 font-semibold">Citation firewall</h3>
                <ul className="list-disc pl-4">
                  {preview.firewallWarnings.map((warning, index) => (
                    <li key={`${index}-${warning}`}>{warning}</li>
                  ))}
                </ul>
              </div>
            )}
          </>
        )}
      </DialogBody>
      <DialogFooter>
        <Button variant="secondary" size="sm" onClick={onClose} disabled={applying}>
          Cancel
        </Button>
        {preview && phase !== 'conflict' && (
          <Button
            variant="primary"
            size="sm"
            disabled={applying || !approved.trim()}
            onClick={() => onApply(approved)}
          >
            {applying ? 'Applying…' : 'Apply to section'}
          </Button>
        )}
      </DialogFooter>
    </DialogCard>
  );
}
