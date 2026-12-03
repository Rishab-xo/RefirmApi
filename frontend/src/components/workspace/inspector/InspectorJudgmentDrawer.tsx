'use client';

import { AlertTriangle, ArrowLeft, ExternalLink, RefreshCw, X } from 'lucide-react';
import { useCallback, useId, useState } from 'react';
import { JudgmentFullTextPagesView } from '@/components/judgments/JudgmentFullTextPagesView';
import { JudgmentIracBriefView } from '@/components/judgments/JudgmentIracBriefView';
import { RelatedJudgmentsPanel } from '@/components/judgments/RelatedJudgmentsPanel';
import { Dialog } from '@/components/ui/Dialog';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useApiClient } from '@/lib/api';
import { getJudgmentDrawer } from '@/lib/judgments/api';
import { judgmentHref } from '@/lib/judgments/library';
import type { JudgmentAnchor, RelatedJudgmentItem } from '@/lib/judgments/types';
import { getAuthorityDrawer } from '@/lib/workspaces/api';
import '@/styles/JudgmentsPage.css';
import '@/styles/InspectorRightPane.css';

type DrawerTab = 'FULL_TEXT' | 'IRAC' | 'RELATED';

export interface DrawerEntry {
  authorityId: string;
  /** Workspace uploads have no public page or citation network. */
  isWorkspaceUpload: boolean;
  /** Load from the public corpus instead of the workspace endpoint. */
  fromCorpus: boolean;
  anchor: JudgmentAnchor | null;
  tab: DrawerTab;
}

interface InspectorJudgmentDrawerProps {
  workspaceId: string;
  /** Opening entry; null closes the drawer. */
  entry: DrawerEntry | null;
  onClose: () => void;
  onSaveToMatter?: (authorityId: string) => void;
  onUseInDraft?: (authorityId: string) => void;
}

/** Slide-over judgment reader with back-navigation through related authorities. */
export function InspectorJudgmentDrawer({
  workspaceId,
  entry,
  onClose,
  onSaveToMatter,
  onUseInDraft,
}: InspectorJudgmentDrawerProps) {
  const titleId = useId();
  return (
    <Dialog
      open={entry !== null}
      onClose={onClose}
      labelledBy={titleId}
      className="app-drawer-dialog inspector-dialog"
    >
      {entry && (
        <DrawerContent
          key={`${entry.authorityId}|${entry.fromCorpus}`}
          workspaceId={workspaceId}
          initial={entry}
          titleId={titleId}
          onClose={onClose}
          onSaveToMatter={onSaveToMatter}
          onUseInDraft={onUseInDraft}
        />
      )}
    </Dialog>
  );
}

