'use client';

import { AlertTriangle, ArrowLeft, Copy, FileText, RefreshCw, Send, Sparkles } from 'lucide-react';
import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { JudgmentFullTextPagesView } from '@/components/judgments/JudgmentFullTextPagesView';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import { StateView } from '@/components/ui/StateView';
import { Tab, TabList } from '@/components/ui/Tabs';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { getErrorMessage, isAbortError, useApiClient } from '@/lib/api';
import { cn } from '@/lib/cn';
import {
  getAuthorityDrawer,
  getDocumentSummary,
  submitWorkspacePrompt,
} from '@/lib/workspaces/api';
import { newMessageId, type ChatMessage } from '@/lib/workspaces/chat';
import { MAX_PROMPT_LENGTH } from '../PromptState';

type InsightTab = 'PROVISIONS' | 'ENTITIES';
type Dimension = 'SUMMARY' | 'ISSUES' | 'RISK' | 'COMPLIANCE';

const DIMENSIONS: ReadonlyArray<{ id: Dimension; label: string }> = [
  { id: 'SUMMARY', label: 'Summary & Key Facts' },
  { id: 'ISSUES', label: 'Framed Issues & Claims' },
  { id: 'RISK', label: 'Risk & Vulnerability Analysis' },
  { id: 'COMPLIANCE', label: 'Statutory Compliance Check' },
];

interface DocumentReviewStudioProps {
  workspaceId: string;
  documentId: string;
  onBack: () => void;
}

