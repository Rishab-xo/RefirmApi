import { Show } from '@clerk/nextjs';
import {
  ArrowRight,
  ArrowUp,
  BookOpen,
  Briefcase,
  ChevronDown,
  ChevronRight,
  ChevronUp,
  Copy,
  Download,
  FileText,
  Paperclip,
  Plus,
  Scale,
  Search,
  Share2,
  Sparkles,
} from 'lucide-react';
import Link from 'next/link';
import { PreviewPills } from '@/components/home/PreviewPills';
import { Badge } from '@/components/ui/Badge';
import { buttonClassName } from '@/components/ui/Button';

/**
 * Marketing home page. The "replica" cards are static product previews: their
 * toolbar controls are decorative (not focusable); only real navigation is a link.
 */

function PaperTopActions() {
  return (
    <div className="flex items-center gap-1.5" aria-hidden="true">
      <span className="inline-flex h-7 w-7 items-center justify-center rounded-sm text-gray-500">
        <Copy size={13} />
      </span>
      <span className="inline-flex h-7 w-7 items-center justify-center rounded-sm text-gray-500">
        <Search size={13} />
      </span>
      <span className="inline-flex h-7 w-7 items-center justify-center rounded-sm text-gray-500">
        <Share2 size={13} />
      </span>
      <span className="inline-flex items-center gap-1 rounded-full border border-gray-200 bg-white px-2.5 py-1 text-xs font-medium text-gray-700">
        <Download size={12} /> Download <ChevronDown size={11} />
      </span>
    </div>
  );
}

function FollowUpInput() {
  return (
    <div
      className="mt-auto flex items-center gap-2 rounded-full border border-gray-200 bg-white px-3 py-2 text-xs text-gray-400"
      aria-hidden="true"
    >
      <span className="flex-1 truncate">Ask a follow-up...</span>
      <Paperclip size={14} />
      <div className="inline-flex h-6 w-6 items-center justify-center rounded-full bg-gray-900 text-white">
        <ArrowUp size={12} />
      </div>
    </div>
  );
}

