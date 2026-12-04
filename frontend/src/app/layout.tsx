import { ClerkProvider } from '@clerk/nextjs';
import type { Metadata, Viewport } from 'next';
import { Instrument_Sans, Inter } from 'next/font/google';
import type { ReactNode } from 'react';
import { AppShell } from '@/components/layout/AppShell';
import './globals.css';
import '@/styles/components.css';

// Self-hosted at build time by next/font: no runtime requests to Google.
const instrumentSans = Instrument_Sans({
  subsets: ['latin'],
  weight: ['500', '600', '700'],
  variable: '--font-instrument-sans',
  display: 'swap',
});

const inter = Inter({
  subsets: ['latin'],
  weight: ['400', '500', '600', '700'],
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
  themeColor: '#111110',
};

export default function RootLayout({ children }: Readonly<{ children: ReactNode }>) {
  return (
    // `dynamic` lets ClerkProvider read the per-request CSP nonce so its scripts load under the strict policy.
    <ClerkProvider
      dynamic
      afterSignOutUrl="/"
      appearance={{
        variables: {
          colorPrimary: '#963417',
          colorBackground: '#FFFFFF',
          borderRadius: '10px',
          fontFamily: 'var(--font-inter)',
        },
      }}
    >
      <html lang="en" className={`${instrumentSans.variable} ${inter.variable}`}>
        <body>
          <AppShell>{children}</AppShell>
        </body>
      </html>
    </ClerkProvider>
  );
}
