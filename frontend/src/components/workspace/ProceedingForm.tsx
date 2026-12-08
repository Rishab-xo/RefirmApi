'use client';
import { useState, type FormEvent } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogCard, DialogHeader, DialogBody, DialogFooter } from '@/components/ui/Dialog';
import { Field, Input, Select } from '@/components/ui/Field';
import { getErrorMessage, useApiClient, apiPath } from '@/lib/api';
import type { WorkspaceSummaryItem } from '@/lib/workspaces/types';
import {
  emptyCase,
  listingNames,
  deadlineNames,
  type TrackedCase,
  type CaseDetails,
} from './tracking';

export function ProceedingForm({
  record,
  matters,
  scope,
  onClose,
  onSaved,
  deadline = false,
}: {
  record?: TrackedCase;
  matters: WorkspaceSummaryItem[];
  scope: string | null;
  onClose: () => void;
  onSaved: () => void;
  deadline?: boolean;
}) {
  const client = useApiClient(),
    initial = record?.details ?? emptyCase;
  const [listing, setListing] = useState(initial.listing),
    [hearingDate, setHearingDate] = useState(initial.nextHearingDate ?? ''),
    [busy, setBusy] = useState(false),
    [error, setError] = useState('');
  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    if (busy) return;
    const data = new FormData(e.currentTarget),
      field = (k: string) => String(data.get(k) ?? '').trim();
    setBusy(true);
    setError('');
    try {
      if (deadline && record) {
        await client.post(apiPath`/case-tracking/${record.id}/deadlines`, {
          title: field('obligation'),
          due: field('due'),
          kind: field('kind'),
        });
      } else {
        const details = {
          ...initial,
          ...Object.fromEntries(Object.keys(emptyCase).map((key) => [key, field(key)])),
          nextHearingDate: field('nextHearingDate') || null,
          prepared: data.has('prepared'),
          listing,
        };
        const body = {
          workspaceId: record?.workspaceId || field('workspaceId') || null,
          version: record?.version,
          details,
        };
        if (record) await client.put(apiPath`/case-tracking/${record.id}`, body);
        else await client.post('/case-tracking', body);
      }
      onSaved();
    } catch (err) {
      setError(getErrorMessage(err));
      setBusy(false);
    }
  }
  const textField = (name: keyof CaseDetails, label: string, required = false) => (
    <Field htmlFor={'ct-' + name} label={label}>
      <Input
        key={['source', 'item', 'hall'].includes(name) ? hearingDate : name}
        id={'ct-' + name}
        name={name}
        defaultValue={
          ['source', 'item', 'hall'].includes(name) &&
          hearingDate !== (initial.nextHearingDate ?? '')
            ? ''
            : String(initial[name] ?? '')
        }
        maxLength={512}
        required={required}
      />
    </Field>
  );
  return (
    <Dialog open labelledBy="ct-dialog" onClose={onClose}>
      <DialogCard>
        <DialogHeader
          titleId="ct-dialog"
          title={deadline ? 'Add deadline' : record ? 'Update proceeding' : 'Track a case'}
          onClose={onClose}
        />
        <form onSubmit={submit}>
          <DialogBody>
            <fieldset disabled={busy} className="grid max-h-[60vh] gap-3 overflow-y-auto px-1">
              {deadline ? (
                <>
                  <p>{initial.title}</p>
                  <Field label="Obligation" htmlFor="ct-ob">
                    <Input id="ct-ob" name="obligation" required maxLength={512} />
                  </Field>
                  <Field label="Due date" htmlFor="ct-due">
                    <Input id="ct-due" type="date" name="due" required />
                  </Field>
                  <Field label="Deadline type" htmlFor="ct-kind">
                    <Select id="ct-kind" name="kind">
                      {Object.entries(deadlineNames).map(([v, l]) => (
                        <option key={v} value={v}>
                          {l}
                        </option>
                      ))}
                    </Select>
                  </Field>
                </>
              ) : (
                <>
                  {textField('title', 'Case title', true)}
                  {!record && (
                    <Field label="Linked matter" htmlFor="ct-matter">
                      <Select id="ct-matter" name="workspaceId" defaultValue={scope ?? ''}>
                        <option value="">Independent watch</option>
                        {matters.map((m) => (
                          <option key={m.workspaceId} value={m.workspaceId}>
                            {m.title}
                          </option>
                        ))}
                      </Select>
                    </Field>
                  )}
                  {textField('courtName', 'Court', true)}
                  <div className="grid grid-cols-2 gap-3">
                    {textField('caseNumber', 'Case number')}
                    {textField('cnrNumber', 'CNR')}
                  </div>
                  <Field htmlFor="ct-date" label="Next hearing date">
                    <Input
                      id="ct-date"
                      name="nextHearingDate"
                      type="date"
                      value={hearingDate}
                      onChange={(e) => {
                        setHearingDate(e.target.value);
                        setListing('UNVERIFIED');
                      }}
                      required={listing !== 'UNVERIFIED'}
                    />
                  </Field>
                  {textField('stage', 'Hearing purpose or stage')}
                  <Field label="Listing evidence" htmlFor="ct-list">
                    <Select
                      id="ct-list"
                      value={listing}
                      onChange={(e) => setListing(e.target.value as CaseDetails['listing'])}
                    >
                      {Object.entries(listingNames).map(([v, l]) => (
                        <option key={v} value={v}>
                          {v === 'UNVERIFIED' ? 'Listing unverified' : l}
                        </option>
                      ))}
                    </Select>
                  </Field>
                  <div className="grid grid-cols-2 gap-3">
                    {textField('hall', 'Hall or bench')}
                    {textField('item', 'Item number')}
                  </div>
                  {textField('source', 'Source reference', listing !== 'UNVERIFIED')}
                  {textField('advocate', 'Responsible advocate')}
                  <label>
                    <input
                      type="checkbox"
                      name="prepared"
                      key={hearingDate}
                      defaultChecked={
                        hearingDate === (initial.nextHearingDate ?? '') && initial.prepared
                      }
                    />{' '}
                    Hearing preparation complete
                  </label>
                </>
              )}
              {error && <p role="alert">{error}</p>}
            </fieldset>
          </DialogBody>
          <DialogFooter>
            <Button variant="secondary" onClick={onClose}>
              Cancel
            </Button>
            <Button type="submit" disabled={busy}>
              {busy ? 'Saving…' : 'Save'}
            </Button>
          </DialogFooter>
        </form>
      </DialogCard>
    </Dialog>
  );
}
