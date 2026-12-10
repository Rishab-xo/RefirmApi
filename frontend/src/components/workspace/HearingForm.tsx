'use client';
import { useState, type FormEvent } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogCard, DialogHeader, DialogBody, DialogFooter } from '@/components/ui/Dialog';
import { Field, Input, Select } from '@/components/ui/Field';
import { apiPath, getErrorMessage, useApiClient } from '@/lib/api';
import type { WorkspaceSummaryItem as Matter } from '@/lib/workspaces/types';
export function HearingForm({
  matters,
  initial,
  onClose,
  onSaved,
}: {
  matters: Matter[];
  initial: string;
  onClose: () => void;
  onSaved: () => void;
}) {
  const [id, setId] = useState(initial);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const client = useApiClient();
  const matter = matters.find((m) => m.workspaceId === id);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!matter || busy) return;
    const data = new FormData(event.currentTarget);
    setBusy(true);
    setError('');
    try {
      const fields: Record<string, string> = {};
      for (const key of [
        'nextHearingDate',
        'courtName',
        'litigationStage',
        'caseNumber',
        'cnrNumber',
      ] as const) {
        const value = String(data.get(key) ?? '').trim();
        if (value && value !== matter[key]) fields[key] = value;
      }
      if (Object.keys(fields).length)
        await client.patch(apiPath`/workspaces/${id}/metadata`, fields);
      onSaved();
    } catch (err) {
      setError(getErrorMessage(err));
      setBusy(false);
    }
  }
  return (
    <Dialog open labelledBy="record-hearing" onClose={onClose}>
      <DialogCard>
        <DialogHeader title="Record hearing" titleId="record-hearing" onClose={onClose} />
        <form onSubmit={submit}>
          <DialogBody>
            <fieldset disabled={busy} className="grid gap-4">
              <Field label="Matter" htmlFor="hearing-matter">
                <Select
                  id="hearing-matter"
                  required
                  value={id}
                  onChange={(e) => {
                    setId(e.target.value);
                    setError('');
                  }}
                >
                  <option value="" disabled>
                    Select a matter
                  </option>
                  {matters.map((m) => (
                    <option key={m.workspaceId} value={m.workspaceId}>
                      {m.title || 'Untitled matter'}
                    </option>
                  ))}
                </Select>
              </Field>
              {matter && (
                <div key={id} className="grid gap-4">
                  <Field label="Next hearing date" htmlFor="hearing-date">
                    <Input
                      id="hearing-date"
                      type="date"
                      name="nextHearingDate"
                      required
                      defaultValue={matter.nextHearingDate || ''}
                    />
                  </Field>
                  {(
                    [
                      ['courtName', 'Court', 255],
                      ['litigationStage', 'Case stage', 64],
                      ['caseNumber', 'Case number', 128],
                      ['cnrNumber', 'CNR', 64],
                    ] as const
                  ).map(([name, label, max]) => (
                    <Field key={name} label={label} htmlFor={'hearing-' + name}>
                      <Input
                        id={'hearing-' + name}
                        name={name}
                        defaultValue={matter[name] || ''}
                        required={!!matter[name]}
                        maxLength={max}
                      />
                    </Field>
                  ))}
                </div>
              )}
              {error && (
                <p role="alert" className="text-sm text-red-800">
                  {error}
                </p>
              )}
            </fieldset>
          </DialogBody>
          <DialogFooter>
            <Button variant="secondary" onClick={onClose}>
              Cancel
            </Button>
            <Button type="submit" disabled={busy || !matter}>
              {busy ? 'Saving…' : 'Save hearing'}
            </Button>
          </DialogFooter>
        </form>
      </DialogCard>
    </Dialog>
  );
}
