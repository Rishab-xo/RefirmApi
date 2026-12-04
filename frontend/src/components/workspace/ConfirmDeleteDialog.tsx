'use client';

import { AlertTriangle, Loader2, Trash2 } from 'lucide-react';
import { useId, useState } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogBody, DialogCard, DialogFooter, DialogHeader } from '@/components/ui/Dialog';
import { getErrorMessage } from '@/lib/api';

export interface DeleteTarget {
  title: string;
  heading: string;
  warning: string;
  /** Performs the deletion; throw to show an error and keep the dialog open. */
  onConfirm: () => Promise<void> | void;
}

interface ConfirmDeleteDialogProps {
  target: DeleteTarget | null;
  onClose: () => void;
}

/** Confirmation for a permanent, irreversible deletion. */
export function ConfirmDeleteDialog({ target, onClose }: ConfirmDeleteDialogProps) {
  const titleId = useId();
  return (
    <Dialog open={target !== null} onClose={onClose} labelledBy={titleId} className="app-dialog">
      {target && <ConfirmDeleteBody target={target} titleId={titleId} onClose={onClose} />}
    </Dialog>
  );
}

function ConfirmDeleteBody({
  target,
  titleId,
  onClose,
}: {
  target: DeleteTarget;
  titleId: string;
  onClose: () => void;
}) {
  const [isDeleting, setIsDeleting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const confirm = async () => {
    setIsDeleting(true);
    setError(null);
    try {
      await target.onConfirm();
      onClose();
    } catch (deleteError) {
      setError(getErrorMessage(deleteError));
      setIsDeleting(false);
    }
  };

  return (
    <DialogCard>
      <DialogHeader
        title={
          <span className="flex items-center gap-3">
            <span
              className="inline-flex h-10 w-10 shrink-0 items-center justify-center rounded-full bg-danger-50 text-danger-600"
              aria-hidden="true"
            >
              <AlertTriangle size={20} />
            </span>
            <span>{target.heading}</span>
          </span>
        }
        titleId={titleId}
        onClose={isDeleting ? undefined : onClose}
      />

      <DialogBody>
        <p className="text-base leading-normal text-gray-700">
          Are you sure you want to delete{' '}
          <strong className="font-semibold break-words text-gray-900">
            &ldquo;{target.title}&rdquo;
          </strong>
          ?
        </p>
        <div className="rounded-md border-l-3 border-danger-600 bg-danger-50 px-3.5 py-2.5 text-sm leading-normal text-danger-700">
          {target.warning}
        </div>
        {error && (
          <div
            className="rounded-md border border-danger-600/20 bg-danger-50 px-3 py-2 text-sm text-danger-700"
            role="alert"
          >
            {error}
          </div>
        )}
      </DialogBody>

      <DialogFooter>
        <Button
          variant="secondary"
          size="sm"
          onClick={onClose}
          disabled={isDeleting}
          // eslint-disable-next-line jsx-a11y/no-autofocus -- focus moves into the dialog that just opened
          autoFocus
        >
          Cancel
        </Button>
        <Button variant="danger" size="sm" onClick={confirm} disabled={isDeleting}>
          {isDeleting ? (
            <>
              <Loader2 size={14} className="spin" aria-hidden="true" />
              <span>Deleting…</span>
            </>
          ) : (
            <>
              <Trash2 size={14} aria-hidden="true" />
              <span>Delete permanently</span>
            </>
          )}
        </Button>
      </DialogFooter>
    </DialogCard>
  );
}
