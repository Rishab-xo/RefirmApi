'use client';

import {
  ArrowRight,
  BookOpen,
  FilePlus2,
  FileText,
  Layers,
  Loader2,
  Plus,
  RefreshCw,
  Search,
  Trash2,
} from 'lucide-react';
import { useCallback, useId, useMemo, useState } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogBody, DialogCard, DialogHeader } from '@/components/ui/Dialog';
import { Input, Select } from '@/components/ui/Field';
import { MatterDossierIcon } from '@/components/ui/RefirmIcons';
import { StateView } from '@/components/ui/StateView';
import { useToast } from '@/components/ui/Toast';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { getErrorMessage, useApiClient } from '@/lib/api';
import {
  createLocalBlankDraft,
  deleteLocalBlankDraft,
  getLocalBlankDraft,
  listLocalBlankDrafts,
  type LocalBlankDraft,
} from '@/lib/drafting/blankDrafts';
import {
  getDraft,
  getTemplate,
  initializeDraft,
  listDrafts,
  listTemplates,
} from '@/lib/drafting/api';
import {
  TEMPLATE_CATEGORY_LABELS,
  type TemplateCategory,
  type TemplateManifest,
  type WorkspaceDraft,
} from '@/lib/drafting/types';
import type { MatterContextInfo } from '@/features/draft-editor/types/persistence';
import { formatDateShort } from '@/lib/workspaces/view';
import { BlankDraftEditor } from './BlankDraftEditor';
import { DraftEditor } from './DraftEditor';

export interface DraftingMatterOption {
  workspaceId: string;
  title: string;
}

interface DraftingStudioProps {
  workspaceId: string | null;
  matterContext?: MatterContextInfo;
  matters: DraftingMatterOption[];
  onCreateMatter: () => void;
  /** Draft from the URL (`?draftId=`). */
  selectedDraftId: string | null;
  /** Blank draft from the URL (`?blankId=`). */
  selectedBlankId: string | null;
  onSelectDraft: (draftId: string, targetWorkspaceId?: string) => void;
  onSelectBlank: (blankId: string) => void;
  onBackToHub: () => void;
  /** Template suggested by the assistant (`?templateId=`); shown, never auto-created. */
  suggestedTemplateId: string | null;
}

function templateMeta(template: TemplateManifest): string {
  const category = TEMPLATE_CATEGORY_LABELS[template.category] ?? template.category;
  const domain = template.primaryDomain
    ? template.primaryDomain
        .toLowerCase()
        .replace(/_/g, ' ')
        .replace(/\b\w/g, (ch) => ch.toUpperCase())
    : null;
  return [category, domain].filter(Boolean).join(' · ');
}

