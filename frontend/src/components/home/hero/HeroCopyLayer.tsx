import { Show } from '@clerk/nextjs';
import { ArrowRight } from 'lucide-react';
import Link from 'next/link';

/**
 * Layer 4 — Editorial Typography & Action Layer (`z-30`).
 *
 * Uses REFIRM Brand Identity tokens:
 * - Main heading: Instrument Sans (`font-display`), SemiBold (600) matching the REFIRM logo font, Deep Ink (`#111110`)
 * - Subheading: Centered directly beneath the main heading on mobile (< 768px); bottom-left scaled via `.hero-sub-desktop` on md+
 * - Dual CTAs: Centered under subheading on mobile; flanking the left and right sides of the hand (`hero-cta-left` / `hero-cta-right`) on md+
 */
export function HeroCopyLayer() {
  return (
    <div className="pointer-events-none absolute inset-x-0 top-16 bottom-0 z-30">
      <div className="relative mx-auto h-full w-full max-w-[1440px] px-4 sm:px-6 lg:px-8">
        {/* Main Heading — Centered below navbar; scales with viewport height and width on md+ */}
        <div className="hero-h1-wrap mx-auto max-w-[960px] pt-[calc(1.5rem_+_2svh)] text-center sm:pt-[calc(1.75rem_+_2svh)] md:pt-0">
          <h1 className="hero-h1 font-display text-[26px] leading-[1.12] font-semibold tracking-[-0.02em] text-[#111110] sm:text-[32px]">
            A Smarter Way to Get Legal Work Done.
          </h1>
        </div>

        {/* Subheading — Below heading on mobile; bottom-left on tablet/desktop */}
        <p className="hero-sub-desktop pointer-events-auto mx-auto mt-2.5 max-w-[38ch] text-center font-sans text-[13.5px] leading-[1.4] font-medium tracking-[-0.02em] text-[#3A3A3A] sm:text-[15px] md:absolute md:mx-0 md:mt-0 md:text-left md:leading-[1.45] md:text-[#111110]">
          From case research and legal drafting to document management and courtroom preparation.
        </p>

        {/* Dual CTAs — Tightly spaced below subheading on mobile; flanking hand Left & Right on md+ */}
        <div className="pointer-events-auto mt-4 flex flex-wrap items-center justify-center gap-2.5 md:contents">
          {/* Primary CTA — Left side of the hand on md+ */}
          <div className="hero-cta-left md:pointer-events-auto md:absolute">
            <Show when="signed-in">
              <Link
                href="/workspaces"
                className="hero-cta-shine hero-cta-pill relative inline-flex h-9 items-center justify-center gap-1.5 overflow-hidden rounded-full border border-[#F3F2EF]/30 bg-[#111110] px-4 font-sans text-[12.5px] font-semibold tracking-[-0.015em] whitespace-nowrap text-[#F3F2EF] shadow-[inset_0_1px_0_rgba(255,255,255,0.28),0_12px_28px_-6px_rgba(17,17,16,0.42)] transition-colors hover:bg-[#232323] focus-visible:ring-2 focus-visible:ring-[#963417] focus-visible:outline-none"
              >
                <span>Open Workspace</span>
                <ArrowRight size={14} aria-hidden="true" />
              </Link>
            </Show>
            <Show when="signed-out">
              <Link
                href="/sign-in"
                className="hero-cta-shine hero-cta-pill relative inline-flex h-9 items-center justify-center gap-1.5 overflow-hidden rounded-full border border-[#F3F2EF]/30 bg-[#111110] px-4 font-sans text-[12.5px] font-semibold tracking-[-0.015em] whitespace-nowrap text-[#F3F2EF] shadow-[inset_0_1px_0_rgba(255,255,255,0.28),0_12px_28px_-6px_rgba(17,17,16,0.42)] transition-colors hover:bg-[#232323] focus-visible:ring-2 focus-visible:ring-[#963417] focus-visible:outline-none"
              >
                <span>Get Started</span>
                <ArrowRight size={14} aria-hidden="true" />
              </Link>
            </Show>
          </div>

          {/* Secondary CTA — Right side of the hand on md+ */}
          <div className="hero-cta-right md:pointer-events-auto md:absolute">
            <Link
              href="/intake"
              className="hero-cta-shine hero-cta-shine-light hero-cta-pill relative inline-flex h-9 items-center justify-center overflow-hidden rounded-full border border-white/90 bg-[#F3F2EF]/92 px-4 font-sans text-[12.5px] font-semibold tracking-[-0.015em] whitespace-nowrap text-[#111110] shadow-[inset_0_1px_0_rgba(255,255,255,0.95),0_10px_24px_-6px_rgba(17,17,16,0.24)] backdrop-blur-md transition-colors hover:bg-white focus-visible:ring-2 focus-visible:ring-[#963417] focus-visible:outline-none"
            >
              <span>Start Case Intake</span>
            </Link>
          </div>
        </div>
      </div>
    </div>
  );
}
