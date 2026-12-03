'use client';

import { Eye, FileText, Languages, RefreshCw, X } from 'lucide-react';
import { useId, useRef, useState, type DragEvent } from 'react';
import { Dialog } from '@/components/ui/Dialog';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { createQuickConsult, uploadDocument } from '@/lib/workspaces/api';
import type { WorkspaceDocument, WorkspaceDocumentSummary } from '@/lib/workspaces/types';
import { PDF_ACCEPT, validatePdfUpload } from '@/lib/workspaces/upload';
import { formatDateShort } from '@/lib/workspaces/view';
import '@/styles/DocumentsStudio.css';

function formatFileSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function statusLabel(doc: WorkspaceDocumentSummary): string | null {
  switch (doc.ingestionStatus) {
    case 'READY':
      return 'Searchable';
    case 'PENDING':
    case 'PROCESSING':
      return 'Processing…';
    case 'FAILED_LOW_QUALITY':
      return 'Scan quality too low';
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
    <div className="documents-studio-container">
      <div className="documents-page-header">
        <h1 className="documents-main-title">Documents</h1>
        <p className="documents-main-subtitle">
          Bring documents into Refirm, make scans searchable, and keep them with your matters.
        </p>
      </div>

      <div className="documents-action-cards-grid">
        <button type="button" className="doc-feature-card" onClick={() => setUploadOpen(true)}>
          <div className="doc-card-icon-wrap" aria-hidden="true">
            <svg
              className="doc-card-svg-icon"
              viewBox="0 0 24 24"
              fill="none"
              stroke="#18181b"
              strokeWidth="1.8"
              strokeLinecap="round"
              strokeLinejoin="round"
            >
              <path d="M4 8V5a1 1 0 0 1 1-1h3" />
              <path d="M16 4h3a1 1 0 0 1 1 1v3" />
              <path d="M20 16v3a1 1 0 0 1-1 1h-3" />
              <path d="M8 20H5a1 1 0 0 1-1-1v-3" />
              <rect x="8" y="7" width="8" height="10" rx="1" />
              <path d="M10 10h4" />
              <path d="M10 13h4" />
            </svg>
          </div>
          <div className="doc-card-text-col">
            <h2 className="doc-card-title">OCR</h2>
            <p className="doc-card-desc">Turn scans into working legal documents</p>
          </div>
        </button>

        <button type="button" className="doc-feature-card" disabled title="Coming soon">
          <div className="doc-card-icon-wrap" aria-hidden="true">
            <Languages size={22} />
          </div>
          <div className="doc-card-text-col">
            <h2 className="doc-card-title">
              Translation <span className="coming-soon-tag">Coming soon</span>
            </h2>
            <p className="doc-card-desc">Legal translation that keeps the document intact</p>
          </div>
        </button>
      </div>

      <section className="your-documents-section" aria-labelledby="your-docs-heading">
        <h2 className="your-documents-heading" id="your-docs-heading">
          Your documents
        </h2>

        {loading && documents.length === 0 ? (
          <div className="documents-empty-state" role="status">
            <RefreshCw size={20} className="spin" aria-hidden="true" />
          </div>
        ) : documents.length === 0 ? (
          <div className="documents-empty-state">
            <div className="empty-state-title">No documents yet</div>
            <p className="empty-state-body">
              {workspaceId
                ? 'Upload a PDF above. Once Refirm has read a document, it stays here, ready for Review and your matter without uploading it again.'
                : 'Upload a PDF above to start. Refirm will create a consultation to keep it in.'}
            </p>
          </div>
        ) : (
          <ul className="documents-populated-list" style={{ listStyle: 'none' }}>
            {documents.map((doc) => {
              const status = statusLabel(doc);
              return (
                <li key={doc.documentId} className="document-list-row">
                  <div className="doc-row-left">
                    <div className="doc-type-icon" aria-hidden="true">
                      <FileText size={20} />
                    </div>
                    <div className="doc-row-info">
                      <strong className="doc-file-name">{doc.fileName}</strong>
                      <div className="doc-meta-tags">
                        <span>
                          {doc.totalPages} page{doc.totalPages !== 1 ? 's' : ''}
                        </span>
                        {doc.createdAt && (
                          <>
                            <span className="meta-sep" aria-hidden="true">
                              •
                            </span>
                            <span>{formatDateShort(doc.createdAt)}</span>
                          </>
                        )}
                        {status && <span className="doc-job-badge">{status}</span>}
                      </div>
                    </div>
                  </div>
                  <div className="doc-row-actions">
                    <button
                      type="button"
                      className="btn-doc-row-action"
                      onClick={() => onOpenReview(doc.documentId)}
                    >
                      <Eye size={15} aria-hidden="true" />
                      <span>Review</span>
                    </button>
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </section>

      <Dialog
        open={uploadOpen}
        onClose={() => setUploadOpen(false)}
        labelledBy={titleId}
        className="app-dialog doc-upload-dialog"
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
    <div className="doc-modal-card">
      <div className="doc-modal-header">
        <div className="doc-modal-title-col">
          <h3 className="doc-modal-title" id={titleId}>
            Scan a document with OCR
          </h3>
          <p className="doc-modal-subtitle">
            Extract searchable, selectable text from scanned legal PDFs and court records.
          </p>
        </div>
        <button
          type="button"
          className="doc-modal-close-btn"
          onClick={onClose}
          aria-label="Close"
          disabled={isUploading}
        >
          <X size={18} aria-hidden="true" />
        </button>
      </div>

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
        className={`doc-dropzone-box${isDragOver ? ' is-drag-over' : ''}${file ? ' has-file' : ''}`}
        onDragOver={(event) => {
          event.preventDefault();
          setIsDragOver(true);
        }}
        onDragLeave={() => setIsDragOver(false)}
        onDrop={handleDrop}
      >
        <div className="dropzone-cloud-icon" aria-hidden="true">
          <svg
            width="40"
            height="40"
            viewBox="0 0 24 24"
            fill="none"
            stroke="#9ca3af"
            strokeWidth="1.6"
            strokeLinecap="round"
            strokeLinejoin="round"
          >
            <path d="M4 14.899A7 7 0 1 1 15.71 8h1.79a4.5 4.5 0 0 1 2.5 8.242" />
            <path d="M12 12v9" />
            <path d="m16 16-4-4-4 4" />
          </svg>
        </div>

        {file ? (
          <div className="dropzone-file-selected">
            <div className="selected-file-badge">
              <FileText size={16} color="#4f46e5" aria-hidden="true" />
              <strong>{file.name}</strong>
              <span>({formatFileSize(file.size)})</span>
              <button
                type="button"
                className="btn-clear-selected-file"
                onClick={() => setFile(null)}
                aria-label="Remove selected file"
                disabled={isUploading}
              >
                <X size={14} aria-hidden="true" />
              </button>
            </div>
            <button
              type="button"
              className="btn-process-submit"
              onClick={handleUpload}
              disabled={isUploading}
            >
              {isUploading ? (
                <>
                  <RefreshCw className="spin" size={15} aria-hidden="true" />
                  <span>Reading document…</span>
                </>
              ) : (
                <span>Run OCR Scan</span>
              )}
            </button>
          </div>
        ) : (
          <>
            <div className="dropzone-main-text">Drop a PDF here</div>
            <div className="dropzone-sub-link">
              or{' '}
              <button
                type="button"
                className="browse-files-link"
                onClick={() => inputRef.current?.click()}
              >
                browse files
              </button>
            </div>
          </>
        )}
      </div>

      {error && (
        <div className="delete-modal-error-banner" role="alert" style={{ marginTop: 12 }}>
          {error}
        </div>
      )}
      <div className="doc-modal-footer-credit-note">PDF only · up to 5 MB</div>
    </div>
  );
}
