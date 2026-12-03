'use client';

import { AlertTriangle, Loader2, Trash2, X } from 'lucide-react';
import { useId, useState } from 'react';
import { Dialog } from '@/components/ui/Dialog';
import { getErrorMessage } from '@/lib/api';
import '@/styles/WorkspacePage.css';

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
    <div className="delete-modal-card">
      <div className="delete-modal-header">
        <div className="delete-modal-icon-badge" aria-hidden="true">
          <AlertTriangle size={20} className="delete-modal-warning-icon" />
        </div>
        <button
          type="button"
          className="btn-modal-close"
          onClick={onClose}
          disabled={isDeleting}
          aria-label="Close"
        >
          <X size={16} aria-hidden="true" />
        </button>
      </div>

      <div className="delete-modal-body">
        <h3 id={titleId} className="delete-modal-title">
          {target.heading}
        </h3>
        <p className="delete-modal-description">
          Are you sure you want to delete{' '}
          <strong className="delete-modal-target-name">&ldquo;{target.title}&rdquo;</strong>?
        </p>
        <div className="delete-modal-warning-box">
          <p className="delete-modal-warning-text">{target.warning}</p>
        </div>
        {error && (
          <div className="delete-modal-error-banner" role="alert">
            {error}
          </div>
        )}
      </div>

      <div className="delete-modal-actions">
        <button
          type="button"
          className="btn-cancel-clean"
          onClick={onClose}
          disabled={isDeleting}
          // eslint-disable-next-line jsx-a11y/no-autofocus -- focus moves into the dialog that just opened
          autoFocus
        >
          Cancel
        </button>
        <button type="button" className="btn-danger-clean" onClick={confirm} disabled={isDeleting}>
          {isDeleting ? (
            <>
              <Loader2 size={14} className="spin" aria-hidden="true" />
              <span>Deleting…</span>
            </>
          ) : (
            <>
              <Trash2 size={14} aria-hidden="true" />
              <span>Delete Permanently</span>
            </>
          )}
        </button>
      </div>
    </div>
  );
}
