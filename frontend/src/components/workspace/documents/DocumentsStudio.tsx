'use client';

import { Eye, FileText, RefreshCw, Upload, X } from 'lucide-react';
import { useId, useRef, useState, type DragEvent } from 'react';
import { AiProgress } from '@/components/ui/AiProgress';
import { Badge, type BadgeVariant } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { Dialog, DialogBody, DialogCard, DialogHeader } from '@/components/ui/Dialog';
import { PageHeader } from '@/components/ui/PageHeader';
import { StateView } from '@/components/ui/StateView';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { cn } from '@/lib/cn';
import { createQuickConsult, uploadDocument } from '@/lib/workspaces/api';
import type { WorkspaceDocument, WorkspaceDocumentSummary } from '@/lib/workspaces/types';
import { PDF_ACCEPT, validatePdfUpload } from '@/lib/workspaces/upload';
import { formatDateShort } from '@/lib/workspaces/view';

function formatFileSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function statusInfo(
  doc: WorkspaceDocumentSummary,
): { label: string; variant: BadgeVariant } | null {
  switch (doc.ingestionStatus) {
    case 'READY':
      return { label: 'Searchable', variant: 'success' };
    case 'PENDING':
    case 'PROCESSING':
      return { label: 'Processing…', variant: 'warning' };
    case 'FAILED_LOW_QUALITY':
      return { label: 'Scan quality too low', variant: 'danger' };
    default:
      return null;
  }
}

interface DocumentsStudioProps {
  workspaceId: string | null;
  documents: readonly WorkspaceDocumentSummary[];
  loading: boolean;
  /** Called after an upload; the workspace may have been created for it. */
  onUploaded: (workspaceId: string, document: WorkspaceDocument) => void;
  onOpenReview: (documentId: string) => void;
}

/** Upload documents (with OCR text extraction) and open them for review. */
export function DocumentsStudio({
  workspaceId,
  documents,
  loading,
  onUploaded,
  onOpenReview,
}: DocumentsStudioProps) {
  const [uploadOpen, setUploadOpen] = useState(false);
  const titleId = useId();

  return (
    <div className="mx-auto max-w-[1120px] px-4 py-8 sm:px-6">
      <PageHeader
        title="Documents"
        subtitle="Bring documents into Refirm, make scans searchable, and keep them with your matters."
      />

      <div className="mb-8 flex flex-col gap-3">
        <button
          type="button"
          className="card card-interactive flex items-start gap-4 text-left"
          onClick={() => setUploadOpen(true)}
        >
          <div
            className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-md bg-accent-50 text-accent-600"
            aria-hidden="true"
          >
            <Upload size={20} />
          </div>
          <div>
            <h2 className="text-lg font-semibold text-gray-900">Upload &amp; OCR a document</h2>
            <p className="mt-1 text-base text-gray-500">
              Turn scanned PDFs and court records into searchable working legal documents
            </p>
          </div>
        </button>

        <p className="text-xs text-gray-400">
          Coming soon: Legal document translation that preserves structure and legal terms.
        </p>
      </div>

      <section aria-labelledby="your-docs-heading">
        <h2 className="mb-4 text-lg font-semibold text-gray-900" id="your-docs-heading">
          Your documents
        </h2>

        {loading && documents.length === 0 ? (
          <Card>
            <StateView kind="loading" compact title="Loading documents…" />
          </Card>
        ) : documents.length === 0 ? (
          <Card>
            <StateView
              kind="empty"
              icon={<FileText size={24} aria-hidden="true" />}
              title="No documents yet"
              text={
                workspaceId
                  ? 'Upload a PDF above. Once Refirm has read a document, it stays here, ready for Review and your matter without uploading it again.'
                  : 'Upload a PDF above to start. Refirm will create a consultation to keep it in.'
              }
            />
          </Card>
        ) : (
          <Card className="p-0 overflow-hidden">
            <ul className="flex list-none flex-col divide-y divide-gray-100">
              {documents.map((doc) => {
                const status = statusInfo(doc);
                return (
                  <li
                    key={doc.documentId}
                    className="flex flex-wrap items-center justify-between gap-4 px-5 py-4 transition-colors hover:bg-gray-50"
                  >
                    <div className="flex min-w-0 items-center gap-3.5">
                      <div
                        className="inline-flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-100 text-gray-600"
                        aria-hidden="true"
                      >
                        <FileText size={20} />
                      </div>
                      <div className="min-w-0">
                        <strong className="block truncate text-base font-semibold text-gray-900">
                          {doc.fileName}
                        </strong>
                        <div className="mt-1 flex flex-wrap items-center gap-2 text-xs text-gray-500">
                          <span>
                            {doc.totalPages} page{doc.totalPages !== 1 ? 's' : ''}
                          </span>
                          {doc.createdAt && (
                            <>
                              <span aria-hidden="true">·</span>
                              <span>{formatDateShort(doc.createdAt)}</span>
                            </>
                          )}
                          {status && <Badge variant={status.variant}>{status.label}</Badge>}
                        </div>
                      </div>
                    </div>
                    <Button
                      variant="secondary"
                      size="sm"
                      onClick={() => onOpenReview(doc.documentId)}
                    >
                      <Eye size={14} aria-hidden="true" />
                      <span>Review</span>
                    </Button>
                  </li>
                );
              })}
            </ul>
          </Card>
        )}
      </section>

      <Dialog
        open={uploadOpen}
        onClose={() => setUploadOpen(false)}
        labelledBy={titleId}
        className="app-dialog w-[min(520px,calc(100vw-32px))]"
      >
        {uploadOpen && (
          <UploadDocumentForm
            titleId={titleId}
            workspaceId={workspaceId}
            onClose={() => setUploadOpen(false)}
            onUploaded={(id, doc) => {
              setUploadOpen(false);
              onUploaded(id, doc);
            }}
          />
        )}
      </Dialog>
    </div>
  );
}

