'use client';

import { ArrowRight, BookOpen, FileText, Layers, Loader2, Plus, RefreshCw } from 'lucide-react';
import { useCallback, useId, useMemo, useState } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { Dialog, DialogBody, DialogCard, DialogHeader } from '@/components/ui/Dialog';
import { Input, Select } from '@/components/ui/Field';
import { StateView } from '@/components/ui/StateView';
import { useToast } from '@/components/ui/Toast';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { cn } from '@/lib/cn';
import {
  getDraft,
  getTemplate,
  getTemplateRecommendations,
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
import { DraftEditor } from './DraftEditor';

interface DraftingStudioProps {
  workspaceId: string;
  /** Draft from the URL (`?draftId=`); falls back to the most recent draft. */
  selectedDraftId: string | null;
  onSelectDraft: (draftId: string) => void;
  /** Template suggested by the assistant (`?templateId=`); shown, never auto-created. */
  suggestedTemplateId: string | null;
}

function templateMeta(template: TemplateManifest): string {
  const category = TEMPLATE_CATEGORY_LABELS[template.category] ?? template.category;
  return [template.primaryDomain?.replace(/_/g, ' '), category].filter(Boolean).join(' · ');
}

export function DraftingStudio({
  workspaceId,
  selectedDraftId,
  onSelectDraft,
  suggestedTemplateId,
}: DraftingStudioProps) {
  const client = useApiClient();
  const showToast = useToast();

  const draftsFetcher = useCallback(
    (signal: AbortSignal) => listDrafts(client, workspaceId, signal),
    [client, workspaceId],
  );
  const draftsResource = useAsyncResource(draftsFetcher);
  const drafts = useMemo(() => draftsResource.data ?? [], [draftsResource.data]);

  const recsFetcher = useCallback(
    (signal: AbortSignal) => getTemplateRecommendations(client, workspaceId, signal),
    [client, workspaceId],
  );
  const recommendations = useAsyncResource(recsFetcher);

  const suggestedFetcher = useCallback(
    (signal: AbortSignal) => getTemplate(client, suggestedTemplateId as string, signal),
    [client, suggestedTemplateId],
  );
  const suggested = useAsyncResource(suggestedTemplateId ? suggestedFetcher : null);

  const activeDraftId = selectedDraftId ?? drafts[0]?.draftId ?? null;

  const draftFetcher = useCallback(
    (signal: AbortSignal) => getDraft(client, workspaceId, activeDraftId as string, signal),
    [client, workspaceId, activeDraftId],
  );
  const draftResource = useAsyncResource(activeDraftId ? draftFetcher : null);

  // Edits return the new draft version; it replaces the fetched copy.
  const [localDraft, setLocalDraft] = useState<WorkspaceDraft | null>(null);
  const draft =
    localDraft && localDraft.draftId === activeDraftId ? localDraft : (draftResource.data ?? null);

  const [catalogOpen, setCatalogOpen] = useState(false);
  const [creatingTemplateId, setCreatingTemplateId] = useState<string | null>(null);

  const createFromTemplate = async (templateId: string) => {
    if (creatingTemplateId) return;
    setCreatingTemplateId(templateId);
    try {
      const created = await initializeDraft(client, workspaceId, templateId);
      setLocalDraft(created);
      setCatalogOpen(false);
      showToast(`Created ${created.title} (v${created.version})`);
      draftsResource.reload();
      onSelectDraft(created.draftId);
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

  if (draftsResource.loading && drafts.length === 0) {
    return <StateView kind="loading" title="Loading the drafting studio…" />;
  }

  const suggestedTemplate = suggested.data ?? null;

  return (
    <div className="flex h-full flex-col overflow-hidden bg-transparent">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[#E7E7E4]/65 bg-white/55 px-4 py-2.5 backdrop-blur-md sm:px-6">
        <div className="flex min-w-0 flex-1 flex-wrap items-center gap-2">
          <span className="inline-flex items-center gap-1.5 text-xs font-semibold tracking-wider text-[#3A3A3A]/70 uppercase">
            <Layers size={14} className="text-[#963417]" aria-hidden="true" />
            <span>Workspace Drafts ({drafts.length}):</span>
          </span>
          {draftsResource.error ? (
            <span className="flex items-center gap-2 text-sm text-[#963417]" role="alert">
              <span>{draftsResource.error}</span>
              <Button variant="secondary" size="sm" onClick={draftsResource.reload}>
                Retry
              </Button>
            </span>
          ) : drafts.length === 0 ? (
            <span className="text-sm text-[#3A3A3A]/75">
              No drafts yet. Choose a template to create v1.
            </span>
          ) : (
            drafts.map((item) => {
              const isSelected = activeDraftId === item.draftId;
              return (
                <button
                  key={item.draftId}
                  type="button"
                  className={cn(
                    'inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-medium transition-colors',
                    isSelected
                      ? 'border-[#111110] bg-[#111110] text-white'
                      : 'border-[#E7E7E4] bg-white text-[#3A3A3A] hover:border-[#D4D3CE] hover:bg-[#FAF9F6]',
                  )}
                  aria-current={isSelected ? 'true' : undefined}
                  onClick={() => onSelectDraft(item.draftId)}
                >
                  <FileText size={12} aria-hidden="true" />
                  <span className="max-w-[180px] truncate">{item.title}</span>
                  <span className={cn('text-xs', isSelected ? 'text-gray-300' : 'text-gray-400')}>
                    v{item.version}
                  </span>
                </button>
              );
            })
          )}
        </div>
        <Button variant="secondary" size="sm" onClick={() => setCatalogOpen(true)}>
          <Plus size={14} aria-hidden="true" />
          <span>Browse Templates</span>
        </Button>
      </div>

      {suggestedTemplate && (
        <div
          className="flex flex-wrap items-center justify-between gap-3 border-b border-accent-100 bg-accent-50 px-4 py-2.5 text-sm text-gray-900 sm:px-6"
          role="status"
        >
          <div>
            <strong>Suggested template:</strong> {suggestedTemplate.title}
            <span className="text-gray-500"> · {templateMeta(suggestedTemplate)}</span>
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

      {activeDraftId ? (
        draft ? (
          <DraftEditor
            key={draft.draftId}
            workspaceId={workspaceId}
            draft={draft}
            onDraftChanged={handleDraftChanged}
          />
        ) : draftResource.error ? (
          <StateView
            kind="error"
            title="Could not load draft"
            text={draftResource.error}
            action={
              <Button variant="secondary" size="sm" onClick={draftResource.reload}>
                <RefreshCw size={14} aria-hidden="true" />
                <span>Retry</span>
              </Button>
            }
          />
        ) : (
          <StateView kind="loading" title="Loading draft…" />
        )
      ) : (
        <div className="flex-1 overflow-y-auto px-4 py-10 sm:px-6">
          <div className="mx-auto max-w-[960px]">
            <div className="mb-8 text-center">
              <h2 className="text-2xl font-bold tracking-tight text-gray-900">
                Start from a Refirm template
              </h2>
              <p className="mx-auto mt-2 max-w-[56ch] text-base text-gray-500">
                Verified statutory structures — fill the particulars, then let AI draft the
                narrative.
              </p>
            </div>
            {recommendations.loading ? (
              <StateView kind="loading" compact title="Loading recommended templates…" />
            ) : (recommendations.data ?? []).length === 0 ? (
              <StateView
                kind="empty"
                icon={<BookOpen size={24} aria-hidden="true" />}
                title="No recommendations yet"
                text="Browse the full template catalog to start a new legal draft."
                action={
                  <Button variant="primary" size="md" onClick={() => setCatalogOpen(true)}>
                    Browse all templates
                  </Button>
                }
              />
            ) : (
              <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                {(recommendations.data ?? []).slice(0, 4).map(({ template }) => (
                  <button
                    key={template.templateId}
                    type="button"
                    className="card card-interactive flex flex-col justify-between gap-4 text-left disabled:opacity-50"
                    disabled={creatingTemplateId !== null}
                    onClick={() => void createFromTemplate(template.templateId)}
                  >
                    <div>
                      <Badge variant="accent" className="mb-2">
                        {templateMeta(template)}
                      </Badge>
                      <h3 className="text-lg font-semibold text-gray-900">{template.title}</h3>
                    </div>
                    <div className="flex w-full items-center justify-between text-sm text-gray-500">
                      <span>{template.particulars.length} particulars</span>
                      {creatingTemplateId === template.templateId ? (
                        <Loader2 size={15} className="spin text-accent-600" aria-hidden="true" />
                      ) : (
                        <ArrowRight size={15} className="text-gray-400" aria-hidden="true" />
                      )}
                    </div>
                  </button>
                ))}
              </div>
            )}
          </div>
        </div>
      )}

      <TemplateCatalogDialog
        open={catalogOpen}
        creatingTemplateId={creatingTemplateId}
        onClose={() => setCatalogOpen(false)}
        onChoose={(templateId) => void createFromTemplate(templateId)}
      />
    </div>
  );
}

function TemplateCatalogDialog({
  open,
  creatingTemplateId,
  onClose,
  onChoose,
}: {
  open: boolean;
  creatingTemplateId: string | null;
  onClose: () => void;
  onChoose: (templateId: string) => void;
}) {
  const titleId = useId();
  return (
    <Dialog
      open={open}
      onClose={onClose}
      labelledBy={titleId}
      className="app-dialog w-[min(760px,calc(100vw-32px))]"
    >
      {open && (
        <TemplateCatalog
          titleId={titleId}
          creatingTemplateId={creatingTemplateId}
          onClose={onClose}
          onChoose={onChoose}
        />
      )}
    </Dialog>
  );
}

function TemplateCatalog({
  titleId,
  creatingTemplateId,
  onClose,
  onChoose,
}: {
  titleId: string;
  creatingTemplateId: string | null;
  onClose: () => void;
  onChoose: (templateId: string) => void;
}) {
  const client = useApiClient();
  const fetcher = useCallback((signal: AbortSignal) => listTemplates(client, signal), [client]);
  const { data, error, loading, reload } = useAsyncResource(fetcher);
  const [category, setCategory] = useState<TemplateCategory | 'ALL'>('ALL');
  const [query, setQuery] = useState('');

  const templates = useMemo(() => {
    const q = query.trim().toLowerCase();
    return (data ?? []).filter(
      (t) =>
        (category === 'ALL' || t.category === category) &&
        (!q || `${t.title} ${t.whenToUse ?? ''}`.toLowerCase().includes(q)),
    );
  }, [data, category, query]);

  return (
    <DialogCard className="max-h-[85dvh]">
      <DialogHeader
        title={
          <span className="flex items-center gap-2.5">
            <BookOpen size={20} className="text-accent-600" aria-hidden="true" />
            <span>Statutory Template Catalog</span>
          </span>
        }
        titleId={titleId}
        onClose={onClose}
      />

      <DialogBody className="min-h-0 flex-1 overflow-hidden">
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1fr_200px]">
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
          ) : templates.length === 0 ? (
            <StateView
              kind="empty"
              compact
              title="No matching templates"
              text="No templates match your filters."
            />
          ) : (
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              {templates.map((template) => (
                <Card
                  key={template.templateId}
                  interactive
                  className="flex flex-col justify-between gap-3 p-4"
                >
                  <div>
                    <Badge variant="accent" className="mb-2">
                      {templateMeta(template)}
                    </Badge>
                    <h4 className="text-base font-semibold text-gray-900">{template.title}</h4>
                    {template.whenToUse && (
                      <p className="mt-1 text-xs leading-normal text-gray-500">
                        {template.whenToUse}
                      </p>
                    )}
                  </div>
                  <Button
                    variant="secondary"
                    size="sm"
                    className="self-start"
                    disabled={creatingTemplateId !== null}
                    onClick={() => onChoose(template.templateId)}
                  >
                    {creatingTemplateId === template.templateId
                      ? 'Creating…'
                      : `${template.particulars.length} particulars →`}
                  </Button>
                </Card>
              ))}
            </div>
          )}
        </div>
      </DialogBody>
    </DialogCard>
  );
}
