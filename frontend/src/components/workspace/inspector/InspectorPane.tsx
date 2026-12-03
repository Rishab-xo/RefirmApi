'use client';

import {
  ArrowRight,
  Bookmark,
  BookOpen,
  ChevronRight,
  Copy,
  FileText,
  Layers,
  Lock,
  MoreVertical,
  Plus,
  RefreshCw,
  Scale,
  ShieldCheck,
  Sparkles,
  Trash2,
  X,
} from 'lucide-react';
import { useCallback, useId, useState } from 'react';
import { Dialog } from '@/components/ui/Dialog';
import { DropdownMenu } from '@/components/ui/DropdownMenu';
import { useToast } from '@/components/ui/Toast';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { getInspector, mutateArgumentCitation, mutateDraftCitation } from '@/lib/drafting/api';
import type {
  CitationMutation,
  InspectorResponse,
  InspectorTargetType,
  StatuteProvision,
  WorkspaceDraft,
} from '@/lib/drafting/types';
import type { JudgmentAuthorityCard } from '@/lib/judgments/types';
import { saveAuthorityToMatter } from '@/lib/workspaces/api';
import { InspectorJudgmentDrawer, type DrawerEntry } from './InspectorJudgmentDrawer';
import '@/styles/InspectorRightPane.css';

type InspectorTab = 'PARTICULARS' | 'CITED' | 'STATUTES' | 'RELEVANT';

const GROUP_LABELS: Record<string, string> = {
  LOCKED_LEDGER: 'Case Fact Ledger Anchors',
  BODY: 'Pleading Particulars',
  VERIFICATION: 'Verification & Deposition',
};

interface InspectorPaneProps {
  workspaceId: string;
  targetType: InspectorTargetType;
  /** Draft id or argument sheet id. */
  targetId: string;
  /** Block that "Use in draft" inserts into (drafts only). */
  citationBlockKey?: string | null;
  onDraftMutated?: (draft: WorkspaceDraft) => void;
  /** Called with the raw response after an argument-sheet citation change. */
  onArgumentMutated?: (result: Record<string, unknown>) => void;
  onParticularSelect?: (key: string) => void;
}

