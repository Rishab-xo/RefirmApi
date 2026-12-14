'use client';

import { useId, useState } from 'react';
import { Button, type ButtonVariant } from '@/components/ui/Button';
import { Input, Textarea } from '@/components/ui/Field';
import { normalizeCounselCitation } from '@/lib/drafting/precedentWeave';
import type { CounselCitationInput } from '@/lib/drafting/types';

export interface CounselCitationAction {
  label: string;
  variant?: ButtonVariant;
  onSelect: (citation: CounselCitationInput) => Promise<void> | void;
}

interface CounselCitationFormProps {
  actions: CounselCitationAction[];
  disabled?: boolean;
  initialCaseTitle?: string;
  /** Called after an action completes without throwing. */
  onDone?: () => void;
}

/**
 * Inline (no modal) form for a counsel-supplied authority: case title and citation are required,
 * the short ratio is optional. The authority is always tagged `COUNSEL_SUPPLIED` by the server.
 */
export function CounselCitationForm({
  actions,
  disabled = false,
  initialCaseTitle = '',
  onDone,
}: CounselCitationFormProps) {
  const idPrefix = useId();
  const [caseTitle, setCaseTitle] = useState(initialCaseTitle);
  const [citation, setCitation] = useState('');
  const [ratio, setRatio] = useState('');
  const [busy, setBusy] = useState(false);
  const normalized = normalizeCounselCitation({ caseTitle, citation, twoLineRatio: ratio });

  const run = async (action: CounselCitationAction) => {
    if (!normalized || busy) return;
    setBusy(true);
    try {
      await action.onSelect(normalized);
      setCaseTitle('');
      setCitation('');
      setRatio('');
      onDone?.();
    } catch {
      // The action reports its own error; keep the typed values so nothing is lost.
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="flex flex-col gap-2">
      <div className="flex flex-col gap-1">
        <label className="text-xs font-semibold text-gray-700" htmlFor={`${idPrefix}-title`}>
          Case title <span className="text-danger-600">*</span>
        </label>
        <Input
          id={`${idPrefix}-title`}
          className="h-8 text-sm"
          maxLength={300}
          value={caseTitle}
          placeholder="e.g. Arnesh Kumar v. State of Bihar"
          onChange={(event) => setCaseTitle(event.target.value)}
        />
      </div>
      <div className="flex flex-col gap-1">
        <label className="text-xs font-semibold text-gray-700" htmlFor={`${idPrefix}-citation`}>
          Citation <span className="text-danger-600">*</span>
        </label>
        <Input
          id={`${idPrefix}-citation`}
          className="h-8 text-sm"
          maxLength={200}
          value={citation}
          placeholder="e.g. (2014) 8 SCC 273"
          onChange={(event) => setCitation(event.target.value)}
        />
      </div>
      <div className="flex flex-col gap-1">
        <label className="text-xs font-semibold text-gray-700" htmlFor={`${idPrefix}-ratio`}>
          Ratio (optional, up to two lines)
        </label>
        <Textarea
          id={`${idPrefix}-ratio`}
          className="min-h-0 text-sm"
          rows={2}
          maxLength={400}
          value={ratio}
          onChange={(event) => setRatio(event.target.value)}
        />
      </div>
      <p className="text-xs text-gray-500">
        Saved as counsel-supplied. It is never shown as SC-verified.
      </p>
      <div className="flex flex-wrap gap-2">
        {actions.map((action) => (
          <Button
            key={action.label}
            type="button"
            size="sm"
            variant={action.variant ?? 'secondary'}
            disabled={disabled || busy || !normalized}
            onClick={() => void run(action)}
          >
            {action.label}
          </Button>
        ))}
      </div>
    </div>
  );
}
