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
  ShieldCheck,
  Sparkles,
  Trash2,
} from 'lucide-react';
import { useCallback, useId, useState } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { Dialog, DialogBody, DialogCard, DialogHeader } from '@/components/ui/Dialog';
import { Drawer, DrawerBody, DrawerHeader } from '@/components/ui/Drawer';
import { PrecedentScaleIcon } from '@/components/ui/RefirmIcons';
import { DropdownMenu } from '@/components/ui/DropdownMenu';
import { StateView } from '@/components/ui/StateView';
import { Tab, TabList } from '@/components/ui/Tabs';
import { useToast } from '@/components/ui/Toast';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { cn } from '@/lib/cn';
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
  /** When true, shows only the Statutes view (omits redundant Particulars/Cited/Relevant sub-tabs). */
  statutesOnly?: boolean;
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
  statutesOnly = false,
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

  const [tab, setTab] = useState<InspectorTab>(
    statutesOnly ? 'STATUTES' : isArgument ? 'CITED' : 'PARTICULARS',
  );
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
      icon: <PrecedentScaleIcon size={13} aria-hidden="true" />,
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
    <aside className="flex flex-col bg-white" aria-label={statutesOnly ? 'Pinned statutes' : 'Inspector'} aria-busy={busy}>
      {!statutesOnly && (
        <>
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-gray-100 px-4 py-3 text-xs text-gray-500">
            <div>
              {counts ? (
                <>
                  <strong className="font-semibold text-gray-900">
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
              <Badge variant="warning">{counts.missingParticularsCount} missing</Badge>
            )}
          </div>

          <div className="border-b border-gray-100 px-4 py-2.5">
            <TabList label="Inspector sections" className="w-full">
              {tabs.map((item) => (
                <Tab
                  key={item.id}
                  selected={tab === item.id}
                  className="flex-1 text-xs"
                  onClick={() => setTab(item.id)}
                >
                  {item.icon}
                  <span>{item.label}</span>
                  {item.count !== undefined && (
                    <span className="text-xs text-gray-500">{item.count}</span>
                  )}
                </Tab>
              ))}
            </TabList>
          </div>
        </>
      )}

      {resource.loading && !data ? (
        <StateView kind="loading" compact title="Loading inspector…" />
      ) : resource.error && !data ? (
        <StateView
          kind="error"
          compact
          title="Inspector unavailable"
          text={resource.error}
          action={
            <Button variant="secondary" size="sm" onClick={resource.reload}>
              <RefreshCw size={13} aria-hidden="true" />
              <span>Retry</span>
            </Button>
          }
        />
      ) : (
        <div className="flex flex-col gap-3 p-4">
          {tab === 'PARTICULARS' && !isArgument && (
            <>
              <p className="text-xs text-gray-500">
                Particulars bound to this draft. Select one to edit it in the Particulars panel.
              </p>
              <div className="flex flex-col gap-4">
                {['LOCKED_LEDGER', 'BODY', 'VERIFICATION'].map((group) => {
                  const items = (data?.particularsTab ?? []).filter(
                    (p) => p.sectionGroup === group,
                  );
                  if (items.length === 0) return null;
                  return (
                    <div key={group} className="flex flex-col gap-1.5">
                      <div className="text-xs font-semibold tracking-wider text-gray-500 uppercase">
                        {GROUP_LABELS[group]}
                      </div>
                      <div className="flex flex-col divide-y divide-gray-100 rounded-md border border-gray-200">
                        {items.map((particular) => (
                          <button
                            key={particular.key}
                            type="button"
                            className="list-row flex-col items-start text-left"
                            onClick={() => onParticularSelect?.(particular.key)}
                          >
                            <div className="flex w-full items-center justify-between gap-2">
                              <span className="text-xs font-semibold text-gray-900">
                                {particular.label}
                              </span>
                              {particular.isLockedInLedger && (
                                <Badge variant="accent" title="Locked by the lawyer">
                                  <Lock size={10} aria-hidden="true" /> Locked
                                </Badge>
                              )}
                            </div>
                            <span
                              className={cn(
                                'text-xs',
                                particular.value ? 'text-gray-600' : 'text-gray-400 italic',
                              )}
                            >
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
              <p className="text-xs text-gray-500">
                Authorities cited in this {isArgument ? 'argument sheet' : 'draft'}. Use the menu to
                read, copy, replace or remove them.
              </p>
              {cited.length === 0 ? (
                <StateView
                  kind="empty"
                  compact
                  title="No authorities cited yet"
                  text="Add one from the Relevant tab."
                />
              ) : (
                <div className="flex flex-col gap-3">
                  {cited.map((authority) => (
                    <Card key={authority.authorityId} className="flex flex-col gap-2.5 p-3.5">
                      <div className="flex items-start justify-between gap-2">
                        <div className="min-w-0">
                          <h4 className="text-sm font-semibold text-gray-900">
                            {authority.caseTitle}
                          </h4>
                          {authority.primaryCitation && (
                            <Badge variant="accent" className="mt-1">
                              {authority.primaryCitation}
                            </Badge>
                          )}
                        </div>
                        <DropdownMenu
                          wrapperClassName="relative shrink-0"
                          trigger={<MoreVertical size={15} aria-hidden="true" />}
                          triggerLabel={`Actions for ${authority.caseTitle}`}
                          triggerClassName="btn btn-ghost btn-sm btn-icon"
                          menuClassName="absolute top-[calc(100%+4px)] right-0 z-50 min-w-[210px] rounded-lg border border-gray-200 bg-white p-1.5 shadow-lg"
                          itemClassName="flex items-center gap-2 rounded-md px-2.5 py-2 text-xs font-medium text-gray-800 hover:bg-gray-100"
                          items={[
                            {
                              key: 'open',
                              label: (
                                <span className="flex items-center gap-2">
                                  <BookOpen size={13} aria-hidden="true" />
                                  <span>Open full judgment</span>
                                </span>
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
                                      <span className="flex items-center gap-2">
                                        <Copy size={13} aria-hidden="true" />
                                        <span>Copy citation</span>
                                      </span>
                                    ),
                                    onSelect: () =>
                                      void copy(authority.primaryCitation, 'Citation copied'),
                                  },
                                ]
                              : []),
                            {
                              key: 'equivalents',
                              label: (
                                <span className="flex items-center gap-2">
                                  <Layers size={13} aria-hidden="true" />
                                  <span>
                                    Show equivalent citations (
                                    {authority.equivalentCitations.length})
                                  </span>
                                </span>
                              ),
                              onSelect: () => setEquivalents(authority),
                            },
                            {
                              key: 'replace',
                              label: (
                                <span className="flex items-center gap-2">
                                  <RefreshCw size={13} aria-hidden="true" />
                                  <span>Replace…</span>
                                </span>
                              ),
                              onSelect: () => setReplaceTarget(authority.authorityId),
                            },
                            {
                              key: 'remove',
                              className: 'text-danger-600',
                              label: (
                                <span className="flex items-center gap-2">
                                  <Trash2 size={13} aria-hidden="true" />
                                  <span>Remove from {isArgument ? 'arguments' : 'draft'}</span>
                                </span>
                              ),
                              onSelect: () =>
                                void mutate(
                                  { action: 'REMOVE', targetAuthorityId: authority.authorityId },
                                  'Citation removed',
                                ),
                            },
                            {
                              key: 'save',
                              className: 'text-accent-600',
                              label: (
                                <span className="flex items-center gap-2">
                                  <Bookmark size={13} aria-hidden="true" />
                                  <span>Save to Matter</span>
                                </span>
                              ),
                              onSelect: () => void saveToMatter(authority.authorityId),
                            },
                          ]}
                        />
                      </div>

                      {authority.snippetInDraft && (
                        <div className="rounded-md bg-gray-50 p-2.5 text-xs leading-normal text-gray-600">
                          <span className="mb-0.5 block font-semibold text-gray-800">
                            In the {isArgument ? 'arguments' : 'draft'}
                            {authority.paragraphNumberInDraft
                              ? ` (Para ${authority.paragraphNumberInDraft})`
                              : ''}
                            :
                          </span>
                          <p>&ldquo;{authority.snippetInDraft}&rdquo;</p>
                        </div>
                      )}
                      {authority.summary && (
                        <p className="text-xs leading-normal text-gray-600">{authority.summary}</p>
                      )}
                    </Card>
                  ))}
                </div>
              )}
            </>
          )}

          {tab === 'STATUTES' && (
            <>
              <p className="text-xs text-gray-500">
                Statutory provisions pinned to this matter, with bare act text.
              </p>
              {provisions.length === 0 ? (
                <StateView kind="empty" compact title="No statutory provisions pinned yet" />
              ) : (
                <div className="flex flex-col gap-3">
                  {provisions.map((provision) => (
                    <Card key={provision.statutePinId} className="flex flex-col gap-2 p-3.5">
                      <div className="flex items-center gap-1.5 text-sm font-semibold text-gray-900">
                        <ShieldCheck size={14} className="text-accent-600" aria-hidden="true" />
                        <span>{provision.sectionHeader}</span>
                      </div>
                      <span className="text-xs font-medium text-gray-500">
                        {provision.parentActTitle}
                      </span>
                      <p className="line-clamp-3 text-xs leading-normal text-gray-600">
                        {provision.cleanBareActText}
                      </p>
                      <Button
                        variant="ghost"
                        size="sm"
                        className="self-start text-accent-600"
                        onClick={() => setStatute(provision)}
                      >
                        <span>View full provision</span>
                        <ArrowRight size={12} aria-hidden="true" />
                      </Button>
                    </Card>
                  ))}
                </div>
              )}
              {actsSummary.length > 0 && (
                <div className="rounded-md border border-gray-200 bg-gray-50 p-3 text-xs">
                  <span className="mb-1.5 block font-semibold text-gray-900">
                    Summary of Acts Used:
                  </span>
                  <div className="flex flex-col gap-1.5">
                    {actsSummary.map((act) => (
                      <div key={act.actTitle} className="text-gray-700">
                        <strong className="font-semibold text-gray-900">{act.actTitle}:</strong>{' '}
                        <span className="text-gray-500">{act.sectionsUsed.join(', ')}</span>
                      </div>
                    ))}
                  </div>
                </div>
              )}
            </>
          )}

          {tab === 'RELEVANT' && (
            <>
              <p className="text-xs text-gray-500">
                Verified precedents relevant to this matter. Use one to cite it in your{' '}
                {isArgument ? 'arguments' : 'draft'}.
              </p>
              {relevant.length === 0 ? (
                <StateView kind="empty" compact title="No relevant authorities found yet" />
              ) : (
                <div className="flex flex-col gap-3">
                  {relevant.map((authority) => (
                    <Card key={authority.authorityId} className="flex flex-col gap-2.5 p-3.5">
                      <div className="flex flex-wrap items-start justify-between gap-2">
                        <div className="min-w-0 flex-1">
                          <h4 className="text-sm font-semibold text-gray-900">
                            {authority.caseTitle}
                          </h4>
                          {authority.primaryCitation && (
                            <Badge variant="accent" className="mt-1">
                              {authority.primaryCitation}
                            </Badge>
                          )}
                        </div>
                        <Button
                          variant="primary"
                          size="sm"
                          disabled={busy}
                          onClick={() => void citeInTarget(authority.authorityId)}
                        >
                          <Plus size={13} aria-hidden="true" />
                          <span>Use in {isArgument ? 'arguments' : 'draft'}</span>
                        </Button>
                      </div>
                      {authority.summary && (
                        <p className="text-xs leading-normal text-gray-600">{authority.summary}</p>
                      )}
                      {authority.keyPropositions.length > 0 && (
                        <div className="flex flex-col gap-1 text-xs text-gray-600">
                          {authority.keyPropositions.map((proposition, index) => (
                            <span key={index}>• {proposition}</span>
                          ))}
                        </div>
                      )}
                    </Card>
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
    <Drawer open={statute !== null} onClose={onClose} labelledBy={titleId}>
      {statute && (
        <>
          <DrawerHeader
            title={statute.sectionHeader}
            titleId={titleId}
            subtitle={statute.parentActTitle}
            onClose={onClose}
          >
            <div className="mt-3">
              <Button
                variant="secondary"
                size="sm"
                onClick={() =>
                  void copy(statute.cleanBareActText, 'Copied the section text', 'statute')
                }
              >
                <Copy size={13} aria-hidden="true" />
                <span>{copiedKey === 'statute' ? 'Copied' : 'Copy Section Text'}</span>
              </Button>
            </div>
          </DrawerHeader>
          <DrawerBody>
            <pre className="rounded-md border border-gray-200 bg-gray-50 p-4 font-sans text-sm leading-relaxed whitespace-pre-wrap text-gray-800">
              {statute.cleanBareActText}
            </pre>
          </DrawerBody>
        </>
      )}
    </Drawer>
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
    <Dialog open={authority !== null} onClose={onClose} labelledBy={titleId} className="app-dialog">
      {authority && (
        <DialogCard>
          <DialogHeader title="Equivalent Citations" titleId={titleId} onClose={onClose} />
          <DialogBody>
            <p className="text-sm font-medium text-gray-700">{authority.caseTitle}</p>
            {authority.equivalentCitations.length === 0 ? (
              <p className="text-sm text-gray-500">No equivalent citations are recorded.</p>
            ) : (
              <ul className="flex list-none flex-col divide-y divide-gray-100 rounded-md border border-gray-200">
                {authority.equivalentCitations.map((citation) => (
                  <li key={citation} className="list-row">
                    <span className="text-sm font-medium text-gray-900">{citation}</span>
                    <Button
                      variant="ghost"
                      size="sm"
                      onClick={() => void copy(citation, 'Citation copied')}
                    >
                      <Copy size={13} aria-hidden="true" />
                      <span>Copy</span>
                    </Button>
                  </li>
                ))}
              </ul>
            )}
          </DialogBody>
        </DialogCard>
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
    <Dialog open={open} onClose={onClose} labelledBy={titleId} className="app-dialog">
      {open && (
        <DialogCard>
          <DialogHeader title="Replace Authority Citation" titleId={titleId} onClose={onClose} />
          <DialogBody>
            <p className="text-sm text-gray-500">Choose a verified precedent to cite instead:</p>
            {options.length === 0 ? (
              <p className="text-sm text-gray-500">
                No alternative authorities are available for this matter.
              </p>
            ) : (
              <div className="flex max-h-[320px] flex-col divide-y divide-gray-100 overflow-y-auto rounded-md border border-gray-200">
                {options.map((option) => (
                  <button
                    key={option.authorityId}
                    type="button"
                    className="list-row text-left"
                    onClick={() => onReplace(option.authorityId)}
                  >
                    <div className="min-w-0">
                      <strong className="block truncate text-sm font-semibold text-gray-900">
                        {option.caseTitle}
                      </strong>
                      <span className="text-xs text-gray-500">{option.primaryCitation}</span>
                    </div>
                    <ChevronRight size={14} className="shrink-0 text-gray-400" aria-hidden="true" />
                  </button>
                ))}
              </div>
            )}
          </DialogBody>
        </DialogCard>
      )}
    </Dialog>
  );
}
