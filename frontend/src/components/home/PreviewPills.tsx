'use client';

import { useState } from 'react';
import { cn } from '@/lib/cn';

interface PreviewPillsProps {
  options: readonly string[];
  defaultValue: string;
  className?: string;
  label: string;
  /** Optional extra content rendered after a pill's label (e.g. a count). */
  suffixes?: Readonly<Record<string, React.ReactNode>>;
}

/** Toggleable pill row used inside the marketing preview mock-ups. */
export function PreviewPills({
  options,
  defaultValue,
  className,
  label,
  suffixes,
}: PreviewPillsProps) {
  const [active, setActive] = useState(defaultValue);

  return (
    <div className={cn('tabs', className)} role="group" aria-label={label}>
      {options.map((option) => {
        const isSelected = active === option;
        return (
          <button
            key={option}
            type="button"
            className={cn('tab text-xs', isSelected && 'is-active')}
            aria-pressed={isSelected}
            onClick={() => setActive(option)}
          >
            {option}
            {suffixes?.[option]}
          </button>
        );
      })}
    </div>
  );
}
