import { SignUp } from '@clerk/nextjs';
import { ShieldCheck } from 'lucide-react';
import type { Metadata } from 'next';
import { MatterDossierIcon, PrecedentScaleIcon } from '@/components/ui/RefirmIcons';
import { RefirmLogo } from '@/components/ui/RefirmLogo';

export const metadata: Metadata = {
  title: 'Create account',
  robots: { index: false, follow: false },
};

export default function SignUpPage() {
  return (
    <div className="mx-auto grid min-h-[calc(100vh-var(--header-height))] max-w-[1320px] grid-cols-1 items-center gap-10 px-4 py-12 sm:px-6 lg:grid-cols-[minmax(0,1fr)_auto]">
      <div className="relative overflow-hidden rounded-lg border border-gray-800 bg-gray-900 p-8 text-white sm:p-10">
        <div
          className="pointer-events-none absolute -top-24 -right-24 h-64 w-64 rounded-full bg-accent-600/25 blur-3xl"
          aria-hidden="true"
        />
        <div className="relative flex flex-col items-start gap-5">
          <RefirmLogo tone="light" />
          <div className="text-xs font-semibold tracking-[0.12em] text-accent-500 uppercase">
            Advocate Workspace
          </div>
          <h1 className="font-display max-w-[18ch] text-3xl leading-tight font-semibold tracking-tight text-white">
            Create your Refirm account
          </h1>
          <p className="max-w-[46ch] text-md leading-normal text-gray-300">
            Start a legal workspace to organize matters, upload searchable PDFs, and draft
            court-ready pleadings.
          </p>
          <ul className="mt-2 flex list-none flex-col gap-3 border-t border-white/10 pt-5 text-base text-gray-200">
            <li className="flex items-center gap-2.5">
              <MatterDossierIcon
                size={16}
                className="shrink-0 text-accent-500"
                aria-hidden="true"
              />
              <span>Matter-first case files with persistent facts &amp; drafts</span>
            </li>
            <li className="flex items-center gap-2.5">
              <PrecedentScaleIcon
                size={16}
                className="shrink-0 text-accent-500"
                aria-hidden="true"
              />
              <span>Verified Supreme Court precedents &amp; Bare Act citations</span>
            </li>
            <li className="flex items-center gap-2.5">
              <ShieldCheck size={16} className="shrink-0 text-accent-500" aria-hidden="true" />
              <span>Zero-hallucination Authority Firewall on every draft</span>
            </li>
          </ul>
        </div>
      </div>

      <div className="flex justify-center lg:justify-end">
        <SignUp />
      </div>
    </div>
  );
}
