'use client';

import { ArrowRight, BookOpen, FileText, PenLine, Sparkles } from 'lucide-react';
import Link from 'next/link';
import { useState, type ComponentType } from 'react';
import { MatterDossierIcon, StatutePillarIcon } from '@/components/ui/RefirmIcons';
import { cn } from '@/lib/cn';

type PreviewTabId = 'matters' | 'research' | 'drafting' | 'review';

interface PreviewTab {
  id: PreviewTabId;
  label: string;
  eyebrow: string;
  title: string;
  summary: string;
  promptExample: string;
  ctaLabel: string;
  ctaHref: string;
  icon: ComponentType<{
    size?: number;
    strokeWidth?: number;
    className?: string;
    'aria-hidden'?: boolean | 'true' | 'false';
  }>;
}

const MATTERS_TAB: PreviewTab = {
  id: 'matters',
  label: 'Matters',
  eyebrow: '01 · MATTER HUB',
  title: 'One matter. Zero scattered files.',
  summary:
    'Keep client facts, linked court hearings, PDFs, and AI conversations organized inside a single focused workspace.',
  promptExample: 'When is our next hearing and does interim relief hold?',
  ctaLabel: 'Open Matters Hub',
  ctaHref: '/workspaces?tab=hub',
  icon: MatterDossierIcon,
};

const PREVIEW_TABS: readonly PreviewTab[] = [
  MATTERS_TAB,
  {
    id: 'research',
    label: 'Research',
    eyebrow: '02 · PRECEDENTS',
    title: 'Verified law behind every answer.',
    summary:
      'Search 35,000+ Supreme Court judgments and trace every legal proposition directly back to the cited paragraph.',
    promptExample: 'Does filing a chargesheet bar anticipatory bail under BNSS?',
    ctaLabel: 'Explore Judgments',
    ctaHref: '/judgments',
    icon: BookOpen,
  },
  {
    id: 'drafting',
    label: 'Drafting',
    eyebrow: '03 · DRAFT STUDIO',
    title: 'Instructions to court-ready drafts.',
    summary:
      'Shape petitions, notices, and replies inline with AI refinements grounded in your matter facts and statutory citations.',
    promptExample: 'Strengthen ground 2 with compliance before the IO.',
    ctaLabel: 'Start Drafting',
    ctaHref: '/workspaces?tab=drafting',
    icon: PenLine,
  },
  {
    id: 'review',
    label: 'Review',
    eyebrow: '04 · DOCUMENT REVIEW',
    title: 'Surface risks before you file.',
    summary:
      'Upload contracts, orders, or FIRs to spotlight missing clauses, statutory exposure, and actionable gaps side by side.',
    promptExample: 'Spot missing payment remedies in this commercial agreement.',
    ctaLabel: 'Run Case Intake',
    ctaHref: '/intake',
    icon: FileText,
  },
];

