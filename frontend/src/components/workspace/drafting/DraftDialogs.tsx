'use client';

import { Sparkles, X } from 'lucide-react';
import { useId, useState, type FormEvent } from 'react';
import { Dialog } from '@/components/ui/Dialog';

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
      className="app-dialog ai-dialog"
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
    <div className="ai-modal-container">
      <div className="ai-modal-header">
        <div className="ai-modal-title">
          <Sparkles size={20} color="#f59e0b" aria-hidden="true" />
          <div>
            <h3 id={titleId}>{title}</h3>
            <p>{subtitle}</p>
          </div>
        </div>
        <button
          type="button"
          className="btn-modal-close"
          onClick={onClose}
          aria-label="Close"
          disabled={isSubmitting}
        >
          <X size={18} aria-hidden="true" />
        </button>
      </div>

      <form onSubmit={handleSubmit}>
        <div className="ai-modal-body">
          <div className="ai-directive-field">
            <label htmlFor={fieldId}>{label}</label>
            <textarea
              id={fieldId}
              className="ai-directive-textarea"
              rows={4}
              placeholder={placeholder}
              maxLength={MAX_INSTRUCTION}
              value={instruction}
              onChange={(event) => setInstruction(event.target.value)}
              required={required}
              // eslint-disable-next-line jsx-a11y/no-autofocus -- focus moves into the dialog that just opened
              autoFocus
            />
          </div>
          {showLockOption && (
            <label className="form-checkbox-row">
              <input
                type="checkbox"
                checked={lockAfter}
                onChange={(event) => setLockAfter(event.target.checked)}
              />
              <span>Lock this block after refinement (protects it from batch re-drafting)</span>
            </label>
          )}
        </div>

        <div className="ai-modal-footer">
          <button
            type="button"
            className="btn-modal-cancel"
            onClick={onClose}
            disabled={isSubmitting}
          >
            Cancel
          </button>
          <button
            type="submit"
            className="btn-modal-submit"
            disabled={isSubmitting || (required && !instruction.trim())}
          >
            {isSubmitting ? 'Working…' : submitLabel}
          </button>
        </div>
      </form>
    </div>
  );
}
