import { ArrowRight, CalendarClock } from 'lucide-react';
import Link from 'next/link';
import { cn } from '@/lib/cn';

export interface CaseTrackingFloatCardProps {
  title?: string;
  statusText?: string;
  href?: string;
  className?: string;
}

/**
 * Card 2 (Bottom-Left): Frosted Case Tracking pill bar with thin-stroke
 * CalendarClock icon, inner translucent status pill, and charcoal arrow button.
 */
export function CaseTrackingFloatCard({
  title = 'Case Tracking',
  statusText = 'Next: Tue',
  href = '/workspaces?tab=matter',
  className,
}: CaseTrackingFloatCardProps) {
  return (
    <Link
      href={href}
      className={cn(
        'flex w-[320px] items-center justify-between gap-2.5 rounded-2xl border border-white/65 bg-[#FAF8F5]/52 p-2 pl-3.5 shadow-[0_20px_50px_rgba(120,55,25,0.10)] backdrop-blur-xl transition-transform duration-300 hover:scale-[1.02] xl:w-[345px]',
        className,
      )}
    >
      <CalendarClock
        size={19}
        strokeWidth={1.5}
        className="shrink-0 text-[#262422]"
        aria-hidden="true"
      />

      <span className="flex flex-1 items-center justify-between gap-2 truncate rounded-full border border-white/50 bg-white/40 px-3.5 py-1.5 text-sm font-medium text-[#262422]">
        <span className="truncate">{title}</span>
        <span className="inline-flex shrink-0 items-center gap-1.5 text-[11px] font-medium text-[#3B6B4C]">
          <span className="h-1.5 w-1.5 rounded-full bg-[#6B9E78]" aria-hidden="true" />
          <span>{statusText}</span>
        </span>
      </span>

      <span className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-[#38312E] text-white">
        <ArrowRight size={14} strokeWidth={1.6} aria-hidden="true" />
      </span>
    </Link>
  );
}
