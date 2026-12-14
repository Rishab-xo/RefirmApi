import type { JSONContent } from '@tiptap/core';
import type { LegalPageConfig } from '@/features/draft-editor/extensions';
import type { DraftStatus } from '@/features/draft-editor/types/persistence';

export interface LocalBlankDraft {
  id: string;
  workspaceId: string | null;
  title: string;
  status?: DraftStatus;
  html: string;
  contentJson?: JSONContent;
  wordCount: number;
  pageConfig?: Partial<LegalPageConfig>;
  variableValues?: Record<string, string>;
  updatedAt: string;
}

export interface LocalTemplateDraftOverride {
  draftId: string;
  version: number;
  status?: DraftStatus;
  html?: string;
  contentJson?: JSONContent;
  wordCount?: number;
  pageConfig?: Partial<LegalPageConfig>;
  variableValues?: Record<string, string>;
  updatedAt: string;
}

const STORAGE_KEY = 'refirm.blankDrafts.v1';
const TEMPLATE_OVERRIDES_KEY = 'refirm.templateDraftEdits.v1';
const MAX_BLANK_DRAFTS = 30;
const MAX_TEMPLATE_OVERRIDES = 30;

function readAll(): LocalBlankDraft[] {
  if (typeof window === 'undefined') return [];
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw) as unknown;
    if (!Array.isArray(parsed)) return [];
    return parsed.filter(
      (item): item is LocalBlankDraft =>
        typeof item === 'object' &&
        item !== null &&
        typeof (item as LocalBlankDraft).id === 'string' &&
        typeof (item as LocalBlankDraft).title === 'string' &&
        typeof (item as LocalBlankDraft).html === 'string',
    );
  } catch {
    return [];
  }
}

function writeAll(items: LocalBlankDraft[]): void {
  if (typeof window === 'undefined') return;
  try {
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify(items.slice(0, MAX_BLANK_DRAFTS)));
  } catch {
    // Ignore storage quota errors gracefully.
  }
}

export function listLocalBlankDrafts(): LocalBlankDraft[] {
  return readAll().sort((a, b) => (b.updatedAt || '').localeCompare(a.updatedAt || ''));
}

export function getLocalBlankDraft(id: string): LocalBlankDraft | null {
  return readAll().find((item) => item.id === id) ?? null;
}

export function createLocalBlankDraft(
  workspaceId: string | null,
  title = 'Untitled Draft',
): LocalBlankDraft {
  const id =
    typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
      ? `blank-${crypto.randomUUID()}`
      : `blank-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;

  const created: LocalBlankDraft = {
    id,
    workspaceId,
    title,
    html: '<p></p>',
    wordCount: 0,
    updatedAt: new Date().toISOString(),
  };

  const next = [created, ...readAll().filter((item) => item.id !== id)];
  writeAll(next);
  return created;
}

export function saveLocalBlankDraft(draft: LocalBlankDraft): LocalBlankDraft {
  const updated: LocalBlankDraft = {
    ...draft,
    updatedAt: new Date().toISOString(),
  };
  const next = [updated, ...readAll().filter((item) => item.id !== updated.id)];
  writeAll(next);
  return updated;
}

export function deleteLocalBlankDraft(id: string): void {
  writeAll(readAll().filter((item) => item.id !== id));
}

function readOverrides(): LocalTemplateDraftOverride[] {
  if (typeof window === 'undefined') return [];
  try {
    const raw = window.localStorage.getItem(TEMPLATE_OVERRIDES_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw) as unknown;
    if (!Array.isArray(parsed)) return [];
    return parsed.filter(
      (item): item is LocalTemplateDraftOverride =>
        typeof item === 'object' &&
        item !== null &&
        typeof (item as LocalTemplateDraftOverride).draftId === 'string' &&
        typeof (item as LocalTemplateDraftOverride).version === 'number',
    );
  } catch {
    return [];
  }
}

function writeOverrides(items: LocalTemplateDraftOverride[]): void {
  if (typeof window === 'undefined') return;
  try {
    window.localStorage.setItem(
      TEMPLATE_OVERRIDES_KEY,
      JSON.stringify(items.slice(0, MAX_TEMPLATE_OVERRIDES)),
    );
  } catch {
    // Ignore storage quota errors gracefully.
  }
}

/**
 * @deprecated Server drafts load from `documentBlocks` (Pillar 3A); no longer read by the editor.
 * Kept only so existing browser data is not touched.
 */
export function loadTemplateDraftOverride(
  draftId: string,
  version: number,
): LocalTemplateDraftOverride | null {
  return (
    readOverrides().find((item) => item.draftId === draftId && item.version === version) ?? null
  );
}

/** @deprecated Server drafts save to `PUT .../blocks` (Pillar 3A); no longer written. */
export function saveTemplateDraftOverride(
  draftId: string,
  version: number,
  patch: Partial<
    Pick<
      LocalTemplateDraftOverride,
      'status' | 'html' | 'contentJson' | 'wordCount' | 'pageConfig' | 'variableValues'
    >
  >,
): LocalTemplateDraftOverride {
  const existing = loadTemplateDraftOverride(draftId, version);
  const updated: LocalTemplateDraftOverride = {
    draftId,
    version,
    status: patch.status !== undefined ? patch.status : existing?.status,
    html: patch.html !== undefined ? patch.html : existing?.html,
    contentJson: patch.contentJson !== undefined ? patch.contentJson : existing?.contentJson,
    wordCount: patch.wordCount !== undefined ? patch.wordCount : existing?.wordCount,
    pageConfig: patch.pageConfig !== undefined ? patch.pageConfig : existing?.pageConfig,
    variableValues:
      patch.variableValues !== undefined ? patch.variableValues : existing?.variableValues,
    updatedAt: new Date().toISOString(),
  };
  const next = [updated, ...readOverrides().filter((item) => item.draftId !== draftId)];
  writeOverrides(next);
  return updated;
}
