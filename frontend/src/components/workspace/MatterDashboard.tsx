'use client';

import { Calendar, RefreshCw } from 'lucide-react';
import { useCallback, useRef, useState, type ChangeEvent } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card, SectionHeader } from '@/components/ui/Card';
import { PageHeader } from '@/components/ui/PageHeader';
import { AdvocacyIcon } from '@/components/ui/RefirmIcons';
import { StateView } from '@/components/ui/StateView';
import { useToast } from '@/components/ui/Toast';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { getMatterDashboard, uploadDocument } from '@/lib/workspaces/api';
import type { LegalWorkspace, MatterArgumentSheetSummary } from '@/lib/workspaces/types';
import { PDF_ACCEPT, validatePdfUpload } from '@/lib/workspaces/upload';
import { formatDateShort } from '@/lib/workspaces/view';
import { AuthorityDrawer } from './AuthorityDrawer';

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
    return <StateView kind="loading" title="Loading case file…" />;
  }

  if (error || !dashboard) {
    return (
      <div className="mx-auto max-w-[1200px] px-4 py-8 sm:px-6">
        <Card>
          <StateView
            kind="error"
            title="Could not load matter"
            text={error ?? 'This matter could not be loaded.'}
            action={
              <Button variant="secondary" size="sm" onClick={reload}>
                <RefreshCw size={14} aria-hidden="true" />
                <span>Retry</span>
              </Button>
            }
          />
        </Card>
      </div>
    );
  }

  const chats = dashboard.chats;
  const files = dashboard.files;
  const sheets = dashboard.argumentSheets;
  const authorities = dashboard.authorities;
  const courtCases = dashboard.courtCasesTracked;

  return (
    <div className="mx-auto flex max-w-[1200px] flex-col gap-6 px-4 py-8 sm:px-6">
      <input
        ref={fileInputRef}
        type="file"
        accept={PDF_ACCEPT}
        hidden
        onChange={handleFileChange}
      />

      <PageHeader
        eyebrow="Matter Case File"
        title={workspace.title || 'Untitled Matter'}
        subtitle={
          <span className="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm text-[#3A3A3A]/75">
            <span>
              {chats.length} chat{chats.length !== 1 ? 's' : ''} · {files.length} file
              {files.length !== 1 ? 's' : ''}
            </span>
            {workspace.createdAt && (
              <>
                <span aria-hidden="true">·</span>
                <span>Created {formatDateShort(workspace.createdAt)}</span>
              </>
            )}
            {workspace.updatedAt && (
              <>
                <span aria-hidden="true">·</span>
                <span>Updated {formatDateShort(workspace.updatedAt)}</span>
              </>
            )}
          </span>
        }
        actions={
          <Button variant="primary" size="md" onClick={onStartChat}>
            <span>New chat with matter</span>
          </Button>
        }
        className="mb-0"
      />

      {/* ─── COURT CASES ─── */}
      <Card>
        <SectionHeader
          headingId="court-cases-heading"
          title="Court cases"
          badge={courtCases.length > 0 ? <Badge variant="warning">Demo data</Badge> : undefined}
          action={
            <Button variant="ghost" size="sm" disabled title="Coming soon">
              <span>+ Track a case</span>
              <Badge variant="neutral">Coming soon</Badge>
            </Button>
          }
        />

        {courtCases.length > 0 ? (
          <div className="flex flex-col gap-3">
            {courtCases.map((courtCase, index) => (
              <div
                key={courtCase.cnrNumber ?? index}
                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[#E7E7E4] bg-[#FAF9F6] p-3.5"
              >
                <div className="flex flex-wrap items-center gap-2">
                  {courtCase.cnrNumber && <Badge variant="accent">{courtCase.cnrNumber}</Badge>}
                  <h3 className="text-base font-semibold text-[#111110]">{courtCase.courtName}</h3>
                </div>
                {courtCase.nextHearingDate && (
                  <Badge variant="neutral">
                    <Calendar size={12} aria-hidden="true" />
                    <span>Next: {courtCase.nextHearingDate}</span>
                  </Badge>
                )}
              </div>
            ))}
          </div>
        ) : (
          <div className="rounded-xl border border-[#E7E7E4]/80 bg-[#FAF9F6] px-4 py-3 text-sm text-[#3A3A3A]/75">
            No linked court cases in this Matter yet.
          </div>
        )}
      </Card>

      {/* ─── CHATS & FILES ─── */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
        <Card>
          <SectionHeader
            headingId="chats-heading"
            title="Chats"
            badge={<Badge variant="neutral">{chats.length}</Badge>}
            action={
              <Button variant="ghost" size="sm" onClick={onStartChat}>
                + New
              </Button>
            }
          />

          {chats.length > 0 ? (
            <div className="flex flex-col divide-y divide-gray-100">
              {chats.map((chat) => (
                <button
                  key={chat.chatThreadId}
                  type="button"
                  className="list-row flex-col items-start text-left"
                  onClick={() => onOpenChat(chat.chatThreadId)}
                >
                  <div className="text-base font-semibold text-gray-900">
                    {chat.title || 'Discussion'}
                  </div>
                  <div className="text-xs text-gray-500">
                    {chat.subtitleBadges.join(' · ')}
                    {chat.updatedAt ? ` · ${formatDateShort(chat.updatedAt)}` : ''}
                  </div>
                </button>
              ))}
            </div>
          ) : (
            <StateView
              kind="empty"
              compact
              title="No chats yet"
              text="No chats in this Matter yet."
              action={
                <Button variant="secondary" size="sm" onClick={onStartChat}>
                  + Start a chat
                </Button>
              }
            />
          )}
        </Card>

        <Card>
          <SectionHeader
            headingId="files-heading"
            title="Files"
            badge={<Badge variant="neutral">{files.length}</Badge>}
            action={
              <Button
                variant="ghost"
                size="sm"
                onClick={() => fileInputRef.current?.click()}
                disabled={isUploading}
              >
                {isUploading ? 'Uploading…' : '+ Upload'}
              </Button>
            }
          />

          {files.length > 0 ? (
            <div className="flex flex-col divide-y divide-gray-100">
              {files.map((file) => (
                <button
                  key={file.documentId}
                  type="button"
                  className="list-row flex-col items-start text-left"
                  onClick={() => onOpenDocument(file.documentId)}
                >
                  <div className="text-base font-semibold text-gray-900">
                    {file.fileName || 'Document'}
                  </div>
                  <div className="text-xs text-gray-500">
                    {file.totalPages} page{file.totalPages !== 1 ? 's' : ''}
                    {file.ingestionStatus !== 'READY'
                      ? ` · ${file.ingestionStatus.replace(/_/g, ' ').toLowerCase()}`
                      : ''}
                  </div>
                </button>
              ))}
            </div>
          ) : (
            <StateView
              kind="empty"
              compact
              title="No files yet"
              text="No files in this Matter."
              action={
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={() => fileInputRef.current?.click()}
                  disabled={isUploading}
                >
                  {isUploading ? 'Uploading…' : '+ Upload PDF'}
                </Button>
              }
            />
          )}
        </Card>
      </div>

      {/* ─── ARGUMENT SHEETS ─── */}
      <Card>
        <SectionHeader
          headingId="sheets-heading"
          title={
            <span className="inline-flex items-center gap-2">
              <AdvocacyIcon size={16} className="text-accent-600" aria-hidden="true" />
              <span>Courtroom argument sheets</span>
            </span>
          }
          badge={<Badge variant="neutral">{sheets.length}</Badge>}
          action={
            <Button variant="ghost" size="sm" onClick={() => onOpenArguments(null)}>
              + New argument session
            </Button>
          }
        />

        {sheets.length > 0 ? (
          <div className="flex flex-col divide-y divide-gray-100">
            {sheets.map((sheet) => (
              <button
                key={sheet.sheetId}
                type="button"
                className="list-row flex-col items-start text-left"
                onClick={() => onOpenArguments(sheet)}
              >
                <div className="flex flex-wrap items-center gap-2">
                  <Badge variant="accent">v{sheet.version || 1}</Badge>
                  <span className="text-base font-semibold text-gray-900">
                    {sheet.title || `Argument Sheet v${sheet.version || 1}`}
                  </span>
                  {sheet.stale && <Badge variant="danger">Needs Refresh</Badge>}
                </div>
                <div className="text-xs text-gray-500">
                  {sheet.updatedAt
                    ? `Updated ${formatDateShort(sheet.updatedAt)}`
                    : 'Ready for hearing'}{' '}
                  · Courtroom Dossier
                </div>
              </button>
            ))}
          </div>
        ) : (
          <StateView
            kind="empty"
            compact
            title="No argument sheets yet"
            text="No courtroom argument sheets generated for this Matter yet."
            action={
              <Button variant="secondary" size="sm" onClick={() => onOpenArguments(null)}>
                + Prepare Arguments
              </Button>
            }
          />
        )}
      </Card>

      {/* ─── AUTHORITIES ─── */}
      <Card>
        <SectionHeader
          headingId="auth-heading"
          title="Authorities"
          badge={<Badge variant="neutral">{authorities.length}</Badge>}
        />

        {authorities.length > 0 ? (
          <div className="flex flex-col divide-y divide-gray-100">
            {authorities.map((authority) => (
              <button
                key={authority.authorityId}
                type="button"
                className="list-row flex-col items-start text-left"
                onClick={() => setOpenAuthorityId(authority.authorityId)}
              >
                <div className="text-base font-semibold text-gray-900">
                  {authority.caseTitle || authority.authorityId}
                </div>
                <div className="text-xs text-gray-500">
                  {[authority.courtName, authority.judgmentDate, authority.primaryCitation]
                    .filter(Boolean)
                    .join(' · ')}
                </div>
              </button>
            ))}
          </div>
        ) : (
          <StateView
            kind="empty"
            compact
            title="No saved authorities"
            text="No saved authorities in this Matter yet."
          />
        )}
      </Card>

      <AuthorityDrawer
        workspaceId={workspaceId}
        authorityId={openAuthorityId}
        onClose={() => setOpenAuthorityId(null)}
      />
    </div>
  );
}
