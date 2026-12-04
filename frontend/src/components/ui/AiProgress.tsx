'use client';

import { Loader2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { cn } from '@/lib/cn';

/**
 * Compact progress indicator for long AI operations in the workspace (F12).
 * Shows a spinner, current step label, and live elapsed seconds.
 */
export function AiProgress({ label, className }: { label: string; className?: string }) {
  const [elapsed, setElapsed] = useState(0);

  useEffect(() => {
    const timer = setInterval(() => setElapsed((s) => s + 1), 1000);
    return () => clearInterval(timer);
  }, []);

  return (
    <div
      className={cn('flex items-center justify-between gap-3 text-sm text-gray-600', className)}
      role="status"
      aria-live="polite"
    >
      <span className="flex items-center gap-2">
        <Loader2 size={15} className="spin shrink-0 text-accent-600" aria-hidden="true" />
        <span>{label}</span>
      </span>
      <span className="shrink-0 text-xs font-medium text-gray-400">{elapsed}s</span>
    </div>
  );
}
