'use client';

import { ArrowRight, ChevronDown, Search, Sparkles, X } from 'lucide-react';
import Link from 'next/link';
import { useId, useMemo, useState } from 'react';
import { Dialog } from '@/components/ui/Dialog';
import {
  IPC_SECTIONS,
  JUMP_ACTS,
  NEW_CRIMINAL_CODES,
  PREVIEW_SECTION_COUNT,
  type IpcSection,
} from '@/lib/acts/data';
import '@/styles/ActsPage.css';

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
    <div className="acts-page-container">
      <div className="acts-hero">
        <h1 className="acts-hero-title">Indian Acts &amp; Sections</h1>

        <div className="acts-search-wrap" role="search">
          <Search size={18} className="search-icon" aria-hidden="true" />
          <input
            type="search"
            className="acts-search-input"
            placeholder="Search acts, sections or judgments... e.g. 302, divorce, BNS 103"
            aria-label="Search acts and sections"
            maxLength={200}
            value={query}
            onChange={(event) => setQuery(event.target.value)}
          />
        </div>

        <div className="jump-acts-block">
          <span className="jump-acts-label" id="jump-acts-label">
            JUMP TO AN ACT
          </span>
          <div className="jump-acts-row" role="group" aria-labelledby="jump-acts-label">
            {JUMP_ACTS.map((act) => (
              <button key={act} type="button" className="jump-pill" onClick={() => setQuery(act)}>
                {act}
              </button>
            ))}
          </div>
        </div>
      </div>

      <section className="new-criminal-codes-section" aria-labelledby="new-codes-heading">
        <h2 className="new-codes-eyebrow" id="new-codes-heading">
          NEW CRIMINAL CODES (FROM 1 JULY 2024)
        </h2>
        <div className="new-codes-grid">
          {NEW_CRIMINAL_CODES.map((code) => (
            <Link key={code.code} href="/workspaces?tab=drafting" className="new-code-card">
              <div className="new-code-card-header">
                <span className="new-code-title">{code.title}</span>
                <ArrowRight size={14} aria-hidden="true" />
              </div>
              <p className="new-code-desc">{code.description}</p>
            </Link>
          ))}
        </div>
      </section>

      <section className="ipc-sections-block" aria-labelledby="ipc-heading">
        <div className="ipc-header-row">
          <div className="ipc-title-group">
            <h2 className="ipc-main-title" id="ipc-heading">
              Indian Penal Code, 1860
            </h2>
            <span className="ipc-tag">IPC</span>
            <span className="ipc-judgments-count">1,05,066 Judgments</span>
          </div>
          <Link href="/judgments" className="btn-all-judgments">
            <span>All judgments</span>
            <ArrowRight size={14} aria-hidden="true" />
          </Link>
        </div>

        <p className="ipc-explanation">
          The Indian Penal Code was the principal criminal code of India until the Bharatiya Nyaya
          Sanhita (BNS) replaced it on 1 July 2024. Judgments delivered before that date cite IPC
          section numbers, so IPC remains the way to research the precedent behind any BNS
          provision.
        </p>

        <div className="ipc-cards-grid" aria-live="polite">
          {visibleSections.length === 0 ? (
            <p className="acts-empty-state">
              No sections match &ldquo;{trimmedQuery}&rdquo;. Try a section number such as 302 or a
              BNS reference such as BNS 103.
            </p>
          ) : (
            visibleSections.map((item) => (
              <button
                key={item.sec}
                type="button"
                className="section-card"
                aria-haspopup="dialog"
                onClick={() => setSelected(item)}
              >
                <div className="section-card-top">
                  <span className="section-number">{item.sec}</span>
                  <span className="bns-tag">{item.bnsEq}</span>
                </div>
                <div className="section-title">{item.title}</div>
              </button>
            ))
          )}
        </div>

        {canToggle && (
          <div className="show-more-row">
            <button
              type="button"
              className="btn-show-all-sections"
              aria-expanded={showAll}
              onClick={() => setShowAll((value) => !value)}
            >
              <span>
                {showAll ? 'Show fewer sections' : `Show all ${IPC_SECTIONS.length} sections`}
              </span>
              <ChevronDown
                size={14}
                aria-hidden="true"
                style={showAll ? { transform: 'rotate(180deg)' } : undefined}
              />
            </button>
          </div>
        )}
      </section>

      <Dialog
        open={selected !== null}
        onClose={() => setSelected(null)}
        labelledBy={dialogTitleId}
        className="acts-dialog"
      >
        {selected && (
          <div className="modal-content-section">
            <div className="section-modal-header">
              <div>
                <div className="section-modal-badges">
                  <span className="section-modal-num">{selected.sec}</span>
                  <span className="bns-tag-modal">Replaced by {selected.bnsEq}</span>
                </div>
                <h3 className="section-modal-title" id={dialogTitleId}>
                  {selected.title}
                </h3>
              </div>
              <button
                type="button"
                className="modal-close-btn"
                aria-label="Close"
                onClick={() => setSelected(null)}
              >
                <X size={16} aria-hidden="true" />
              </button>
            </div>

            <div className="section-modal-body">
              <div className="statutory-text-box">
                <span className="statutory-label">Statutory Text &amp; Punishment</span>
                <p className="statutory-content">{selected.desc}</p>
              </div>
              <div className="section-modal-actions">
                <Link href="/workspaces?tab=drafting" className="btn-use-section">
                  <Sparkles size={14} aria-hidden="true" />
                  <span>Draft Pleading under {selected.bnsEq}</span>
                  <ArrowRight size={14} aria-hidden="true" />
                </Link>
              </div>
            </div>
          </div>
        )}
      </Dialog>
    </div>
  );
}