function DrawerContent({
  workspaceId,
  initial,
  titleId,
  onClose,
  onSaveToMatter,
  onUseInDraft,
}: {
  workspaceId: string;
  initial: DrawerEntry;
  titleId: string;
  onClose: () => void;
  onSaveToMatter?: (authorityId: string) => void;
  onUseInDraft?: (authorityId: string) => void;
}) {
  const client = useApiClient();
  const [current, setCurrent] = useState<DrawerEntry>(initial);
  const [history, setHistory] = useState<DrawerEntry[]>([]);

  const fetcher = useCallback(
    (signal: AbortSignal) =>
      current.fromCorpus
        ? getJudgmentDrawer(client, current.authorityId, signal)
        : getAuthorityDrawer(client, workspaceId, current.authorityId, signal),
    [client, workspaceId, current.authorityId, current.fromCorpus],
  );
  const { data, error, loading, reload } = useAsyncResource(fetcher);

  const openRelated = (authorityId: string, anchor: JudgmentAnchor | null) => {
    setHistory((prev) => [...prev, current]);
    setCurrent({
      authorityId,
      isWorkspaceUpload: false,
      fromCorpus: true,
      anchor,
      tab: 'FULL_TEXT',
    });
  };

  const goBack = () => {
    const previous = history.at(-1);
    if (!previous) return;
    setHistory((prev) => prev.slice(0, -1));
    setCurrent(previous);
  };

  const setTab = (tab: DrawerTab) => setCurrent((prev) => ({ ...prev, tab }));
  const showRelated = !current.isWorkspaceUpload;

  return (
    <div className="in-app-drawer-panel">
      <div className="drawer-header">
        <div className="drawer-title-meta">
          <div className="drawer-header-top-controls">
            {history.length > 0 && (
              <button type="button" className="drawer-back-btn" onClick={goBack}>
                <ArrowLeft size={13} aria-hidden="true" />
                <span>Back</span>
              </button>
            )}
            <span className="drawer-badge">In-App Judgment Reader</span>
            {showRelated && (
              <a
                href={judgmentHref(current.authorityId)}
                target="_blank"
                rel="noopener noreferrer"
                className="drawer-back-btn"
                title="Open in the full-page judgment reader"
              >
                <ExternalLink size={12} aria-hidden="true" />
                <span>Open Full Page</span>
              </a>
            )}
          </div>
          <h3 id={titleId}>{data?.caseTitle ?? (loading ? 'Loading judgment…' : 'Judgment')}</h3>
          {data?.primaryCitation && <span className="drawer-cite">{data.primaryCitation}</span>}
        </div>
        <button type="button" className="btn-close-drawer" onClick={onClose} aria-label="Close">
          <X size={18} aria-hidden="true" />
        </button>
      </div>

      <div className="drawer-tabs" role="tablist">
        <button
          type="button"
          role="tab"
          aria-selected={current.tab === 'FULL_TEXT'}
          className={`drawer-tab-btn${current.tab === 'FULL_TEXT' ? ' active' : ''}`}
          onClick={() => setTab('FULL_TEXT')}
        >
          Full Text ({data?.fullTextPages.length ?? 0} Pages)
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={current.tab === 'IRAC'}
          className={`drawer-tab-btn${current.tab === 'IRAC' ? ' active' : ''}`}
          onClick={() => setTab('IRAC')}
        >
          Structured IRAC Brief
        </button>
        {showRelated && (
          <button
            type="button"
            role="tab"
            aria-selected={current.tab === 'RELATED'}
            className={`drawer-tab-btn${current.tab === 'RELATED' ? ' active' : ''}`}
            onClick={() => setTab('RELATED')}
          >
            Related
          </button>
        )}
      </div>

      <div className="drawer-body">
        {loading ? (
          <div className="drawer-loading" role="status">
            <RefreshCw className="spin" size={24} aria-hidden="true" />
            <span>Loading judgment…</span>
          </div>
        ) : error || !data ? (
          <div className="drawer-error-box" role="alert">
            <AlertTriangle size={24} className="search-error-icon" aria-hidden="true" />
            <p className="drawer-error-title">Unable to load this judgment</p>
            <p className="drawer-error-msg">{error ?? 'The judgment could not be found.'}</p>
            <button type="button" className="btn-modal-action-subtle" onClick={reload}>
              <RefreshCw size={13} aria-hidden="true" />
              <span>Retry</span>
            </button>
          </div>
        ) : current.tab === 'IRAC' ? (
          <JudgmentIracBriefView iracBrief={data.iracBrief} />
        ) : current.tab === 'RELATED' && showRelated ? (
          <RelatedJudgmentsPanel
            authorityId={current.authorityId}
            currentAuthorityTitle={data.caseTitle}
            onOpenAuthority={openRelated}
            onJumpInCurrentJudgment={(anchor) =>
              setCurrent((prev) => ({ ...prev, anchor: { ...anchor }, tab: 'FULL_TEXT' }))
            }
            onSaveToMatter={
              onSaveToMatter
                ? (item: RelatedJudgmentItem) => onSaveToMatter(item.authorityId)
                : undefined
            }
            onUseInDraft={
              onUseInDraft
                ? (item: RelatedJudgmentItem) => onUseInDraft(item.authorityId)
                : undefined
            }
          />
        ) : (
          <JudgmentFullTextPagesView
            fullTextPages={data.fullTextPages}
            pendingAnchor={current.anchor}
          />
        )}
      </div>
    </div>
  );
}
