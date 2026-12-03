'use client';

import {
  AlertTriangle,
  ArrowLeft,
  BookOpen,
  Copy,
  FileText,
  Network,
  RefreshCw,
} from 'lucide-react';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import { useCallback, useState } from 'react';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { useApiClient } from '@/lib/api';
import { getJudgmentDrawer } from '@/lib/judgments/api';
import { getLibraryHref, judgmentHref } from '@/lib/judgments/library';
import type { JudgmentAnchor } from '@/lib/judgments/types';
import { JudgmentFullTextPagesView } from './JudgmentFullTextPagesView';
import { JudgmentIracBriefView } from './JudgmentIracBriefView';
import { RelatedJudgmentsPanel } from './RelatedJudgmentsPanel';
import '@/styles/JudgmentsPage.css';

interface JudgmentReaderProps {
  authorityId: string;
  /** Passage requested via the URL (`?quote=…&para=…`). */
  initialAnchor: JudgmentAnchor | null;
}

type SideTab = 'RELATED' | 'IRAC';

/** Full-page judgment reader: paper-style full text plus a related-authorities / IRAC rail. */
export function JudgmentReader({ authorityId, initialAnchor }: JudgmentReaderProps) {
  const router = useRouter();
  const client = useApiClient();
  const { copy } = useCopyToClipboard();

  const [pendingAnchor, setPendingAnchor] = useState<JudgmentAnchor | null>(initialAnchor);
  const [sideTab, setSideTab] = useState<SideTab>('RELATED');

  const fetcher = useCallback(
    (signal: AbortSignal) => getJudgmentDrawer(client, authorityId, signal),
    [client, authorityId],
  );
  const { data: judgment, error, loading, reload } = useAsyncResource(fetcher);

  const openAuthority = (targetId: string, anchor: JudgmentAnchor | null) => {
    router.push(judgmentHref(targetId, anchor));
  };

  const caseTitle = judgment?.caseTitle ?? null;
  const equivalentCitations = judgment?.equivalentCitations ?? [];

  return (
    <div className="judgment-reader-page-wrapper">
      {caseTitle && <title>{`${caseTitle} · Refirm`}</title>}
      <div className="judgment-reader-shell">
        <div className="judgment-reader-topbar">
          <div className="judgment-reader-nav-group">
            <Link
              href="/judgments"
              className="drawer-back-btn"
              onClick={(event) => {
                // Restore the exact library search the user came from.
                event.preventDefault();
                router.push(getLibraryHref());
              }}
            >
              <ArrowLeft size={14} aria-hidden="true" />
              <span>Back to Judgments Library</span>
            </Link>
            <span className="drawer-badge">Full-Text Reader</span>
          </div>

          <div className="judgment-reader-actions">
            {judgment?.primaryCitation && (
              <button
                type="button"
                className="btn-modal-action-subtle"
                onClick={() =>
                  copy(judgment.primaryCitation, `Copied citation: ${judgment.primaryCitation}`)
                }
              >
                <Copy size={13} aria-hidden="true" />
                <span>Copy Citation</span>
              </button>
            )}
            {judgment?.iracBrief?.ratioDecidendi && (
              <button
                type="button"
                className="btn-modal-action-subtle"
                onClick={() =>
                  copy(judgment.iracBrief?.ratioDecidendi, 'Copied the ratio decidendi')
                }
              >
                <span>Copy Ratio</span>
              </button>
            )}
          </div>
        </div>

        <header className="judgment-reader-header">
          <h1>{caseTitle ?? (loading ? 'Loading judgment…' : 'Judgment')}</h1>
          {(judgment?.primaryCitation || equivalentCitations.length > 0) && (
            <div className="drawer-cites-row">
              {judgment?.primaryCitation && (
                <span className="drawer-cite">{judgment.primaryCitation}</span>
              )}
              {equivalentCitations.map((citation) => (
                <span key={citation} className="drawer-equiv-tag">
                  {citation}
                </span>
              ))}
            </div>
          )}
        </header>

        {loading ? (
          <div className="drawer-loading" role="status">
            <RefreshCw className="spin" size={24} aria-hidden="true" />
            <span>Loading judgment…</span>
          </div>
        ) : error || !judgment ? (
          <div className="drawer-error-box" role="alert">
            <AlertTriangle size={24} className="search-error-icon" aria-hidden="true" />
            <p className="drawer-error-title">Unable to load this judgment</p>
            <p className="drawer-error-msg">{error ?? 'The judgment could not be found.'}</p>
            <button type="button" className="btn-modal-action-subtle" onClick={reload}>
              <RefreshCw size={13} aria-hidden="true" />
              <span>Retry</span>
            </button>
          </div>
        ) : (
          <div className="judgment-reader-grid">
            <section className="judgment-reader-paper-col" aria-label="Judgment full text">
              <div className="judgment-reader-section-label">
                <BookOpen size={14} aria-hidden="true" />
                <span>Full Judgment Text ({judgment.fullTextPages.length} Pages)</span>
              </div>
              <JudgmentFullTextPagesView
                fullTextPages={judgment.fullTextPages}
                pendingAnchor={pendingAnchor}
              />
            </section>

            <aside className="judgment-reader-rail" aria-label="Related authorities and IRAC brief">
              <div className="drawer-tabs judgment-rail-tabs" role="tablist">
                <button
                  type="button"
                  role="tab"
                  aria-selected={sideTab === 'RELATED'}
                  className={`drawer-tab-btn${sideTab === 'RELATED' ? ' active' : ''}`}
                  onClick={() => setSideTab('RELATED')}
                >
                  <Network size={13} aria-hidden="true" />
                  <span>Related Authorities</span>
                </button>
                <button
                  type="button"
                  role="tab"
                  aria-selected={sideTab === 'IRAC'}
                  className={`drawer-tab-btn${sideTab === 'IRAC' ? ' active' : ''}`}
                  onClick={() => setSideTab('IRAC')}
                >
                  <FileText size={13} aria-hidden="true" />
                  <span>IRAC Brief</span>
                </button>
              </div>

              <div className="judgment-reader-rail-body">
                {sideTab === 'RELATED' ? (
                  <RelatedJudgmentsPanel
                    authorityId={authorityId}
                    currentAuthorityTitle={caseTitle}
                    onOpenAuthority={openAuthority}
                    // A fresh object re-triggers the scroll even for the same passage.
                    onJumpInCurrentJudgment={(anchor) => setPendingAnchor({ ...anchor })}
                  />
                ) : (
                  <JudgmentIracBriefView iracBrief={judgment.iracBrief} />
                )}
              </div>
            </aside>
          </div>
        )}
      </div>
    </div>
  );
}
