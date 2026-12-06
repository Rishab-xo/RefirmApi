import { Show } from '@clerk/nextjs';
import { ArrowRight, BookOpen, PenLine, ShieldCheck, Sparkles } from 'lucide-react';
import Link from 'next/link';
import type { ComponentType } from 'react';
import { SubtleReveal } from '@/components/home/hero/SubtleReveal';
import { AdvocacyIcon, MatterDossierIcon, PrecedentScaleIcon } from '@/components/ui/RefirmIcons';
import { RefirmLogo } from '@/components/ui/RefirmLogo';
import { LandingWorkspacePreview } from './LandingWorkspacePreview';

interface PillarItem {
  href: string;
  title: string;
  description: string;
  icon: ComponentType<{
    size?: number;
    strokeWidth?: number;
    className?: string;
    'aria-hidden'?: boolean | 'true' | 'false';
  }>;
}

const CORE_PILLARS: readonly PillarItem[] = [
  {
    href: '/workspaces?tab=hub',
    title: 'Matter Workspaces',
    description: 'Keep client facts, hearings, uploaded PDFs, and AI threads anchored per case.',
    icon: MatterDossierIcon,
  },
  {
    href: '/judgments',
    title: 'Supreme Court Precedents',
    description: 'Search 35,000+ verified authorities with key legal propositions and ratio.',
    icon: PrecedentScaleIcon,
  },
  {
    href: '/acts',
    title: 'BNS · BNSS · BSA Crosswalk',
    description: 'Navigate IPC, CrPC, and Evidence Act transitions side by side with ease.',
    icon: BookOpen,
  },
  {
    href: '/workspaces?tab=drafting',
    title: 'AI Legal Drafting',
    description: 'Turn plain instructions and client facts into court-ready pleadings and notices.',
    icon: PenLine,
  },
  {
    href: '/intake',
    title: 'Pre-Litigation Intake',
    description: 'Assess plain-language client disputes across 163 Indian Bare Acts in seconds.',
    icon: Sparkles,
  },
  {
    href: '/workspaces?tab=free-arguments',
    title: 'Arguments Studio',
    description: 'Stress-test submissions and anticipate counter-arguments ahead of hearings.',
    icon: AdvocacyIcon,
  },
];

function Eyebrow({ label }: { label: string }) {
  return (
    <div className="inline-flex items-center gap-2">
      <span aria-hidden="true" className="h-[2px] w-3.5 rounded-full bg-[#C84B1E]" />
      <span className="text-[11px] font-semibold tracking-[0.08em] text-[#A83814] uppercase">
        {label}
      </span>
    </div>
  );
}

/**
 * Minimalist post-hero landing sections styled with REFIRM Workspace glass surfaces,
 * warm cream-and-terracotta palette, and generous breathing room.
 */
