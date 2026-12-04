'use client';

import { X } from 'lucide-react';
import { useEffect, useRef, type ReactNode } from 'react';
import { cn } from '@/lib/cn';
import { Button } from './Button';

interface DrawerProps {
  open: boolean;
  onClose: () => void;
  labelledBy: string;
  className?: string;
  children: ReactNode;
}

/**
 * Right-hand slide-over drawer built on native <dialog> for focus trapping,
 * Escape dismissal, and backdrop click handling (§2.2).
 */
export function Drawer({ open, onClose, labelledBy, className, children }: DrawerProps) {
  const ref = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  return (
    // eslint-disable-next-line jsx-a11y/click-events-have-key-events, jsx-a11y/no-noninteractive-element-interactions
    <dialog
      ref={ref}
      className={cn('app-drawer-dialog', className)}
      aria-labelledby={labelledBy}
      onClose={onClose}
      onClick={(event) => {
        if (event.target === event.currentTarget) onClose();
      }}
    >
      {open && <div className="drawer-panel">{children}</div>}
    </dialog>
  );
}

export function DrawerHeader({
  title,
  titleId,
  subtitle,
  onClose,
  children,
}: {
  title: ReactNode;
  titleId: string;
  subtitle?: ReactNode;
  onClose: () => void;
  children?: ReactNode;
}) {
  return (
    <div className="drawer-panel-header">
      <div className="min-w-0 flex-1">
        <h2 id={titleId} className="dialog-title">
          {title}
        </h2>
        {subtitle && <div className="mt-1 text-sm text-gray-500">{subtitle}</div>}
        {children}
      </div>
      <Button variant="ghost" size="sm" iconOnly aria-label="Close panel" onClick={onClose}>
        <X size={16} aria-hidden="true" />
      </Button>
    </div>
  );
}

export function DrawerBody({ className, children }: { className?: string; children: ReactNode }) {
  return <div className={cn('drawer-panel-body', className)}>{children}</div>;
}
