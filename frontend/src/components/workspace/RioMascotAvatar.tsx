import { cn } from '@/lib/cn';

interface RioMascotAvatarProps {
  alt?: string;
  decorative?: boolean;
  blink?: boolean;
  happyOnHover?: boolean;
  className?: string;
  imageClassName?: string;
}

/**
 * Dual-frame Rio mascot sprite stacking `/rio-avatar.png` (open eyes) and
 * `/rio-avatar-blink.png` (happy closed eyes) inside an unpadded relative box
 * so padding on the outer container never resizes the blink frame.
 */
export function RioMascotAvatar({
  alt = 'Rio',
  decorative = false,
  blink = true,
  happyOnHover = false,
  className,
  imageClassName,
}: RioMascotAvatarProps) {
  return (
    <span className={cn('inline-block shrink-0 select-none', className)}>
      <span className="relative block h-full w-full">
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img
          src="/rio-avatar.png"
          alt={decorative ? '' : alt}
          aria-hidden={decorative || undefined}
          className={cn('block h-full w-full object-contain', imageClassName)}
        />
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img
          src="/rio-avatar-blink.png"
          alt=""
          aria-hidden="true"
          className={cn(
            'pointer-events-none absolute inset-0 block h-full w-full object-contain opacity-0',
            blink && 'rio-blink-overlay',
            happyOnHover && 'rio-blink-happy',
            imageClassName,
          )}
        />
      </span>
    </span>
  );
}
