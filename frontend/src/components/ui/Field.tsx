import { Search, X } from 'lucide-react';
import type {
  InputHTMLAttributes,
  ReactNode,
  SelectHTMLAttributes,
  TextareaHTMLAttributes,
} from 'react';
import { cn } from '@/lib/cn';

export function Field({
  label,
  htmlFor,
  hint,
  error,
  required,
  className,
  children,
}: {
  label: string;
  htmlFor?: string;
  hint?: string;
  error?: string | null;
  required?: boolean;
  className?: string;
  children: ReactNode;
}) {
  return (
    <div className={cn('field', className)}>
      <label htmlFor={htmlFor} className="field-label">
        {label}
        {required && (
          <span className="ml-1 text-danger-600" aria-hidden="true">
            *
          </span>
        )}
      </label>
      {children}
      {hint && !error && <p className="field-hint">{hint}</p>}
      {error && (
        <p className="field-error" role="alert">
          {error}
        </p>
      )}
    </div>
  );
}

export function Input({ className, ...props }: InputHTMLAttributes<HTMLInputElement>) {
  return <input className={cn('input', className)} {...props} />;
}

export function Select({ className, children, ...props }: SelectHTMLAttributes<HTMLSelectElement>) {
  return (
    <select className={cn('select', className)} {...props}>
      {children}
    </select>
  );
}

export function Textarea({ className, ...props }: TextareaHTMLAttributes<HTMLTextAreaElement>) {
  return <textarea className={cn('textarea', className)} {...props} />;
}

export function SearchInput({
  className,
  onClear,
  clearLabel = 'Clear search',
  value,
  ...props
}: InputHTMLAttributes<HTMLInputElement> & {
  onClear?: () => void;
  clearLabel?: string;
}) {
  const showClear = Boolean(onClear && typeof value === 'string' && value.length > 0);
  return (
    <div className="relative flex w-full items-center">
      <Search
        size={16}
        className="pointer-events-none absolute top-1/2 left-3.5 -translate-y-1/2 text-[#3A3A3A]/60"
        aria-hidden="true"
      />
      <input
        type="search"
        value={value}
        className={cn(
          'h-11 w-full rounded-full border border-[#E7E7E4] bg-white pr-4 pl-10 text-base text-[#111110] shadow-sm transition-[border-color,box-shadow] placeholder:text-[#3A3A3A]/50 focus:border-[#963417] focus:shadow-[var(--focus-ring)] focus:outline-none',
          showClear && 'pr-10',
          className,
        )}
        {...props}
      />
      {showClear && onClear && (
        <button
          type="button"
          onClick={onClear}
          aria-label={clearLabel}
          className="absolute top-1/2 right-2.5 inline-flex h-7 w-7 -translate-y-1/2 items-center justify-center rounded-full text-[#3A3A3A]/70 transition-colors hover:bg-[#F3F2EF] hover:text-[#111110]"
        >
          <X size={14} aria-hidden="true" />
        </button>
      )}
    </div>
  );
}
