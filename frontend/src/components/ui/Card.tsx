import type { HTMLAttributes, ReactNode } from 'react';
import { cn } from '@/lib/cn';

export interface CardProps extends HTMLAttributes<HTMLDivElement> {
  interactive?: boolean;
  children: ReactNode;
}

export function Card({ interactive = false, className, children, ...props }: CardProps) {
  return (
    <div className={cn('card', interactive && 'card-interactive', className)} {...props}>
      {children}
    </div>
  );
}

export interface SectionHeaderProps {
  title: ReactNode;
  badge?: ReactNode;
  action?: ReactNode;
  className?: string;
  headingId?: string;
}

export function SectionHeader({ title, badge, action, className, headingId }: SectionHeaderProps) {
  return (
    <div className={cn('section-header', className)}>
      <h2 id={headingId} className="section-header-title">
        <span>{title}</span>
        {badge}
      </h2>
      {action}
    </div>
  );
}
