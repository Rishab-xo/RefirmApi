import { Check, FileText } from 'lucide-react';
import Link from 'next/link';
import { cn } from '@/lib/cn';

export interface CaseSummaryFloatCardProps {
  title?: string;
  statusLabel?: string;
  href?: string;
  className?: string;
}

/**
 * Card 1 (Top-Left): Wide, sleek Case Summary frosted-glass card with 3D tilt,
 * sage-green Generated pill pushed cleanly right, and 3 thin staggered lines.
 */
export function CaseSummaryFloatCard({
  title = 'Case Summary',
  statusLabel = 'Generated',
  href = '/workspaces?tab=matter',
  className,
}: CaseSummaryFloatCardProps) {
  return (
    <Link
      href={href}
      className={cn(
        'block w-[345px] rounded-2xl border border-white/65 bg-[#FAF8F5]/55 px-5 py-4 shadow-[0_20px_50px_rgba(120,55,25,0.10)] backdrop-blur-xl transition-transform duration-300 hover:scale-[1.02] xl:w-[375px]',
        className,
      )}
    >
      <div className="mb-3.5 flex items-center justify-between gap-3">
        <span className="inline-flex items-center gap-2 text-sm font-medium text-[#262422]">
          <FileText size={15} strokeWidth={1.6} className="text-[#3A3A3A]" aria-hidden="true" />
          <span>{title}</span>
          <svg
            viewBox="0 0 16 16"
            fill="currentColor"
            className="h-3.5 w-3.5 text-[#C85B32]"
            aria-hidden="true"
          >
            <path d="M8 1L9.6 6.4L15 8L9.6 9.6L8 15L6.4 9.6L1 8L6.4 6.4L8 1Z" />
          </svg>
        </span>

        <span className="inline-flex items-center gap-1 rounded-full bg-[#76A888]/20 px-2.5 py-0.5 text-[11px] font-medium text-[#3B6B4C]">
          <Check size={11} strokeWidth={1.8} aria-hidden="true" />
          <span>{statusLabel}</span>
        </span>
      </div>

      <div className="space-y-2" aria-hidden="true">
        <div className="h-2 w-full rounded-full bg-[#232323]/8" />
        <div className="h-2 w-[85%] rounded-full bg-[#232323]/8" />
        <div className="h-2 w-[55%] rounded-full bg-[#232323]/7" />
      </div>
    </Link>
  );
}