/** Three-pane review of one uploaded document: Q&A chat, extracted text, insights. */
export function DocumentReviewStudio({
  workspaceId,
  documentId,
  onBack,
}: DocumentReviewStudioProps) {
  const client = useApiClient();
  const { copy } = useCopyToClipboard();

  const summaryFetcher = useCallback(
    (signal: AbortSignal) => getDocumentSummary(client, workspaceId, documentId, signal),
    [client, workspaceId, documentId],
  );
  const pagesFetcher = useCallback(
    (signal: AbortSignal) => getAuthorityDrawer(client, workspaceId, documentId, signal),
    [client, workspaceId, documentId],
  );
  const summary = useAsyncResource(summaryFetcher);
  const pagesResource = useAsyncResource(pagesFetcher);

  const fileName = summary.data?.fileName ?? pagesResource.data?.caseTitle ?? 'Document';
  const structured = summary.data?.structuredSummary ?? null;
  const manifest = summary.data?.okfManifest ?? null;
  const irac = structured?.iracBrief ?? pagesResource.data?.iracBrief ?? null;
  const pages = pagesResource.data?.fullTextPages ?? [];

  const provisions = irac?.provisionsCited ?? [];
  const issues = irac?.issuesFramed ?? [];
  const keyEntities = manifest?.keyEntities ?? [];
  const importantDates = manifest?.importantDates ?? [];
  const monetaryAmounts = manifest?.monetaryAmounts ?? [];
  const executiveGist = structured?.executiveGist || manifest?.executiveGist || '';

  const [insightTab, setInsightTab] = useState<InsightTab>('PROVISIONS');
  const [dimension, setDimension] = useState<Dimension>('SUMMARY');
  const [mobilePane, setMobilePane] = useState<'DOC' | 'CHAT' | 'INSIGHTS'>('DOC');

  const copyText = () => {
    const text = pages.length
      ? pages.map((p) => `--- Page ${p.pageNumber} ---\n${p.pageMarkdown}`).join('\n\n')
      : executiveGist;
    void copy(text, pages.length ? 'Copied the extracted text' : 'Copied the summary');
  };

  return (
    <div className="flex h-full w-full flex-col overflow-hidden">
      <div className="border-b border-gray-200 bg-gray-50 px-3 py-1.5 xl:hidden">
        <TabList label="Review panes" className="w-full">
          <Tab
            selected={mobilePane === 'DOC'}
            className="flex-1 text-xs"
            onClick={() => setMobilePane('DOC')}
          >
            Document
          </Tab>
          <Tab
            selected={mobilePane === 'CHAT'}
            className="flex-1 text-xs"
            onClick={() => setMobilePane('CHAT')}
          >
            Ask
          </Tab>
          <Tab
            selected={mobilePane === 'INSIGHTS'}
            className="flex-1 text-xs"
            onClick={() => setMobilePane('INSIGHTS')}
          >
            Insights
          </Tab>
        </TabList>
      </div>

      <div className="grid min-h-0 flex-1 grid-cols-1 overflow-hidden xl:grid-cols-[260px_minmax(0,1fr)_280px] 2xl:grid-cols-[290px_minmax(0,1fr)_320px]">
        <div
          className={cn(
            'min-h-0 flex-col overflow-hidden border-gray-200 xl:flex xl:border-r',
            mobilePane === 'CHAT' ? 'flex' : 'hidden',
          )}
        >
          <ReviewChat workspaceId={workspaceId} fileName={fileName} />
        </div>

        {/* ─── CENTER: EXTRACTED TEXT ─── */}
        <section
          className={cn(
            'min-h-0 flex-col overflow-hidden bg-gray-50 xl:flex',
            mobilePane === 'DOC' ? 'flex' : 'hidden',
          )}
          aria-label="Document text"
        >
          <div className="flex items-center justify-between gap-3 border-b border-gray-200 bg-white px-4 py-2.5">
            <div className="flex min-w-0 items-center gap-2">
              <Button
                variant="ghost"
                size="sm"
                iconOnly
                onClick={onBack}
                aria-label="Back to documents"
                title="Back to documents"
              >
                <ArrowLeft size={15} aria-hidden="true" />
              </Button>
              <FileText size={15} className="shrink-0 text-gray-500" aria-hidden="true" />
              <h1 className="truncate text-base font-semibold text-gray-900" title={fileName}>
                {fileName}
              </h1>
            </div>
            <div className="flex items-center gap-1">
              <Button
                variant="ghost"
                size="sm"
                iconOnly
                onClick={copyText}
                disabled={!pages.length && !executiveGist}
                aria-label="Copy extracted text"
                title="Copy extracted text"
              >
                <Copy size={15} aria-hidden="true" />
              </Button>
              <Button
                variant="ghost"
                size="sm"
                iconOnly
                onClick={() => {
                  summary.reload();
                  pagesResource.reload();
                }}
                aria-label="Refresh"
                title="Refresh"
              >
                <RefreshCw size={14} aria-hidden="true" />
              </Button>
            </div>
          </div>

          <div className="flex-1 overflow-y-auto p-4 sm:p-6">
            <div className="mx-auto max-w-[760px]">
              {pagesResource.loading ? (
                <Card>
                  <StateView kind="loading" title="Loading the extracted text…" />
                </Card>
              ) : pages.length > 0 ? (
                <JudgmentFullTextPagesView fullTextPages={pages} />
              ) : (
                <div className="paper flex flex-col gap-3">
                  {pagesResource.error && (
                    <p
                      className="flex items-center gap-2 rounded-md bg-danger-50 px-3 py-2 text-sm text-danger-700"
                      role="alert"
                    >
                      <AlertTriangle size={14} aria-hidden="true" />
                      <span>{pagesResource.error}</span>
                    </p>
                  )}
                  <h2 className="text-xl font-bold text-gray-900">{fileName}</h2>
                  {executiveGist ? (
                    <>
                      <h3 className="text-sm font-semibold tracking-wider text-gray-500 uppercase">
                        Executive Summary
                      </h3>
                      <p className="text-base leading-relaxed text-gray-700">{executiveGist}</p>
                    </>
                  ) : (
                    <p className="text-base text-gray-500">
                      The document has been received. Its text is still being processed — use
                      Refresh in a moment.
                    </p>
                  )}
                </div>
              )}
            </div>
            <div className="mt-4 text-center text-xs text-gray-400">
              {pages.length > 0
                ? `${pages.length} page${pages.length > 1 ? 's' : ''} extracted`
                : 'Document received'}
            </div>
          </div>
        </section>

        {/* ─── RIGHT: INSIGHTS ─── */}
        <aside
          className={cn(
            'min-h-0 flex-col overflow-y-auto border-gray-200 bg-white xl:flex xl:border-l',
            mobilePane === 'INSIGHTS' ? 'flex' : 'hidden',
          )}
          aria-label="Document insights"
        >
          <div className="border-b border-gray-200 p-4">
            <h2 className="text-lg font-bold text-gray-900">Insights</h2>
            <p className="mt-0.5 mb-3 text-xs text-gray-500">
              {provisions.length} provision{provisions.length !== 1 ? 's' : ''} ·{' '}
              {keyEntities.length + monetaryAmounts.length} entities mapped
            </p>
            <TabList label="Insight views" className="w-full">
              <Tab
                selected={insightTab === 'PROVISIONS'}
                className="flex-1"
                onClick={() => setInsightTab('PROVISIONS')}
              >
                Provisions
              </Tab>
              <Tab
                selected={insightTab === 'ENTITIES'}
                className="flex-1"
                onClick={() => setInsightTab('ENTITIES')}
              >
                Entities
              </Tab>
            </TabList>
          </div>

          <div className="p-4">
            {summary.loading ? (
              <StateView kind="loading" compact title="Loading insights…" />
            ) : summary.error ? (
              <StateView kind="error" compact title="Insights unavailable" text={summary.error} />
            ) : insightTab === 'PROVISIONS' ? (
              provisions.length > 0 ? (
                <ul className="flex list-none flex-col gap-2">
                  {provisions.map((provision, index) => (
                    <li
                      key={`${index}-${provision}`}
                      className="rounded-md border border-gray-200 bg-gray-50 px-3 py-2 text-sm font-medium text-gray-900"
                    >
                      {provision}
                    </li>
                  ))}
                </ul>
              ) : (
                <p className="text-sm text-gray-500">No statutory provisions identified.</p>
              )
            ) : (
              <div className="flex flex-col gap-4">
                <ChipGroup label="Identified Entities" items={keyEntities} variant="neutral" />
                <ChipGroup label="Important Dates" items={importantDates} variant="accent" />
                <ChipGroup label="Monetary Amounts" items={monetaryAmounts} variant="success" />
                {keyEntities.length + importantDates.length + monetaryAmounts.length === 0 && (
                  <p className="text-sm text-gray-500">No structured entities found yet.</p>
                )}
              </div>
            )}
          </div>

          <div
            className="flex flex-col gap-1 border-t border-gray-100 p-4"
            role="tablist"
            aria-label="Analysis dimensions"
          >
            {DIMENSIONS.map((item) => {
              const active = dimension === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  role="tab"
                  aria-selected={active}
                  className={cn(
                    'rounded-md px-3 py-2 text-left text-sm font-medium transition-colors',
                    active
                      ? 'bg-accent-50 font-semibold text-accent-700'
                      : 'text-gray-700 hover:bg-gray-50',
                  )}
                  onClick={() => setDimension(item.id)}
                >
                  {item.label}
                </button>
              );
            })}
          </div>

          <div className="m-4 mt-0 rounded-lg border border-gray-200 bg-gray-50 p-4">
            <div className="mb-2 flex items-center gap-2 text-sm font-semibold text-gray-900">
              <AlertTriangle size={15} className="text-warning-700" aria-hidden="true" />
              <span>{DIMENSIONS.find((d) => d.id === dimension)?.label}</span>
            </div>
            <DimensionDetail
              dimension={dimension}
              gist={executiveGist}
              facts={irac?.facts ?? ''}
              chronology={structured?.chronologyOfEvents ?? []}
              parties={structured?.keyPartiesAndRoles ?? []}
              issues={issues}
              ratio={irac?.ratioDecidendi ?? ''}
              figures={structured?.financialAndReliefFigures ?? []}
              provisions={provisions}
            />
          </div>
        </aside>
      </div>
    </div>
  );
}

