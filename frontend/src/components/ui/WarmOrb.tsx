import { cn } from '@/lib/cn';

/**
 * Reusable warm pearl-to-terracotta radial glowing sphere saved for future accents.
 */
export function WarmOrb({ className }: { className?: string }) {
  return (
    <span
      aria-hidden="true"
      className={cn(
        'inline-block h-8 w-8 shrink-0 rounded-full shadow-[0_6px_16px_rgba(224,94,40,0.26)]',
        className,
      )}
      style={{
        background: 'radial-gradient(circle at 34% 30%, #FFFDFB 0%, #FDE0CC 46%, #E5743E 100%)',
      }}
    />
  );
}