function PreviewCanvas({ tabId }: { tabId: PreviewTabId }) {
  if (tabId === 'matters') {
    return (
      <div className="flex h-full flex-col justify-between gap-5">
        <div className="flex flex-wrap items-start justify-between gap-3 border-b border-[#111110]/[0.06] pb-4">
          <div>
            <div className="font-display text-base font-semibold text-[#111110]">
              Sharma v. State of Maharashtra
            </div>
            <p className="mt-0.5 text-xs text-[#3A3A3A]/75">
              ABA 1184/2026 · Sessions Court, Greater Bombay
            </p>
          </div>
          <span className="inline-flex items-center rounded-full bg-[#FBE4D6]/90 px-3 py-1 text-[11px] font-semibold text-[#A83814]">
            Next · 5 Oct · Interim active
          </span>
        </div>

        <div className="flex flex-col gap-2.5">
          {[
            {
              title: 'Anticipatory Bail Application (v3)',
              meta: 'Draft Studio · BNSS § 482',
              tag: 'Updated',
            },
            {
              title: 'Sushila Aggarwal Proposition Note',
              meta: 'Research · (2020) 5 SCC 1',
              tag: 'Authority',
            },
            {
              title: 'FIR 214-2026 & Order 17-09.pdf',
              meta: 'Matter Files · 2 indexed PDFs',
              tag: 'Verified',
            },
          ].map((item) => (
            <div
              key={item.title}
              className="flex items-center justify-between gap-3 rounded-xl border border-white/90 bg-white/75 px-4 py-3 shadow-[0_2px_10px_rgba(17,17,16,0.03)]"
            >
              <div className="min-w-0">
                <div className="truncate text-[13px] font-semibold text-[#111110]">
                  {item.title}
                </div>
                <div className="truncate text-[11.5px] text-[#3A3A3A]/70">{item.meta}</div>
              </div>
              <span className="shrink-0 rounded-full border border-[#EAE3DC] bg-[#FAF6F2] px-2.5 py-0.5 text-[11px] font-medium text-[#3A3A3A]">
                {item.tag}
              </span>
            </div>
          ))}
        </div>
      </div>
    );
  }

  if (tabId === 'research') {
    return (
      <div className="flex h-full flex-col justify-between gap-5">
        <div className="border-b border-[#111110]/[0.06] pb-4">
          <div className="mb-1.5 text-[11px] font-semibold tracking-[0.06em] text-[#A83814] uppercase">
            Grounded Answer
          </div>
          <p className="text-[13.5px] leading-relaxed text-[#111110]">
            Filing a chargesheet or taking cognizance does not automatically bar anticipatory bail.
            Protection granted under BNSS § 482 may continue through trial unless curtailed for
            recorded reasons.
          </p>
        </div>

        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <div className="rounded-xl border border-[#C84B1E]/20 bg-[#FBE4D6]/40 p-3.5">
            <div className="text-[12.5px] font-semibold text-[#111110]">
              Sushila Aggarwal v. State
            </div>
            <div className="mt-0.5 text-[11px] font-medium text-[#A83814]">
              (2020) 5 SCC 1 · Constitution Bench
            </div>
            <p className="mt-1.5 text-[11.5px] leading-snug text-[#3A3A3A]/80">
              Anticipatory bail need not be restricted to a fixed period.
            </p>
          </div>
          <div className="rounded-xl border border-white/90 bg-white/75 p-3.5">
            <div className="text-[12.5px] font-semibold text-[#111110]">
              Bharat Chaudhary v. Bihar
            </div>
            <div className="mt-0.5 text-[11px] font-medium text-[#3A3A3A]/65">
              (2003) 8 SCC 77 · Supreme Court
            </div>
            <p className="mt-1.5 text-[11.5px] leading-snug text-[#3A3A3A]/80">
              Cognizance or chargesheet does not extinguish jurisdiction.
            </p>
          </div>
        </div>
      </div>
    );
  }

  if (tabId === 'drafting') {
    return (
      <div className="flex h-full flex-col justify-between gap-4">
        <div className="flex items-center justify-between gap-2 border-b border-[#111110]/[0.06] pb-3.5">
          <span className="text-xs font-semibold text-[#111110]">
            Anticipatory Bail Application · § 482 BNSS
          </span>
          <span className="inline-flex items-center gap-1 rounded-full bg-[#FBE4D6]/90 px-2.5 py-0.5 text-[11px] font-semibold text-[#A83814]">
            <Sparkles size={11} aria-hidden="true" />
            AI Refined
          </span>
        </div>

        <div className="rounded-xl border border-white/90 bg-white/80 p-4 text-[12.5px] leading-relaxed text-[#3A3A3A]">
          <div className="mb-2 text-center font-semibold tracking-wide text-[#111110]">
            IN THE COURT OF SESSIONS FOR GREATER BOMBAY
          </div>
          <p className="text-[#3A3A3A]/80">
            1. The Applicant apprehends arrest in FIR No. 214/2026 under §§ 318(4) and 61(2) BNS.
          </p>
          <p className="mt-2 rounded-lg border border-[#C84B1E]/20 bg-[#FBE4D6]/45 px-2.5 py-2 text-[#111110]">
            2. The Applicant appeared before the Investigating Officer on 2 September and produced
            every document sought without tampering or evasion.
          </p>
        </div>

        <div className="flex flex-wrap gap-1.5" aria-hidden="true">
          {['Make formal', 'Strengthen ground', 'Cite BNSS'].map((chip) => (
            <span
              key={chip}
              className="rounded-full border border-[#EAE3DC] bg-white/80 px-2.5 py-1 text-[11px] font-medium text-[#3A3A3A]"
            >
              {chip}
            </span>
          ))}
        </div>
      </div>
    );
  }

  return (
    <div className="flex h-full flex-col justify-between gap-5">
      <div className="rounded-xl border border-[#C84B1E]/20 bg-[#FBE4D6]/45 p-4">
        <div className="mb-1 flex items-center justify-between gap-2">
          <span className="text-xs font-semibold text-[#111110]">
            Clause 7 · Delayed Payment Risk
          </span>
          <span className="rounded-full bg-white/90 px-2.5 py-0.5 text-[11px] font-semibold text-[#A83814]">
            Missing Remedy
          </span>
        </div>
        <p className="text-[12px] leading-relaxed text-[#3A3A3A]/85">
          Payment is fixed at 30 days from invoice, with no contractual interest rate specified for
          post-due delay prior to recovery notice.
        </p>
      </div>

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <div className="rounded-xl border border-white/90 bg-white/75 p-3.5">
          <div className="flex items-center gap-1.5 text-xs font-semibold text-[#111110]">
            <StatutePillarIcon size={13} className="text-[#A83814]" aria-hidden="true" />
            <span>§ 61 · Sale of Goods Act</span>
          </div>
          <p className="mt-1 text-[11.5px] text-[#3A3A3A]/75">
            Claim interest by way of statutory damages
          </p>
        </div>
        <div className="rounded-xl border border-white/90 bg-white/75 p-3.5">
          <div className="flex items-center gap-1.5 text-xs font-semibold text-[#111110]">
            <StatutePillarIcon size={13} className="text-[#A83814]" aria-hidden="true" />
            <span>§ 3 · Interest Act, 1978</span>
          </div>
          <p className="mt-1 text-[11.5px] text-[#3A3A3A]/75">
            Court discretion where contract is silent
          </p>
        </div>
      </div>
    </div>
  );
}

