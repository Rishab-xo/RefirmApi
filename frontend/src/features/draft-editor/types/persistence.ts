import type { JSONContent } from '@tiptap/core';
import type { WorkspaceDocumentSummary } from '@/lib/workspaces/types';
import type { LegalPageConfig } from '../extensions';

export type DraftStatus = 'Draft' | 'In Review' | 'Final';

export type SaveStatus = 'saved' | 'saving' | 'unsaved' | 'error';

export type VersionSnapshotTrigger = 'manual' | 'autosave' | 'pre-import' | 'pre-restore';

export interface DraftDocumentPayload {
  draftId: string;
  matterId?: string | null;
  title: string;
  status: DraftStatus;
  contentJson: JSONContent;
  html: string;
  plainText: string;
  wordCount: number;
  pageSetup: LegalPageConfig;
  variableValues: Record<string, string>;
  updatedAt: string;
}

export interface DraftVersionSnapshot {
  id: string;
  versionNumber: number;
  label: string;
  trigger: VersionSnapshotTrigger;
  createdAt: string;
  wordCount: number;
  contentJson: JSONContent;
  plainText: string;
}

export interface DraftRecoveryRecord {
  draftId: string;
  payload: DraftDocumentPayload;
  savedAt: string;
}

export interface CaseBundleItem {
  id: string;
  title: string;
  source: 'matter' | 'upload' | 'note';
  excerpt: string;
  includedInAi: boolean;
  fileName?: string;
  charCount: number;
}

export interface MatterContextInfo {
  workspaceId?: string | null;
  title?: string | null;
  clientName?: string | null;
  domain?: string | null;
  extractedFacts?: Record<string, unknown> | null;
  documents?: WorkspaceDocumentSummary[];
}
