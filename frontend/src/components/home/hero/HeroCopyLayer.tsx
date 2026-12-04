import { Show } from '@clerk/nextjs';
import { ArrowRight } from 'lucide-react';
import Link from 'next/link';

/**
 * Layer 4 — Editorial Typography & Action Layer (`z-30`).
 *
 * Uses REFIRM Brand Identity tokens:
 * - Main heading: Instrument Sans (`font-display`), SemiBold (600) matching the REFIRM logo font, Deep Ink (`#111110`)
 * - Subheading: Bottom-left in Inter Medium (`#111110`)
 * - Dual CTAs: Flanking the left and right sides of the foreground hand on the same bottom baseline with minimal specular shine
 */
export function HeroCopyLayer() {
  return (
    <div className="pointer-events-none absolute inset-x-0 top-16 bottom-0 z-30">
      <div className="relative mx-auto h-full w-full max-w-[1440px] px-4 sm:px-6 lg:px-8">
        {/* Main Heading — Centered below navbar, shifted cleanly down in sync with hero focal elements */}
        <div className="mx-auto max-w-[960px] pt-[4svh] text-center sm:pt-[4.5svh] lg:pt-[5svh]">
          <h1 className="font-display text-[25px] leading-[1.12] font-semibold tracking-[-0.02em] text-[#111110] sm:text-[32px] md:text-[34px] lg:text-[38px] xl:text-[42px]">
            A Smarter Way to Get Legal Work Done.
          </h1>
        </div>

        {/* Bottom-Left Subheading + Left/Right Hand-Flanking CTAs (mobile groups cleanly in frosted bar) */}
        <div className="pointer-events-auto absolute inset-x-4 bottom-4 flex flex-col gap-3.5 rounded-2xl border border-white/60 bg-[#FAF8F5]/85 p-4 shadow-[0_14px_34px_-10px_rgba(17,17,16,0.2)] backdrop-blur-md md:contents">
          <p className="font-sans text-[13.5px] leading-[1.45] font-medium tracking-[-0.02em] text-[#111110] sm:text-[14px] md:pointer-events-auto md:absolute md:bottom-[84px] md:left-5 md:max-w-[265px] lg:bottom-[92px] lg:left-6 lg:max-w-[335px] lg:text-[15px] xl:bottom-[96px] xl:left-16 xl:max-w-[365px] xl:text-[15.5px]">
            From case research and legal drafting to document management and courtroom preparation.
          </p>

          {/* CTA Action Row on mobile; split cleanly Left & Right of the hand on md+ */}
          <div className="flex flex-wrap items-center justify-center gap-2.5 md:contents">
            {/* Primary CTA — Left side of the hand */}
            <div className="md:pointer-events-auto md:absolute md:right-[calc(50%+112px)] md:bottom-7 lg:right-[calc(50%+126px)] lg:bottom-8 xl:right-[calc(50%+142px)] xl:bottom-9">
              <Show when="signed-in">
                <Link
                  href="/workspaces"
                  className="hero-cta-shine relative inline-flex h-10 items-center justify-center gap-2 overflow-hidden rounded-full border border-[#F3F2EF]/30 bg-[#111110] px-4.5 font-sans text-[13px] font-semibold tracking-[-0.015em] whitespace-nowrap text-[#F3F2EF] shadow-[inset_0_1px_0_rgba(255,255,255,0.28),0_12px_28px_-6px_rgba(17,17,16,0.42)] transition-colors hover:bg-[#232323] focus-visible:ring-2 focus-visible:ring-[#963417] focus-visible:outline-none lg:h-11 lg:px-5.5 lg:text-[14px]"
                >
                  <span>Open Workspace</span>
                  <ArrowRight size={15} aria-hidden="true" />
                </Link>
              </Show>
              <Show when="signed-out">
                <Link
                  href="/sign-in"
                  className="hero-cta-shine relative inline-flex h-10 items-center justify-center gap-2 overflow-hidden rounded-full border border-[#F3F2EF]/30 bg-[#111110] px-4.5 font-sans text-[13px] font-semibold tracking-[-0.015em] whitespace-nowrap text-[#F3F2EF] shadow-[inset_0_1px_0_rgba(255,255,255,0.28),0_12px_28px_-6px_rgba(17,17,16,0.42)] transition-colors hover:bg-[#232323] focus-visible:ring-2 focus-visible:ring-[#963417] focus-visible:outline-none lg:h-11 lg:px-5.5 lg:text-[14px]"
                >
                  <span>Get Started</span>
                  <ArrowRight size={15} aria-hidden="true" />
                </Link>
              </Show>
            </div>

            {/* Secondary CTA — Right side of the hand, exact same vertical position */}
            <div className="md:pointer-events-auto md:absolute md:bottom-7 md:left-[calc(50%+222px)] lg:bottom-8 lg:left-[calc(50%+256px)] xl:bottom-9 xl:left-[calc(50%+278px)]">
              <Link
                href="/intake"
                className="hero-cta-shine hero-cta-shine-light relative inline-flex h-10 items-center justify-center overflow-hidden rounded-full border border-white/90 bg-[#F3F2EF]/92 px-4.5 font-sans text-[13px] font-semibold tracking-[-0.015em] whitespace-nowrap text-[#111110] shadow-[inset_0_1px_0_rgba(255,255,255,0.95),0_10px_24px_-6px_rgba(17,17,16,0.24)] backdrop-blur-md transition-colors hover:bg-white focus-visible:ring-2 focus-visible:ring-[#963417] focus-visible:outline-none lg:h-11 lg:px-5.5 lg:text-[14px]"
              >
                <span>Start Case Intake</span>
              </Link>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
