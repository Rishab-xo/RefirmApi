'use client';

import { ArrowRight, ChevronDown, FileText } from 'lucide-react';
import Link from 'next/link';
import { useId, useMemo, useState } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button, buttonClassName } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { Dialog, DialogBody, DialogCard, DialogFooter, DialogHeader } from '@/components/ui/Dialog';
import { SearchInput } from '@/components/ui/Field';
import { PageHeader } from '@/components/ui/PageHeader';
import { StatutePillarIcon } from '@/components/ui/RefirmIcons';
import { StateView } from '@/components/ui/StateView';
import {
  IPC_SECTIONS,
  JUMP_ACTS,
  NEW_CRIMINAL_CODES,
  PREVIEW_SECTION_COUNT,
  type IpcSection,
} from '@/lib/acts/data';
import { cn } from '@/lib/cn';

function matchesQuery(section: IpcSection, query: string): boolean {
  const q = query.toLowerCase();
  return (
    section.sec.toLowerCase().includes(q) ||
    section.title.toLowerCase().includes(q) ||
    section.bnsEq.toLowerCase().includes(q)
  );
}

export function ActsBrowser() {
  const [query, setQuery] = useState('');
  const [showAll, setShowAll] = useState(false);
  const [selected, setSelected] = useState<IpcSection | null>(null);
  const dialogTitleId = useId();

  const trimmedQuery = query.trim();
  const visibleSections = useMemo(() => {
    // Search runs across every section; the preview limit only applies when not searching.
    if (trimmedQuery) return IPC_SECTIONS.filter((s) => matchesQuery(s, trimmedQuery));
    return showAll ? IPC_SECTIONS : IPC_SECTIONS.slice(0, PREVIEW_SECTION_COUNT);
  }, [trimmedQuery, showAll]);

  const canToggle = !trimmedQuery && IPC_SECTIONS.length > PREVIEW_SECTION_COUNT;

  return (
    <div className="mx-auto max-w-[1200px] px-4 py-8 sm:px-6">
      <PageHeader
        eyebrow="Statutory Crosswalk"
        title="Indian Acts & Sections"
        subtitle="Browse Indian Penal Code sections, Bharatiya Nyaya Sanhita (BNS) equivalents, and the new criminal codes."
      />

      <div className="mb-8 flex flex-col gap-4">
        <div className="max-w-[760px]" role="search">
          <SearchInput
            placeholder="Search acts, sections or judgments... e.g. 302, divorce, BNS 103"
            aria-label="Search acts and sections"
            maxLength={200}
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            onClear={() => setQuery('')}
          />
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <span
            className="mr-1 text-xs font-semibold tracking-wider text-[#3A3A3A]/70 uppercase"
            id="jump-acts-label"
          >
            Jump to an act
          </span>
          <div className="flex flex-wrap gap-2" role="group" aria-labelledby="jump-acts-label">
            {JUMP_ACTS.map((act) => (
              <Button key={act} variant="secondary" size="sm" onClick={() => setQuery(act)}>
                {act}
              </Button>
            ))}
          </div>
        </div>
      </div>

      <section className="mb-10" aria-labelledby="new-codes-heading">
        <h2
          className="mb-4 text-xs font-semibold tracking-wider text-[#3A3A3A]/70 uppercase"
          id="new-codes-heading"
        >
          New criminal codes (from 1 July 2024)
        </h2>
        <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
          {NEW_CRIMINAL_CODES.map((code) => (
            <Link
              key={code.code}
              href="/workspaces?tab=drafting"
              className="card card-interactive flex flex-col gap-2"
            >
              <div className="flex items-center justify-between gap-2 text-lg font-semibold text-[#111110]">
                <span>{code.title}</span>
                <ArrowRight size={16} className="shrink-0 text-[#3A3A3A]/45" aria-hidden="true" />
              </div>
              <p className="text-sm text-[#3A3A3A]/75">{code.description}</p>
            </Link>
          ))}
        </div>
      </section>

      <section aria-labelledby="ipc-heading">
        <div className="mb-3 flex flex-wrap items-center justify-between gap-4">
          <div className="flex flex-wrap items-center gap-2.5">
            <h2
              className="font-display text-xl font-semibold tracking-tight text-[#111110]"
              id="ipc-heading"
            >
              Indian Penal Code, 1860
            </h2>
            <Badge variant="neutral">IPC</Badge>
            <Badge variant="accent">~1,05,000+ Judgments</Badge>
          </div>
          <Link href="/judgments" className={buttonClassName({ variant: 'secondary', size: 'sm' })}>
            <span>All judgments</span>
            <ArrowRight size={14} aria-hidden="true" />
          </Link>
        </div>

        <p className="mb-6 max-w-[72ch] text-base leading-normal text-[#3A3A3A]/80">
          The Indian Penal Code was the principal criminal code of India until the Bharatiya Nyaya
          Sanhita (BNS) replaced it on 1 July 2024. Judgments delivered before that date cite IPC
          section numbers, so IPC remains the way to research the precedent behind any BNS
          provision.
        </p>

        <div aria-live="polite">
          {visibleSections.length === 0 ? (
            <Card>
              <StateView
                kind="empty"
                icon={<StatutePillarIcon size={24} aria-hidden="true" />}
                title="No matching sections"
                text={`No sections match “${trimmedQuery}”. Try a section number such as 302 or a BNS reference such as BNS 103.`}
                action={
                  <Button variant="secondary" size="sm" onClick={() => setQuery('')}>
                    Clear search
                  </Button>
                }
              />
            </Card>
          ) : (
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
              {visibleSections.map((item) => (
                <button
                  key={item.sec}
                  type="button"
                  className="card card-interactive flex flex-col gap-2 text-left"
                  aria-haspopup="dialog"
                  onClick={() => setSelected(item)}
                >
                  <div className="flex w-full items-center justify-between gap-2">
                    <span className="text-base font-bold text-gray-900">{item.sec}</span>
                    <Badge variant="accent">{item.bnsEq}</Badge>
                  </div>
                  <div className="text-sm leading-snug font-medium text-gray-700">{item.title}</div>
                </button>
              ))}
            </div>
          )}
        </div>

        {canToggle && (
          <div className="mt-6 flex justify-center">
            <Button
              variant="secondary"
              size="md"
              aria-expanded={showAll}
              onClick={() => setShowAll((value) => !value)}
            >
              <span>
                {showAll ? 'Show fewer sections' : `Show all ${IPC_SECTIONS.length} sections`}
              </span>
              <ChevronDown
                size={14}
                aria-hidden="true"
                className={cn('transition-transform', showAll && 'rotate-180')}
              />
            </Button>
          </div>
        )}
      </section>

      <Dialog
        open={selected !== null}
        onClose={() => setSelected(null)}
        labelledBy={dialogTitleId}
        className="app-dialog w-[min(560px,calc(100vw-32px))]"
      >
        {selected && (
          <DialogCard>
            <DialogHeader
              title={
                <span className="flex flex-col gap-2">
                  <span className="flex flex-wrap items-center gap-2">
                    <Badge variant="neutral">{selected.sec}</Badge>
                    <Badge variant="accent">Replaced by {selected.bnsEq}</Badge>
                  </span>
                  <span>{selected.title}</span>
                </span>
              }
              titleId={dialogTitleId}
              onClose={() => setSelected(null)}
            />
            <DialogBody>
              <div className="rounded-xl border border-[#E7E7E4] bg-[#FAF9F6] p-4">
                <span className="mb-1.5 block text-xs font-semibold tracking-wider text-[#3A3A3A]/70 uppercase">
                  Statutory Text &amp; Punishment
                </span>
                <p className="text-base leading-relaxed text-[#3A3A3A]">{selected.desc}</p>
              </div>
            </DialogBody>
            <DialogFooter>
              <Button variant="secondary" size="sm" onClick={() => setSelected(null)}>
                Close
              </Button>
              <Link
                href="/workspaces?tab=drafting"
                className={buttonClassName({ variant: 'primary', size: 'sm' })}
              >
                <FileText size={14} aria-hidden="true" />
                <span>Draft pleading under {selected.bnsEq}</span>
                <ArrowRight size={14} aria-hidden="true" />
              </Link>
            </DialogFooter>
          </DialogCard>
        )}
      </Dialog>
    </div>
  );
}