/** Authorities, statutes and particulars backing a draft or argument sheet. */
export function InspectorPane({
  workspaceId,
  targetType,
  targetId,
  citationBlockKey,
  onDraftMutated,
  onArgumentMutated,
  onParticularSelect,
}: InspectorPaneProps) {
  const client = useApiClient();
  const showToast = useToast();
  const { copy } = useCopyToClipboard();
  const isArgument = targetType === 'ARGUMENT';

  const fetcher = useCallback(
    (signal: AbortSignal) => getInspector(client, workspaceId, targetType, targetId, signal),
    [client, workspaceId, targetType, targetId],
  );
  const resource = useAsyncResource(fetcher);

  // Mutations return a fresh inspector; it overrides the fetched one until the next fetch.
  const [override, setOverride] = useState<{ source: unknown; data: InspectorResponse } | null>(
    null,
  );
  const data =
    override && override.source === resource.data ? override.data : (resource.data ?? null);

  const [tab, setTab] = useState<InspectorTab>(isArgument ? 'CITED' : 'PARTICULARS');
  const [busy, setBusy] = useState(false);
  const [drawer, setDrawer] = useState<DrawerEntry | null>(null);
  const [statute, setStatute] = useState<StatuteProvision | null>(null);
  const [equivalents, setEquivalents] = useState<JudgmentAuthorityCard | null>(null);
  const [replaceTarget, setReplaceTarget] = useState<string | null>(null);

  const mutate = async (mutation: CitationMutation, successMessage: string) => {
    if (busy) return;
    setBusy(true);
    try {
      if (isArgument) {
        const result = await mutateArgumentCitation(client, workspaceId, targetId, {
          action: mutation.action,
          targetAuthorityId: mutation.targetAuthorityId,
          replacementAuthorityId: mutation.replacementAuthorityId,
        });
        if (result.inspector) setOverride({ source: resource.data, data: result.inspector });
        else resource.reload();
        onArgumentMutated?.(result);
      } else {
        const result = await mutateDraftCitation(client, workspaceId, targetId, mutation);
        setOverride({ source: resource.data, data: result.inspector });
        onDraftMutated?.(result.draft);
      }
      showToast(successMessage);
    } catch (error) {
      showToast(getErrorMessage(error));
    } finally {
      setBusy(false);
    }
  };

  const citeInTarget = (authorityId: string) =>
    mutate(
      {
        action: 'USE_IN_DRAFT',
        targetAuthorityId: authorityId,
        targetBlockKey: isArgument ? null : (citationBlockKey ?? 'statutory_grounds'),
      },
      isArgument ? 'Citation added to the arguments' : 'Citation added to the draft',
    );

  const saveToMatter = async (authorityId: string) => {
    try {
      await saveAuthorityToMatter(client, workspaceId, authorityId);
      showToast('Authority saved to the matter');
      resource.reload();
    } catch (error) {
      showToast(getErrorMessage(error));
    }
  };

  const counts = data?.countsHeader;
  const cited = data?.citedTab ?? [];
  const relevant = data?.relevantTab ?? [];
  const provisions = data?.statutesTab?.provisions ?? [];
  const actsSummary = data?.statutesTab?.actsSummary ?? [];

  const tabs: Array<{ id: InspectorTab; label: string; icon: React.ReactNode; count?: number }> = [
    ...(isArgument
      ? []
      : [
          {
            id: 'PARTICULARS' as const,
            label: 'Particulars',
            icon: <FileText size={13} aria-hidden="true" />,
          },
        ]),
    {
      id: 'CITED',
      label: 'Cited',
      icon: <Scale size={13} aria-hidden="true" />,
      count: counts?.citedAuthoritiesCount,
    },
    {
      id: 'STATUTES',
      label: 'Statutes',
      icon: <BookOpen size={13} aria-hidden="true" />,
      count: counts?.statutesCount,
    },
    { id: 'RELEVANT', label: 'Relevant', icon: <Sparkles size={13} aria-hidden="true" /> },
  ];

  return (
    <aside className="inspector-right-pane" aria-label="Inspector" aria-busy={busy}>
      <div className="inspector-top-bar">
        <div className="inspector-counts-text">
          {counts ? (
            <>
              <strong>
                {counts.citedAuthoritiesCount} authorit
                {counts.citedAuthoritiesCount === 1 ? 'y' : 'ies'} cited
              </strong>{' '}
              · {counts.statutesCount} statute{counts.statutesCount === 1 ? '' : 's'}
            </>
          ) : (
            <span>Loading…</span>
          )}
        </div>
        {!isArgument && counts && counts.missingParticularsCount > 0 && (
          <span className="badge-missing-particulars">
            {counts.missingParticularsCount} missing
          </span>
        )}
      </div>

      <div className="inspector-pills-nav" role="tablist">
        {tabs.map((item) => (
          <button
            key={item.id}
            type="button"
            role="tab"
            aria-selected={tab === item.id}
            className={`inspector-pill${tab === item.id ? ' active' : ''}`}
            onClick={() => setTab(item.id)}
          >
            {item.icon}
            <span>{item.label}</span>
            {item.count !== undefined && <span className="pill-badge">{item.count}</span>}
          </button>
        ))}
      </div>

      {resource.loading && !data ? (
        <div className="drawer-loading" role="status">
          <RefreshCw className="spin" size={20} aria-hidden="true" />
        </div>
      ) : resource.error && !data ? (
        <div className="related-error-box" role="alert">
          <p>{resource.error}</p>
          <button type="button" className="btn-modal-action-subtle" onClick={resource.reload}>
            <RefreshCw size={13} aria-hidden="true" />
            <span>Retry</span>
          </button>
        </div>
      ) : (
        <div className="inspector-tab-content">
          {tab === 'PARTICULARS' && !isArgument && (
            <>
              <p className="tab-hint">
                Particulars bound to this draft. Select one to edit it in the Particulars panel.
              </p>
              <div className="particulars-groups">
                {['LOCKED_LEDGER', 'BODY', 'VERIFICATION'].map((group) => {
                  const items = (data?.particularsTab ?? []).filter(
                    (p) => p.sectionGroup === group,
                  );
                  if (items.length === 0) return null;
                  return (
                    <div key={group} className="particular-group-box">
                      <div className="group-label">{GROUP_LABELS[group]}</div>
                      <div className="group-items">
                        {items.map((particular) => (
                          <button
                            key={particular.key}
                            type="button"
                            className="inspector-particular-row"
                            onClick={() => onParticularSelect?.(particular.key)}
                          >
                            <div className="part-info">
                              <span className="part-label">{particular.label}</span>
                              {particular.isLockedInLedger && (
                                <span className="part-lock-badge" title="Locked by the lawyer">
                                  <Lock size={10} aria-hidden="true" /> Locked
                                </span>
                              )}
                            </div>
                            <span className={`part-val${particular.value ? '' : ' is-empty'}`}>
                              {particular.value || 'Not specified'}
                            </span>
                          </button>
                        ))}
                      </div>
                    </div>
                  );
                })}
              </div>
            </>
          )}

          {tab === 'CITED' && (
            <>
              <p className="tab-hint">
                Authorities cited in this {isArgument ? 'argument sheet' : 'draft'}. Use the ⋮ menu
                to read, copy, replace or remove them.
              </p>
              {cited.length === 0 ? (
                <p className="tab-hint">No authorities cited yet. Add one from the Relevant tab.</p>
              ) : (
                <div className="authorities-list">
                  {cited.map((authority) => (
                    <div key={authority.authorityId} className="inspector-auth-card">
                      <div className="auth-card-header">
                        <div className="auth-title-block">
                          <h4>{authority.caseTitle}</h4>
                          {authority.primaryCitation && (
                            <span className="auth-primary-cite">{authority.primaryCitation}</span>
                          )}
                        </div>
                        <DropdownMenu
                          wrapperClassName="auth-menu-wrap"
                          trigger={<MoreVertical size={15} aria-hidden="true" />}
                          triggerLabel={`Actions for ${authority.caseTitle}`}
                          triggerClassName="btn-menu-dot"
                          menuClassName="citation-context-menu"
                          itemClassName="context-menu-item"
                          items={[
                            {
                              key: 'open',
                              label: (
                                <>
                                  <BookOpen size={13} aria-hidden="true" />{' '}
                                  <span>Open full judgment</span>
                                </>
                              ),
                              onSelect: () =>
                                setDrawer({
                                  authorityId: authority.authorityId,
                                  isWorkspaceUpload:
                                    authority.sourceType === 'WORKSPACE_UPLOADED_JUDGMENT',
                                  fromCorpus: false,
                                  anchor: null,
                                  tab: 'FULL_TEXT',
                                }),
                            },
                            ...(authority.primaryCitation
                              ? [
                                  {
                                    key: 'copy',
                                    label: (
                                      <>
                                        <Copy size={13} aria-hidden="true" />{' '}
                                        <span>Copy citation</span>
                                      </>
                                    ),
                                    onSelect: () =>
                                      void copy(authority.primaryCitation, 'Citation copied'),
                                  },
                                ]
                              : []),
                            {
                              key: 'equivalents',
                              label: (
                                <>
                                  <Layers size={13} aria-hidden="true" />{' '}
                                  <span>
                                    Show equivalent citations (
                                    {authority.equivalentCitations.length})
                                  </span>
                                </>
                              ),
                              onSelect: () => setEquivalents(authority),
                            },
                            {
                              key: 'replace',
                              label: (
                                <>
                                  <RefreshCw size={13} aria-hidden="true" /> <span>Replace…</span>
                                </>
                              ),
                              onSelect: () => setReplaceTarget(authority.authorityId),
                            },
                            {
                              key: 'remove',
                              className: 'text-danger',
                              label: (
                                <>
                                  <Trash2 size={13} aria-hidden="true" />{' '}
                                  <span>Remove from {isArgument ? 'arguments' : 'draft'}</span>
                                </>
                              ),
                              onSelect: () =>
                                void mutate(
                                  { action: 'REMOVE', targetAuthorityId: authority.authorityId },
                                  'Citation removed',
                                ),
                            },
                            {
                              key: 'save',
                              className: 'text-accent',
                              label: (
                                <>
                                  <Bookmark size={13} aria-hidden="true" />{' '}
                                  <span>Save to Matter</span>
                                </>
                              ),
                              onSelect: () => void saveToMatter(authority.authorityId),
                            },
                          ]}
                        />
                      </div>

                      {authority.snippetInDraft && (
                        <div className="auth-draft-snippet">
                          <span className="snippet-lead">
                            In the {isArgument ? 'arguments' : 'draft'}
                            {authority.paragraphNumberInDraft
                              ? ` (Para ${authority.paragraphNumberInDraft})`
                              : ''}
                            :
                          </span>
                          <p>&ldquo;{authority.snippetInDraft}&rdquo;</p>
                        </div>
                      )}
                      {authority.summary && <p className="auth-summary">{authority.summary}</p>}
                    </div>
                  ))}
                </div>
              )}
            </>
          )}

          {tab === 'STATUTES' && (
            <>
              <p className="tab-hint">
                Statutory provisions pinned to this matter, with bare act text.
              </p>
              {provisions.length === 0 ? (
                <p className="tab-hint">No statutory provisions pinned yet.</p>
              ) : (
                <div className="statutes-provisions-list">
                  {provisions.map((provision) => (
                    <div key={provision.statutePinId} className="statute-provision-card">
                      <div className="prov-header">
                        <ShieldCheck size={14} color="#4f46e5" aria-hidden="true" />
                        <strong>{provision.sectionHeader}</strong>
                      </div>
                      <span className="prov-act-title">{provision.parentActTitle}</span>
                      <p className="prov-bare-act line-clamp-3">{provision.cleanBareActText}</p>
                      <button
                        type="button"
                        className="btn-view-statute-link"
                        onClick={() => setStatute(provision)}
                      >
                        <span>View full provision</span>
                        <ArrowRight size={12} aria-hidden="true" />
                      </button>
                    </div>
                  ))}
                </div>
              )}
              {actsSummary.length > 0 && (
                <div className="acts-summary-box">
                  <span className="summary-title">Summary of Acts Used:</span>
                  {actsSummary.map((act) => (
                    <div key={act.actTitle} className="act-summary-item">
                      <strong>{act.actTitle}</strong>
                      <span className="sections-tag">{act.sectionsUsed.join(', ')}</span>
                    </div>
                  ))}
                </div>
              )}
            </>
          )}

          {tab === 'RELEVANT' && (
            <>
              <p className="tab-hint">
                Verified precedents relevant to this matter. Use one to cite it in your{' '}
                {isArgument ? 'arguments' : 'draft'}.
              </p>
              {relevant.length === 0 ? (
                <p className="tab-hint">No relevant authorities found yet.</p>
              ) : (
                <div className="authorities-list">
                  {relevant.map((authority) => (
                    <div key={authority.authorityId} className="inspector-auth-card">
                      <div className="auth-card-header">
                        <div className="auth-title-block">
                          <h4>{authority.caseTitle}</h4>
                          {authority.primaryCitation && (
                            <span className="auth-primary-cite">{authority.primaryCitation}</span>
                          )}
                        </div>
                        <button
                          type="button"
                          className="btn-use-in-draft"
                          disabled={busy}
                          onClick={() => void citeInTarget(authority.authorityId)}
                        >
                          <Plus size={13} aria-hidden="true" />
                          <span>Use in {isArgument ? 'arguments' : 'draft'}</span>
                        </button>
                      </div>
                      {authority.summary && <p className="auth-summary">{authority.summary}</p>}
                      {authority.keyPropositions.length > 0 && (
                        <div className="auth-propositions">
                          {authority.keyPropositions.map((proposition, index) => (
                            <span key={index} className="prop-chip">
                              • {proposition}
                            </span>
                          ))}
                        </div>
                      )}
                    </div>
                  ))}
                </div>
              )}
            </>
          )}
        </div>
      )}

      <InspectorJudgmentDrawer
        workspaceId={workspaceId}
        entry={drawer}
        onClose={() => setDrawer(null)}
        onSaveToMatter={(id) => void saveToMatter(id)}
        onUseInDraft={(id) => void citeInTarget(id)}
      />

      <StatuteDialog statute={statute} onClose={() => setStatute(null)} />

      <EquivalentCitationsDialog authority={equivalents} onClose={() => setEquivalents(null)} />

      <ReplaceAuthorityDialog
        open={replaceTarget !== null}
        options={relevant.filter((a) => a.authorityId !== replaceTarget)}
        onClose={() => setReplaceTarget(null)}
        onReplace={(replacementId) => {
          const target = replaceTarget;
          setReplaceTarget(null);
          if (target) {
            void mutate(
              {
                action: 'REPLACE',
                targetAuthorityId: target,
                replacementAuthorityId: replacementId,
              },
              'Citation replaced',
            );
          }
        }}
      />
    </aside>
  );
}

