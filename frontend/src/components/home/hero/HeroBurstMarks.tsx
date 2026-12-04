import { cn } from '@/lib/cn';

/**
 * Three wider-fanned rounded dark charcoal (#232323) accent burst strokes
 * placed cleanly outside the top-left corner of the frosted glass REFIRM chip.
 */
export function HeroBurstMarks({ className }: { className?: string }) {
  return (
    <svg
      viewBox="0 0 48 48"
      fill="none"
      stroke="currentColor"
      strokeWidth="2.8"
      strokeLinecap="round"
      className={cn('h-11 w-11 text-[#232323] sm:h-12 sm:w-12', className)}
      aria-hidden="true"
    >
      <path d="M31 5L35 20" />
      <path d="M13 14L25 25" />
      <path d="M5 33L20 33" />
    </svg>
  );
}
