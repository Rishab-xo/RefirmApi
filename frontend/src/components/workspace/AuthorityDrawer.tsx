'use client';

import { RefreshCw } from 'lucide-react';
import { useCallback, useId, useState } from 'react';
import { JudgmentFullTextPagesView } from '@/components/judgments/JudgmentFullTextPagesView';
import { JudgmentIracBriefView } from '@/components/judgments/JudgmentIracBriefView';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Drawer, DrawerBody, DrawerHeader } from '@/components/ui/Drawer';
import { StateView } from '@/components/ui/StateView';
import { Tab, TabList } from '@/components/ui/Tabs';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useApiClient } from '@/lib/api';
import { getAuthorityDrawer } from '@/lib/workspaces/api';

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
    <Drawer open={authorityId !== null} onClose={onClose} labelledBy={titleId}>
      {authorityId && (
        <AuthorityDrawerContent
          key={authorityId}
          workspaceId={workspaceId}
          authorityId={authorityId}
          titleId={titleId}
          onClose={onClose}
        />
      )}
    </Drawer>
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
    <>
      <DrawerHeader
        title={data?.caseTitle ?? (loading ? 'Loading judgment…' : 'Judgment')}
        titleId={titleId}
        subtitle={
          <div className="mt-1 flex flex-wrap items-center gap-2">
            <span className="text-xs font-semibold tracking-wider text-gray-500 uppercase">
              Verified judgment
            </span>
            {data?.primaryCitation && <Badge variant="accent">{data.primaryCitation}</Badge>}
          </div>
        }
        onClose={onClose}
      >
        <div className="mt-3">
          <TabList label="Authority views">
            <Tab selected={tab === 'IRAC'} onClick={() => setTab('IRAC')}>
              IRAC brief
            </Tab>
            <Tab selected={tab === 'FULL_TEXT'} onClick={() => setTab('FULL_TEXT')}>
              Full judgment pages
            </Tab>
          </TabList>
        </div>
      </DrawerHeader>

      <DrawerBody>
        {loading ? (
          <StateView kind="loading" title="Loading judgment…" />
        ) : error || !data ? (
          <StateView
            kind="error"
            title="Judgment unavailable"
            text={error ?? 'This judgment could not be loaded.'}
            action={
              <Button variant="secondary" size="sm" onClick={reload}>
                <RefreshCw size={14} aria-hidden="true" />
                <span>Retry</span>
              </Button>
            }
          />
        ) : tab === 'IRAC' ? (
          <JudgmentIracBriefView iracBrief={data.iracBrief} />
        ) : (
          <JudgmentFullTextPagesView fullTextPages={data.fullTextPages} />
        )}
      </DrawerBody>
    </>
  );
}