export function LandingSections() {
  return (
    <div className="relative overflow-hidden">
      {/* Whisper-soft warm ambient blooms matching WorkspaceAmbientBackground */}
      <div
        aria-hidden="true"
        className="pointer-events-none absolute top-[18%] -left-[12%] h-[520px] w-[520px] rounded-full blur-[110px]"
        style={{
          background:
            'radial-gradient(circle, rgba(244, 170, 128, 0.22) 0%, rgba(250, 245, 240, 0) 72%)',
        }}
      />
      <div
        aria-hidden="true"
        className="pointer-events-none absolute -right-[10%] bottom-[8%] h-[560px] w-[560px] rounded-full blur-[110px]"
        style={{
          background:
            'radial-gradient(circle, rgba(236, 132, 78, 0.24) 0%, rgba(248, 184, 146, 0.14) 45%, rgba(250, 245, 240, 0) 76%)',
        }}
      />

      <div className="relative z-10 mx-auto max-w-[1200px] px-5 sm:px-8">
        {/* ─── SECTION 1: CONNECTED WORKSPACE PREVIEW ─── */}
        <section className="pt-16 pb-16 sm:pt-24 sm:pb-20">
          <div className="mx-auto mb-10 max-w-[640px] text-center sm:mb-14">
            <Eyebrow label="Connected Workspace" />
            <h2 className="font-display mt-3 text-3xl leading-[1.12] font-semibold tracking-[-0.025em] text-[#111110] sm:text-[42px]">
              Clarity across every stage of a matter.
            </h2>
            <p className="mt-3.5 text-[15px] leading-relaxed text-[#3A3A3A]/80 sm:text-base">
              Research, draft, review, and track cases inside one serene glass workspace built for
              Indian legal practice.
            </p>
          </div>

          <SubtleReveal>
            <LandingWorkspacePreview />
          </SubtleReveal>
        </section>

        {/* ─── SECTION 2: CORE CAPABILITIES (FROSTED 3x2 GRID) ─── */}
        <section className="border-t border-[#111110]/[0.06] py-16 sm:py-24">
          <div className="mb-10 flex flex-col items-start justify-between gap-4 sm:flex-row sm:items-end">
            <div>
              <Eyebrow label="Core Modules" />
              <h2 className="font-display mt-3 text-2xl leading-tight font-semibold tracking-[-0.02em] text-[#111110] sm:text-[34px]">
                Everything essential. Nothing in your way.
              </h2>
            </div>
            <Link
              href="/workspaces?tab=home"
              className="inline-flex items-center gap-1.5 text-[13px] font-semibold text-[#111110] transition-colors hover:text-[#A83814]"
            >
              <span>Enter workspace</span>
              <ArrowRight size={14} aria-hidden="true" />
            </Link>
          </div>

          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
            {CORE_PILLARS.map((item) => {
              const Icon = item.icon;
              return (
                <Link
                  key={item.title}
                  href={item.href}
                  className="group flex h-full flex-col justify-start rounded-2xl border border-white/85 bg-white/62 p-6 shadow-[0_10px_30px_rgba(180,80,35,0.05)] backdrop-blur-xl transition-all hover:-translate-y-0.5 hover:border-[#C84B1E]/25 hover:bg-white/85 hover:shadow-[0_14px_34px_rgba(180,80,35,0.09)]"
                >
                  <div className="mb-4 flex w-full items-center justify-between">
                    <span className="inline-flex h-9 w-9 items-center justify-center rounded-xl bg-[#FBE4D6]/85 text-[#A83814]">
                      <Icon size={17} strokeWidth={1.65} aria-hidden="true" />
                    </span>
                    <ArrowRight
                      size={15}
                      className="text-[#3A3A3A]/40 transition-transform group-hover:translate-x-0.5 group-hover:text-[#A83814]"
                      aria-hidden="true"
                    />
                  </div>
                  <h3 className="font-display mb-1.5 text-[16px] leading-snug font-semibold tracking-[-0.015em] text-[#111110]">
                    {item.title}
                  </h3>
                  <p className="text-[13px] leading-[1.5] text-[#3A3A3A]/75">{item.description}</p>
                </Link>
              );
            })}
          </div>
        </section>

        {/* ─── SECTION 3: INDIAN STATUTORY GROUNDING & TRUST ─── */}
        <section className="border-t border-[#111110]/[0.06] py-16 sm:py-24">
          <div className="grid grid-cols-1 items-center gap-10 lg:grid-cols-[minmax(0,0.95fr)_minmax(0,1.05fr)] lg:gap-14">
            <div className="flex flex-col items-start">
              <Eyebrow label="Grounded in Indian Law" />
              <h2 className="font-display mt-3 text-2xl leading-tight font-semibold tracking-[-0.02em] text-[#111110] sm:text-[34px]">
                Every citation verifiable down to the section.
              </h2>
              <p className="mt-4 max-w-[44ch] text-[15px] leading-relaxed text-[#3A3A3A]/80">
                Transition effortlessly between legacy codes and BNS, BNSS, and BSA while reading
                the binding Supreme Court precedent behind each provision.
              </p>

              <div className="mt-6 inline-flex items-center gap-2.5 rounded-full border border-white/85 bg-white/65 px-4 py-2 text-xs font-medium text-[#3A3A3A] shadow-[0_4px_16px_rgba(180,80,35,0.04)] backdrop-blur-md">
                <ShieldCheck size={15} className="shrink-0 text-[#A83814]" aria-hidden="true" />
                <span>End-to-end encrypted · Client matters stay strictly private</span>
              </div>
            </div>

            <div className="flex flex-col gap-4">
              <Link
                href="/acts"
                className="group rounded-2xl border border-white/85 bg-white/65 p-5 shadow-[0_10px_30px_rgba(180,80,35,0.05)] backdrop-blur-xl transition-all hover:border-[#C84B1E]/25 hover:bg-white/88 sm:p-6"
              >
                <div className="flex items-center justify-between gap-3">
                  <span className="text-[11px] font-semibold tracking-[0.06em] text-[#A83814] uppercase">
                    Statutory Crosswalk
                  </span>
                  <ArrowRight
                    size={14}
                    className="text-[#3A3A3A]/45 transition-transform group-hover:translate-x-0.5 group-hover:text-[#A83814]"
                    aria-hidden="true"
                  />
                </div>
                <div className="mt-3 flex flex-wrap items-center gap-2.5">
                  <span className="rounded-lg border border-[#EAE3DC] bg-[#FAF6F2] px-3 py-1.5 text-xs font-semibold text-[#3A3A3A]">
                    CrPC § 438
                  </span>
                  <ArrowRight size={13} className="text-[#A83814]" aria-hidden="true" />
                  <span className="rounded-lg bg-[#FBE4D6]/85 px-3 py-1.5 text-xs font-semibold text-[#A83814]">
                    BNSS § 482 · Anticipatory Bail
                  </span>
                </div>
                <p className="mt-2.5 text-[12.5px] text-[#3A3A3A]/75">
                  Instant section-by-section mapping across IPC, CrPC, IEA and BNS, BNSS, BSA.
                </p>
              </Link>

              <Link
                href="/judgments"
                className="group rounded-2xl border border-white/85 bg-white/65 p-5 shadow-[0_10px_30px_rgba(180,80,35,0.05)] backdrop-blur-xl transition-all hover:border-[#C84B1E]/25 hover:bg-white/88 sm:p-6"
              >
                <div className="flex items-center justify-between gap-3">
                  <span className="text-[11px] font-semibold tracking-[0.06em] text-[#A83814] uppercase">
                    Verified Precedent Library
                  </span>
                  <ArrowRight
                    size={14}
                    className="text-[#3A3A3A]/45 transition-transform group-hover:translate-x-0.5 group-hover:text-[#A83814]"
                    aria-hidden="true"
                  />
                </div>
                <div className="font-display mt-2.5 text-[15px] font-semibold text-[#111110]">
                  Sushila Aggarwal v. State (NCT of Delhi)
                </div>
                <div className="mt-0.5 text-xs text-[#3A3A3A]/70">
                  Supreme Court of India · (2020) 5 SCC 1
                </div>
              </Link>
            </div>
          </div>
        </section>

        {/* ─── SECTION 4: CALM FROSTED CLOSING CTA ─── */}
        <section className="pb-16 sm:pb-24">
          <div className="relative overflow-hidden rounded-[28px] border border-white/90 bg-white/65 px-6 py-12 text-center shadow-[0_20px_60px_rgba(180,80,35,0.08)] backdrop-blur-2xl sm:px-14 sm:py-16">
            <div
              aria-hidden="true"
              className="pointer-events-none absolute -right-24 -bottom-24 h-72 w-72 rounded-full blur-[60px]"
              style={{
                background:
                  'radial-gradient(circle, rgba(235, 114, 56, 0.36) 0%, rgba(249, 206, 178, 0.2) 48%, rgba(255, 255, 255, 0) 76%)',
              }}
            />

            <div className="relative z-10 mx-auto max-w-[560px]">
              <h2 className="font-display text-2xl leading-tight font-semibold tracking-[-0.02em] text-[#111110] sm:text-[34px]">
                Ready to elevate your legal practice?
              </h2>
              <p className="mt-3 text-[15px] leading-relaxed text-[#3A3A3A]/80">
                Begin with structured client intake, draft with precedent clarity, or open your
                connected matter workspace.
              </p>

              <div className="mt-7 flex flex-wrap items-center justify-center gap-3">
                <Show when="signed-in">
                  <Link
                    href="/workspaces?tab=home"
                    className="inline-flex h-10 items-center justify-center gap-2 rounded-full bg-[#111110] px-5 text-[13px] font-semibold text-white shadow-[0_10px_24px_rgba(17,17,16,0.2)] transition-colors hover:bg-[#232323]"
                  >
                    <span>Open Workspace</span>
                    <ArrowRight size={14} aria-hidden="true" />
                  </Link>
                </Show>
                <Show when="signed-out">
                  <Link
                    href="/sign-in"
                    className="inline-flex h-10 items-center justify-center gap-2 rounded-full bg-[#111110] px-5 text-[13px] font-semibold text-white shadow-[0_10px_24px_rgba(17,17,16,0.2)] transition-colors hover:bg-[#232323]"
                  >
                    <span>Get Started</span>
                    <ArrowRight size={14} aria-hidden="true" />
                  </Link>
                </Show>

                <Link
                  href="/intake"
                  className="inline-flex h-10 items-center justify-center gap-2 rounded-full border border-white/90 bg-white/80 px-5 text-[13px] font-semibold text-[#111110] shadow-xs backdrop-blur-md transition-colors hover:bg-white"
                >
                  <span>Start Case Intake</span>
                </Link>
              </div>
            </div>
          </div>
        </section>

        {/* ─── MINIMALIST BRAND FOOTER ─── */}
        <footer className="border-t border-[#111110]/[0.07] py-10">
          <div className="flex flex-col items-start justify-between gap-6 sm:flex-row sm:items-center">
            <div className="flex flex-col gap-1.5">
              <RefirmLogo className="text-base" />
              <p className="text-xs text-[#3A3A3A]/70">
                One intelligent workspace for Indian legal research, drafting, and matters.
              </p>
            </div>

            <nav
              aria-label="Footer navigation"
              className="flex flex-wrap items-center gap-5 text-xs"
            >
              <Link
                href="/judgments"
                className="font-medium text-[#3A3A3A]/80 transition-colors hover:text-[#111110]"
              >
                Judgments
              </Link>
              <Link
                href="/acts"
                className="font-medium text-[#3A3A3A]/80 transition-colors hover:text-[#111110]"
              >
                Acts
              </Link>
              <Link
                href="/workspaces?tab=free-arguments"
                className="font-medium text-[#3A3A3A]/80 transition-colors hover:text-[#111110]"
              >
                Arguments
              </Link>
              <Link
                href="/intake"
                className="font-medium text-[#3A3A3A]/80 transition-colors hover:text-[#111110]"
              >
                Intake
              </Link>
              <Link
                href="/workspaces?tab=home"
                className="font-medium text-[#111110] transition-colors hover:text-[#A83814]"
              >
                Workspace
              </Link>
            </nav>
          </div>
        </footer>
      </div>
    </div>
  );
}
