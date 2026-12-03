'use client';

import { ArrowRight, BookOpen, FileText, Layers, Loader2, Plus, RefreshCw, X } from 'lucide-react';
import { useCallback, useId, useMemo, useState } from 'react';
import { Dialog } from '@/components/ui/Dialog';
import { useToast } from '@/components/ui/Toast';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { getErrorMessage, useApiClient } from '@/lib/api';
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
import '@/styles/DraftingStudio.css';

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
    return (
      <div className="studio-loading-state" role="status">
        <RefreshCw className="spin" size={28} color="#4f46e5" aria-hidden="true" />
        <p>Loading the drafting studio…</p>
      </div>
    );
  }

  const suggestedTemplate = suggested.data ?? null;

  return (
    <div className="drafting-studio-container">
      <div className="draft-selector-bar">
        <div className="draft-tabs-list">
          <span className="draft-tabs-label">
            <Layers size={14} aria-hidden="true" />
            <span>Workspace Drafts ({drafts.length}):</span>
          </span>
          {draftsResource.error ? (
            <span className="no-drafts-hint" role="alert">
              {draftsResource.error}{' '}
              <button type="button" className="btn-inline-link" onClick={draftsResource.reload}>
                Retry
              </button>
            </span>
          ) : drafts.length === 0 ? (
            <span className="no-drafts-hint">No drafts yet. Choose a template to create v1.</span>
          ) : (
            drafts.map((item) => (
              <button
                key={item.draftId}
                type="button"
                className={`draft-tab-chip${activeDraftId === item.draftId ? ' active' : ''}`}
                aria-current={activeDraftId === item.draftId ? 'true' : undefined}
                onClick={() => onSelectDraft(item.draftId)}
              >
                <FileText size={13} aria-hidden="true" />
                <span className="draft-tab-title">{item.title}</span>
                <span className="draft-version-badge">v{item.version}</span>
              </button>
            ))
          )}
        </div>
        <button type="button" className="btn-init-new" onClick={() => setCatalogOpen(true)}>
          <Plus size={14} aria-hidden="true" />
          <span>Browse Templates</span>
        </button>
      </div>

      {suggestedTemplate && (
        <div className="suggested-template-banner" role="status">
          <div>
            <strong>Suggested template:</strong> {suggestedTemplate.title}
            <span className="suggested-template-meta"> · {templateMeta(suggestedTemplate)}</span>
          </div>
          <button
            type="button"
            className="btn-init-new"
            disabled={creatingTemplateId !== null}
            onClick={() => void createFromTemplate(suggestedTemplate.templateId)}
          >
            {creatingTemplateId === suggestedTemplate.templateId ? (
              <Loader2 size={14} className="spin" aria-hidden="true" />
            ) : (
              <Plus size={14} aria-hidden="true" />
            )}
            <span>Create draft</span>
          </button>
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
          <div className="studio-loading-state" role="alert">
            <p>{draftResource.error}</p>
            <button type="button" className="btn-init-new" onClick={draftResource.reload}>
              Retry
            </button>
          </div>
        ) : (
          <div className="studio-loading-state" role="status">
            <RefreshCw className="spin" size={24} color="#4f46e5" aria-hidden="true" />
            <p>Loading draft…</p>
          </div>
        )
      ) : (
        <div className="templates-showcase-grid">
          <div className="showcase-header">
            <h2>Start from a Refirm template</h2>
            <p>
              Verified statutory structures — fill the particulars, then let AI draft the narrative.
            </p>
          </div>
          {recommendations.loading ? (
            <div className="studio-loading-state" role="status">
              <RefreshCw className="spin" size={20} aria-hidden="true" />
            </div>
          ) : (recommendations.data ?? []).length === 0 ? (
            <p className="no-drafts-hint">
              No recommendations yet.{' '}
              <button
                type="button"
                className="btn-inline-link"
                onClick={() => setCatalogOpen(true)}
              >
                Browse all templates
              </button>
            </p>
          ) : (
            <div className="template-cards-wrap">
              {(recommendations.data ?? []).slice(0, 4).map(({ template }) => (
                <button
                  key={template.templateId}
                  type="button"
                  className="template-showcase-card"
                  disabled={creatingTemplateId !== null}
                  onClick={() => void createFromTemplate(template.templateId)}
                >
                  <span className="card-domain-badge">{templateMeta(template)}</span>
                  <h3>{template.title}</h3>
                  <div className="card-bottom-row">
                    <span className="particulars-count">
                      {template.particulars.length} particulars
                    </span>
                    {creatingTemplateId === template.templateId ? (
                      <Loader2 size={15} className="spin" aria-hidden="true" />
                    ) : (
                      <ArrowRight size={15} className="card-arrow" aria-hidden="true" />
                    )}
                  </div>
                </button>
              ))}
            </div>
          )}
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
      className="app-dialog catalog-dialog"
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
    <div className="catalog-modal-container">
      <div className="catalog-modal-header">
        <div className="catalog-modal-title">
          <BookOpen size={20} color="#4f46e5" aria-hidden="true" />
          <div>
            <h3 id={titleId}>Statutory Template Catalog</h3>
            <p>Templates across Indian legal domains</p>
          </div>
        </div>
        <button type="button" className="btn-modal-close" onClick={onClose} aria-label="Close">
          <X size={18} aria-hidden="true" />
        </button>
      </div>

      <div className="catalog-filter-row">
        <input
          type="search"
          className="catalog-search-input"
          placeholder="Search templates…"
          aria-label="Search templates"
          maxLength={100}
          value={query}
          onChange={(event) => setQuery(event.target.value)}
        />
        <select
          className="catalog-category-select"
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
        </select>
      </div>

      <div className="catalog-modal-body">
        {loading ? (
          <div className="studio-loading-state" role="status">
            <RefreshCw className="spin" size={20} aria-hidden="true" />
          </div>
        ) : error ? (
          <div className="studio-loading-state" role="alert">
            <p>{error}</p>
            <button type="button" className="btn-init-new" onClick={reload}>
              Retry
            </button>
          </div>
        ) : templates.length === 0 ? (
          <p className="no-drafts-hint">No templates match your filters.</p>
        ) : (
          <div className="catalog-templates-list">
            {templates.map((template) => (
              <button
                key={template.templateId}
                type="button"
                className="catalog-item-card"
                disabled={creatingTemplateId !== null}
                onClick={() => onChoose(template.templateId)}
              >
                <span className="card-domain-badge">{templateMeta(template)}</span>
                <h4>{template.title}</h4>
                {template.whenToUse && <p className="catalog-item-when">{template.whenToUse}</p>}
                <span className="particulars-count">
                  {creatingTemplateId === template.templateId
                    ? 'Creating…'
                    : `${template.particulars.length} particulars →`}
                </span>
              </button>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
