'use client';

import { Sparkles } from 'lucide-react';
import { useId, useState } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogBody, DialogCard, DialogFooter, DialogHeader } from '@/components/ui/Dialog';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import type { BlockCommandResponse } from '@/lib/drafting/types';

export interface BlockCommandPreview {
  response: BlockCommandResponse;
  blockTitle: string | null;
  commandLabel: string;
}

interface BlockCommandPreviewDialogProps {
  preview: BlockCommandPreview | null;
  onClose: () => void;
  /** Persists exactly the previewed content. */
  onApply: (preview: BlockCommandPreview) => Promise<void>;
}

/**
 * Preview → Apply for server block commands. Apply saves the previewed text itself; it never
 * re-runs the model, so what the lawyer approves is exactly what is stored.
 */
export function BlockCommandPreviewDialog({
  preview,
  onClose,
  onApply,
}: BlockCommandPreviewDialogProps) {
  const titleId = useId();
  return (
    <Dialog
      open={preview !== null}
      onClose={onClose}
      labelledBy={titleId}
      className="app-dialog w-[min(760px,calc(100vw-32px))]"
    >
      {preview && (
        <PreviewCard preview={preview} titleId={titleId} onClose={onClose} onApply={onApply} />
      )}
    </Dialog>
  );
}

function PreviewCard({
  preview,
  titleId,
  onClose,
  onApply,
}: {
  preview: BlockCommandPreview;
  titleId: string;
  onClose: () => void;
  onApply: (preview: BlockCommandPreview) => Promise<void>;
}) {
  const [applying, setApplying] = useState(false);
  const { response } = preview;
  const unchanged = response.proposedContent.trim() === response.originalContent.trim();
  const blocked = response.noVerifiedPrecedentsFound || unchanged;
  const stripped = response.firewallAudit?.unverifiedCitationsStripped ?? 0;
  const flaggedDocs = response.firewallAudit?.unverifiedDocumentsFlagged ?? 0;

  const apply = async () => {
    if (applying || blocked) return;
    setApplying(true);
    try {
      await onApply(preview);
    } finally {
      setApplying(false);
    }
  };

  return (
    <DialogCard>
      <DialogHeader
        title={
          <span className="flex items-center gap-2.5">
            <Sparkles size={16} className="text-accent-600" aria-hidden="true" />
            <span>
              {preview.commandLabel}
              {preview.blockTitle ? ` · ${preview.blockTitle}` : ''}
            </span>
          </span>
        }
        titleId={titleId}
        onClose={applying ? undefined : onClose}
      />
      <DialogBody className="max-h-[60vh] overflow-y-auto">
        {response.noVerifiedPrecedentsFound ? (
          <p className="text-sm text-gray-700" role="status">
            {response.message ?? 'No verified precedent matched this section. Nothing was changed.'}
          </p>
        ) : unchanged ? (
          <p className="text-sm text-gray-700" role="status">
            {response.proposedSelection !== null
              ? 'The selected text could not be located in the saved section, so nothing would change. Try again without a selection.'
              : 'The AI proposed no changes to this section.'}
          </p>
        ) : (
          <div className="grid gap-3 md:grid-cols-2">
            <section>
              <h3 className="mb-1 text-xs font-semibold text-gray-500">Current</h3>
              <div className="rounded-md border border-gray-200 bg-gray-50 p-3 text-sm">
                <SafeMarkdown>{response.originalContent || '_(empty)_'}</SafeMarkdown>
              </div>
            </section>
            <section>
              <h3 className="mb-1 text-xs font-semibold text-accent-700">Proposed</h3>
              <div className="rounded-md border border-accent-100 bg-accent-50/40 p-3 text-sm">
                <SafeMarkdown>{response.proposedContent}</SafeMarkdown>
              </div>
            </section>
          </div>
        )}

        {response.insertedCitations.length > 0 && (
          <div className="text-xs text-gray-700">
            <h3 className="mb-1 font-semibold">Verified authorities cited</h3>
            <ul className="list-disc pl-4">
              {response.insertedCitations.map((citation) => (
                <li key={citation.authorityId}>
                  {citation.caseTitle}
                  {citation.primaryCitation ? ` (${citation.primaryCitation})` : ''}
                  {citation.goodLawStatus ? ` · ${citation.goodLawStatus}` : ''}
                </li>
              ))}
            </ul>
          </div>
        )}
        {(stripped > 0 || flaggedDocs > 0) && (
          <p className="text-xs text-amber-800" role="note">
            Citation firewall removed {stripped} unverified citation(s) and flagged {flaggedDocs}{' '}
            unverified document reference(s).
          </p>
        )}
      </DialogBody>
      <DialogFooter>
        <Button variant="secondary" size="sm" onClick={onClose} disabled={applying}>
          {blocked ? 'Close' : 'Discard'}
        </Button>
        {!blocked && (
          <Button variant="primary" size="sm" onClick={() => void apply()} disabled={applying}>
            {applying ? 'Applying…' : 'Apply to section'}
          </Button>
        )}
      </DialogFooter>
    </DialogCard>
  );
}
