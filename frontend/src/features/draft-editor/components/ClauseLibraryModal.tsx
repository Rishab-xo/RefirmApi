'use client';

import { BookOpen, Plus } from 'lucide-react';
import { useId, useMemo, useState } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogBody, DialogCard, DialogFooter, DialogHeader } from '@/components/ui/Dialog';
import { Input } from '@/components/ui/Field';
import { cn } from '@/lib/cn';
import {
  LEGAL_CLAUSE_CATEGORIES,
  LEGAL_CLAUSES,
  type LegalClause,
  type LegalClauseCategory,
} from '../lib/clauseLibrary';

interface ClauseLibraryModalProps {
  open: boolean;
  onClose: () => void;
  onInsertClause: (clause: LegalClause) => void;
}

/**
 * Searchable Indian Legal Clause Library modal with category filters and live clause preview.
 */
export function ClauseLibraryModal({ open, onClose, onInsertClause }: ClauseLibraryModalProps) {
  const titleId = useId();
  const [query, setQuery] = useState('');
  const [category, setCategory] = useState<LegalClauseCategory | 'ALL'>('ALL');
  const [selectedId, setSelectedId] = useState<string>(LEGAL_CLAUSES[0]?.id ?? '');

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return LEGAL_CLAUSES.filter(
      (clause) =>
        (category === 'ALL' || clause.category === category) &&
        (!q ||
          `${clause.title} ${clause.category} ${clause.summary} ${clause.paragraphs.join(' ')}`
            .toLowerCase()
            .includes(q)),
    );
  }, [query, category]);

  const activeClause = useMemo(
    () => filtered.find((c) => c.id === selectedId) ?? filtered[0] ?? null,
    [filtered, selectedId],
  );

  return (
    <Dialog
      open={open}
      onClose={onClose}
      labelledBy={titleId}
      className="app-dialog w-[min(860px,calc(100vw-32px))]"
    >
      <DialogCard className="max-h-[85dvh]">
        <DialogHeader
          title={
            <span className="flex items-center gap-2">
              <BookOpen size={18} className="text-[#963417]" aria-hidden="true" />
              <span>Indian Legal Clause Library</span>
            </span>
          }
          titleId={titleId}
          onClose={onClose}
        />

        <DialogBody className="flex min-h-0 flex-1 flex-col gap-3 overflow-hidden">
          <div className="flex flex-col gap-2.5">
            <Input
              type="search"
              aria-label="Search clauses"
              placeholder="Search arbitration, indemnity, Sec 138, verification…"
              maxLength={100}
              value={query}
              onChange={(event) => setQuery(event.target.value)}
            />
            <div
              className="flex flex-wrap items-center gap-1.5"
              role="group"
              aria-label="Clause categories"
            >
              {(['ALL', ...LEGAL_CLAUSE_CATEGORIES] as const).map((cat) => (
                <button
                  key={cat}
                  type="button"
                  onClick={() => setCategory(cat)}
                  className={cn(
                    'rounded-full border px-3 py-1 text-xs font-medium transition-colors',
                    category === cat
                      ? 'border-[#111110] bg-[#111110] text-white'
                      : 'border-[#E7E7E4] bg-white text-[#3A3A3A] hover:bg-[#FAF6F2]',
                  )}
                >
                  {cat === 'ALL' ? 'All Clauses' : cat}
                </button>
              ))}
            </div>
          </div>

          <div className="grid min-h-0 flex-1 grid-cols-1 gap-3 overflow-hidden md:grid-cols-[290px_minmax(0,1fr)]">
            <div className="flex flex-col gap-1.5 overflow-y-auto pr-1">
              {filtered.length === 0 ? (
                <p className="rounded-xl bg-[#FAF9F6] p-4 text-xs text-[#3A3A3A]/70">
                  No clauses match your filter.
                </p>
              ) : (
                filtered.map((clause) => {
                  const selected = activeClause?.id === clause.id;
                  return (
                    <button
                      key={clause.id}
                      type="button"
                      onClick={() => setSelectedId(clause.id)}
                      className={cn(
                        'rounded-xl border p-3 text-left transition-colors',
                        selected
                          ? 'border-[#963417]/40 bg-[#FFF5EF]'
                          : 'border-[#E7E7E4] bg-white hover:bg-[#FAF9F6]',
                      )}
                    >
                      <span className="text-[10px] font-semibold tracking-wider text-[#963417] uppercase">
                        {clause.category}
                      </span>
                      <p className="mt-0.5 text-xs font-semibold text-[#111110]">{clause.title}</p>
                      <p className="mt-0.5 line-clamp-2 text-[11px] text-[#3A3A3A]/70">
                        {clause.summary}
                      </p>
                    </button>
                  );
                })
              )}
            </div>

            <div className="flex min-h-[220px] flex-col overflow-y-auto rounded-xl border border-[#E7E7E4] bg-[#FAF9F6] p-4">
              {activeClause ? (
                <>
                  <div className="mb-3 border-b border-[#E7E7E4] pb-2.5">
                    <span className="text-[10.5px] font-semibold tracking-wider text-[#963417] uppercase">
                      {activeClause.category}
                    </span>
                    <h3 className="mt-0.5 font-serif text-base font-bold text-[#111110]">
                      {activeClause.title}
                    </h3>
                  </div>
                  <div className="flex flex-col gap-3 font-serif text-sm leading-relaxed text-[#111110]">
                    {activeClause.paragraphs.map((paragraph, idx) => (
                      <p key={idx}>{paragraph}</p>
                    ))}
                  </div>
                </>
              ) : (
                <p className="text-xs text-[#3A3A3A]/65">
                  Select a clause to preview its full text.
                </p>
              )}
            </div>
          </div>
        </DialogBody>

        <DialogFooter>
          <Button variant="secondary" size="sm" onClick={onClose}>
            Cancel
          </Button>
          <Button
            variant="primary"
            size="sm"
            disabled={!activeClause}
            onClick={() => {
              if (!activeClause) return;
              onInsertClause(activeClause);
            }}
          >
            <Plus size={14} aria-hidden="true" />
            <span>Insert Clause</span>
          </Button>
        </DialogFooter>
      </DialogCard>
    </Dialog>
  );
}