function StatuteDialog({
  statute,
  onClose,
}: {
  statute: StatuteProvision | null;
  onClose: () => void;
}) {
  const titleId = useId();
  const { copy, copiedKey } = useCopyToClipboard();
  return (
    <Dialog
      open={statute !== null}
      onClose={onClose}
      labelledBy={titleId}
      className="app-drawer-dialog inspector-dialog"
    >
      {statute && (
        <div className="in-app-drawer-panel statute-drawer-panel">
          <div className="drawer-header">
            <div className="drawer-title-block">
              <h3 id={titleId}>{statute.sectionHeader}</h3>
              <span className="drawer-act-sub">{statute.parentActTitle}</span>
            </div>
            <div className="drawer-header-actions">
              <button
                type="button"
                className="btn-copy-statute"
                onClick={() =>
                  void copy(statute.cleanBareActText, 'Copied the section text', 'statute')
                }
              >
                <Copy size={14} aria-hidden="true" />
                <span>{copiedKey === 'statute' ? 'Copied' : 'Copy Section Text'}</span>
              </button>
              <button
                type="button"
                className="btn-close-drawer"
                onClick={onClose}
                aria-label="Close"
              >
                <X size={18} aria-hidden="true" />
              </button>
            </div>
          </div>
          <div className="drawer-body">
            <div className="statute-drawer-content">
              <pre className="statute-full-text">{statute.cleanBareActText}</pre>
            </div>
          </div>
        </div>
      )}
    </Dialog>
  );
}

