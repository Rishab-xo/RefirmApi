'use client';

import { useCallback, useEffect, useRef, useState } from 'react';
import { useToast } from '@/components/ui/Toast';

/**
 * Copies text and confirms with a toast. `copiedKey` stays set for ~2s so a
 * button can show a "Copied" state.
 */
export function useCopyToClipboard() {
  const showToast = useToast();
  const [copiedKey, setCopiedKey] = useState<string | null>(null);
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(
    () => () => {
      if (timerRef.current) clearTimeout(timerRef.current);
    },
    [],
  );

  const copy = useCallback(
    async (text: string | null | undefined, successMessage: string, key?: string) => {
      if (!text) return;
      try {
        await navigator.clipboard.writeText(text);
      } catch {
        showToast('Could not copy to the clipboard. Please copy the text manually.');
        return;
      }
      showToast(successMessage);
      if (key) {
        setCopiedKey(key);
        if (timerRef.current) clearTimeout(timerRef.current);
        timerRef.current = setTimeout(() => setCopiedKey(null), 2000);
      }
    },
    [showToast],
  );

  return { copy, copiedKey };
}
