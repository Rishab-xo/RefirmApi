'use client';

import { RefreshCw, X } from 'lucide-react';
import { useCallback, useId, useState } from 'react';
import { Dialog } from '@/components/ui/Dialog';
import { JudgmentFullTextPagesView } from '@/components/judgments/JudgmentFullTextPagesView';
import { JudgmentIracBriefView } from '@/components/judgments/JudgmentIracBriefView';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useApiClient } from '@/lib/api';
import { getAuthorityDrawer } from '@/lib/workspaces/api';
import '@/styles/JudgmentsPage.css';
import '@/styles/MatterWarRoomDashboard.css';

interface AuthorityDrawerProps {
  workspaceId: string;
  /** The authority to show; null closes the drawer. */
  authorityId: string | null;
  onClose: () => void;
}

/** Slide-over with a saved authority's IRAC brief and full judgment text. */
export function AuthorityDrawer({ workspaceId, authorityId, onClose }: AuthorityDrawerProps) {
  const titleId = useId();
  return (
    <Dialog
      open={authorityId !== null}
      onClose={onClose}
      labelledBy={titleId}
      className="app-drawer-dialog"
    >
      {authorityId && (
        <AuthorityDrawerContent
          key={authorityId}
          workspaceId={workspaceId}
          authorityId={authorityId}
          titleId={titleId}
          onClose={onClose}
        />
      )}
    </Dialog>
  );
}

function AuthorityDrawerContent({
  workspaceId,
  authorityId,
  titleId,
  onClose,
}: {
  workspaceId: string;
  authorityId: string;
  titleId: string;
  onClose: () => void;
}) {
  const client = useApiClient();
  const [tab, setTab] = useState<'IRAC' | 'FULL_TEXT'>('IRAC');

  const fetcher = useCallback(
    (signal: AbortSignal) => getAuthorityDrawer(client, workspaceId, authorityId, signal),
    [client, workspaceId, authorityId],
  );
  const { data, error, loading, reload } = useAsyncResource(fetcher);

  return (
    <div className="authority-drawer-panel">
      <div className="drawer-header">
        <div className="drawer-header-info">
          <span className="drawer-kicker">Verified Legal Corpus</span>
          <h3 className="drawer-title" id={titleId}>
            {data?.caseTitle ?? (loading ? 'Loading judgment…' : 'Judgment')}
          </h3>
          {data?.primaryCitation && (
            <span className="drawer-primary-cit">{data.primaryCitation}</span>
          )}
        </div>
        <button type="button" className="drawer-close-btn" onClick={onClose} aria-label="Close">
          <X size={18} aria-hidden="true" />
        </button>
      </div>

      <div className="drawer-tabs-bar" role="tablist">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'IRAC'}
          className={`drawer-tab-btn${tab === 'IRAC' ? ' active' : ''}`}
          onClick={() => setTab('IRAC')}
        >
          IRAC Legal Brief
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'FULL_TEXT'}
          className={`drawer-tab-btn${tab === 'FULL_TEXT' ? ' active' : ''}`}
          onClick={() => setTab('FULL_TEXT')}
        >
          Full Judgment Pages
        </button>
      </div>

      <div className="drawer-content-body">
        {loading ? (
          <div className="drawer-loading" role="status">
            <RefreshCw className="spin" size={24} aria-hidden="true" />
            <span>Loading judgment…</span>
          </div>
        ) : error || !data ? (
          <div className="related-error-box" role="alert">
            <p>{error ?? 'This judgment could not be loaded.'}</p>
            <button type="button" className="btn-modal-action-subtle" onClick={reload}>
              <RefreshCw size={13} aria-hidden="true" />
              <span>Retry</span>
            </button>
          </div>
        ) : tab === 'IRAC' ? (
          <JudgmentIracBriefView iracBrief={data.iracBrief} />
        ) : (
          <JudgmentFullTextPagesView fullTextPages={data.fullTextPages} />
        )}
      </div>
    </div>
  );
}
