'use client';

import { ArrowRight, Pin } from 'lucide-react';
import Link from 'next/link';
import { useCallback, useId, useState } from 'react';
import { Button } from '@/components/ui/Button';
import { Select } from '@/components/ui/Field';
import { useToast } from '@/components/ui/Toast';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { listDrafts, pinPrecedent } from '@/lib/drafting/api';
import { listWorkspaces } from '@/lib/workspaces/api';
import { workspaceHref } from '@/lib/workspaces/view';

interface AddToMatterControlProps {
  authorityId: string;
  caseTitle: string;
}

/**
 * Library → matter: pins a verified judgment to a matter, optionally queued on one draft as
 * ready-to-weave. Nothing is rewritten from here; weaving happens inside the draft (Preview → Apply).
 */
export function AddToMatterControl({ authorityId, caseTitle }: AddToMatterControlProps) {
  const client = useApiClient();
  const showToast = useToast();
  const idPrefix = useId();
  const [open, setOpen] = useState(false);
  const [workspaceId, setWorkspaceId] = useState('');
  const [draftId, setDraftId] = useState('');
  const [busy, setBusy] = useState(false);
  const [queued, setQueued] = useState<{ workspaceId: string; draftId: string } | null>(null);

  const workspacesFetcher = useCallback(
    (signal: AbortSignal) => listWorkspaces(client, signal),
    [client],
  );
  const workspaces = useAsyncResource(open ? workspacesFetcher : null);

  const draftsFetcher = useCallback(
    (signal: AbortSignal) => listDrafts(client, workspaceId, signal),
    [client, workspaceId],
  );
  const drafts = useAsyncResource(open && workspaceId ? draftsFetcher : null);

  const submit = async () => {
    if (!workspaceId || busy) return;
    setBusy(true);
    try {
      await pinPrecedent(client, workspaceId, { authorityId, draftId: draftId || null });
      if (draftId) {
        setQueued({ workspaceId, draftId });
        showToast(`Queued “${caseTitle}” for the draft`);
      } else {
        setQueued(null);
        showToast(`Pinned “${caseTitle}” to the matter`);
      }
    } catch (error) {
      showToast(`Not added: ${getErrorMessage(error)}`);
    } finally {
      setBusy(false);
    }
  };

  if (!open) {
    return (
      <Button variant="secondary" size="sm" onClick={() => setOpen(true)}>
        <Pin size={14} aria-hidden="true" />
        <span>Add to matter</span>
      </Button>
    );
  }

  return (
    <div className="flex w-full flex-col gap-2 rounded-xl border border-[#E7E7E4] bg-[#FAF9F6] p-3 text-sm">
      <div className="flex flex-wrap items-end gap-2">
        <label className="flex min-w-[180px] flex-1 flex-col gap-1" htmlFor={`${idPrefix}-matter`}>
          <span className="text-xs font-semibold text-gray-700">Matter</span>
          <Select
            id={`${idPrefix}-matter`}
            className="h-9 text-sm"
            value={workspaceId}
            disabled={workspaces.loading || busy}
            onChange={(event) => {
              setWorkspaceId(event.target.value);
              setDraftId('');
              setQueued(null);
            }}
          >
            <option value="">{workspaces.loading ? 'Loading matters…' : 'Choose a matter'}</option>
            {(workspaces.data ?? []).map((ws) => (
              <option key={ws.workspaceId} value={ws.workspaceId}>
                {ws.title || ws.linkedMatterTitle || 'Untitled matter'}
              </option>
            ))}
          </Select>
        </label>
        <label className="flex min-w-[180px] flex-1 flex-col gap-1" htmlFor={`${idPrefix}-draft`}>
          <span className="text-xs font-semibold text-gray-700">Queue to draft (optional)</span>
          <Select
            id={`${idPrefix}-draft`}
            className="h-9 text-sm"
            value={draftId}
            disabled={!workspaceId || drafts.loading || busy}
            onChange={(event) => {
              setDraftId(event.target.value);
              setQueued(null);
            }}
          >
            <option value="">Matter only</option>
            {(drafts.data ?? []).map((draft) => (
              <option key={draft.draftId} value={draft.draftId}>
                {draft.title}
              </option>
            ))}
          </Select>
        </label>
      </div>
      {(workspaces.error || drafts.error) && (
        <p className="text-xs text-danger-700" role="alert">
          {workspaces.error ?? drafts.error}
        </p>
      )}
      <div className="flex flex-wrap items-center gap-2">
        <Button
          variant="primary"
          size="sm"
          disabled={!workspaceId || busy}
          onClick={() => void submit()}
        >
          {busy ? 'Saving…' : draftId ? 'Queue to draft' : 'Add to matter'}
        </Button>
        <Button variant="ghost" size="sm" disabled={busy} onClick={() => setOpen(false)}>
          Close
        </Button>
        {queued && (
          <Link
            href={workspaceHref(queued.workspaceId, 'drafting', { draftId: queued.draftId })}
            className="inline-flex items-center gap-1 text-xs font-semibold text-accent-700 hover:underline"
          >
            <span>Open draft to weave</span>
            <ArrowRight size={12} aria-hidden="true" />
          </Link>
        )}
      </div>
    </div>
  );
}
