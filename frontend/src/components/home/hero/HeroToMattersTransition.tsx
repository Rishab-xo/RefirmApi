'use client';

import {
  LazyMotion,
  MotionConfig,
  domAnimation,
  m,
  useReducedMotion,
  useScroll,
  useTransform,
} from 'motion/react';
import { useRef, useSyncExternalStore, type ReactNode } from 'react';
import { HeroBackground } from './HeroBackground';
import { HeroCopyLayer } from './HeroCopyLayer';
import { HeroFloatingLayer } from './HeroFloatingLayer';
import { HeroFocalVisual } from './HeroFocalVisual';

const subscribeDesktop = (callback: () => void) => {
  const mql = window.matchMedia('(min-width: 768px)');
  mql.addEventListener('change', callback);
  return () => mql.removeEventListener('change', callback);
};

const getDesktopSnapshot = () => window.matchMedia('(min-width: 768px)').matches;
const getServerSnapshot = () => false;

/**
 * Architectural Hero -> Matters scroll choreography (`HeroToMattersTransition`).
 *
 * Preserves the three independent hero layers while pinning the Hero stage on
 * desktop (`>= 768px`) as the rounded `#F3F2EF` Matters sheet rises over the bottom
 * wrist seam (~65% viewport-height scrub). Disabled cleanly on mobile (< 768px)
 * and whenever `prefers-reduced-motion` is enabled.
 */
export function HeroToMattersTransition({ children }: { children: ReactNode }) {
  const sheetRef = useRef<HTMLDivElement>(null);
  const isDesktop = useSyncExternalStore(subscribeDesktop, getDesktopSnapshot, getServerSnapshot);
  const shouldReduceMotion = useReducedMotion();
  const motionActive = isDesktop && !shouldReduceMotion;

  const { scrollYProgress } = useScroll({
    target: sheetRef,
    offset: ['start end', 'start 0.35'],
  });

  const scrimOpacity = useTransform(scrollYProgress, [0, 1], [0, 0.18]);
  const focalScale = useTransform(scrollYProgress, [0, 1], [1, 0.93]);
  const focalY = useTransform(scrollYProgress, [0, 1], [0, 24]);
  const focalOpacity = useTransform(scrollYProgress, [0, 1], [1, 0.85]);
  const cardsY = useTransform(scrollYProgress, [0, 0.92], [0, -36]);
  const cardsOpacity = useTransform(scrollYProgress, [0, 0.92], [1, 0.2]);

  return (
    <MotionConfig reducedMotion="user">
      <LazyMotion features={domAnimation} strict>
        <div className="relative overflow-x-clip">
          {/* Plane 1: Pinned Hero Stage (sticky on desktop >= 768px unless reduced-motion) */}
          <div className="z-10 min-h-[100vh] min-h-[100svh] overflow-hidden motion-safe:md:sticky motion-safe:md:top-0">
            <section className="hero-stage relative h-[100vh] h-[100svh] max-h-[1120px] min-h-[520px] w-full overflow-hidden border-b border-[#E7E7E4] pt-16">
              {/* Layer 1: Independent Editable Background + subtle rising shadow scrim */}
              <HeroBackground />
              {motionActive && (
                <m.div
                  aria-hidden="true"
                  className="pointer-events-none absolute inset-0 z-[1] bg-[#111110]"
                  style={{ opacity: scrimOpacity }}
                />
              )}

              {/* Layer 2: Independent Hand + Optically Centered Glass Chip + Burst Marks */}
              <m.div
                className="pointer-events-none absolute inset-0 z-10 origin-bottom"
                style={
                  motionActive ? { scale: focalScale, y: focalY, opacity: focalOpacity } : undefined
                }
              >
                <HeroFocalVisual />
              </m.div>

              {/* Layer 3: Independent Floating Glass Cards + Editorial Heading & CTAs */}
              <m.div
                className="pointer-events-none absolute inset-0 z-20 pt-16"
                style={motionActive ? { y: cardsY, opacity: cardsOpacity } : undefined}
              >
                <HeroFloatingLayer />
                <HeroCopyLayer />
              </m.div>
            </section>
          </div>

          {/* Plane 2: Architectural Rising Matters Sheet */}
          <div
            ref={sheetRef}
            className="relative z-30 -mt-6 rounded-t-[28px] border-t border-white/80 bg-[#FAF5F0] shadow-[0_-24px_60px_rgba(17,17,16,0.14)] md:mt-0 md:rounded-t-[36px]"
          >
            {children}
          </div>
        </div>
      </LazyMotion>
    </MotionConfig>
  );
}
