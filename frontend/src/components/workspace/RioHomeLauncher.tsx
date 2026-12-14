'use client';

import { X } from 'lucide-react';
import { useWorkspaceShell } from '@/components/layout/WorkspaceShellContext';
import { cn } from '@/lib/cn';
import { RioMascotAvatar } from './RioMascotAvatar';

/**
 * Small closed-by-default Rio mascot launcher perched cleanly on the top-right
 * edge of the Workspace > Home bottom input composer.
 */
export function RioHomeLauncher({ className }: { className?: string }) {
  const { assistantOpen, setAssistantOpen } = useWorkspaceShell();

  return (
    <div className={cn('group absolute -top-11 right-5 z-40 sm:-top-12 sm:right-6', className)}>
      {/* Hover-only floating greeting bubble above Rio's head */}
      {!assistantOpen && (
        <div
          aria-hidden="true"
          className="pointer-events-none absolute right-0 bottom-[calc(100%+6px)] translate-y-1 opacity-0 transition-all duration-200 group-hover:translate-y-0 group-hover:opacity-100"
        >
          <div className="relative rounded-2xl border border-white/90 bg-white/85 px-3.5 py-2 text-xs font-medium whitespace-nowrap text-[#111110] shadow-lg backdrop-blur-md">
            Hi! Need help or a quick jump?
            <span className="absolute right-5 -bottom-1.5 h-3 w-3 rotate-45 border-r border-b border-white/90 bg-white/85" />
          </div>
        </div>
      )}

      <button
        type="button"
        aria-expanded={assistantOpen}
        aria-label={assistantOpen ? 'Close Rio companion' : 'Open Rio companion'}
        onClick={() => setAssistantOpen((open) => !open)}
        className={
          assistantOpen
            ? 'inline-flex h-11 w-11 items-center justify-center rounded-full border border-white/95 bg-white/92 text-[#111110] shadow-[0_10px_24px_rgba(150,52,23,0.16)] backdrop-blur-xl transition-transform hover:scale-105 sm:h-12 sm:w-12'
            : 'rio-float-idle inline-flex h-12 w-12 items-center justify-center motion-safe:transition-transform motion-safe:hover:scale-105 sm:h-14 sm:w-14'
        }
      >
        {assistantOpen ? (
          <X size={18} strokeWidth={2} aria-hidden="true" />
        ) : (
          <RioMascotAvatar
            alt="Rio"
            blink
            happyOnHover
            className="h-12 w-12 drop-shadow-[0_8px_18px_rgba(150,52,23,0.2)] sm:h-14 sm:w-14"
          />
        )}
      </button>
    </div>
  );
}
