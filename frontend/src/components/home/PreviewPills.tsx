'use client';

import { useState } from 'react';

interface PreviewPillsProps {
  options: readonly string[];
  defaultValue: string;
  /** Wrapper class, e.g. `authorities-tabs-pills` or `catalog-tabs-row`. */
  className: string;
  /** Class applied to each pill; `active` is appended to the selected one. */
  pillClassName: string;
  label: string;
  /** Optional extra content rendered after a pill's label (e.g. a count). */
  suffixes?: Readonly<Record<string, React.ReactNode>>;
}

/** Toggleable pill row used inside the marketing preview mock-ups. */
export function PreviewPills({
  options,
  defaultValue,
  className,
  pillClassName,
  label,
  suffixes,
}: PreviewPillsProps) {
  const [active, setActive] = useState(defaultValue);

  return (
    <div className={className} role="group" aria-label={label}>
      {options.map((option) => (
        <button
          key={option}
          type="button"
          className={`${pillClassName}${active === option ? ' active' : ''}`}
          aria-pressed={active === option}
          onClick={() => setActive(option)}
        >
          {option}
          {suffixes?.[option]}
        </button>
      ))}
    </div>
  );
}
