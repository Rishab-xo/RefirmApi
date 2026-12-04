import { cn } from '@/lib/cn';

/**
 * Editable Hero Layer 1 color stops — warm soft cream top transitioning into
 * a luminous peach-orange bloom. Tweak these values to adjust the entire hero backdrop.
 */
export const HERO_BACKGROUND_STOPS = {
  creamTop: '#F6F3EE',
  creamMid: '#EFECE6',
  peachGlow: '#F08A5D',
  terracottaMid: '#E45D2C',
  terracottaDeep: '#CE471C',
} as const;

/**
 * Layer 1 — Independent full-screen editable CSS background layer (`z-0`).
 * Completely separate from the hand cutout and floating glass cards.
 */
export function HeroBackground({ className }: { className?: string }) {
  return (
    <div
      aria-hidden="true"
      className={cn('pointer-events-none absolute inset-0 z-0 overflow-hidden', className)}
    >
      {/* Base vertical warm cream-to-peach-orange sweep with richer bottom 15% anchor */}
      <div className="absolute inset-0 bg-[linear-gradient(180deg,#F6F3EE_0%,#EFECE6_42%,#F08A5D_74%,#E45D2C_88%,#CE471C_100%)]" />

      {/* Luminous radial peach-orange bloom concentrated in the lower half */}
      <div className="absolute inset-0 bg-[radial-gradient(ellipse_92%_60%_at_50%_96%,#CE471C_0%,rgba(228,93,44,0.88)_36%,rgba(240,138,93,0.68)_58%,transparent_82%)]" />

      {/* Soft top ivory highlight keeping the upper margin light & airy */}
      <div className="absolute inset-0 bg-[radial-gradient(ellipse_80%_45%_at_50%_12%,#F6F3EE_0%,transparent_70%)]" />
    </div>
  );
}
