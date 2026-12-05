import { ArrowRight, Crown } from 'lucide-react';
import { cn } from '@/lib/cn';

interface UnlockProCardProps {
  onUpgrade: () => void;
  /** Compact layout sized for the 256px sidebar footer above the user profile. */
  compact?: boolean;
  className?: string;
}

/**
 * Shared warm peach-to-terracotta Upgrade to Pro card with silky curved ribbon
 * artwork, used in the sidebar footer and Workspace at a Glance dock.
 */
export function UnlockProCard({ onUpgrade, compact = false, className }: UnlockProCardProps) {
  return (
    <div
      className={cn(
        'relative overflow-hidden rounded-2xl border border-[#F5B895]/85 bg-gradient-to-br from-[#FDE0CC] via-[#F59C68] to-[#E05E28] shadow-[0_10px_28px_rgba(224,94,40,0.24)]',
        compact
          ? 'flex flex-col gap-2.5 px-3.5 py-3.5'
          : 'flex flex-col justify-between gap-4 px-5 py-4 sm:flex-row sm:items-end',
        className,
      )}
    >
      {/* Translucent silky curved ribbon overlay across the right half */}
      <svg
        aria-hidden="true"
        viewBox="0 0 360 120"
        preserveAspectRatio="none"
        className="pointer-events-none absolute inset-0 h-full w-full"
      >
        <path
          d="M110,-10 C180,45 240,10 365,30 L365,95 C265,60 190,115 95,125 Z"
          fill="rgba(255,255,255,0.24)"
        />
        <path d="M150,125 C220,75 275,92 365,52 L365,125 Z" fill="rgba(168,56,20,0.22)" />
      </svg>

      {compact ? (
        <>
          <div className="relative z-10 flex items-center gap-1.5">
            <Crown
              size={14}
              className="shrink-0 fill-[#D94E24] text-[#D94E24]"
              aria-hidden="true"
            />
            <h3 className="font-display text-[13px] leading-tight font-semibold tracking-[-0.01em] text-[#111110]">
              Unlock Pro Features
            </h3>
          </div>

          <div className="relative z-10 flex items-end justify-between gap-2">
            <p className="min-w-0 flex-1 text-[10.5px] leading-[1.35] text-[#3A3A3A]/90">
              Get advanced research tools, AI drafting and more.
            </p>
            <button
              type="button"
              onClick={onUpgrade}
              className="inline-flex h-7 shrink-0 items-center gap-1 rounded-full bg-[#111110] px-3 text-[11px] font-semibold text-white shadow-xs transition-colors hover:bg-[#232323]"
            >
              <span>Upgrade</span>
              <ArrowRight size={11} aria-hidden="true" />
            </button>
          </div>
        </>
      ) : (
        <>
          <div className="relative z-10 min-w-0 flex-1 self-start">
            <div className="flex items-center gap-1.5">
              <Crown
                size={15}
                className="shrink-0 fill-[#D94E24] text-[#D94E24]"
                aria-hidden="true"
              />
              <h3 className="font-display text-[13.5px] font-semibold tracking-[-0.01em] text-[#111110]">
                Unlock Pro Features
              </h3>
            </div>
            <p className="mt-1 text-[11.5px] leading-snug text-[#3A3A3A]/90">
              Get advanced research tools, AI drafting and more.
            </p>
          </div>

          <button
            type="button"
            onClick={onUpgrade}
            className="relative z-10 inline-flex h-8 shrink-0 items-center gap-1.5 self-end rounded-full bg-[#111110] px-3.5 text-xs font-semibold text-white shadow-xs transition-colors hover:bg-[#232323]"
          >
            <span>Upgrade</span>
            <ArrowRight size={13} aria-hidden="true" />
          </button>
        </>
      )}
    </div>
  );
}
