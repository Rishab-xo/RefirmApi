'use client';

import { Calendar, RefreshCw, Scale } from 'lucide-react';
import { useCallback, useRef, useState, type ChangeEvent } from 'react';
import { useToast } from '@/components/ui/Toast';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { getMatterDashboard, uploadDocument } from '@/lib/workspaces/api';
import type { LegalWorkspace, MatterArgumentSheetSummary } from '@/lib/workspaces/types';
import { PDF_ACCEPT, validatePdfUpload } from '@/lib/workspaces/upload';
import { formatDateDmy, formatDateShort } from '@/lib/workspaces/view';
import { AuthorityDrawer } from './AuthorityDrawer';
import '@/styles/MatterWarRoomDashboard.css';

interface MatterDashboardProps {
  workspace: LegalWorkspace;
  onStartChat: () => void;
  onOpenChat: (workspaceId: string) => void;
  onOpenDocument: (documentId: string) => void;
  onOpenArguments: (sheet: MatterArgumentSheetSummary | null) => void;
  onWorkspaceChanged: () => void;
}

/** The "case file" overview of a matter: chats, files, argument sheets and authorities. */
export function MatterDashboard({
  workspace,
  onStartChat,
  onOpenChat,
  onOpenDocument,
  onOpenArguments,
  onWorkspaceChanged,
}: MatterDashboardProps) {
  const client = useApiClient();
  const showToast = useToast();
  const workspaceId = workspace.workspaceId;

  const fetcher = useCallback(
    (signal: AbortSignal) => getMatterDashboard(client, workspaceId, signal),
    [client, workspaceId],
  );
  const { data: dashboard, error, loading, reload } = useAsyncResource(fetcher);

  const fileInputRef = useRef<HTMLInputElement>(null);
  const [isUploading, setIsUploading] = useState(false);
  const [openAuthorityId, setOpenAuthorityId] = useState<string | null>(null);

  const handleFileChange = async (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) return;

    const validationError = validatePdfUpload(file);
    if (validationError) {
      showToast(validationError);
      return;
    }

    setIsUploading(true);
    try {
      await uploadDocument(client, workspaceId, file);
      showToast(`Uploaded ${file.name}`);
      reload();
      onWorkspaceChanged();
    } catch (uploadError) {
      showToast(`Upload failed: ${getErrorMessage(uploadError)}`);
    } finally {
      setIsUploading(false);
    }
  };

  if (loading && !dashboard) {
    return (
      <div className="case-file-loading-state" role="status">
        <RefreshCw className="spin" size={24} aria-hidden="true" />
        <span>Loading case file…</span>
      </div>
    );
  }

  if (error || !dashboard) {
    return (
      <div className="case-file-view-container">
        <div className="search-error-banner" role="alert">
          <span>{error ?? 'This matter could not be loaded.'}</span>
          <button type="button" className="search-error-retry-btn" onClick={reload}>
            <RefreshCw size={13} aria-hidden="true" />
            <span>Retry</span>
          </button>
        </div>
      </div>
    );
  }

  const chats = dashboard.chats;
  const files = dashboard.files;
  const sheets = dashboard.argumentSheets;
  const authorities = dashboard.authorities;
  const courtCases = dashboard.courtCasesTracked;

  return (
    <div className="case-file-view-container">
      <input
        ref={fileInputRef}
        type="file"
        accept={PDF_ACCEPT}
        hidden
        onChange={handleFileChange}
      />

      <div className="case-file-dates-row">
        {workspace.createdAt && <span>Created {formatDateDmy(workspace.createdAt)}</span>}
        {workspace.updatedAt && <span>Last edited {formatDateDmy(workspace.updatedAt)}</span>}
      </div>

      <div className="case-file-header-row">
        <h1 className="case-file-title">{workspace.title || 'Untitled Matter'}</h1>
        <button type="button" className="btn-new-chat-pill" onClick={onStartChat}>
          <span>New chat with matter</span>
        </button>
      </div>

      <div className="case-file-stats-line">
        <span>
          {chats.length} chat{chats.length !== 1 ? 's' : ''} · {files.length} file
          {files.length !== 1 ? 's' : ''}
        </span>
      </div>

      <div className="case-file-desc-row">
        <button type="button" className="btn-add-desc" disabled title="Coming soon">
          + Add description
          <span className="coming-soon-tag">Coming soon</span>
        </button>
      </div>

      {/* ─── COURT CASES ─── */}
      <section className="case-file-section" aria-labelledby="court-cases-heading">
        <div className="case-section-header">
          <h2 className="section-title" id="court-cases-heading">
            Court cases
          </h2>
          <button type="button" className="btn-section-action" disabled title="Coming soon">
            + Track a case
            <span className="coming-soon-tag">Coming soon</span>
          </button>
        </div>

        {courtCases.length > 0 ? (
          <div className="court-cases-cards-wrap">
            {courtCases.map((courtCase, index) => (
              <div key={courtCase.cnrNumber ?? index} className="court-case-item-card">
                <div className="court-case-info-group">
                  {courtCase.cnrNumber && (
                    <span className="case-cnr-pill">{courtCase.cnrNumber}</span>
                  )}
                  <h4 className="case-court-heading">{courtCase.courtName}</h4>
                </div>
                {courtCase.nextHearingDate && (
                  <div className="case-hearing-pill">
                    <Calendar size={13} aria-hidden="true" />
                    <span>Next: {courtCase.nextHearingDate}</span>
                  </div>
                )}
              </div>
            ))}
          </div>
        ) : (
          <div className="empty-court-cases-banner">
            No court cases in this Matter. Case tracking by CNR is coming soon.
          </div>
        )}
      </section>

      {/* ─── CHATS & FILES ─── */}
      <div className="case-file-two-col-grid">
        <section className="case-col-card" aria-labelledby="chats-heading">
          <div className="case-col-header">
            <div className="col-title-group">
              <h2 className="col-title" id="chats-heading">
                Chats
              </h2>
              <span className="count-pill">{chats.length}</span>
            </div>
            <button type="button" className="btn-col-action" onClick={onStartChat}>
              + New
            </button>
          </div>

          <div className="case-col-items-list">
            {chats.length > 0 ? (
              chats.map((chat) => (
                <button
                  key={chat.chatThreadId}
                  type="button"
                  className="case-list-item-row"
                  onClick={() => onOpenChat(chat.chatThreadId)}
                >
                  <div className="item-primary-text">{chat.title || 'Discussion'}</div>
                  <div className="item-secondary-sub">
                    {chat.subtitleBadges.join(' · ')}
                    {chat.updatedAt ? ` · ${formatDateShort(chat.updatedAt)}` : ''}
                  </div>
                </button>
              ))
            ) : (
              <div className="case-empty-column-box">
                <p className="case-empty-column-text">No chats in this Matter yet.</p>
                <button type="button" className="btn-empty-start-chat" onClick={onStartChat}>
                  + Start a chat
                </button>
              </div>
            )}
          </div>
        </section>

        <section className="case-col-card" aria-labelledby="files-heading">
          <div className="case-col-header">
            <div className="col-title-group">
              <h2 className="col-title" id="files-heading">
                Files
              </h2>
              <span className="count-pill">{files.length}</span>
            </div>
            <button
              type="button"
              className="btn-col-action"
              onClick={() => fileInputRef.current?.click()}
              disabled={isUploading}
            >
              {isUploading ? 'Uploading…' : '+ Upload'}
            </button>
          </div>

          <div className="case-col-items-list">
            {files.length > 0 ? (
              files.map((file) => (
                <button
                  key={file.documentId}
                  type="button"
                  className="case-list-item-row"
                  onClick={() => onOpenDocument(file.documentId)}
                >
                  <div className="item-primary-text">{file.fileName || 'Document'}</div>
                  <div className="item-secondary-sub">
                    {file.totalPages} page{file.totalPages !== 1 ? 's' : ''}
                    {file.ingestionStatus !== 'READY'
                      ? ` · ${file.ingestionStatus.replace(/_/g, ' ').toLowerCase()}`
                      : ''}
                  </div>
                </button>
              ))
            ) : (
              <div className="case-empty-column-box">
                <p className="case-empty-column-text">No files in this Matter.</p>
                <button
                  type="button"
                  className="btn-empty-upload-file"
                  onClick={() => fileInputRef.current?.click()}
                  disabled={isUploading}
                >
                  {isUploading ? 'Uploading…' : '+ Upload PDF'}
                </button>
              </div>
            )}
          </div>
        </section>
      </div>

      {/* ─── ARGUMENT SHEETS ─── */}
      <section
        className="case-file-section argument-sheets-section"
        aria-labelledby="sheets-heading"
      >
        <div className="case-section-header">
          <div className="col-title-group">
            <Scale size={16} color="#4f46e5" aria-hidden="true" />
            <h2 className="col-title" id="sheets-heading">
              Courtroom Argument Sheets
            </h2>
            <span className="count-pill">{sheets.length}</span>
          </div>
          <button
            type="button"
            className="btn-section-action"
            onClick={() => onOpenArguments(null)}
          >
            + New Argument Session
          </button>
        </div>

        <div className="case-arg-sheets-list">
          {sheets.length > 0 ? (
            sheets.map((sheet) => (
              <button
                key={sheet.sheetId}
                type="button"
                className="case-list-item-row arg-sheet-item-row"
                onClick={() => onOpenArguments(sheet)}
              >
                <div
                  className="item-primary-text"
                  style={{ display: 'flex', alignItems: 'center', gap: '8px' }}
                >
                  <span className="arg-version-badge">v{sheet.version || 1}</span>
                  <span className="arg-sheet-title">
                    {sheet.title || `Argument Sheet v${sheet.version || 1}`}
                  </span>
                  {sheet.stale && <span className="arg-stale-tag">Needs Refresh</span>}
                </div>
                <div className="item-secondary-sub">
                  {sheet.updatedAt
                    ? `Updated ${formatDateShort(sheet.updatedAt)}`
                    : 'Ready for hearing'}{' '}
                  · Courtroom Dossier
                </div>
              </button>
            ))
          ) : (
            <div className="case-empty-column-box">
              <p className="case-empty-column-text">
                No courtroom argument sheets generated for this Matter yet.
              </p>
              <button
                type="button"
                className="btn-empty-start-chat"
                onClick={() => onOpenArguments(null)}
              >
                + Prepare Arguments
              </button>
            </div>
          )}
        </div>
      </section>

      {/* ─── AUTHORITIES ─── */}
      <section className="case-file-section authorities-section" aria-labelledby="auth-heading">
        <div className="case-section-header">
          <div className="col-title-group">
            <h2 className="col-title" id="auth-heading">
              Authorities
            </h2>
            <span className="count-pill">{authorities.length}</span>
          </div>
        </div>

        <div className="case-authorities-list">
          {authorities.length > 0 ? (
            authorities.map((authority) => (
              <button
                key={authority.authorityId}
                type="button"
                className="case-list-item-row authority-item-row"
                onClick={() => setOpenAuthorityId(authority.authorityId)}
              >
                <div className="item-primary-text">
                  {authority.caseTitle || authority.authorityId}
                </div>
                <div className="item-secondary-sub">
                  {[authority.courtName, authority.judgmentDate, authority.primaryCitation]
                    .filter(Boolean)
                    .join(' · ')}
                </div>
              </button>
            ))
          ) : (
            <div className="case-empty-column-box authorities-empty-box">
              <p className="case-empty-column-text">No saved authorities in this Matter yet.</p>
            </div>
          )}
        </div>
      </section>

      <AuthorityDrawer
        workspaceId={workspaceId}
        authorityId={openAuthorityId}
        onClose={() => setOpenAuthorityId(null)}
      />
    </div>
  );
}
