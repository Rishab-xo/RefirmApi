'use client';

import {
  createContext,
  use,
  useCallback,
  useEffect,
  useRef,
  useState,
  type ReactNode,
} from 'react';

type ShowToast = (message: string, durationMs?: number) => void;

const ToastContext = createContext<ShowToast | null>(null);

/** App-wide, screen-reader friendly toast notifications. */
export function ToastProvider({ children }: { children: ReactNode }) {
  const [message, setMessage] = useState<string | null>(null);
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  const showToast = useCallback<ShowToast>((next, durationMs = 3000) => {
    if (timerRef.current) clearTimeout(timerRef.current);
    setMessage(next);
    timerRef.current = setTimeout(() => setMessage(null), durationMs);
  }, []);

  useEffect(
    () => () => {
      if (timerRef.current) clearTimeout(timerRef.current);
    },
    [],
  );

  return (
    <ToastContext value={showToast}>
      {children}
      {/* The live region is always mounted so assistive tech reliably announces updates. */}
      <div role="status" aria-live="polite">
        {message && (
          <div className="fade-in fixed right-6 bottom-6 z-[2000] max-w-[min(420px,calc(100vw-48px))] rounded-md bg-gray-900 px-4 py-2.5 text-sm font-medium text-white shadow-lg">
            {message}
          </div>
        )}
      </div>
    </ToastContext>
  );
}

export function useToast(): ShowToast {
  const context = use(ToastContext);
  if (!context) throw new Error('useToast must be used inside <ToastProvider>.');
  return context;
}
