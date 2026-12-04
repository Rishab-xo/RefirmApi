'use client';

import Link from 'next/link';
import { Button, buttonClassName } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';

/**
 * Route-level error boundary. Shows a generic message only — error details
 * stay out of the UI (Next.js already strips them from production builds).
 */
export default function RouteError({ retry }: { error: unknown; retry: () => void }) {
  return (
    <div
      className="flex min-h-[calc(100vh-var(--header-height))] items-center justify-center px-6 py-12"
      role="alert"
    >
      <Card className="max-w-[460px] p-8 text-center shadow-md">
        <h1 className="mb-2 text-xl font-bold tracking-tight text-gray-900">
          Something went wrong
        </h1>
        <p className="mb-6 text-base text-gray-500">
          This page could not be loaded. Please try again, and contact support if the problem
          continues.
        </p>
        <div className="flex flex-wrap justify-center gap-3">
          <Link href="/" className={buttonClassName({ variant: 'secondary' })}>
            Go home
          </Link>
          <Button variant="primary" onClick={() => retry()}>
            Try again
          </Button>
        </div>
      </Card>
    </div>
  );
}
