import { FileText } from 'lucide-react';
import Link from 'next/link';
import { cn } from '@/lib/cn';

export interface PdfToolsFloatCardProps {
  label?: string;
  meta?: string;
  href?: string;
  className?: string;
}

/**
 * Card 5 (Bottom-Right): Highly translucent frosted glass PDF Tools pill
 * letting the warm peach-orange glow show through.
 */
export function PdfToolsFloatCard({
  label = 'PDF Tools',
  meta = 'OCR · Merge',
  href = '/workspaces?tab=documents',
  className,
}: PdfToolsFloatCardProps) {
  return (
    <Link
      href={href}
      className={cn(
        'inline-flex w-[265px] items-center justify-between gap-3 rounded-2xl border border-white/45 bg-white/35 px-4 py-2.5 shadow-[0_20px_50px_rgba(120,55,25,0.10)] backdrop-blur-xl transition-transform duration-300 hover:scale-[1.02] xl:w-[285px]',
        className,
      )}
    >
      <span className="inline-flex items-center gap-2.5 text-sm font-medium text-[#262422]">
        <span className="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-lg bg-[#963417]/15 text-[#963417]">
          <FileText size={13} strokeWidth={1.8} aria-hidden="true" />
        </span>
        <span>{label}</span>
      </span>

      <span className="text-[11px] font-medium tracking-[-0.01em] text-[#3A3A3A]/80">{meta}</span>
    </Link>
  );
}