export function DraftingStudio({
  workspaceId,
  matterContext,
  matters,
  onCreateMatter,
  selectedDraftId,
  selectedBlankId,
  onSelectDraft,
  onSelectBlank,
  onBackToHub,
  suggestedTemplateId,
}: DraftingStudioProps) {
  const client = useApiClient();
  const showToast = useToast();

  // Load Rishab's stored backend template catalog so the Hub card shows the live count.
  const templatesFetcher = useCallback(
    (signal: AbortSignal) => listTemplates(client, signal),
    [client],
  );
  const templatesResource = useAsyncResource(templatesFetcher);
  const templates = useMemo(() => templatesResource.data ?? [], [templatesResource.data]);
  const templateCount = templatesResource.data ? templates.length : null;

  const draftsFetcher = useCallback(
    (signal: AbortSignal) => listDrafts(client, workspaceId as string, signal),
    [client, workspaceId],
  );
  const draftsResource = useAsyncResource(workspaceId ? draftsFetcher : null);
  const drafts = useMemo(() => draftsResource.data ?? [], [draftsResource.data]);

  const suggestedFetcher = useCallback(
    (signal: AbortSignal) => getTemplate(client, suggestedTemplateId as string, signal),
    [client, suggestedTemplateId],
  );
  const suggested = useAsyncResource(suggestedTemplateId ? suggestedFetcher : null);

  const draftFetcher = useCallback(
    (signal: AbortSignal) =>
      getDraft(client, workspaceId as string, selectedDraftId as string, signal),
    [client, workspaceId, selectedDraftId],
  );
  const draftResource = useAsyncResource(workspaceId && selectedDraftId ? draftFetcher : null);

  // Edits return the new draft version; it replaces the fetched copy.
  const [localDraft, setLocalDraft] = useState<WorkspaceDraft | null>(null);
  const draft =
    localDraft && localDraft.draftId === selectedDraftId
      ? localDraft
      : (draftResource.data ?? null);

  const [blankDrafts, setBlankDrafts] = useState<LocalBlankDraft[]>(() => listLocalBlankDrafts());
  const activeBlankDraft = selectedBlankId ? getLocalBlankDraft(selectedBlankId) : null;

  const [hubQuery, setHubQuery] = useState('');
  const [catalogOpen, setCatalogOpen] = useState(false);
  const [creatingTemplateId, setCreatingTemplateId] = useState<string | null>(null);
  const [pendingTemplateForMatter, setPendingTemplateForMatter] = useState<string | null>(null);

  const createBlankDraft = () => {
    const created = createLocalBlankDraft(workspaceId);
    setBlankDrafts(listLocalBlankDrafts());
    onSelectBlank(created.id);
  };

  const removeBlankDraft = (id: string) => {
    deleteLocalBlankDraft(id);
    setBlankDrafts(listLocalBlankDrafts());
    showToast('Blank draft deleted');
  };

  const createFromTemplate = async (templateId: string, targetWorkspaceId = workspaceId) => {
    if (creatingTemplateId) return;
    if (!targetWorkspaceId) {
      setPendingTemplateForMatter(templateId);
      setCatalogOpen(true);
      return;
    }
    setCreatingTemplateId(templateId);
    try {
      const created = await initializeDraft(client, targetWorkspaceId, templateId);
      setLocalDraft(created);
      setCatalogOpen(false);
      setPendingTemplateForMatter(null);
      showToast(`Created ${created.title} (v${created.version})`);
      if (targetWorkspaceId === workspaceId) {
        draftsResource.reload();
      }
      onSelectDraft(created.draftId, targetWorkspaceId);
    } catch (error) {
      showToast(`Could not create the draft: ${getErrorMessage(error)}`);
    } finally {
      setCreatingTemplateId(null);
    }
  };

  const handleDraftChanged = (updated: WorkspaceDraft) => {
    setLocalDraft(updated);
    draftsResource.reload();
  };

  /** Opens another server draft created from the editor (e.g. a `.docx` import). */
  const handleOpenDraft = (opened: WorkspaceDraft) => {
    setLocalDraft(opened);
    draftsResource.reload();
    onSelectDraft(opened.draftId, opened.workspaceId);
  };

  // Rank backend templates by workspace draft usage first, then common court-ready templates.
  const mostUsedTemplates = useMemo(() => {
    if (templates.length === 0) return [];
    const usageCount = new Map<string, number>();
    for (const item of drafts) {
      if (!item.templateId) continue;
      usageCount.set(item.templateId, (usageCount.get(item.templateId) ?? 0) + 1);
    }
    const commonOrder = [
      'ni_act_sec138_dishonour_notice',
      'corporate_breach_of_contract_notice',
      'civil_money_recovery_plaint_cpc',
      'corporate_mutual_nda_agreement',
      'ni_act_sec138_complaint',
      'const_art226_writ_petition_mandamus',
    ];
    const q = hubQuery.trim().toLowerCase();
    return [...templates]
      .filter(
        (t) =>
          !q ||
          `${t.title} ${t.primaryDomain ?? ''} ${TEMPLATE_CATEGORY_LABELS[t.category] ?? ''}`
            .toLowerCase()
            .includes(q),
      )
      .sort((a, b) => {
        const diff = (usageCount.get(b.templateId) ?? 0) - (usageCount.get(a.templateId) ?? 0);
        if (diff !== 0) return diff;
        const aIdx = commonOrder.indexOf(a.templateId);
        const bIdx = commonOrder.indexOf(b.templateId);
        if (aIdx !== -1 || bIdx !== -1) {
          if (aIdx === -1) return 1;
          if (bIdx === -1) return -1;
          return aIdx - bIdx;
        }
        return 0;
      })
      .slice(0, 6);
  }, [templates, drafts, hubQuery]);

  const filteredDrafts = useMemo(() => {
    const q = hubQuery.trim().toLowerCase();
    if (!q) return drafts;
    return drafts.filter((item) => item.title.toLowerCase().includes(q));
  }, [drafts, hubQuery]);

  const filteredBlankDrafts = useMemo(() => {
    const q = hubQuery.trim().toLowerCase();
    if (!q) return blankDrafts;
    return blankDrafts.filter((item) => (item.title || 'Untitled Draft').toLowerCase().includes(q));
  }, [blankDrafts, hubQuery]);

  // ─── 1. Active Blank A4 Draft View ──────────────────────────────────────
  if (selectedBlankId) {
    if (!activeBlankDraft) {
      return (
        <div className="min-h-0 flex-1 overflow-y-auto px-4 py-10 sm:px-6">
          <StateView
            kind="empty"
            icon={<FileText size={24} aria-hidden="true" />}
            title="Blank draft not found"
            text="This local blank draft may have been cleared from browser storage."
            action={
              <Button variant="primary" size="md" onClick={onBackToHub}>
                Back to Drafts
              </Button>
            }
          />
        </div>
      );
    }
    return (
      <BlankDraftEditor
        key={activeBlankDraft.id}
        initialDraft={activeBlankDraft}
        matterContext={matterContext}
        onDraftSaved={() => setBlankDrafts(listLocalBlankDrafts())}
        onBackToHub={onBackToHub}
      />
    );
  }

  // ─── 2. Active Backend Template Draft View ──────────────────────────────
  if (selectedDraftId && workspaceId) {
    if (draft) {
      return (
        <DraftEditor
          key={draft.draftId}
          workspaceId={workspaceId}
          draft={draft}
          matterContext={matterContext}
          onDraftChanged={handleDraftChanged}
          onOpenDraft={handleOpenDraft}
          onBackToHub={onBackToHub}
        />
      );
    }
    if (draftResource.error) {
      return (
        <div className="min-h-0 flex-1 overflow-y-auto px-4 py-10 sm:px-6">
          <StateView
            kind="error"
            title="Could not load draft"
            text={draftResource.error}
            action={
              <div className="flex items-center gap-2">
                <Button variant="secondary" size="sm" onClick={onBackToHub}>
                  Back to Drafts
                </Button>
                <Button variant="primary" size="sm" onClick={draftResource.reload}>
                  <RefreshCw size={14} aria-hidden="true" />
                  <span>Retry</span>
                </Button>
              </div>
            }
          />
        </div>
      );
    }
    return (
      <div className="min-h-0 flex-1 overflow-y-auto px-4 py-10 sm:px-6">
        <StateView kind="loading" title="Loading draft…" />
      </div>
    );
  }

  // ─── 3. Draft Hub (Blank Draft · Draft from a Template · Recent Drafts) ──
  const suggestedTemplate = suggested.data ?? null;
  const templateSubtitle =
    templateCount !== null && templateCount > 0
      ? `${templateCount} court-ready templates`
      : 'Start from a court-ready template';

  return (
    <div className="min-h-0 flex-1 overflow-y-auto px-4 py-6 pb-12 sm:px-6 lg:px-8 xl:px-10">
      <div className="flex w-full flex-col gap-7">
        {suggestedTemplate && (
          <div
            className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-[#F2D3C2] bg-[#FFF5EF] px-4 py-3 text-sm text-[#111110]"
            role="status"
          >
            <div>
              <strong>Suggested template:</strong> {suggestedTemplate.title}
              <span className="text-[#3A3A3A]/70"> · {templateMeta(suggestedTemplate)}</span>
            </div>
            <Button
              variant="primary"
              size="sm"
              disabled={creatingTemplateId !== null}
              onClick={() => void createFromTemplate(suggestedTemplate.templateId)}
            >
              {creatingTemplateId === suggestedTemplate.templateId ? (
                <Loader2 size={14} className="spin" aria-hidden="true" />
              ) : (
                <Plus size={14} aria-hidden="true" />
              )}
              <span>Create draft</span>
            </Button>
          </div>
        )}

        {/* Header + Search Rail using full available width */}
        <header className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h1 className="font-display text-2xl font-semibold tracking-[-0.02em] text-[#111110] sm:text-[28px]">
              Draft
            </h1>
            <p className="mt-0.5 text-xs text-[#3A3A3A]/70 sm:text-sm">
              Start on an empty A4 page or generate from Refirm&apos;s court-ready templates.
            </p>
          </div>

          <div className="relative w-full sm:w-[270px] lg:w-[320px]">
            <Search
              size={15}
              className="pointer-events-none absolute top-1/2 left-3.5 -translate-y-1/2 text-[#3A3A3A]/45"
              aria-hidden="true"
            />
            <input
              type="search"
              aria-label="Search drafts and templates"
              placeholder="Search your drafts…"
              maxLength={100}
              value={hubQuery}
              onChange={(event) => setHubQuery(event.target.value)}
              className="h-10 w-full rounded-full border border-[#E7E7E4] bg-white/80 pr-4 pl-9 text-sm text-[#111110] placeholder:text-[#3A3A3A]/45 backdrop-blur-md transition-colors outline-none focus:border-[#963417]/40 focus:bg-white"
            />
          </div>
        </header>

        {/* Two Compact Primary Creation Actions */}
        <section
          aria-label="Create a draft"
          className="grid w-full max-w-[780px] grid-cols-1 gap-3.5 sm:grid-cols-2"
        >
          <button
            type="button"
            onClick={createBlankDraft}
            className="group flex items-center justify-between gap-4 rounded-2xl border border-[#E7E7E4]/90 bg-white/85 px-5 py-4 text-left shadow-[0_6px_20px_rgba(150,52,23,0.05)] backdrop-blur-md transition-all duration-200 hover:-translate-y-0.5 hover:border-[#963417]/35 hover:bg-white hover:shadow-[0_12px_26px_rgba(150,52,23,0.09)]"
          >
            <div className="flex min-w-0 items-center gap-3.5">
              <span className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-[#FAF6F2] text-[#111110] ring-1 ring-[#E7E7E4] transition-colors group-hover:bg-[#FDE6D8]/70 group-hover:text-[#963417]">
                <FilePlus2 size={20} aria-hidden="true" />
              </span>
              <div className="min-w-0">
                <h2 className="text-[15px] font-semibold text-[#111110]">Blank draft</h2>
                <p className="mt-0.5 text-xs text-[#3A3A3A]/70">An empty A4 page</p>
              </div>
            </div>
            <ArrowRight
              size={17}
              className="shrink-0 text-[#3A3A3A]/40 transition-transform duration-200 group-hover:translate-x-1 group-hover:text-[#963417]"
              aria-hidden="true"
            />
          </button>

          <button
            type="button"
            onClick={() => {
              setPendingTemplateForMatter(null);
              setCatalogOpen(true);
            }}
            className="group flex items-center justify-between gap-4 rounded-2xl border border-[#F2D3C2]/80 bg-[#FFF5EF]/80 px-5 py-4 text-left shadow-[0_6px_20px_rgba(150,52,23,0.06)] backdrop-blur-md transition-all duration-200 hover:-translate-y-0.5 hover:border-[#963417]/40 hover:bg-[#FFF5EF] hover:shadow-[0_12px_26px_rgba(150,52,23,0.11)]"
          >
            <div className="flex min-w-0 items-center gap-3.5">
              <span className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-white/90 text-[#963417] ring-1 ring-[#F2D3C2]">
                <BookOpen size={20} aria-hidden="true" />
              </span>
              <div className="min-w-0">
                <h2 className="text-[15px] font-semibold text-[#111110]">Draft from a template</h2>
                <p className="mt-0.5 text-xs text-[#3A3A3A]/75">{templateSubtitle}</p>
              </div>
            </div>
            <ArrowRight
              size={17}
              className="shrink-0 text-[#963417]/70 transition-transform duration-200 group-hover:translate-x-1 group-hover:text-[#963417]"
              aria-hidden="true"
            />
          </button>
        </section>

        {/* Recent Drafts Section — Full Width Grid Shelf */}
        <section aria-labelledby="recent-drafts-heading" className="flex flex-col gap-3">
          <div className="flex items-center justify-between gap-3">
            <h2 id="recent-drafts-heading" className="text-[15px] font-semibold text-[#111110]">
              Recent drafts
            </h2>
            <span className="text-xs font-medium text-[#3A3A3A]/60">
              {filteredDrafts.length + filteredBlankDrafts.length} saved
            </span>
          </div>

          {draftsResource.loading && drafts.length === 0 ? (
            <StateView kind="loading" compact title="Loading recent drafts…" />
          ) : draftsResource.error && blankDrafts.length === 0 ? (
            <StateView
              kind="error"
              compact
              title="Could not load workspace drafts"
              text={draftsResource.error}
              action={
                <Button variant="secondary" size="sm" onClick={draftsResource.reload}>
                  Retry
                </Button>
              }
            />
          ) : filteredDrafts.length === 0 && filteredBlankDrafts.length === 0 ? (
            <div className="rounded-2xl border border-white/85 bg-white/70 px-5 py-6 text-center text-sm text-[#3A3A3A]/75 shadow-[0_4px_16px_rgba(150,52,23,0.04)] backdrop-blur-md">
              {hubQuery.trim()
                ? `No drafts matching "${hubQuery.trim()}".`
                : 'No drafts yet. Open a Blank draft or choose a court-ready template above.'}
            </div>
          ) : (
            <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
              {filteredDrafts.map((item) => (
                <button
                  key={item.draftId}
                  type="button"
                  onClick={() => onSelectDraft(item.draftId)}
                  className="group flex min-h-[154px] flex-col justify-between rounded-2xl border border-white/85 bg-white/75 p-4 text-left shadow-[0_4px_16px_rgba(150,52,23,0.04)] backdrop-blur-md transition-all hover:-translate-y-0.5 hover:border-[#963417]/30 hover:bg-white/95 hover:shadow-[0_10px_24px_rgba(150,52,23,0.08)]"
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="inline-flex h-7 w-7 items-center justify-center rounded-lg bg-[#FDE6D8]/75 text-[#963417]">
                      <Layers size={14} aria-hidden="true" />
                    </span>
                    <span className="rounded-full bg-[#FAF6F2] px-2 py-0.5 text-[11.5px] font-medium text-[#963417]">
                      v{item.version}
                    </span>
                  </div>

                  <p className="line-clamp-2 text-sm leading-snug font-semibold text-[#111110]">
                    {item.title}
                  </p>

                  <div className="flex items-center justify-between border-t border-[#E7E7E4]/70 pt-2 text-xs text-[#3A3A3A]/60">
                    <span>{item.wordCount.toLocaleString('en-IN')}w</span>
                    <span>{item.updatedAt ? formatDateShort(item.updatedAt) : 'Template'}</span>
                  </div>
                </button>
              ))}

              {filteredBlankDrafts.map((item) => (
                <div
                  key={item.id}
                  className="group relative flex min-h-[154px] flex-col justify-between rounded-2xl border border-white/85 bg-white/75 p-4 shadow-[0_4px_16px_rgba(150,52,23,0.04)] backdrop-blur-md transition-all hover:-translate-y-0.5 hover:border-[#963417]/30 hover:bg-white/95 hover:shadow-[0_10px_24px_rgba(150,52,23,0.08)]"
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="inline-flex h-7 w-7 items-center justify-center rounded-lg bg-[#FAF6F2] text-[#111110] ring-1 ring-[#E7E7E4]">
                      <FileText size={14} aria-hidden="true" />
                    </span>
                    <button
                      type="button"
                      onClick={() => removeBlankDraft(item.id)}
                      aria-label={`Delete ${item.title || 'Untitled Draft'}`}
                      title="Delete blank draft"
                      className="relative z-10 inline-flex h-6 w-6 items-center justify-center rounded-md text-[#3A3A3A]/40 transition-colors hover:bg-red-50 hover:text-red-600"
                    >
                      <Trash2 size={13} aria-hidden="true" />
                    </button>
                  </div>

                  <button
                    type="button"
                    onClick={() => onSelectBlank(item.id)}
                    className="text-left after:absolute after:inset-0 after:z-0"
                  >
                    <p className="line-clamp-2 text-sm leading-snug font-semibold text-[#111110]">
                      {item.title || 'Untitled Draft'}
                    </p>
                  </button>

                  <div className="flex items-center justify-between border-t border-[#E7E7E4]/70 pt-2 text-xs text-[#3A3A3A]/60">
                    <span>Blank A4</span>
                    <span>{formatDateShort(item.updatedAt)}</span>
                  </div>
                </div>
              ))}
            </div>
          )}
        </section>

        {/* Most Used Templates Section — Full Width Minimal Grid */}
        <section aria-labelledby="most-used-templates-heading" className="flex flex-col gap-3">
          <div className="flex items-center justify-between gap-3">
            <h2
              id="most-used-templates-heading"
              className="text-[15px] font-semibold text-[#111110]"
            >
              Most used templates
            </h2>
            <button
              type="button"
              onClick={() => {
                setPendingTemplateForMatter(null);
                setCatalogOpen(true);
              }}
              className="inline-flex items-center gap-1 text-xs font-medium text-[#963417] transition-colors hover:text-[#6B2D17]"
            >
              <span>{templateCount ? `All ${templateCount} templates` : 'Browse all'}</span>
              <ArrowRight size={13} aria-hidden="true" />
            </button>
          </div>

          {templatesResource.loading && mostUsedTemplates.length === 0 ? (
            <StateView kind="loading" compact title="Loading popular templates…" />
          ) : templatesResource.error && mostUsedTemplates.length === 0 ? (
            <StateView
              kind="error"
              compact
              title="Could not load templates"
              text={templatesResource.error}
              action={
                <Button variant="secondary" size="sm" onClick={templatesResource.reload}>
                  Retry
                </Button>
              }
            />
          ) : mostUsedTemplates.length === 0 ? (
            <div className="rounded-2xl border border-white/85 bg-white/70 px-5 py-6 text-center text-sm text-[#3A3A3A]/75 shadow-[0_4px_16px_rgba(150,52,23,0.04)] backdrop-blur-md">
              {hubQuery.trim()
                ? `No templates matching "${hubQuery.trim()}".`
                : 'No templates available yet.'}
            </div>
          ) : (
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
              {mostUsedTemplates.map((template) => {
                const isCreating = creatingTemplateId === template.templateId;
                return (
                  <button
                    key={template.templateId}
                    type="button"
                    disabled={creatingTemplateId !== null}
                    onClick={() => void createFromTemplate(template.templateId)}
                    title={template.whenToUse ?? template.title}
                    className="group flex items-center justify-between gap-3 rounded-2xl border border-white/85 bg-white/80 px-4 py-3.5 text-left shadow-[0_4px_14px_rgba(150,52,23,0.04)] backdrop-blur-md transition-all hover:-translate-y-0.5 hover:border-[#963417]/30 hover:bg-white hover:shadow-[0_10px_22px_rgba(150,52,23,0.08)] disabled:opacity-50"
                  >
                    <div className="min-w-0 flex-1">
                      <p className="line-clamp-1 text-[14px] font-medium text-[#111110]">
                        {template.title}
                      </p>
                      <p className="mt-0.5 truncate text-xs text-[#3A3A3A]/60">
                        {templateMeta(template)}
                      </p>
                    </div>
                    {isCreating ? (
                      <Loader2
                        size={15}
                        className="spin shrink-0 text-[#963417]"
                        aria-hidden="true"
                      />
                    ) : (
                      <ArrowRight
                        size={15}
                        className="shrink-0 text-[#3A3A3A]/35 transition-transform group-hover:translate-x-0.5 group-hover:text-[#963417]"
                        aria-hidden="true"
                      />
                    )}
                  </button>
                );
              })}
            </div>
          )}
        </section>
      </div>

      <TemplateCatalogDialog
        open={catalogOpen}
        templates={templatesResource.data ?? null}
        loading={templatesResource.loading}
        error={templatesResource.error}
        reload={templatesResource.reload}
        creatingTemplateId={creatingTemplateId}
        pendingTemplateId={pendingTemplateForMatter}
        matters={matters}
        hasActiveWorkspace={Boolean(workspaceId)}
        onClose={() => {
          setCatalogOpen(false);
          setPendingTemplateForMatter(null);
        }}
        onChoose={(templateId) => void createFromTemplate(templateId)}
        onChooseMatterForTemplate={(targetWorkspaceId) => {
          if (pendingTemplateForMatter) {
            void createFromTemplate(pendingTemplateForMatter, targetWorkspaceId);
          }
        }}
        onCreateMatter={() => {
          setCatalogOpen(false);
          onCreateMatter();
        }}
      />
    </div>
  );
}

function TemplateCatalogDialog({
  open,
  templates,
  loading,
  error,
  reload,
  creatingTemplateId,
  pendingTemplateId,
  matters,
  hasActiveWorkspace,
  onClose,
  onChoose,
  onChooseMatterForTemplate,
  onCreateMatter,
}: {
  open: boolean;
  templates: TemplateManifest[] | null;
  loading: boolean;
  error: string | null;
  reload: () => void;
  creatingTemplateId: string | null;
  pendingTemplateId: string | null;
  matters: DraftingMatterOption[];
  hasActiveWorkspace: boolean;
  onClose: () => void;
  onChoose: (templateId: string) => void;
  onChooseMatterForTemplate: (workspaceId: string) => void;
  onCreateMatter: () => void;
}) {
  const titleId = useId();
  return (
    <Dialog
      open={open}
      onClose={onClose}
      labelledBy={titleId}
      className="app-dialog w-[min(680px,calc(100vw-32px))]"
    >
      {open && (
        <TemplateCatalog
          titleId={titleId}
          templates={templates}
          loading={loading}
          error={error}
          reload={reload}
          creatingTemplateId={creatingTemplateId}
          pendingTemplateId={pendingTemplateId}
          matters={matters}
          hasActiveWorkspace={hasActiveWorkspace}
          onClose={onClose}
          onChoose={onChoose}
          onChooseMatterForTemplate={onChooseMatterForTemplate}
          onCreateMatter={onCreateMatter}
        />
      )}
    </Dialog>
  );
}

function TemplateCatalog({
  titleId,
  templates: data,
  loading,
  error,
  reload,
  creatingTemplateId,
  pendingTemplateId,
  matters,
  hasActiveWorkspace,
  onClose,
  onChoose,
  onChooseMatterForTemplate,
  onCreateMatter,
}: {
  titleId: string;
  templates: TemplateManifest[] | null;
  loading: boolean;
  error: string | null;
  reload: () => void;
  creatingTemplateId: string | null;
  pendingTemplateId: string | null;
  matters: DraftingMatterOption[];
  hasActiveWorkspace: boolean;
  onClose: () => void;
  onChoose: (templateId: string) => void;
  onChooseMatterForTemplate: (workspaceId: string) => void;
  onCreateMatter: () => void;
}) {
  const [category, setCategory] = useState<TemplateCategory | 'ALL'>('ALL');
  const [query, setQuery] = useState('');

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return (data ?? []).filter(
      (t) =>
        (category === 'ALL' || t.category === category) &&
        (!q || `${t.title} ${t.whenToUse ?? ''}`.toLowerCase().includes(q)),
    );
  }, [data, category, query]);

  const pendingTemplate = useMemo(
    () => (pendingTemplateId ? (data ?? []).find((t) => t.templateId === pendingTemplateId) : null),
    [data, pendingTemplateId],
  );

  return (
    <DialogCard className="flex max-h-[85dvh] flex-col overflow-hidden bg-[#FCF8F5]/95 backdrop-blur-2xl">
      <DialogHeader
        title={
          <span className="flex items-center gap-2.5">
            <BookOpen size={19} className="text-[#963417]" aria-hidden="true" />
            <span>
              {pendingTemplate ? `Select a matter for “${pendingTemplate.title}”` : 'Templates'}
            </span>
            {!pendingTemplate && data && (
              <span className="rounded-full bg-white/90 px-2 py-0.5 text-xs font-medium text-[#3A3A3A]/70 ring-1 ring-[#E7E7E4]">
                {filtered.length}
              </span>
            )}
          </span>
        }
        titleId={titleId}
        onClose={onClose}
      />

      <DialogBody className="flex min-h-0 flex-1 flex-col gap-3 overflow-hidden">
        {!hasActiveWorkspace && pendingTemplate ? (
          <div className="min-h-0 flex-1 space-y-4 overflow-y-auto py-1 pr-1">
            <p className="text-sm text-[#3A3A3A]/80">
              Pick a matter so Refirm can fill this draft from your case details:
            </p>
            {matters.length === 0 ? (
              <StateView
                kind="empty"
                compact
                icon={<MatterDossierIcon size={20} aria-hidden="true" />}
                title="No matters yet"
                text="Create a matter first so Refirm can fill your template."
                action={
                  <Button variant="primary" size="md" onClick={onCreateMatter}>
                    Create new matter
                  </Button>
                }
              />
            ) : (
              <div className="flex flex-col gap-2">
                {matters.map((matter) => (
                  <button
                    key={matter.workspaceId}
                    type="button"
                    disabled={creatingTemplateId !== null}
                    onClick={() => onChooseMatterForTemplate(matter.workspaceId)}
                    className="flex cursor-pointer items-center justify-between gap-3 rounded-xl border border-[#E7E7E4] bg-white px-4 py-3 text-left transition-colors hover:border-[#963417]/35 hover:bg-[#FAF9F6] disabled:opacity-50"
                  >
                    <span className="flex min-w-0 items-center gap-2.5 text-sm font-medium text-[#111110]">
                      <MatterDossierIcon
                        size={15}
                        className="shrink-0 text-[#963417]"
                        aria-hidden="true"
                      />
                      <span className="truncate">{matter.title}</span>
                    </span>
                    {creatingTemplateId ? (
                      <Loader2
                        size={15}
                        className="spin shrink-0 text-[#963417]"
                        aria-hidden="true"
                      />
                    ) : (
                      <ArrowRight
                        size={15}
                        className="shrink-0 text-[#3A3A3A]/40"
                        aria-hidden="true"
                      />
                    )}
                  </button>
                ))}
                <div className="pt-2">
                  <Button variant="secondary" size="sm" onClick={onCreateMatter}>
                    <Plus size={14} aria-hidden="true" />
                    <span>Create new matter</span>
                  </Button>
                </div>
              </div>
            )}
          </div>
        ) : (
          <>
            <div className="grid shrink-0 grid-cols-1 gap-2.5 sm:grid-cols-[1fr_190px]">
              <Input
                type="search"
                placeholder="Search templates…"
                aria-label="Search templates"
                maxLength={100}
                value={query}
                onChange={(event) => setQuery(event.target.value)}
              />
              <Select
                aria-label="Filter by category"
                value={category}
                onChange={(event) => setCategory(event.target.value as TemplateCategory | 'ALL')}
              >
                <option value="ALL">All categories</option>
                {(Object.keys(TEMPLATE_CATEGORY_LABELS) as TemplateCategory[]).map((value) => (
                  <option key={value} value={value}>
                    {TEMPLATE_CATEGORY_LABELS[value]}
                  </option>
                ))}
              </Select>
            </div>

            <div className="min-h-0 flex-1 overflow-y-auto pr-1">
              {loading ? (
                <StateView kind="loading" compact title="Loading templates…" />
              ) : error ? (
                <StateView
                  kind="error"
                  compact
                  title="Could not load templates"
                  text={error}
                  action={
                    <Button variant="secondary" size="sm" onClick={reload}>
                      Retry
                    </Button>
                  }
                />
              ) : filtered.length === 0 ? (
                <StateView
                  kind="empty"
                  compact
                  title="No matching templates"
                  text="Try a different keyword or category."
                />
              ) : (
                <div className="divide-y divide-[#E7E7E4]/75 overflow-hidden rounded-2xl border border-[#E7E7E4]/90 bg-white/90">
                  {filtered.map((template) => {
                    const isCreating = creatingTemplateId === template.templateId;
                    return (
                      <button
                        key={template.templateId}
                        type="button"
                        disabled={creatingTemplateId !== null}
                        onClick={() => onChoose(template.templateId)}
                        title={template.whenToUse ?? template.title}
                        className="group flex w-full cursor-pointer items-center justify-between gap-4 px-4 py-3 text-left transition-colors hover:bg-[#FAF6F2] disabled:opacity-50"
                      >
                        <div className="min-w-0 flex-1">
                          <div className="truncate text-[14px] font-medium text-[#111110]">
                            {template.title}
                          </div>
                          <div className="mt-0.5 truncate text-xs text-[#3A3A3A]/60">
                            {templateMeta(template)}
                          </div>
                        </div>
                        <span className="inline-flex shrink-0 items-center gap-1.5 text-xs font-medium text-[#3A3A3A]/60 transition-colors group-hover:text-[#963417]">
                          <span>{isCreating ? 'Creating…' : 'Use'}</span>
                          {isCreating ? (
                            <Loader2 size={13} className="spin" aria-hidden="true" />
                          ) : (
                            <ArrowRight
                              size={13}
                              className="transition-transform group-hover:translate-x-0.5"
                              aria-hidden="true"
                            />
                          )}
                        </span>
                      </button>
                    );
                  })}
                </div>
              )}
            </div>
          </>
        )}
      </DialogBody>
    </DialogCard>
  );
}