function UploadDocumentForm({
  titleId,
  workspaceId,
  onClose,
  onUploaded,
}: {
  titleId: string;
  workspaceId: string | null;
  onClose: () => void;
  onUploaded: (workspaceId: string, document: WorkspaceDocument) => void;
}) {
  const client = useApiClient();
  const inputRef = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const [isDragOver, setIsDragOver] = useState(false);
  const [isUploading, setIsUploading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const selectFile = (candidate: File | undefined) => {
    if (!candidate) return;
    const validationError = validatePdfUpload(candidate);
    setError(validationError);
    setFile(validationError ? null : candidate);
  };

  const handleDrop = (event: DragEvent) => {
    event.preventDefault();
    setIsDragOver(false);
    selectFile(event.dataTransfer.files[0]);
  };

  const handleUpload = async () => {
    if (!file || isUploading) return;
    setIsUploading(true);
    setError(null);
    try {
      const targetId = workspaceId ?? (await createQuickConsult(client)).workspaceId;
      const uploaded = await uploadDocument(client, targetId, file, 'EVIDENCE_OTHER');
      onUploaded(targetId, uploaded);
    } catch (uploadError) {
      setError(getErrorMessage(uploadError));
      setIsUploading(false);
    }
  };

  return (
    <DialogCard>
      <DialogHeader
        title="Scan a document with OCR"
        titleId={titleId}
        onClose={isUploading ? undefined : onClose}
      />

      <DialogBody>
        <p className="text-sm text-gray-500">
          Extract searchable, selectable text from scanned legal PDFs and court records.
        </p>

        <input
          ref={inputRef}
          type="file"
          accept={PDF_ACCEPT}
          hidden
          onChange={(event) => {
            selectFile(event.target.files?.[0]);
            event.target.value = '';
          }}
        />

        <div
          className={cn(
            'flex flex-col items-center justify-center gap-3 rounded-lg border-2 border-dashed p-8 text-center transition-colors',
            isDragOver
              ? 'border-accent-500 bg-accent-50'
              : file
                ? 'border-accent-500/40 bg-gray-50'
                : 'border-gray-200 bg-gray-50',
          )}
          onDragOver={(event) => {
            event.preventDefault();
            setIsDragOver(true);
          }}
          onDragLeave={() => setIsDragOver(false)}
          onDrop={handleDrop}
        >
          <Upload size={32} className="text-gray-400" aria-hidden="true" />

          {file ? (
            <div className="flex flex-col items-center gap-3">
              <div className="inline-flex flex-wrap items-center justify-center gap-2 rounded-md border border-gray-200 bg-white px-3 py-1.5 text-sm text-gray-800 shadow-sm">
                <FileText size={16} className="text-accent-600" aria-hidden="true" />
                <strong className="font-semibold">{file.name}</strong>
                <span className="text-gray-500">({formatFileSize(file.size)})</span>
                <button
                  type="button"
                  className="text-gray-400 hover:text-gray-700"
                  onClick={() => setFile(null)}
                  aria-label="Remove selected file"
                  disabled={isUploading}
                >
                  <X size={14} aria-hidden="true" />
                </button>
              </div>
              <Button variant="primary" size="md" onClick={handleUpload} disabled={isUploading}>
                {isUploading ? (
                  <>
                    <RefreshCw className="spin" size={14} aria-hidden="true" />
                    <span>Reading document…</span>
                  </>
                ) : (
                  <span>Run OCR Scan</span>
                )}
              </Button>
              {isUploading && <AiProgress label="Extracting pages and indexing legal facts…" />}
            </div>
          ) : (
            <div className="text-sm text-gray-600">
              <div className="font-semibold text-gray-900">Drop a PDF here</div>
              <div className="mt-1">
                or{' '}
                <button
                  type="button"
                  className="font-semibold text-accent-600 underline hover:text-accent-700"
                  onClick={() => inputRef.current?.click()}
                >
                  browse files
                </button>
              </div>
            </div>
          )}
        </div>

        {error && (
          <div
            className="rounded-md border border-danger-600/20 bg-danger-50 px-3 py-2 text-sm text-danger-700"
            role="alert"
          >
            {error}
          </div>
        )}
        <div className="text-center text-xs text-gray-400">PDF only · up to 5 MB</div>
      </DialogBody>
    </DialogCard>
  );
}
