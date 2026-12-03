import type { Metadata } from 'next';
import Link from 'next/link';
import '@/styles/Feedback.css';

export const metadata: Metadata = {
  title: 'Page not found',
  robots: { index: false, follow: false },
};

export default function NotFound() {
  return (
    <div className="page-state">
      <div className="page-state-card">
        <h1 className="page-state-title">Page not found</h1>
        <p className="page-state-text">
          The page you are looking for does not exist or may have been moved.
        </p>
        <div className="page-state-actions">
          <Link href="/" className="btn-secondary">
            Go home
          </Link>
          <Link href="/workspaces" className="btn-primary">
            Open Workspace
          </Link>
        </div>
      </div>
    </div>
  );
}
