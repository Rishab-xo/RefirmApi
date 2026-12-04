'use client';

import { X } from 'lucide-react';
import { useEffect, useRef, type ReactNode } from 'react';
import { cn } from '@/lib/cn';
import { Button } from './Button';

interface DialogProps {
  open: boolean;
  onClose: () => void;
  /** id of the element that labels the dialog (usually its heading). */
  labelledBy: string;
  className?: string;
  children: ReactNode;
}

/**
 * Modal dialog built on the native <dialog> element: focus is trapped and
 * restored by the browser, Escape closes it, and the rest of the page is inert.
 * Clicking the backdrop also closes it.
 */
export function Dialog({ open, onClose, labelledBy, className, children }: DialogProps) {
  const ref = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  return (
    // Backdrop clicks close the dialog; Escape is the keyboard equivalent (native <dialog>).
    // eslint-disable-next-line jsx-a11y/click-events-have-key-events, jsx-a11y/no-noninteractive-element-interactions
    <dialog
      ref={ref}
      className={className}
      aria-labelledby={labelledBy}
      onClose={onClose}
      onClick={(event) => {
        // A click whose target is the <dialog> itself landed on the backdrop.
        if (event.target === event.currentTarget) onClose();
      }}
    >
      {open && children}
    </dialog>
  );
}

export function DialogCard({ className, children }: { className?: string; children: ReactNode }) {
  return <div className={cn('dialog-card', className)}>{children}</div>;
}

export function DialogHeader({
  title,
  titleId,
  onClose,
}: {
  title: ReactNode;
  titleId: string;
  onClose?: () => void;
}) {
  return (
    <div className="dialog-header">
      <h2 id={titleId} className="dialog-title">
        {title}
      </h2>
      {onClose && (
        <Button variant="ghost" size="sm" iconOnly aria-label="Close dialog" onClick={onClose}>
          <X size={16} aria-hidden="true" />
        </Button>
      )}
    </div>
  );
}

export function DialogBody({ className, children }: { className?: string; children: ReactNode }) {
  return <div className={cn('dialog-body', className)}>{children}</div>;
}

export function DialogFooter({ className, children }: { className?: string; children: ReactNode }) {
  return <div className={cn('dialog-footer', className)}>{children}</div>;
}
