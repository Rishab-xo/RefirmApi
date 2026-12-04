'use client';

import { ArrowLeft, ExternalLink, RefreshCw } from 'lucide-react';
import { useCallback, useId, useState } from 'react';
import { JudgmentFullTextPagesView } from '@/components/judgments/JudgmentFullTextPagesView';
import { JudgmentIracBriefView } from '@/components/judgments/JudgmentIracBriefView';
import { RelatedJudgmentsPanel } from '@/components/judgments/RelatedJudgmentsPanel';
import { Badge } from '@/components/ui/Badge';
import { Button, buttonClassName } from '@/components/ui/Button';
import { Drawer, DrawerBody, DrawerHeader } from '@/components/ui/Drawer';
import { StateView } from '@/components/ui/StateView';
import { Tab, TabList } from '@/components/ui/Tabs';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useApiClient } from '@/lib/api';
import { getJudgmentDrawer } from '@/lib/judgments/api';
import { judgmentHref } from '@/lib/judgments/library';
import type { JudgmentAnchor, RelatedJudgmentItem } from '@/lib/judgments/types';
import { getAuthorityDrawer } from '@/lib/workspaces/api';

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
    <Drawer
      open={entry !== null}
      onClose={onClose}
      labelledBy={titleId}
      className="w-[min(640px,94vw)]"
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
    </Drawer>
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
    <>
      <DrawerHeader
        title={data?.caseTitle ?? (loading ? 'Loading judgment…' : 'Judgment')}
        titleId={titleId}
        subtitle={
          <div className="mt-1 flex flex-col gap-2">
            <div className="flex flex-wrap items-center gap-2">
              {history.length > 0 && (
                <Button variant="ghost" size="sm" onClick={goBack}>
                  <ArrowLeft size={13} aria-hidden="true" />
                  <span>Back</span>
                </Button>
              )}
              <Badge variant="neutral">Judgment reader</Badge>
              {showRelated && (
                <a
                  href={judgmentHref(current.authorityId)}
                  target="_blank"
                  rel="noopener noreferrer"
                  className={buttonClassName({ variant: 'ghost', size: 'sm' })}
                  title="Open in the full-page judgment reader"
                >
                  <ExternalLink size={12} aria-hidden="true" />
                  <span>Open full page</span>
                </a>
              )}
            </div>
            {data?.primaryCitation && <Badge variant="accent">{data.primaryCitation}</Badge>}
          </div>
        }
        onClose={onClose}
      >
        <div className="mt-3">
          <TabList label="Judgment drawer tabs" className="w-full">
            <Tab
              selected={current.tab === 'FULL_TEXT'}
              className="flex-1 text-xs"
              onClick={() => setTab('FULL_TEXT')}
            >
              Full Text ({data?.fullTextPages.length ?? 0})
            </Tab>
            <Tab
              selected={current.tab === 'IRAC'}
              className="flex-1 text-xs"
              onClick={() => setTab('IRAC')}
            >
              IRAC Brief
            </Tab>
            {showRelated && (
              <Tab
                selected={current.tab === 'RELATED'}
                className="flex-1 text-xs"
                onClick={() => setTab('RELATED')}
              >
                Related
              </Tab>
            )}
          </TabList>
        </div>
      </DrawerHeader>

      <DrawerBody>
        {loading ? (
          <StateView kind="loading" title="Loading judgment…" />
        ) : error || !data ? (
          <StateView
            kind="error"
            title="Unable to load this judgment"
            text={error ?? 'The judgment could not be found.'}
            action={
              <Button variant="secondary" size="sm" onClick={reload}>
                <RefreshCw size={14} aria-hidden="true" />
                <span>Retry</span>
              </Button>
            }
          />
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
      </DrawerBody>
    </>
  );
}
