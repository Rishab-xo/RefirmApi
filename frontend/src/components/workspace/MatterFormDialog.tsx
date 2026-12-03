'use client';

import { X } from 'lucide-react';
import { useId, useState, type FormEvent } from 'react';
import { Dialog } from '@/components/ui/Dialog';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { createCaseProject, promoteWorkspace } from '@/lib/workspaces/api';
import { PERSPECTIVE_LABELS, type PartyPerspective } from '@/lib/workspaces/types';
import '@/styles/MatterWarRoomDashboard.css';

const MAX_TITLE = 200;
const MAX_CLIENT = 200;

interface MatterFormDialogProps {
  open: boolean;
  /** When set, the dialog saves this temporary/quick workspace as a matter instead of creating a new one. */
  promoteWorkspaceId?: string | null;
  onClose: () => void;
  /** Called with the id of the created or promoted matter. */
  onSaved: (workspaceId: string) => void;
}

export function MatterFormDialog({
  open,
  promoteWorkspaceId,
  onClose,
  onSaved,
}: MatterFormDialogProps) {
  const titleId = useId();
  return (
    <Dialog open={open} onClose={onClose} labelledBy={titleId} className="app-dialog">
      {open && (
        <MatterForm
          titleId={titleId}
          promoteWorkspaceId={promoteWorkspaceId ?? null}
          onClose={onClose}
          onSaved={onSaved}
        />
      )}
    </Dialog>
  );
}

function MatterForm({
  titleId,
  promoteWorkspaceId,
  onClose,
  onSaved,
}: {
  titleId: string;
  promoteWorkspaceId: string | null;
  onClose: () => void;
  onSaved: (workspaceId: string) => void;
}) {
  const client = useApiClient();
  const fieldId = useId();
  const [title, setTitle] = useState('');
  const [clientName, setClientName] = useState('');
  const [perspective, setPerspective] = useState<PartyPerspective>('CLAIMANT_PETITIONER');
  const [isSaving, setIsSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const isPromote = promoteWorkspaceId !== null;

  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    const caseTitle = title.trim();
    if (!caseTitle || isSaving) return;

    setIsSaving(true);
    setError(null);
    const input = {
      caseTitle,
      clientName: clientName.trim() || 'General Client',
      perspective,
    };
    try {
      if (isPromote) {
        await promoteWorkspace(client, promoteWorkspaceId, input);
        onSaved(promoteWorkspaceId);
      } else {
        const created = await createCaseProject(client, input);
        onSaved(created.workspaceId);
      }
    } catch (saveError) {
      setError(getErrorMessage(saveError));
      setIsSaving(false);
    }
  };

  return (
    <div className="modal-card-clean">
      <div className="modal-header-clean">
        <h3 id={titleId}>{isPromote ? 'Save as Matter' : 'Create New Matter'}</h3>
        <button type="button" className="btn-close-modal" onClick={onClose} aria-label="Close">
          <X size={18} aria-hidden="true" />
        </button>
      </div>
      <form onSubmit={handleSubmit} className="modal-form-clean">
        <div className="form-field-clean">
          <label htmlFor={`${fieldId}-title`}>Matter / Case Title</label>
          <input
            id={`${fieldId}-title`}
            type="text"
            placeholder="e.g. Commercial Lease Dispute & Injunction"
            value={title}
            maxLength={MAX_TITLE}
            onChange={(event) => setTitle(event.target.value)}
            required
            // eslint-disable-next-line jsx-a11y/no-autofocus -- focus moves into the dialog that just opened
            autoFocus
          />
        </div>
        <div className="form-field-clean">
          <label htmlFor={`${fieldId}-client`}>Client Name</label>
          <input
            id={`${fieldId}-client`}
            type="text"
            placeholder="e.g. Acme Corporation"
            value={clientName}
            maxLength={MAX_CLIENT}
            onChange={(event) => setClientName(event.target.value)}
          />
        </div>
        <div className="form-field-clean">
          <label htmlFor={`${fieldId}-perspective`}>Legal Perspective</label>
          <select
            id={`${fieldId}-perspective`}
            value={perspective}
            onChange={(event) => setPerspective(event.target.value as PartyPerspective)}
            style={{
              padding: '10px 14px',
              borderRadius: '8px',
              border: '1px solid #e4e4e7',
              fontSize: '14px',
              color: '#18181b',
            }}
          >
            {(Object.keys(PERSPECTIVE_LABELS) as PartyPerspective[]).map((value) => (
              <option key={value} value={value}>
                {PERSPECTIVE_LABELS[value]}
              </option>
            ))}
          </select>
        </div>

        {error && (
          <div className="delete-modal-error-banner" role="alert">
            {error}
          </div>
        )}

        <div className="modal-actions-clean">
          <button type="button" className="btn-cancel-clean" onClick={onClose}>
            Cancel
          </button>
          <button type="submit" className="btn-save-clean" disabled={isSaving || !title.trim()}>
            {isSaving ? 'Saving…' : isPromote ? 'Save Matter' : 'Create Matter'}
          </button>
        </div>
      </form>
    </div>
  );
}
