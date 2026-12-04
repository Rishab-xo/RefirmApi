'use client';

import { useId, useState, type FormEvent } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogBody, DialogCard, DialogFooter, DialogHeader } from '@/components/ui/Dialog';
import { Field, Input, Select } from '@/components/ui/Field';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { createCaseProject, promoteWorkspace } from '@/lib/workspaces/api';
import { PERSPECTIVE_LABELS, type PartyPerspective } from '@/lib/workspaces/types';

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
    <DialogCard>
      <DialogHeader
        title={isPromote ? 'Save as matter' : 'Create new matter'}
        titleId={titleId}
        onClose={onClose}
      />
      <form onSubmit={handleSubmit}>
        <DialogBody>
          <Field label="Matter / Case Title" htmlFor={`${fieldId}-title`} required>
            <Input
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
          </Field>

          <Field label="Client Name" htmlFor={`${fieldId}-client`}>
            <Input
              id={`${fieldId}-client`}
              type="text"
              placeholder="e.g. Acme Corporation"
              value={clientName}
              maxLength={MAX_CLIENT}
              onChange={(event) => setClientName(event.target.value)}
            />
          </Field>

          <Field label="Legal Perspective" htmlFor={`${fieldId}-perspective`}>
            <Select
              id={`${fieldId}-perspective`}
              value={perspective}
              onChange={(event) => setPerspective(event.target.value as PartyPerspective)}
            >
              {(Object.keys(PERSPECTIVE_LABELS) as PartyPerspective[]).map((value) => (
                <option key={value} value={value}>
                  {PERSPECTIVE_LABELS[value]}
                </option>
              ))}
            </Select>
          </Field>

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
          <Button variant="secondary" size="sm" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" variant="primary" size="sm" disabled={isSaving || !title.trim()}>
            {isSaving ? 'Saving…' : isPromote ? 'Save Matter' : 'Create Matter'}
          </Button>
        </DialogFooter>
      </form>
    </DialogCard>
  );
}
