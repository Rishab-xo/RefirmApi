'use client';

import { ArrowLeft, BookOpen, Copy, FileText, Network, RefreshCw } from 'lucide-react';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import { useCallback, useState } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button, buttonClassName } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { StateView } from '@/components/ui/StateView';
import { Tab, TabList } from '@/components/ui/Tabs';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { useApiClient } from '@/lib/api';
import { getJudgmentDrawer } from '@/lib/judgments/api';
import { getLibraryHref, judgmentHref } from '@/lib/judgments/library';
import type { JudgmentAnchor } from '@/lib/judgments/types';
import { JudgmentFullTextPagesView } from './JudgmentFullTextPagesView';
import { JudgmentIracBriefView } from './JudgmentIracBriefView';
import { RelatedJudgmentsPanel } from './RelatedJudgmentsPanel';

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
    <div className="mx-auto max-w-[1200px] px-4 py-8 sm:px-6">
      {caseTitle && <title>{`${caseTitle} · Refirm`}</title>}

      <div className="mb-6 flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-3">
          <Link
            href="/judgments"
            className={buttonClassName({ variant: 'ghost', size: 'sm' })}
            onClick={(event) => {
              // Restore the exact library search the user came from.
              event.preventDefault();
              router.push(getLibraryHref());
            }}
          >
            <ArrowLeft size={14} aria-hidden="true" />
            <span>Back to judgments library</span>
          </Link>
          <Badge variant="neutral">Full-text reader</Badge>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          {judgment?.primaryCitation && (
            <Button
              variant="ghost"
              size="sm"
              onClick={() =>
                copy(judgment.primaryCitation, `Copied citation: ${judgment.primaryCitation}`)
              }
            >
              <Copy size={14} aria-hidden="true" />
              <span>Copy citation</span>
            </Button>
          )}
          {judgment?.iracBrief?.ratioDecidendi && (
            <Button
              variant="ghost"
              size="sm"
              onClick={() => copy(judgment.iracBrief?.ratioDecidendi, 'Copied the ratio decidendi')}
            >
              <Copy size={14} aria-hidden="true" />
              <span>Copy ratio</span>
            </Button>
          )}
        </div>
      </div>

      {loading ? (
        <Card className="border-[#963417]/25">
          <StateView kind="loading" title="Loading judgment…" />
        </Card>
      ) : error || !judgment ? (
        <Card className="border-[#963417]/25">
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
        </Card>
      ) : (
        <>
          <header className="mb-8 flex flex-col gap-3">
            <h1 className="text-2xl leading-tight font-bold tracking-tight text-gray-900">
              {caseTitle ?? 'Judgment'}
            </h1>
            {(judgment.primaryCitation || equivalentCitations.length > 0) && (
              <div className="flex flex-wrap items-center gap-2">
                {judgment.primaryCitation && (
                  <Badge variant="accent">{judgment.primaryCitation}</Badge>
                )}
                {equivalentCitations.map((citation) => (
                  <Badge key={citation} variant="neutral">
                    {citation}
                  </Badge>
                ))}
              </div>
            )}
          </header>

          <div className="grid grid-cols-1 items-start gap-6 xl:grid-cols-[minmax(0,1fr)_360px] 2xl:grid-cols-[minmax(0,1fr)_400px]">
            <aside
              className="card order-1 flex flex-col gap-4 p-4 sm:p-6 xl:sticky xl:top-20 xl:order-2 xl:max-h-[calc(100dvh-104px)] xl:overflow-y-auto"
              aria-label="Related authorities and IRAC brief"
            >
              <TabList label="Judgment side panel" className="w-full">
                <Tab
                  selected={sideTab === 'RELATED'}
                  className="flex-1"
                  onClick={() => setSideTab('RELATED')}
                >
                  <Network size={14} aria-hidden="true" />
                  <span>Related Authorities</span>
                </Tab>
                <Tab
                  selected={sideTab === 'IRAC'}
                  className="flex-1"
                  onClick={() => setSideTab('IRAC')}
                >
                  <FileText size={14} aria-hidden="true" />
                  <span>IRAC Brief</span>
                </Tab>
              </TabList>

              <div>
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

            <section className="order-2 min-w-0 xl:order-1" aria-label="Judgment full text">
              <div className="mb-3 flex items-center gap-2 text-xs font-semibold tracking-wider text-gray-500 uppercase">
                <BookOpen size={14} aria-hidden="true" />
                <span>Full Judgment Text ({judgment.fullTextPages.length} Pages)</span>
              </div>
              <JudgmentFullTextPagesView
                fullTextPages={judgment.fullTextPages}
                pendingAnchor={pendingAnchor}
              />
            </section>
          </div>
        </>
      )}
    </div>
  );
}