export default function HomePage() {
  return (
    <div className="mx-auto max-w-[1320px] px-4 sm:px-6">
      {/* ─── HERO ─── */}
      <section className="py-12 text-center sm:py-16">
        <div className="mb-6 inline-flex items-center gap-2 rounded-full border border-gray-200 bg-white px-4 py-1.5 text-xs font-semibold tracking-wider text-gray-600 shadow-sm">
          <Scale size={14} className="text-accent-600" aria-hidden="true" />
          <span>BUILT FOR INDIAN ADVOCATES &amp; LITIGATION PRACTICES</span>
        </div>

        <h1 className="font-display mx-auto mb-5 max-w-[18ch] text-3xl leading-tight font-semibold tracking-tight text-balance text-gray-900 sm:text-4xl">
          The AI Legal Operating System for Modern Advocates.
        </h1>

        <p className="mx-auto mb-8 max-w-[60ch] text-md leading-normal text-gray-500">
          From client instructions to court-ready legal drafts, case-grounded research, and verified
          courtroom arguments — backed by a strict zero-hallucination Authority Firewall.
        </p>

        <div className="flex flex-wrap items-center justify-center gap-3">
          <Show when="signed-in">
            <Link
              href="/workspaces"
              className={buttonClassName({ variant: 'primary', size: 'lg' })}
            >
              <Briefcase size={16} aria-hidden="true" />
              <span>Open workspace</span>
              <ArrowRight size={16} aria-hidden="true" />
            </Link>
          </Show>
          <Show when="signed-out">
            <Link href="/sign-in" className={buttonClassName({ variant: 'primary', size: 'lg' })}>
              <Briefcase size={16} aria-hidden="true" />
              <span>Sign in to start</span>
              <ArrowRight size={16} aria-hidden="true" />
            </Link>
          </Show>
          <Link href="/intake" className={buttonClassName({ variant: 'secondary', size: 'lg' })}>
            <Sparkles size={16} aria-hidden="true" />
            <span>Start a case intake</span>
          </Link>
        </div>
      </section>

      {/* ─── SECTION 1: KEEP MATTERS TOGETHER ─── */}
      <section className="border-t border-gray-200 py-12 sm:py-16">
        <div className="grid grid-cols-1 items-center gap-8 lg:grid-cols-[minmax(0,400px)_1fr] lg:gap-12">
          <div className="flex flex-col items-start gap-4">
            <span className="text-xs font-semibold tracking-wider text-accent-600 uppercase">
              BUILT TO KEEP MATTERS TOGETHER
            </span>
            <h2 className="font-display text-2xl leading-tight font-semibold tracking-tight text-gray-900 sm:text-3xl">
              Files, chats and cases. One matter.
            </h2>
            <p className="text-md leading-normal text-gray-500">
              Keep the work for a matter together, then come back later without piecing everything
              together again.
            </p>
            <Link
              href="/workspaces?tab=hub"
              className={buttonClassName({ variant: 'primary', size: 'md' })}
            >
              <span>Open a matter</span>
              <ArrowRight size={16} aria-hidden="true" />
            </Link>
          </div>

          <div className="flex flex-col gap-4">
            <div className="rounded-lg border border-gray-200 bg-white p-4 shadow-lg">
              <div className="mb-3 ml-auto max-w-[85%] rounded-lg bg-gray-100 px-3.5 py-2.5 text-sm text-gray-900">
                When is the next hearing, and is interim protection still on?
              </div>
              <div className="mb-3 flex items-start gap-2 text-sm text-gray-700">
                <Sparkles
                  size={16}
                  className="mt-0.5 shrink-0 text-accent-600"
                  aria-hidden="true"
                />
                <span>
                  Monday, 5 October, for arguments. Interim protection continues till then under the
                  order of 17 September.
                </span>
              </div>
              <div
                className="flex flex-wrap items-center gap-2 rounded-full border border-gray-200 bg-gray-50 px-3 py-2 text-xs text-gray-500"
                aria-hidden="true"
              >
                <div className="inline-flex items-center gap-1 rounded-full bg-white px-2.5 py-1 font-medium text-gray-800 shadow-sm">
                  <Briefcase size={12} />
                  <span>Sharma v State</span>
                  <ChevronDown size={12} />
                </div>
                <span className="flex-1 truncate text-gray-400">Describe your request...</span>
                <Paperclip size={14} />
                <div className="inline-flex h-6 w-6 items-center justify-center rounded-full bg-gray-900 text-white">
                  <ArrowUp size={12} />
                </div>
              </div>
            </div>

            <div className="max-h-[560px] overflow-hidden rounded-lg border border-gray-200 bg-white p-5 shadow-lg">
              <div className="mb-4 flex flex-wrap items-start justify-between gap-3 border-b border-gray-100 pb-4">
                <div>
                  <h3 className="font-display text-lg font-semibold text-gray-900">
                    Sharma v State
                  </h3>
                  <div className="text-xs text-gray-500">3 chats · 3 files</div>
                  <div className="mt-1 text-sm text-gray-600">
                    Anticipatory bail for Rohan Sharma. FIR 214/2026, Bandra police station.
                  </div>
                </div>
                <Link
                  href="/workspaces?tab=hub"
                  className={buttonClassName({ variant: 'primary', size: 'sm' })}
                >
                  New chat with matter
                </Link>
              </div>

              <div className="mb-4">
                <div className="mb-2 flex items-center gap-2 text-xs font-semibold text-gray-700">
                  <span>Court cases</span>
                  <Badge variant="neutral">1</Badge>
                </div>
                <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-gray-200 bg-gray-50 p-3">
                  <div>
                    <div className="text-sm font-semibold text-gray-900">
                      Rohan Sharma v. State of Maharashtra
                    </div>
                    <div className="text-xs text-gray-500">
                      ABA 1184/2026 · City Civil and Sessions Court, Greater Bombay
                    </div>
                  </div>
                  <div className="flex items-center gap-2 text-xs">
                    <span className="text-gray-600">
                      Next 5 Oct <span className="text-gray-400">(In 13 days)</span>
                    </span>
                    <Badge variant="success">Pending</Badge>
                  </div>
                </div>
              </div>

              <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                <div>
                  <div className="mb-2 flex items-center gap-2 text-xs font-semibold text-gray-700">
                    <span>Chats</span>
                    <Badge variant="neutral">3</Badge>
                  </div>
                  <div className="flex flex-col divide-y divide-gray-100 rounded-md border border-gray-200">
                    <Link
                      href="/workspaces?tab=drafting"
                      className="px-3 py-2 transition-colors hover:bg-gray-50"
                    >
                      <div className="text-sm font-medium text-gray-900">
                        Anticipatory bail application
                      </div>
                      <div className="text-xs text-gray-500">Draft · 22 Sep 2026</div>
                    </Link>
                    <Link
                      href="/workspaces?tab=research"
                      className="px-3 py-2 transition-colors hover:bg-gray-50"
                    >
                      <div className="text-sm font-medium text-gray-900">
                        Anticipatory bail after chargesheet
                      </div>
                      <div className="text-xs text-gray-500">Research · 22 Sep 2026</div>
                    </Link>
                    <Link
                      href="/workspaces?tab=review"
                      className="px-3 py-2 transition-colors hover:bg-gray-50"
                    >
                      <div className="text-sm font-medium text-gray-900">
                        Review of FIR 214/2026
                      </div>
                      <div className="text-xs text-gray-500">Review · 21 Sep 2026</div>
                    </Link>
                  </div>
                </div>

                <div>
                  <div className="mb-2 flex items-center gap-2 text-xs font-semibold text-gray-700">
                    <span>Files</span>
                    <Badge variant="neutral">3</Badge>
                  </div>
                  <div className="flex flex-col divide-y divide-gray-100 rounded-md border border-gray-200">
                    <Link
                      href="/workspaces?tab=review"
                      className="px-3 py-2 transition-colors hover:bg-gray-50"
                    >
                      <div className="text-sm font-medium text-gray-900">FIR 214-2026.pdf</div>
                      <div className="text-xs text-gray-500">1.2 MB · 21 Sep 2026</div>
                    </Link>
                    <Link
                      href="/workspaces?tab=review"
                      className="px-3 py-2 transition-colors hover:bg-gray-50"
                    >
                      <div className="text-sm font-medium text-gray-900">
                        Complainant email trail.pdf
                      </div>
                      <div className="text-xs text-gray-500">640 KB · 21 Sep 2026</div>
                    </Link>
                    <Link
                      href="/workspaces?tab=review"
                      className="px-3 py-2 transition-colors hover:bg-gray-50"
                    >
                      <div className="text-sm font-medium text-gray-900">
                        Order dated 17-09-2026.pdf
                      </div>
                      <div className="text-xs text-gray-500">210 KB · 18 Sep 2026</div>
                    </Link>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* ─── SECTION 2: DRAFT ─── */}
      <section className="border-t border-gray-200 py-12 sm:py-16">
        <div className="grid grid-cols-1 items-center gap-8 lg:grid-cols-[minmax(0,400px)_1fr] lg:gap-12">
          <div className="flex flex-col items-start gap-4">
            <span className="text-xs font-semibold tracking-wider text-accent-600 uppercase">
              BUILT TO DRAFT
            </span>
            <h2 className="font-display text-2xl leading-tight font-semibold tracking-tight text-gray-900 sm:text-3xl">
              From instructions to a working legal draft.
            </h2>
            <p className="text-md leading-normal text-gray-500">
              Tell Refirm what you need. Start with the draft, then keep shaping it until it says
              exactly what you want it to.
            </p>
            <Link
              href="/workspaces?tab=drafting"
              className={buttonClassName({ variant: 'primary', size: 'md' })}
            >
              <span>Start drafting</span>
              <ArrowRight size={16} aria-hidden="true" />
            </Link>
          </div>

          <div className="flex flex-col gap-4">
            <div className="rounded-lg border border-gray-200 bg-white p-4 shadow-lg">
              <div className="mb-3 flex flex-wrap gap-1.5" aria-hidden="true">
                <Badge variant="neutral">Make formal</Badge>
                <Badge variant="neutral">Shorten</Badge>
                <Badge variant="neutral">Make stronger</Badge>
                <Badge variant="neutral">Rewrite</Badge>
                <Badge variant="accent">Ask Refirm</Badge>
              </div>
              <div
                className="mb-3 flex items-center gap-2 rounded-md border border-gray-200 bg-gray-50 px-3 py-1.5"
                aria-hidden="true"
              >
                <input
                  type="text"
                  className="w-full bg-transparent text-xs text-gray-800 outline-none"
                  readOnly
                  tabIndex={-1}
                  value="Add that he joined on 2 September"
                />
                <span className="rounded-full bg-gray-900 px-3 py-1 text-xs font-semibold text-white">
                  Apply
                </span>
              </div>
              <div className="mb-2 text-xs leading-relaxed text-gray-700">
                2.{' '}
                <span className="rounded-sm border border-accent-100 bg-accent-50 px-1.5 py-0.5 font-medium text-accent-700">
                  The Applicant has appeared before the investigating officer on each occasion he
                  was called and has produced every document sought. There is no allegation that he
                  has tampered with evidence or influenced any witness.
                </span>
              </div>
              <div className="text-xs text-gray-500">
                <strong className="text-gray-800">Edit with AI.</strong> Select any part of the
                document to make it formal, shorten it, make it stronger or rewrite it, or ask
                Refirm for exactly the change you want.
              </div>
            </div>

            <div className="grid max-h-[560px] grid-cols-1 overflow-hidden rounded-lg border border-gray-200 bg-white shadow-lg md:grid-cols-[260px_1fr]">
              <div className="flex flex-col gap-3 border-b border-gray-200 bg-gray-50 p-4 md:border-r md:border-b-0">
                <div className="rounded-md bg-white p-3 text-xs leading-normal text-gray-800 shadow-sm">
                  Draft an anticipatory bail application under Section 482 BNSS for Rohan Sharma.
                  FIR 214/2026, Bandra police station, under Sections 318(4) and 61(2) BNS.
                </div>
                <div className="flex items-start gap-2 text-xs leading-normal text-gray-700">
                  <Sparkles
                    size={14}
                    className="mt-0.5 shrink-0 text-accent-600"
                    aria-hidden="true"
                  />
                  <span>
                    Draft ready. Paragraph 3 relies on the Supreme Court&apos;s ruling that a
                    chargesheet does not bar anticipatory bail.
                  </span>
                </div>
                <FollowUpInput />
              </div>

              <div className="flex flex-col p-4">
                <div className="mb-3 flex flex-wrap items-center justify-between gap-2 border-b border-gray-100 pb-2">
                  <div className="flex items-center gap-1.5 text-xs font-semibold text-gray-800">
                    <span>Anticipatory Bail Application — Rohan Sharma v3</span>
                    <ChevronDown size={13} aria-hidden="true" />
                  </div>
                  <PaperTopActions />
                </div>

                <div className="flex flex-col gap-2 rounded-md border border-gray-100 bg-gray-50 p-4 text-xs leading-relaxed text-gray-700">
                  <div className="text-center font-bold text-gray-900">
                    IN THE COURT OF SESSIONS FOR GREATER BOMBAY AT MUMBAI
                  </div>
                  <div className="text-center text-gray-500">
                    Anticipatory Bail Application No. ___ of 2026
                  </div>
                  <div className="text-center font-semibold text-gray-800">
                    ANTICIPATORY BAIL APPLICATION UNDER SECTION 482 BNSS, 2023
                  </div>
                  <div className="mt-1 flex justify-between font-medium text-gray-900">
                    <span>Rohan Sharma ... Applicant</span>
                    <span>versus</span>
                    <span>State of Maharashtra ... Respondent</span>
                  </div>
                  <p className="mt-1">
                    1. The Applicant apprehends arrest in connection with FIR No. 214 of 2026
                    registered at Bandra Police Station.
                  </p>
                  <p>
                    2. The Applicant has appeared before the investigating officer on each occasion
                    he was called and produced every document sought.
                  </p>
                  <div className="mt-2 border-t border-gray-200 pt-2 text-gray-400">
                    Bail Application · Saved
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* ─── SECTION 3: FIND THE LAW ─── */}
      <section className="border-t border-gray-200 py-12 sm:py-16">
        <div className="grid grid-cols-1 items-center gap-8 lg:grid-cols-[minmax(0,400px)_1fr] lg:gap-12">
          <div className="flex flex-col items-start gap-4">
            <div className="w-full rounded-lg border border-gray-200 bg-white p-4 shadow-md">
              <div className="mb-1 flex items-center justify-between text-sm font-semibold text-gray-900">
                <span>Sushila Aggarwal v. State (NCT of Delhi)</span>
                <ChevronDown size={14} aria-hidden="true" />
              </div>
              <Badge variant="accent" className="mb-2">
                Used in memo
              </Badge>
              <div className="mb-2 text-xs text-gray-500">
                Supreme Court of India · 29 Jan 2020 · (2020) 5 SCC 1
              </div>
              <div className="text-xs font-semibold text-gray-700">Key legal proposition</div>
              <p className="mt-1 text-xs leading-normal text-gray-600">
                The life of an anticipatory bail order does not end when the accused is summoned or
                charges are framed; it can continue till the end of the trial.
              </p>
            </div>

            <span className="text-xs font-semibold tracking-wider text-accent-600 uppercase">
              BUILT TO FIND THE LAW
            </span>
            <h2 className="font-display text-2xl leading-tight font-semibold tracking-tight text-gray-900 sm:text-3xl">
              Ask the question. See the law behind the answer.
            </h2>
            <p className="text-md leading-normal text-gray-500">
              Research Indian law, find relevant judgments and follow the answer back to the
              authority it came from.
            </p>
            <Link
              href="/workspaces?tab=research"
              className={buttonClassName({ variant: 'primary', size: 'md' })}
            >
              <span>Start researching</span>
              <ArrowRight size={16} aria-hidden="true" />
            </Link>
          </div>

          <div className="grid max-h-[560px] grid-cols-1 overflow-hidden rounded-lg border border-gray-200 bg-white shadow-lg md:grid-cols-[220px_1fr_220px]">
            <div className="flex flex-col gap-3 border-b border-gray-200 bg-gray-50 p-4 md:border-r md:border-b-0">
              <div className="rounded-md bg-white p-3 text-xs text-gray-800 shadow-sm">
                Can anticipatory bail be granted after a chargesheet has been filed?
              </div>
              <div className="flex items-start gap-2 text-xs text-gray-700">
                <Sparkles
                  size={14}
                  className="mt-0.5 shrink-0 text-accent-600"
                  aria-hidden="true"
                />
                <span>
                  Yes. A chargesheet does not bar anticipatory bail; the memo sets out the position
                  and the two Supreme Court judgments behind it.
                </span>
              </div>
              <FollowUpInput />
            </div>

            <div className="flex flex-col gap-3 border-b border-gray-200 p-4 text-xs leading-relaxed text-gray-700 md:border-r md:border-b-0">
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-gray-100 pb-2">
                <span className="font-semibold text-gray-900">Research Memo</span>
                <PaperTopActions />
              </div>
              <div className="flex items-center gap-1.5 font-semibold text-gray-500">
                <BookOpen size={13} aria-hidden="true" />
                <span>Research Memo</span>
              </div>
              <p>
                <strong className="text-gray-900">Short answer.</strong> Yes. The filing of a
                chargesheet, or the court taking cognizance, does not by itself bar an application
                for anticipatory bail.
              </p>
              <p>
                <strong className="text-gray-900">The position.</strong> Section 482 of the BNSS
                carries forward the power in Section 438 CrPC.
              </p>
              <p>
                <strong className="text-gray-900">How long it lasts.</strong> A Constitution Bench
                held in Sushila Aggarwal v. State (NCT of Delhi) that{' '}
                <mark className="rounded-sm bg-warning-50 px-1 py-0.5 text-gray-900 ring-1 ring-warning-700/25">
                  the protection need not be limited to a fixed period and can continue till the end
                  of the trial
                </mark>
                .
              </p>
            </div>

            <div className="flex flex-col gap-3 p-4">
              <div className="flex items-center justify-between text-xs font-semibold text-gray-900">
                <span>Authorities</span>
                <ChevronRight size={14} aria-hidden="true" />
              </div>
              <div className="text-xs text-gray-500">2 judgments · 1 provision cited</div>
              <PreviewPills
                options={['Cases', 'Statutes']}
                defaultValue="Cases"
                label="Authority type"
              />
              <div className="rounded-md border border-accent-100 bg-accent-50 p-2.5 text-xs">
                <div className="font-semibold text-gray-900">
                  Sushila Aggarwal v. State (NCT of Delhi)
                </div>
                <Badge variant="accent" className="my-1">
                  Used in memo
                </Badge>
                <div className="text-gray-500">(2020) 5 SCC 1</div>
              </div>
              <div className="rounded-md border border-gray-200 p-2.5 text-xs">
                <div className="font-semibold text-gray-900">
                  Bharat Chaudhary v. State of Bihar
                </div>
                <Badge variant="neutral" className="my-1">
                  Used in memo
                </Badge>
                <div className="text-gray-500">(2003) 8 SCC 77</div>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* ─── SECTION 4: UNDERSTAND DOCUMENTS ─── */}
      <section className="border-t border-gray-200 py-12 sm:py-16">
        <div className="grid grid-cols-1 items-center gap-8 lg:grid-cols-[minmax(0,400px)_1fr] lg:gap-12">
          <div className="flex flex-col items-start gap-4">
            <span className="text-xs font-semibold tracking-wider text-accent-600 uppercase">
              BUILT TO UNDERSTAND DOCUMENTS
            </span>
            <h2 className="font-display text-2xl leading-tight font-semibold tracking-tight text-gray-900 sm:text-3xl">
              See what deserves a closer look.
            </h2>
            <p className="text-md leading-normal text-gray-500">
              Give Refirm a legal document and work through the important parts alongside the
              document itself.
            </p>
            <Link
              href="/workspaces?tab=review"
              className={buttonClassName({ variant: 'primary', size: 'md' })}
            >
              <span>Start a review</span>
              <ArrowRight size={16} aria-hidden="true" />
            </Link>

            <div className="mt-2 w-full rounded-lg border border-gray-200 bg-white p-4 shadow-md">
              <div className="mb-2 flex items-center justify-between text-xs font-semibold text-gray-900">
                <span>Risk Assessment</span>
                <div className="flex items-center gap-1 text-gray-400" aria-hidden="true">
                  <Copy size={13} />
                  <ChevronUp size={14} />
                </div>
              </div>
              <p className="mb-3 text-xs leading-normal text-gray-600">
                <strong className="text-gray-900">
                  Interest on delayed payment is not provided for.
                </strong>{' '}
                Clause 7 fixes payment at 30 days from invoice with no consequence for delay.
              </p>
              <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                <div className="rounded-md border border-gray-200 bg-gray-50 p-2.5 text-xs">
                  <div className="font-semibold text-gray-900">Section 61 · Sale of Goods Act</div>
                  <div className="text-gray-500">Interest by way of damages</div>
                </div>
                <div className="rounded-md border border-gray-200 bg-gray-50 p-2.5 text-xs">
                  <div className="font-semibold text-gray-900">Section 3 · Interest Act</div>
                  <div className="text-gray-500">Power of court to allow interest</div>
                </div>
              </div>
            </div>
          </div>

          <div className="grid max-h-[560px] grid-cols-1 overflow-hidden rounded-lg border border-gray-200 bg-white shadow-lg md:grid-cols-[220px_1fr_220px]">
            <div className="flex flex-col gap-3 border-b border-gray-200 bg-gray-50 p-4 md:border-r md:border-b-0">
              <div className="inline-flex items-center gap-1.5 rounded-md border border-gray-200 bg-white px-2.5 py-1.5 text-xs font-medium text-gray-700">
                <FileText size={13} aria-hidden="true" />
                <span className="truncate">Commercial-Services-Contract...</span>
              </div>
              <div className="rounded-md bg-white p-3 text-xs text-gray-800 shadow-sm">
                Review this commercial contract before we issue a recovery notice.
              </div>
              <div className="flex items-start gap-2 text-xs text-gray-700">
                <Sparkles
                  size={14}
                  className="mt-0.5 shrink-0 text-accent-600"
                  aria-hidden="true"
                />
                <span>
                  Review complete. The agreement has no contractual rate for delayed payment.
                </span>
              </div>
              <FollowUpInput />
            </div>

            <div className="flex flex-col gap-2 border-b border-gray-200 p-4 text-xs leading-relaxed text-gray-700 md:border-r md:border-b-0">
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-gray-100 pb-2">
                <span className="font-semibold text-gray-900">
                  Commercial-Services-Contract-2026.pdf
                </span>
                <PaperTopActions />
              </div>
              <div className="text-center font-bold text-gray-900">
                COMMERCIAL SERVICE AGREEMENT
              </div>
              <p>
                <strong>6. Inspection.</strong> The Buyer shall inspect the Goods on delivery and
                notify any shortfall within seven (7) days.
              </p>
              <p>
                <strong>7. Payment.</strong>{' '}
                <mark className="rounded-sm bg-warning-50 px-1 py-0.5 text-gray-900 ring-1 ring-warning-700/25">
                  The Buyer shall pay each invoice within 30 days of invoice, by bank transfer.
                </mark>
              </p>
              <p>
                <strong>8. Taxes.</strong> Prices are exclusive of GST, which shall be charged at
                the applicable rate.
              </p>
            </div>

            <div className="flex flex-col gap-2 p-4">
              <div className="flex items-center justify-between text-xs font-semibold text-gray-900">
                <span>Insights</span>
                <ChevronRight size={14} aria-hidden="true" />
              </div>
              <div className="text-xs text-gray-500">10 dimensions · 5 provisions cited</div>
              <PreviewPills
                options={['Statutes', 'Sections', 'Sources']}
                defaultValue="Sections"
                label="Insight type"
              />
              <ul className="flex list-none flex-col gap-1 text-xs text-gray-600">
                <li className="rounded-sm px-2 py-1">Final Summary and Recommendation</li>
                <li className="rounded-sm px-2 py-1">Commercial Review Analysis</li>
                <li className="rounded-sm px-2 py-1">Legal Review and Compliance</li>
                <li className="rounded-sm bg-accent-50 px-2 py-1 font-semibold text-accent-700">
                  Risk Assessment
                </li>
                <li className="rounded-sm px-2 py-1">Clause Accuracy and Consistency</li>
              </ul>
            </div>
          </div>
        </div>
      </section>

      {/* ─── SECTION 5: REUSE YOUR BEST WORK ─── */}
      <section className="border-t border-gray-200 py-12 sm:py-16">
        <div className="grid grid-cols-1 items-center gap-8 lg:grid-cols-[1fr_minmax(0,400px)] lg:gap-12">
          <div className="grid max-h-[560px] grid-cols-1 overflow-hidden rounded-lg border border-gray-200 bg-white shadow-lg md:grid-cols-[1fr_240px]">
            <div className="flex flex-col gap-3 border-b border-gray-200 p-4 md:border-r md:border-b-0">
              <div className="border-b border-gray-100 pb-2 text-xs font-semibold text-gray-900">
                My Template 1
              </div>
              <div className="text-center text-xs font-bold text-gray-900">AGREEMENT FOR SALE</div>
              <p className="text-xs leading-relaxed text-gray-700">
                This Agreement for Sale is made at Mumbai on{' '}
                <span className="rounded-sm border border-accent-100 bg-accent-50 px-1.5 py-0.5 font-medium text-accent-700">
                  14 August 2026
                </span>{' '}
                between{' '}
                <span className="rounded-sm border border-accent-100 bg-accent-50 px-1.5 py-0.5 font-medium text-accent-700">
                  Anil Mehta
                </span>{' '}
                and{' '}
                <span className="rounded-sm border border-accent-100 bg-accent-50 px-1.5 py-0.5 font-medium text-accent-700">
                  Priya Nair
                </span>
                .
              </p>
              <p className="text-xs leading-relaxed text-gray-700">
                The Seller agrees to sell the flat at{' '}
                <span className="rounded-sm border border-accent-100 bg-accent-50 px-1.5 py-0.5 font-medium text-accent-700">
                  Flat 1204, Sea Breeze CHS, Bandra (West), Mumbai 400050
                </span>{' '}
                for{' '}
                <span className="rounded-sm border border-accent-100 bg-accent-50 px-1.5 py-0.5 font-medium text-accent-700">
                  ₹2,40,00,000
                </span>
                .
              </p>
              <p className="text-xs leading-relaxed text-gray-700">
                1. The Buyer shall pay{' '}
                <span className="rounded-sm border border-accent-100 bg-accent-50 px-1.5 py-0.5 font-medium text-accent-700">
                  ₹24,00,000
                </span>{' '}
                on execution of this Agreement.
              </p>
            </div>

            <div className="flex flex-col gap-3 bg-gray-50 p-4">
              <div className="text-xs font-semibold text-gray-900">Particulars</div>
              <span
                className="inline-flex items-center gap-1 text-xs font-medium text-accent-600"
                aria-hidden="true"
              >
                <Plus size={13} /> Add a particular
              </span>
              <div className="flex flex-col gap-2">
                {[
                  ['Seller Name', '6', 'Anil Mehta'],
                  ['Buyer Name', '5', 'Priya Nair'],
                  ['Property Address', '3', 'Flat 1204, Sea Breeze CHS'],
                  ['Consideration', '2', '₹2,40,00,000'],
                ].map(([label, count, value]) => (
                  <div
                    key={label}
                    className={`rounded-md border p-2 text-xs ${
                      label === 'Property Address'
                        ? 'border-accent-100 bg-accent-50'
                        : 'border-gray-200 bg-white'
                    }`}
                  >
                    <div className="flex items-center justify-between font-medium text-gray-900">
                      <span>{label}</span>
                      <Badge variant="neutral">{count}</Badge>
                    </div>
                    <div className="mt-0.5 truncate text-gray-500">{value}</div>
                  </div>
                ))}
              </div>
            </div>
          </div>

          <div className="flex flex-col items-start gap-4">
            <span className="text-xs font-semibold tracking-wider text-accent-600 uppercase">
              BUILT TO REUSE YOUR BEST WORK
            </span>
            <h2 className="font-display text-2xl leading-tight font-semibold tracking-tight text-gray-900 sm:text-3xl">
              Use ours. Make yours reusable.
            </h2>
            <p className="text-md leading-normal text-gray-500">
              Start from a Refirm template, or turn the documents your practice already relies on
              into something you can use again and again.
            </p>
            <Link
              href="/workspaces?tab=drafting"
              className={buttonClassName({ variant: 'primary', size: 'md' })}
            >
              <span>Start from a template</span>
              <ArrowRight size={16} aria-hidden="true" />
            </Link>

            <div className="mt-2 w-full rounded-lg border border-gray-200 bg-white p-4 shadow-md">
              <PreviewPills
                options={['Refirm Templates', 'My Templates']}
                defaultValue="Refirm Templates"
                className="mb-3"
                label="Template source"
                suffixes={{
                  'Refirm Templates': <span className="text-gray-400">132</span>,
                }}
              />
              <div className="flex flex-col divide-y divide-gray-100">
                <Link
                  href="/workspaces?tab=drafting"
                  className="flex items-center justify-between gap-3 py-2.5 transition-colors hover:bg-gray-50"
                >
                  <div>
                    <div className="text-xs font-semibold text-gray-400 uppercase">
                      CRIMINAL · BAIL
                    </div>
                    <div className="text-sm font-semibold text-gray-900">
                      Anticipatory Bail Petition under Section 482 BNSS
                    </div>
                    <div className="text-xs text-gray-500">19 particulars</div>
                  </div>
                  <ChevronRight size={16} className="shrink-0 text-gray-400" aria-hidden="true" />
                </Link>
                <Link
                  href="/workspaces?tab=drafting"
                  className="flex items-center justify-between gap-3 py-2.5 transition-colors hover:bg-gray-50"
                >
                  <div>
                    <div className="text-xs font-semibold text-gray-400 uppercase">
                      NOTICES · GENERAL
                    </div>
                    <div className="text-sm font-semibold text-gray-900">
                      Legal Notice — General Demand / Breach
                    </div>
                    <div className="text-xs text-gray-500">23 particulars</div>
                  </div>
                  <ChevronRight size={16} className="shrink-0 text-gray-400" aria-hidden="true" />
                </Link>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* ─── FOOTER CTA ─── */}
      <section className="border-t border-gray-200 py-12 text-center sm:py-16">
        <h2 className="font-display mb-3 text-2xl font-semibold tracking-tight text-gray-900 sm:text-3xl">
          Ready to elevate your legal practice?
        </h2>
        <p className="mx-auto mb-8 max-w-[54ch] text-md text-gray-500">
          Start with client intake, generate court-grounded drafts, or explore verified case
          precedents today.
        </p>
        <div className="flex flex-wrap items-center justify-center gap-3">
          <Show when="signed-in">
            <Link
              href="/workspaces?tab=hub"
              className={buttonClassName({ variant: 'primary', size: 'lg' })}
            >
              <Briefcase size={16} aria-hidden="true" />
              <span>Open workspace</span>
              <ArrowRight size={16} aria-hidden="true" />
            </Link>
          </Show>
          <Show when="signed-out">
            <Link href="/sign-in" className={buttonClassName({ variant: 'primary', size: 'lg' })}>
              <Briefcase size={16} aria-hidden="true" />
              <span>Sign in to start</span>
              <ArrowRight size={16} aria-hidden="true" />
            </Link>
          </Show>
          <Link href="/intake" className={buttonClassName({ variant: 'secondary', size: 'lg' })}>
            <Sparkles size={16} aria-hidden="true" />
            <span>Start a case intake</span>
          </Link>
        </div>
      </section>
    </div>
  );
}
