import { LandingSections } from '@/components/home/LandingSections';
import { HeroToMattersTransition } from '@/components/home/hero/HeroToMattersTransition';

/**
 * Marketing home page: preserves the first Hero section verbatim inside Plane 1
 * of <HeroToMattersTransition /> and renders minimalist REFIRM-branded workspace
 * showcase, capability pillars, statutory spotlight, CTA, and footer below.
 */
export default function HomePage() {
  return (
    <HeroToMattersTransition>
      <LandingSections />
    </HeroToMattersTransition>
  );
}
