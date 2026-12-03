'use client';

import Link from 'next/link';
import '@/styles/Feedback.css';

/**
 * Route-level error boundary. Shows a generic message only — error details
 * stay out of the UI (Next.js already strips them from production builds).
 */
export default function RouteError({ retry }: { error: unknown; retry: () => void }) {
  return (
    <div className="page-state" role="alert">
      <div className="page-state-card">
        <h1 className="page-state-title">Something went wrong</h1>
        <p className="page-state-text">
          This page could not be loaded. Please try again, and contact support if the problem
          continues.
        </p>
        <div className="page-state-actions">
          <Link href="/" className="btn-secondary">
            Go home
          </Link>
          <button type="button" className="btn-primary" onClick={() => retry()}>
            Try again
          </button>
        </div>
      </div>
    </div>
  );
}
