'use client';

import { Copy } from 'lucide-react';
import { useRef, useState } from 'react';
import { Button } from '@/components/ui/Button';
import { useToast } from '@/components/ui/Toast';
import {
  LegalDraftEditor,
  type LegalEditorSnapshot,
} from '@/features/draft-editor/components/LegalDraftEditor';
import type { LegalPageConfig } from '@/features/draft-editor/extensions';
import type { MatterContextInfo } from '@/features/draft-editor/types/persistence';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { downloadBlob } from '@/lib/download';
import { saveLocalBlankDraft, type LocalBlankDraft } from '@/lib/drafting/blankDrafts';
import { editorHtmlToMarkdown } from '@/lib/drafting/markdownBridge';
import { safeFileName } from '@/lib/drafting/text';

interface BlankDraftEditorProps {
  initialDraft: LocalBlankDraft;
  matterContext?: MatterContextInfo;
  onDraftSaved: (draft: LocalBlankDraft) => void;
  onBackToHub: () => void;
}

/** Focused Tiptap A4 document editor for blank drafts with full localStorage + JSON persistence. */
export function BlankDraftEditor({
  initialDraft,
  matterContext,
  onDraftSaved,
  onBackToHub,
}: BlankDraftEditorProps) {
  const showToast = useToast();
  const { copy } = useCopyToClipboard();

  const [draft, setDraft] = useState<LocalBlankDraft>(initialDraft);
  const draftRef = useRef<LocalBlankDraft>(initialDraft);

  const persistPatch = (patch: Partial<LocalBlankDraft>) => {
    const next: LocalBlankDraft = { ...draftRef.current, ...patch };
    const saved = saveLocalBlankDraft(next);
    draftRef.current = saved;
    setDraft(saved);
    onDraftSaved(saved);
  };

  const handleTitleChange = (title: string) => {
    persistPatch({ title });
  };

  const handleSnapshot = (snapshot: LegalEditorSnapshot) => {
    persistPatch({
      html: snapshot.html,
      contentJson: snapshot.json,
      wordCount: snapshot.wordCount,
    });
  };

  const handlePageConfigChange = (pageConfig: LegalPageConfig) => {
    persistPatch({ pageConfig });
  };

  const currentMarkdown = () => editorHtmlToMarkdown(draftRef.current.html);

  const downloadMarkdown = () => {
    downloadBlob(
      new Blob([currentMarkdown()], { type: 'text/markdown;charset=utf-8' }),
      safeFileName(draftRef.current.title || 'Untitled_Draft', 1, 'md'),
    );
  };

  return (
    <LegalDraftEditor
      draftId={initialDraft.id}
      title={draft.title}
      onTitleChange={handleTitleChange}
      statusLabel="Blank A4"
      initialStatus={initialDraft.status ?? 'Draft'}
      initialContent={initialDraft.contentJson ?? initialDraft.html}
      initialPageConfig={initialDraft.pageConfig}
      smartVariableValues={initialDraft.variableValues}
      matterContext={matterContext}
      baselineUpdatedAt={initialDraft.updatedAt}
      syncKey={initialDraft.id}
      placeholder="Start typing your legal draft, petition, or notice on this A4 page…"
      onBack={onBackToHub}
      onChange={handleSnapshot}
      onPageConfigChange={handlePageConfigChange}
      onPersist={(payload) => {
        persistPatch({
          title: payload.title,
          status: payload.status,
          html: payload.html,
          contentJson: payload.contentJson,
          wordCount: payload.wordCount,
          pageConfig: payload.pageSetup,
          variableValues: payload.variableValues,
        });
      }}
      onSave={(snapshot) => {
        handleSnapshot(snapshot);
        showToast('Blank draft saved locally');
      }}
      extraExportItems={[
        { key: 'md', label: 'Export as Markdown (.md)', onSelect: downloadMarkdown },
      ]}
      extraRightMenuItems={[
        {
          key: 'copy-draft',
          label: (
            <span className="inline-flex items-center gap-2">
              <Copy size={14} className="text-[#6b7280]" aria-hidden="true" />
              <span>Copy draft</span>
            </span>
          ),
          onSelect: () => void copy(currentMarkdown(), 'Draft copied to clipboard'),
        },
      ]}
      extraRightControls={
        <Button
          variant="ghost"
          size="sm"
          iconOnly
          onClick={() => void copy(currentMarkdown(), 'Draft copied to clipboard')}
          aria-label="Copy draft"
          title="Copy draft"
        >
          <Copy size={15} aria-hidden="true" />
        </Button>
      }
    />
  );
}
