import { HeroBackground } from './HeroBackground';
import { HeroCopyLayer } from './HeroCopyLayer';
import { HeroFloatingLayer } from './HeroFloatingLayer';
import { HeroFocalVisual } from './HeroFocalVisual';

/**
 * Full-screen Hero composed from independent, separately editable layers:
 * 1. HeroBackground (z-0): warm cream-to-peach-orange CSS gradient
 * 2. HeroFocalVisual (z-10): transparent-background hand + REFIRM chip cutout + burst lines
 * 3. HeroFloatingLayer (z-20): 5 frosted-glass 3D UI cards anchored in max-w-[1440px]
 * 4. HeroCopyLayer (z-30): top centered main heading & bottom-left subheading + dual CTAs
 */
export function HeroSection() {
  return (
    <section className="relative -mt-16 h-[100svh] max-h-[1040px] min-h-[540px] w-full overflow-hidden border-b border-[#E7E7E4] pt-16 md:min-h-[680px]">
      <HeroBackground />
      <HeroFocalVisual />
      <HeroFloatingLayer />
      <HeroCopyLayer />
    </section>
  );
}