/**
 * Interactive minimalist workspace preview card for the landing page,
 * styled directly after the frosted ivory-and-terracotta <WorkspaceHome /> aesthetic.
 */
export function LandingWorkspacePreview() {
  const [activeId, setActiveId] = useState<PreviewTabId>('matters');
  const activeTab = PREVIEW_TABS.find((t) => t.id === activeId) ?? MATTERS_TAB;

  return (
    <div className="relative mx-auto w-full max-w-[1120px]">
      {/* Subtle warm ambient halo behind the frosted glass showcase */}
      <div
        aria-hidden="true"
        className="pointer-events-none absolute -top-10 right-6 -bottom-10 left-6 -z-10 rounded-[48px] blur-[64px]"
        style={{
          background:
            'radial-gradient(ellipse 68% 65% at 72% 45%, rgba(244, 170, 128, 0.34) 0%, rgba(249, 206, 178, 0.2) 48%, rgba(250, 245, 240, 0) 78%)',
        }}
      />

      <div className="overflow-hidden rounded-[28px] border border-white/90 bg-white/65 shadow-[0_20px_60px_rgba(180,80,35,0.08)] backdrop-blur-2xl">
        {/* Top segmented mode switcher bar */}
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[#111110]/[0.06] bg-white/40 px-5 py-3.5 sm:px-7">
          <div className="flex items-center gap-2 text-xs font-medium text-[#3A3A3A]/75">
            <span className="h-2 w-2 rounded-full bg-[#C84B1E]" aria-hidden="true" />
            <span>REFIRM Workspace</span>
          </div>

          <div
            role="tablist"
            aria-label="Workspace capabilities"
            className="flex flex-wrap items-center gap-1.5"
          >
            {PREVIEW_TABS.map((tab) => {
              const Icon = tab.icon;
              const selected = tab.id === activeId;
              return (
                <button
                  key={tab.id}
                  type="button"
                  role="tab"
                  aria-selected={selected}
                  onClick={() => setActiveId(tab.id)}
                  className={cn(
                    'inline-flex h-8 items-center gap-1.5 rounded-full px-3.5 text-xs font-medium transition-all',
                    selected
                      ? 'bg-[#111110] text-white shadow-xs'
                      : 'border border-white/80 bg-white/70 text-[#3A3A3A] hover:border-[#C84B1E]/25 hover:bg-white hover:text-[#111110]',
                  )}
                >
                  <Icon size={13} aria-hidden="true" />
                  <span>{tab.label}</span>
                </button>
              );
            })}
          </div>
        </div>

        {/* Clean 2-column showcase body */}
        <div className="grid grid-cols-1 gap-8 p-6 sm:p-8 lg:grid-cols-[minmax(0,0.9fr)_minmax(0,1.1fr)] lg:items-stretch lg:gap-10 lg:p-10">
          <div className="flex flex-col justify-between gap-6">
            <div>
              <span className="text-[11px] font-semibold tracking-[0.08em] text-[#A83814] uppercase">
                {activeTab.eyebrow}
              </span>
              <h3 className="font-display mt-2.5 text-2xl leading-[1.18] font-semibold tracking-[-0.02em] text-[#111110] sm:text-[28px]">
                {activeTab.title}
              </h3>
              <p className="mt-3 max-w-[40ch] text-[14.5px] leading-relaxed text-[#3A3A3A]/80">
                {activeTab.summary}
              </p>
            </div>

            <div className="flex flex-col gap-4">
              {/* Quiet miniature prompt bar matching Workspace Home */}
              <div
                aria-hidden="true"
                className="flex items-center justify-between gap-2.5 rounded-full border border-white/90 bg-white/80 px-4 py-2 text-xs text-[#3A3A3A]/75 shadow-[0_6px_20px_rgba(180,80,35,0.05)]"
              >
                <div className="flex min-w-0 items-center gap-2">
                  <Sparkles size={13} className="shrink-0 text-[#C84B1E]" />
                  <span className="truncate">{activeTab.promptExample}</span>
                </div>
                <span className="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-[#111110] text-white">
                  <ArrowRight size={11} />
                </span>
              </div>

              <div>
                <Link
                  href={activeTab.ctaHref}
                  className="inline-flex items-center gap-1.5 text-[13px] font-semibold text-[#111110] transition-colors hover:text-[#A83814]"
                >
                  <span>{activeTab.ctaLabel}</span>
                  <ArrowRight size={14} aria-hidden="true" />
                </Link>
              </div>
            </div>
          </div>

          <div className="rounded-2xl border border-white/90 bg-[#FAF6F2]/75 p-5 shadow-[inset_0_1px_0_rgba(255,255,255,0.92)] sm:p-6">
            <PreviewCanvas tabId={activeTab.id} />
          </div>
        </div>
      </div>
    </div>
  );
}
