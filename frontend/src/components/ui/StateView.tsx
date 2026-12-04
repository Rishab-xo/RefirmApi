import { AlertCircle, Inbox, Loader2 } from 'lucide-react';
import type { ReactNode } from 'react';
import { cn } from '@/lib/cn';

export type StateViewKind = 'loading' | 'empty' | 'error';

export interface StateViewProps {
  kind: StateViewKind;
  title: string;
  text?: string;
  icon?: ReactNode;
  action?: ReactNode;
  compact?: boolean;
  accentIcon?: boolean;
  className?: string;
}

/**
 * Shared loading / empty / error presentation (§2.2).
 * Replaces ad-hoc empty/loading/error blocks across pages and studios.
 */
export function StateView({
  kind,
  title,
  text,
  icon,
  action,
  compact = false,
  accentIcon = false,
  className,
}: StateViewProps) {
  const defaultIcon =
    kind === 'loading' ? (
      <Loader2 size={24} className="spin" aria-hidden="true" />
    ) : kind === 'error' ? (
      <AlertCircle size={24} aria-hidden="true" />
    ) : (
      <Inbox size={24} aria-hidden="true" />
    );

  const role = kind === 'error' ? 'alert' : kind === 'loading' ? 'status' : undefined;

  return (
    <div
      className={cn('state-view', compact && 'state-view-compact', className)}
      role={role}
      aria-live={kind === 'loading' ? 'polite' : undefined}
    >
      <div
        className={cn(
          'state-view-icon',
          kind === 'error' && 'is-error',
          accentIcon && kind !== 'error' && 'is-accent',
        )}
        aria-hidden="true"
      >
        {icon ?? defaultIcon}
      </div>
      <div className="state-view-title">{title}</div>
      {text && <p className="state-view-text">{text}</p>}
      {action && <div className="state-view-actions">{action}</div>}
    </div>
  );
}
