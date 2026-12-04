'use client';

import { Sparkles } from 'lucide-react';
import { useId, useState, type FormEvent } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogBody, DialogCard, DialogFooter, DialogHeader } from '@/components/ui/Dialog';
import { Field, Textarea } from '@/components/ui/Field';

const MAX_INSTRUCTION = 2000;

interface InstructionDialogProps {
  open: boolean;
  title: string;
  subtitle: string;
  label: string;
  placeholder: string;
  submitLabel: string;
  /** Whether an instruction is required to submit. */
  required: boolean;
  /** Show the "lock after" option (single-block refinement). */
  showLockOption?: boolean;
  onClose: () => void;
  onSubmit: (instruction: string, lockAfter: boolean) => Promise<void>;
}

/** Shared dialog for AI drafting instructions. */
export function InstructionDialog(props: InstructionDialogProps) {
  const titleId = useId();
  return (
    <Dialog
      open={props.open}
      onClose={props.onClose}
      labelledBy={titleId}
      className="app-dialog w-[min(540px,calc(100vw-32px))]"
    >
      {props.open && <InstructionForm {...props} titleId={titleId} />}
    </Dialog>
  );
}

function InstructionForm({
  titleId,
  title,
  subtitle,
  label,
  placeholder,
  submitLabel,
  required,
  showLockOption,
  onClose,
  onSubmit,
}: InstructionDialogProps & { titleId: string }) {
  const fieldId = useId();
  const [instruction, setInstruction] = useState('');
  const [lockAfter, setLockAfter] = useState(true);
  const [isSubmitting, setIsSubmitting] = useState(false);

  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    if (isSubmitting || (required && !instruction.trim())) return;
    setIsSubmitting(true);
    try {
      await onSubmit(instruction.trim(), lockAfter);
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <DialogCard>
      <DialogHeader
        title={
          <span className="flex items-center gap-2.5">
            <span
              className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-accent-50 text-accent-600"
              aria-hidden="true"
            >
              <Sparkles size={16} />
            </span>
            <span>{title}</span>
          </span>
        }
        titleId={titleId}
        onClose={isSubmitting ? undefined : onClose}
      />

      <form onSubmit={handleSubmit}>
        <DialogBody>
          <p className="text-sm text-gray-500">{subtitle}</p>
          <Field label={label} htmlFor={fieldId} required={required}>
            <Textarea
              id={fieldId}
              rows={4}
              placeholder={placeholder}
              maxLength={MAX_INSTRUCTION}
              value={instruction}
              onChange={(event) => setInstruction(event.target.value)}
              required={required}
              // eslint-disable-next-line jsx-a11y/no-autofocus -- focus moves into the dialog that just opened
              autoFocus
            />
          </Field>
          {showLockOption && (
            <label className="flex cursor-pointer items-center gap-2 text-sm text-gray-700">
              <input
                type="checkbox"
                className="h-4 w-4 rounded border-gray-300 text-accent-600"
                checked={lockAfter}
                onChange={(event) => setLockAfter(event.target.checked)}
              />
              <span>Lock this block after refinement (protects it from batch re-drafting)</span>
            </label>
          )}
        </DialogBody>

        <DialogFooter>
          <Button variant="secondary" size="sm" onClick={onClose} disabled={isSubmitting}>
            Cancel
          </Button>
          <Button
            type="submit"
            variant="primary"
            size="sm"
            disabled={isSubmitting || (required && !instruction.trim())}
          >
            {isSubmitting ? 'Working…' : submitLabel}
          </Button>
        </DialogFooter>
      </form>
    </DialogCard>
  );
}
