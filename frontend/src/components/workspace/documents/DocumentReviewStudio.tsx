'use client';

import { AlertTriangle, ArrowLeft, Copy, FileText, RefreshCw, Send, Sparkles } from 'lucide-react';
import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { JudgmentFullTextPagesView } from '@/components/judgments/JudgmentFullTextPagesView';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { getErrorMessage, isAbortError, useApiClient } from '@/lib/api';
import {
  getAuthorityDrawer,
  getDocumentSummary,
  submitWorkspacePrompt,
} from '@/lib/workspaces/api';
import { newMessageId, type ChatMessage } from '@/lib/workspaces/chat';
import { MAX_PROMPT_LENGTH } from '../PromptState';
import '@/styles/DocumentReviewStudio.css';
import '@/styles/JudgmentsPage.css';

type InsightTab = 'PROVISIONS' | 'ENTITIES';
type Dimension = 'SUMMARY' | 'ISSUES' | 'RISK' | 'COMPLIANCE';

const DIMENSIONS: ReadonlyArray<{ id: Dimension; label: string; highlighted?: boolean }> = [
  { id: 'SUMMARY', label: 'Summary & Key Facts' },
  { id: 'ISSUES', label: 'Framed Issues & Claims' },
  { id: 'RISK', label: 'Risk & Vulnerability Analysis', highlighted: true },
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

  const copyText = () => {
    const text = pages.length
      ? pages.map((p) => `--- Page ${p.pageNumber} ---\n${p.pageMarkdown}`).join('\n\n')
      : executiveGist;
    void copy(text, pages.length ? 'Copied the extracted text' : 'Copied the summary');
  };

  return (
    <div className="doc-review-container">
      <ReviewChat workspaceId={workspaceId} fileName={fileName} />

      {/* ─── CENTER: EXTRACTED TEXT ─── */}
      <section className="review-doc-pane" aria-label="Document text">
        <div className="review-doc-topbar">
          <div className="doc-title-left">
            <button
              type="button"
              className="btn-tool-icon"
              onClick={onBack}
              aria-label="Back to documents"
              title="Back to documents"
            >
              <ArrowLeft size={15} aria-hidden="true" />
            </button>
            <FileText size={15} aria-hidden="true" />
            <h1 className="doc-filename" title={fileName}>
              {fileName}
            </h1>
          </div>
          <div className="doc-tools-right">
            <button
              type="button"
              className="btn-tool-icon"
              onClick={copyText}
              disabled={!pages.length && !executiveGist}
              aria-label="Copy extracted text"
              title="Copy extracted text"
            >
              <Copy size={15} aria-hidden="true" />
            </button>
            <button
              type="button"
              className="btn-tool-icon"
              onClick={() => {
                summary.reload();
                pagesResource.reload();
              }}
              aria-label="Refresh"
              title="Refresh"
            >
              <RefreshCw size={14} aria-hidden="true" />
            </button>
          </div>
        </div>

        <div className="review-paper-scroll">
          <div className="review-paper-sheet">
            {pagesResource.loading ? (
              <div className="drawer-loading" role="status">
                <RefreshCw className="spin" size={24} aria-hidden="true" />
                <span>Loading the extracted text…</span>
              </div>
            ) : pages.length > 0 ? (
              <JudgmentFullTextPagesView fullTextPages={pages} />
            ) : (
              <div>
                {pagesResource.error && (
                  <p className="doc-para" role="alert" style={{ color: '#b91c1c' }}>
                    <AlertTriangle size={14} aria-hidden="true" /> {pagesResource.error}
                  </p>
                )}
                <h2 className="doc-heading">{fileName}</h2>
                {executiveGist ? (
                  <>
                    <h3 className="review-subheading">Executive Summary</h3>
                    <p className="doc-para">{executiveGist}</p>
                  </>
                ) : (
                  <p className="doc-para" style={{ color: '#71717a' }}>
                    The document has been received. Its text is still being processed — use Refresh
                    in a moment.
                  </p>
                )}
              </div>
            )}
          </div>
          <div className="review-doc-footer">
            <span>
              {pages.length > 0
                ? `${pages.length} page${pages.length > 1 ? 's' : ''} extracted`
                : 'Document received'}
            </span>
          </div>
        </div>
      </section>

      {/* ─── RIGHT: INSIGHTS ─── */}
      <aside className="review-insights-pane" aria-label="Document insights">
        <div className="insights-header">
          <div className="insights-header-title">
            <h2>Insights</h2>
          </div>
          <p className="insights-subtitle">
            {provisions.length} provision{provisions.length !== 1 ? 's' : ''} ·{' '}
            {keyEntities.length + monetaryAmounts.length} entities mapped
          </p>
          <div className="insights-tabs" role="tablist">
            {(
              [
                ['PROVISIONS', 'Provisions'],
                ['ENTITIES', 'Entities'],
              ] as const
            ).map(([id, label]) => (
              <button
                key={id}
                type="button"
                role="tab"
                aria-selected={insightTab === id}
                className={`insights-tab-btn${insightTab === id ? ' active' : ''}`}
                onClick={() => setInsightTab(id)}
              >
                {label}
              </button>
            ))}
          </div>
        </div>

        {summary.loading ? (
          <div className="drawer-loading" role="status">
            <RefreshCw className="spin" size={18} aria-hidden="true" />
          </div>
        ) : summary.error ? (
          <p className="review-insight-empty" role="alert">
            {summary.error}
          </p>
        ) : insightTab === 'PROVISIONS' ? (
          <div className="review-insight-body">
            {provisions.length > 0 ? (
              <ul className="statutory-remedy-cards">
                {provisions.map((provision, index) => (
                  <li key={`${index}-${provision}`} className="remedy-card">
                    <div className="remedy-header">
                      <strong>{provision}</strong>
                    </div>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="review-insight-empty">No statutory provisions identified.</p>
            )}
          </div>
        ) : (
          <div className="review-insight-body review-entity-groups">
            <ChipGroup label="Identified Entities" items={keyEntities} variant="neutral" />
            <ChipGroup label="Important Dates" items={importantDates} variant="date" />
            <ChipGroup label="Monetary Amounts" items={monetaryAmounts} variant="money" />
            {keyEntities.length + importantDates.length + monetaryAmounts.length === 0 && (
              <p className="review-insight-empty">No structured entities found yet.</p>
            )}
          </div>
        )}

        <div className="dimensions-list" role="tablist" aria-label="Analysis dimensions">
          {DIMENSIONS.map((item) => (
            <button
              key={item.id}
              type="button"
              role="tab"
              aria-selected={dimension === item.id}
              className={`dimension-item-btn${dimension === item.id ? ' active' : ''}${item.highlighted ? ' highlighted' : ''}`}
              onClick={() => setDimension(item.id)}
            >
              <span>{item.label}</span>
            </button>
          ))}
        </div>

        <div className="risk-callout-card" style={{ margin: '16px' }}>
          <div className="risk-callout-header">
            <div className="risk-title-row">
              <AlertTriangle size={15} color="#f59e0b" aria-hidden="true" />
              <strong>{DIMENSIONS.find((d) => d.id === dimension)?.label}</strong>
            </div>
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
  );
}

function ChipGroup({
  label,
  items,
  variant,
}: {
  label: string;
  items: readonly string[];
  variant: 'neutral' | 'date' | 'money';
}) {
  if (items.length === 0) return null;
  return (
    <div>
      <strong className="review-chip-label">{label}</strong>
      <div className="review-chip-row">
        {items.map((item, index) => (
          <span key={`${index}-${item}`} className={`review-chip review-chip-${variant}`}>
            {item}
          </span>
        ))}
      </div>
    </div>
  );
}

function BulletList({ items }: { items: readonly string[] }) {
  return (
    <ul className="review-bullets">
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
  const empty = <p className="risk-desc">Not identified in this document yet.</p>;
  switch (props.dimension) {
    case 'SUMMARY':
      return props.gist || props.facts || props.parties.length || props.chronology.length ? (
        <>
          {props.gist && <p className="risk-desc">{props.gist}</p>}
          {props.facts && <p className="risk-desc">{props.facts}</p>}
          {props.parties.length > 0 && <BulletList items={props.parties} />}
          {props.chronology.length > 0 && <BulletList items={props.chronology} />}
        </>
      ) : (
        empty
      );
    case 'ISSUES':
      return props.issues.length ? <BulletList items={props.issues} /> : empty;
    case 'RISK':
      return props.ratio || props.figures.length ? (
        <>
          {props.ratio && <p className="risk-desc">{props.ratio}</p>}
          {props.figures.length > 0 && <BulletList items={props.figures} />}
        </>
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
    <section className="review-chat-pane" aria-label="Ask about this document">
      <div className="chat-messages-scroll" aria-live="polite">
        <div className="review-chat-msg ai">
          <div className="msg-bubble-row">
            <div className="msg-ai-icon" aria-hidden="true">
              <Sparkles size={14} />
            </div>
            <div className="msg-text-bubble">
              <p style={{ margin: 0 }}>
                Ask anything about <strong>{fileName}</strong> — its obligations, dates, parties or
                risks.
              </p>
            </div>
          </div>
        </div>

        {messages.map((message) => (
          <div
            key={message.id}
            className={`review-chat-msg ${message.role === 'user' ? 'user' : 'ai'}`}
          >
            <div className="msg-bubble-row">
              {message.role === 'assistant' && (
                <div className="msg-ai-icon" aria-hidden="true">
                  <Sparkles size={14} />
                </div>
              )}
              <div
                className="msg-text-bubble"
                role={message.isError ? 'alert' : undefined}
                style={message.isError ? { color: '#b91c1c' } : undefined}
              >
                {message.role === 'user' || message.isError ? (
                  <p style={{ margin: 0, whiteSpace: 'pre-wrap' }}>{message.text}</p>
                ) : (
                  <SafeMarkdown>{message.text}</SafeMarkdown>
                )}
              </div>
            </div>
          </div>
        ))}

        {isSending && (
          <div className="review-chat-msg ai" role="status">
            <div className="msg-bubble-row">
              <div className="msg-ai-icon" aria-hidden="true">
                <Sparkles size={14} />
              </div>
              <div className="msg-text-bubble">
                <p style={{ margin: 0 }}>Analyzing the document…</p>
              </div>
            </div>
          </div>
        )}
        <div ref={endRef} />
      </div>

      <form className="review-chat-input-bar" onSubmit={ask}>
        <input
          type="text"
          placeholder="Ask a question about this document..."
          aria-label="Ask a question about this document"
          maxLength={MAX_PROMPT_LENGTH}
          value={question}
          onChange={(event) => setQuestion(event.target.value)}
        />
        <button
          type="submit"
          className="btn-chat-send"
          disabled={!question.trim() || isSending}
          aria-label="Send question"
        >
          <Send size={15} aria-hidden="true" />
        </button>
      </form>
    </section>
  );
}
