import type { Metadata } from 'next';
import Link from 'next/link';
import { buttonClassName } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';

export const metadata: Metadata = {
  title: 'Page not found',
  robots: { index: false, follow: false },
};

export default function NotFound() {
  return (
    <div className="flex min-h-[calc(100vh-var(--header-height))] items-center justify-center px-6 py-12">
      <Card className="max-w-[460px] p-8 text-center shadow-md">
        <h1 className="mb-2 text-xl font-bold tracking-tight text-gray-900">Page not found</h1>
        <p className="mb-6 text-base text-gray-500">
          The page you are looking for does not exist or may have been moved.
        </p>
        <div className="flex flex-wrap justify-center gap-3">
          <Link href="/" className={buttonClassName({ variant: 'secondary' })}>
            Go home
          </Link>
          <Link href="/workspaces" className={buttonClassName({ variant: 'primary' })}>
            Open Workspace
          </Link>
        </div>
      </Card>
    </div>
  );
}
