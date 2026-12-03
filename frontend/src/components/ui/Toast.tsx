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
import '@/styles/Toast.css';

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
      <div className="toast-region" role="status" aria-live="polite">
        {message && <div className="toast-popup">{message}</div>}
      </div>
    </ToastContext>
  );
}

export function useToast(): ShowToast {
  const context = use(ToastContext);
  if (!context) throw new Error('useToast must be used inside <ToastProvider>.');
  return context;
}