function EquivalentCitationsDialog({
  authority,
  onClose,
}: {
  authority: JudgmentAuthorityCard | null;
  onClose: () => void;
}) {
  const titleId = useId();
  const { copy } = useCopyToClipboard();
  return (
    <Dialog
      open={authority !== null}
      onClose={onClose}
      labelledBy={titleId}
      className="app-dialog inspector-dialog"
    >
      {authority && (
        <div className="modal-card">
          <div className="modal-header">
            <h3 id={titleId}>Equivalent Citations</h3>
            <button type="button" onClick={onClose} aria-label="Close">
              <X size={18} aria-hidden="true" />
            </button>
          </div>
          <p className="modal-sub">{authority.caseTitle}</p>
          {authority.equivalentCitations.length === 0 ? (
            <p className="modal-sub">No equivalent citations are recorded.</p>
          ) : (
            <ul className="equiv-cits-list" style={{ listStyle: 'none' }}>
              {authority.equivalentCitations.map((citation) => (
                <li key={citation} className="equiv-cit-row">
                  <span>{citation}</span>
                  <button type="button" onClick={() => void copy(citation, 'Citation copied')}>
                    <Copy size={13} aria-hidden="true" />
                    <span>Copy</span>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
    </Dialog>
  );
}

function ReplaceAuthorityDialog({
  open,
  options,
  onClose,
  onReplace,
}: {
  open: boolean;
  options: JudgmentAuthorityCard[];
  onClose: () => void;
  onReplace: (authorityId: string) => void;
}) {
  const titleId = useId();
  return (
    <Dialog
      open={open}
      onClose={onClose}
      labelledBy={titleId}
      className="app-dialog inspector-dialog"
    >
      {open && (
        <div className="modal-card">
          <div className="modal-header">
            <h3 id={titleId}>Replace Authority Citation</h3>
            <button type="button" onClick={onClose} aria-label="Close">
              <X size={18} aria-hidden="true" />
            </button>
          </div>
          <p className="modal-sub">Choose a verified precedent to cite instead:</p>
          {options.length === 0 ? (
            <p className="modal-sub">No alternative authorities are available for this matter.</p>
          ) : (
            <div className="replace-options-list">
              {options.map((option) => (
                <button
                  key={option.authorityId}
                  type="button"
                  className="replace-option-row"
                  onClick={() => onReplace(option.authorityId)}
                >
                  <div className="opt-meta">
                    <strong>{option.caseTitle}</strong>
                    <span>{option.primaryCitation}</span>
                  </div>
                  <ChevronRight size={14} aria-hidden="true" />
                </button>
              ))}
            </div>
          )}
        </div>
      )}
    </Dialog>
  );
}
