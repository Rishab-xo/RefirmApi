'use client';

import { m, useReducedMotion } from 'motion/react';
import { useSyncExternalStore, type ReactNode } from 'react';

const subscribeNoop = () => () => {};
const getClientSnapshot = () => true;
const getServerSnapshot = () => false;

/**
 * Lightweight one-time entrance for showcase mockup columns inside the rising
 * sheet. Keeps initial opacity high (0.85) so content stays immediately legible.
 */
export function SubtleReveal({ children, className }: { children: ReactNode; className?: string }) {
  const isClient = useSyncExternalStore(subscribeNoop, getClientSnapshot, getServerSnapshot);
  const shouldReduceMotion = useReducedMotion();
  const skipMotion = isClient && Boolean(shouldReduceMotion);

  return (
    <m.div
      className={className}
      initial={{ opacity: 0.85, y: 16 }}
      animate={skipMotion ? { opacity: 1, y: 0 } : undefined}
      whileInView={skipMotion ? undefined : { opacity: 1, y: 0 }}
      viewport={{ once: true, amount: 0.2 }}
      transition={skipMotion ? { duration: 0 } : { duration: 0.45, ease: [0.22, 1, 0.36, 1] }}
    >
      {children}
    </m.div>
  );
}
