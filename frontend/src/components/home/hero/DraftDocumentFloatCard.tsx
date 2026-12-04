import { FileText, Pencil } from 'lucide-react';
import Link from 'next/link';
import { cn } from '@/lib/cn';

export interface DraftDocumentFloatCardProps {
  title?: string;
  actionLabel?: string;
  href?: string;
  className?: string;
}

/**
 * Card 4 (Middle-Right): Wide 2:1 landscape Draft Document frosted glass card
 * with 3 staggered skeleton bars and rounded-rectangle Edit action in bottom-right.
 */
export function DraftDocumentFloatCard({
  title = 'Draft Document',
  actionLabel = 'Edit',
  href = '/workspaces?tab=drafting',
  className,
}: DraftDocumentFloatCardProps) {
  return (
    <Link
      href={href}
      className={cn(
        'flex min-h-[174px] w-[355px] flex-col justify-between rounded-2xl border border-white/60 bg-white/42 px-5 py-4 shadow-[0_20px_50px_rgba(120,55,25,0.10)] backdrop-blur-xl transition-transform duration-300 hover:scale-[1.02] xl:w-[385px]',
        className,
      )}
    >
      <div>
        <div className="mb-4 flex items-center gap-2 text-sm font-medium text-[#262422]">
          <FileText size={15} strokeWidth={1.6} className="text-[#3A3A3A]" aria-hidden="true" />
          <span>{title}</span>
        </div>

        <div className="space-y-2.5" aria-hidden="true">
          <div className="h-2 w-full rounded-full bg-[#232323]/8" />
          <div className="h-2 w-[85%] rounded-full bg-[#232323]/8" />
          <div className="h-2 w-[55%] rounded-full bg-[#232323]/7" />
        </div>
      </div>

      <div className="mt-4 flex justify-end">
        <span className="inline-flex items-center gap-1.5 rounded-[10px] bg-[#36302D] px-3.5 py-1.5 text-xs font-medium text-white">
          <Pencil size={11} strokeWidth={1.6} aria-hidden="true" />
          <span>{actionLabel}</span>
        </span>
      </div>
    </Link>
  );
}
