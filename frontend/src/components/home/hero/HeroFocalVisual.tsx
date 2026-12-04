import Image from 'next/image';
import { cn } from '@/lib/cn';
import { HeroBurstMarks } from './HeroBurstMarks';

export interface HeroFocalVisualProps {
  /** Transparent-background PNG/WebP cutout of the hand holding the REFIRM glass chip. */
  src?: string;
  alt?: string;
  className?: string;
}

/**
 * Layer 2 — Independent foreground hand + transparent REFIRM chip visual (`z-10`).
 *
 * Optical centering: the inner REFIRM square logo sits at x = 34.1% inside the
 * 1009x1400 cutout (due to the forearm angling right). Translating by -34.1%
 * instead of -50% places the REFIRM logo dead-center on the viewport's 50% axis.
 */
export function HeroFocalVisual({
  src = '/images/hero-hand-chip.png',
  alt = 'Hand holding transparent REFIRM glass chip',
  className,
}: HeroFocalVisualProps) {
  return (
    <div
      className={cn(
        'pointer-events-none absolute bottom-0 left-1/2 z-10 w-[265px] -translate-x-[34.1%] translate-y-[5svh] select-none sm:w-[325px] md:w-[355px] lg:w-[395px] xl:w-[435px]',
        className,
      )}
    >
      <div className="relative aspect-[1009/1400] w-full">
        {/* Burst lines anchored cleanly ~14px outside top-left chip border (corner at ~13.5%, 1.4%) */}
        <HeroBurstMarks className="absolute -top-4 left-[1.5%] z-20 sm:-top-5 sm:left-[2%]" />

        <Image
          src={src}
          alt={alt}
          fill
          priority
          sizes="(max-width: 640px) 265px, (max-width: 1024px) 355px, 435px"
          className="object-contain object-bottom"
        />
      </div>
    </div>
  );
}