function ChipGroup({
  label,
  items,
  variant,
}: {
  label: string;
  items: readonly string[];
  variant: 'neutral' | 'accent' | 'success';
}) {
  if (items.length === 0) return null;
  return (
    <div>
      <strong className="mb-1.5 block text-xs font-semibold tracking-wider text-gray-500 uppercase">
        {label}
      </strong>
      <div className="flex flex-wrap gap-1.5">
        {items.map((item, index) => (
          <Badge key={`${index}-${item}`} variant={variant}>
            {item}
          </Badge>
        ))}
      </div>
    </div>
  );
}

function BulletList({ items }: { items: readonly string[] }) {
  return (
    <ul className="flex list-disc flex-col gap-1 pl-4 text-sm leading-normal text-gray-700">
      {items.map((item, index) => (
        <li key={`${index}-${item}`}>{item}</li>
      ))}
    </ul>
  );
}

function DimensionDetail(props: {
  dimension: Dimension;
  gist: string;
  facts: string;
  chronology: string[];
  parties: string[];
  issues: string[];
  ratio: string;
  figures: string[];
  provisions: string[];
}) {
  const empty = <p className="text-sm text-gray-500">Not identified in this document yet.</p>;
  switch (props.dimension) {
    case 'SUMMARY':
      return props.gist || props.facts || props.parties.length || props.chronology.length ? (
        <div className="flex flex-col gap-2 text-sm leading-normal text-gray-700">
          {props.gist && <p>{props.gist}</p>}
          {props.facts && <p>{props.facts}</p>}
          {props.parties.length > 0 && <BulletList items={props.parties} />}
          {props.chronology.length > 0 && <BulletList items={props.chronology} />}
        </div>
      ) : (
        empty
      );
    case 'ISSUES':
      return props.issues.length ? <BulletList items={props.issues} /> : empty;
    case 'RISK':
      return props.ratio || props.figures.length ? (
        <div className="flex flex-col gap-2 text-sm leading-normal text-gray-700">
          {props.ratio && <p>{props.ratio}</p>}
          {props.figures.length > 0 && <BulletList items={props.figures} />}
        </div>
      ) : (
        empty
      );
    case 'COMPLIANCE':
      return props.provisions.length ? <BulletList items={props.provisions} /> : empty;
  }
}

