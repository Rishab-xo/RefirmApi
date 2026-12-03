import { ClerkProvider } from '@clerk/nextjs';
import type { Metadata, Viewport } from 'next';
import { Inter } from 'next/font/google';
import type { ReactNode } from 'react';
import { AppShell } from '@/components/layout/AppShell';
import './globals.css';

// Self-hosted at build time by next/font: no runtime requests to Google.
const inter = Inter({
  subsets: ['latin'],
  weight: ['300', '400', '500', '600', '700', '800'],
  variable: '--font-inter',
  display: 'swap',
});

export const metadata: Metadata = {
  title: {
    default: 'Refirm — AI legal research, drafting & arguments',
    template: '%s · Refirm',
  },
  description:
    'Refirm helps Indian legal professionals research judgments, draft court-ready pleadings and prepare arguments.',
  applicationName: 'Refirm',
  formatDetection: { telephone: false, email: false, address: false },
};

export const viewport: Viewport = {
  themeColor: '#111827',
};

export default function RootLayout({ children }: Readonly<{ children: ReactNode }>) {
  return (
    // `dynamic` lets ClerkProvider read the per-request CSP nonce so its scripts load under the strict policy.
    <ClerkProvider dynamic afterSignOutUrl="/">
      <html lang="en" className={inter.variable}>
        <body>
          <AppShell>{children}</AppShell>
        </body>
      </html>
    </ClerkProvider>
  );
}
