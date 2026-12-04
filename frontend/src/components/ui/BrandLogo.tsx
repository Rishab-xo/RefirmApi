import Link from 'next/link';
import { cn } from '@/lib/cn';

/**
 * Geometric 9x9 REFIRM symbol from logo-symbol-black.png & REFIRM-IDENTITY.pdf.
 * Renders cleanly at any scale via currentColor on light or dark surfaces.
 */
export function RefirmMark({ className }: { className?: string }) {
  return (
    <svg
      className={cn('h-5 w-5 shrink-0', className)}
      viewBox="0 0 9 9"
      fill="currentColor"
      aria-hidden="true"
    >
      <rect x="0" y="0" width="2" height="2" />
      <path d="M3 0H7A2 2 0 0 1 9 2V6H7V2H3V0Z" />
      <path d="M0 3H2V7H6V9H2A2 2 0 0 1 0 7V3Z" />
      <rect x="7" y="7" width="2" height="2" />
    </svg>
  );
}

/** Shared REFIRM symbol + uppercase wordmark used in both public and workspace headers (F3). */
export function BrandLogo({
  href = '/',
  ariaLabel = 'Refirm home',
  tone = 'dark',
  className,
  onClick,
}: {
  href?: string;
  ariaLabel?: string;
  tone?: 'dark' | 'light';
  className?: string;
  onClick?: () => void;
}) {
  return (
    <Link
      href={href}
      aria-label={ariaLabel}
      className={cn(
        'font-display inline-flex items-center gap-2.5 text-lg font-semibold tracking-[0.06em] uppercase',
        tone === 'light' ? 'text-white' : 'text-gray-900',
        className,
      )}
      onClick={onClick}
    >
      <RefirmMark className="h-[18px] w-[18px]" />
      <span>REFIRM</span>
    </Link>
  );
}