/** Q&A about the document. Conversation is kept in memory only. */
function ReviewChat({ workspaceId, fileName }: { workspaceId: string; fileName: string }) {
  const client = useApiClient();
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [question, setQuestion] = useState('');
  const [isSending, setIsSending] = useState(false);
  const requestRef = useRef<AbortController | null>(null);
  const endRef = useRef<HTMLDivElement>(null);

  useEffect(() => () => requestRef.current?.abort(), []);
  useEffect(() => {
    endRef.current?.scrollIntoView({ block: 'end' });
  }, [messages.length, isSending]);

  const ask = async (event: FormEvent) => {
    event.preventDefault();
    const text = question.trim();
    if (!text || requestRef.current) return;

    setMessages((prev) => [
      ...prev,
      { id: newMessageId('user'), role: 'user', text, timestamp: new Date().toISOString() },
    ]);
    setQuestion('');
    const controller = new AbortController();
    requestRef.current = controller;
    setIsSending(true);

    try {
      const response = await submitWorkspacePrompt(
        client,
        workspaceId,
        {
          promptText: `Regarding the uploaded document "${fileName}": ${text}`,
          executionMode: 'REVIEW',
          responseLanguage: 'English',
          temporary: false,
        },
        controller.signal,
      );
      setMessages((prev) => [
        ...prev,
        {
          id: newMessageId('assistant'),
          role: 'assistant',
          text: response.answerMarkdown || 'No answer was returned for this question.',
          timestamp: new Date().toISOString(),
        },
      ]);
    } catch (error) {
      if (controller.signal.aborted || isAbortError(error)) return;
      setMessages((prev) => [
        ...prev,
        {
          id: newMessageId('error'),
          role: 'assistant',
          isError: true,
          text: getErrorMessage(error),
          timestamp: new Date().toISOString(),
        },
      ]);
    } finally {
      if (requestRef.current === controller) {
        requestRef.current = null;
        setIsSending(false);
      }
    }
  };

  return (
    <section className="flex h-full min-h-0 flex-col bg-white" aria-label="Ask about this document">
      <div className="flex flex-1 flex-col gap-3 overflow-y-auto p-4" aria-live="polite">
        <div className="flex items-start gap-2.5">
          <div
            className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-accent-50 text-accent-600"
            aria-hidden="true"
          >
            <Sparkles size={14} />
          </div>
          <div className="rounded-lg bg-gray-50 px-3 py-2 text-sm text-gray-700">
            Ask anything about <strong className="text-gray-900">{fileName}</strong> — its
            obligations, dates, parties or risks.
          </div>
        </div>

        {messages.map((message) => (
          <div
            key={message.id}
            className={cn('flex items-start gap-2.5', message.role === 'user' && 'justify-end')}
          >
            {message.role === 'assistant' && (
              <div
                className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-accent-50 text-accent-600"
                aria-hidden="true"
              >
                <Sparkles size={14} />
              </div>
            )}
            <div
              className={cn(
                'max-w-[85%] rounded-lg px-3 py-2 text-sm leading-normal',
                message.role === 'user'
                  ? 'bg-gray-900 text-white'
                  : message.isError
                    ? 'border border-danger-600/20 bg-danger-50 text-danger-700'
                    : 'bg-gray-50 text-gray-800',
              )}
              role={message.isError ? 'alert' : undefined}
            >
              {message.role === 'user' || message.isError ? (
                <p className="whitespace-pre-wrap">{message.text}</p>
              ) : (
                <SafeMarkdown>{message.text}</SafeMarkdown>
              )}
            </div>
          </div>
        ))}

        {isSending && (
          <div className="flex items-start gap-2.5" role="status">
            <div
              className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-accent-50 text-accent-600"
              aria-hidden="true"
            >
              <Sparkles size={14} />
            </div>
            <div className="rounded-lg bg-gray-50 px-3 py-2 text-sm text-gray-500">
              Analyzing the document…
            </div>
          </div>
        )}
        <div ref={endRef} />
      </div>

      <form className="flex items-center gap-2 border-t border-gray-200 p-3" onSubmit={ask}>
        <input
          type="text"
          className="input flex-1"
          placeholder="Ask a question about this document..."
          aria-label="Ask a question about this document"
          maxLength={MAX_PROMPT_LENGTH}
          value={question}
          onChange={(event) => setQuestion(event.target.value)}
        />
        <Button
          type="submit"
          variant="primary"
          size="md"
          iconOnly
          disabled={!question.trim() || isSending}
          aria-label="Send question"
        >
          <Send size={15} aria-hidden="true" />
        </Button>
      </form>
    </section>
  );
}
