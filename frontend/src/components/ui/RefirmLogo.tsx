import Link from 'next/link';
import { cn } from '@/lib/cn';

/**
 * Official 9x9 geometric broken-square REFIRM symbol from logo-symbol-black.png
 * & REFIRM-IDENTITY.pdf. Crisp at any size via currentColor.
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

export interface RefirmLogoProps {
  href?: string;
  ariaLabel?: string;
  tone?: 'dark' | 'light';
  /** Render the compact geometric symbol only (e.g. collapsed 56px sidebar rail). */
  collapsed?: boolean;
  className?: string;
  onClick?: () => void;
}

/**
 * Single reusable <RefirmLogo /> component used across Landing Navbar,
 * AppShell Sidebar, and Auth screens. Always renders the official symbol +
 * all-caps REFIRM wordmark.
 */
export function RefirmLogo({
  href = '/',
  ariaLabel = 'REFIRM home',
  tone = 'dark',
  collapsed = false,
  className,
  onClick,
}: RefirmLogoProps) {
  return (
    <Link
      href={href}
      aria-label={ariaLabel}
      className={cn(
        'font-display inline-flex items-center gap-2.5 text-lg font-semibold tracking-[0.06em] uppercase transition-opacity hover:opacity-85',
        tone === 'light' ? 'text-white' : 'text-[#111110]',
        className,
      )}
      onClick={onClick}
    >
      <RefirmMark className="h-[18px] w-[18px]" />
      {collapsed ? <span className="sr-only">REFIRM</span> : <span>REFIRM</span>}
    </Link>
  );
}
