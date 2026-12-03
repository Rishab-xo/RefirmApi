'use client';

import { useAuth, useClerk } from '@clerk/nextjs';
import { AlertTriangle, Briefcase, Check, Copy, FileDown, Loader2, RotateCcw } from 'lucide-react';
import { useRouter } from 'next/navigation';
import { useState } from 'react';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { downloadBlob } from '@/lib/download';
import { exportBriefPdf } from '@/lib/intake/api';
import { parseBriefAssumptions } from '@/lib/intake/parseBrief';
import { createQuickConsult } from '@/lib/workspaces/api';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import { useToast } from '@/components/ui/Toast';

interface LegalBriefViewerProps {
  brief: string;
  onRestart: () => void;
}

export function LegalBriefViewer({ brief, onRestart }: LegalBriefViewerProps) {
  const client = useApiClient();
  const router = useRouter();
  const { isSignedIn } = useAuth();
  const clerk = useClerk();
  const showToast = useToast();
  const { copy, copiedKey } = useCopyToClipboard();

  const [isExporting, setIsExporting] = useState(false);
  const [isOpeningWorkspace, setIsOpeningWorkspace] = useState(false);
  const [exportError, setExportError] = useState<string | null>(null);

  const { assumptions, body } = parseBriefAssumptions(brief);

  const handleOpenWorkspace = async () => {
    if (!isSignedIn) {
      // Sign in as a modal so the generated brief stays on screen.
      clerk.openSignIn();
      return;
    }
    setIsOpeningWorkspace(true);
    try {
      const workspace = await createQuickConsult(client, 'CLAIMANT_PETITIONER');
      router.push(`/workspaces/${encodeURIComponent(workspace.workspaceId)}`);
    } catch (error) {
      showToast(`Could not open a workspace. ${getErrorMessage(error)}`);
      setIsOpeningWorkspace(false);
    }
  };

  const handleExportPdf = async () => {
    setIsExporting(true);
    setExportError(null);
    try {
      const pdf = await exportBriefPdf(client, brief);
      downloadBlob(pdf, `Refirm_Legal_Strategy_${new Date().toISOString().slice(0, 10)}.pdf`);
    } catch (error) {
      setExportError(getErrorMessage(error));
    } finally {
      setIsExporting(false);
    }
  };

  return (
    <div className="legal-brief-viewer fade-in">
      <div className="brief-action-bar">
        <div className="brief-title-meta">
          <span className="brief-status-tag">Status: Triage &amp; Strategy Complete</span>
        </div>

        <div className="brief-action-buttons">
          <button
            type="button"
            className="brief-btn brief-btn-primary"
            onClick={handleOpenWorkspace}
            disabled={isOpeningWorkspace}
          >
            {isOpeningWorkspace ? (
              <Loader2 size={15} className="spin" aria-hidden="true" />
            ) : (
              <Briefcase size={15} aria-hidden="true" />
            )}
            <span>{isOpeningWorkspace ? 'Opening…' : 'Open in Legal Workspace'}</span>
          </button>

          <button
            type="button"
            className="brief-btn brief-btn-secondary"
            onClick={() => copy(brief, 'Copied the legal assessment', 'brief')}
          >
            {copiedKey === 'brief' ? (
              <Check size={15} aria-hidden="true" />
            ) : (
              <Copy size={15} aria-hidden="true" />
            )}
            <span>{copiedKey === 'brief' ? 'Copied' : 'Copy to Clipboard'}</span>
          </button>

          <button
            type="button"
            className="brief-btn brief-btn-secondary"
            onClick={handleExportPdf}
            disabled={isExporting}
          >
            {isExporting ? (
              <Loader2 size={15} className="spin" aria-hidden="true" />
            ) : (
              <FileDown size={15} aria-hidden="true" />
            )}
            <span>{isExporting ? 'Preparing PDF…' : 'Export PDF'}</span>
          </button>

          <button type="button" className="brief-btn brief-btn-secondary" onClick={onRestart}>
            <RotateCcw size={15} aria-hidden="true" />
            <span>Start New Case</span>
          </button>
        </div>
      </div>

      {exportError && (
        <div className="search-error-banner" role="alert">
          <span>PDF export failed: {exportError}</span>
        </div>
      )}

      {assumptions && (
        <section className="assumptions-warning-card" aria-labelledby="assumptions-title">
          <div className="assumptions-card-header">
            <AlertTriangle size={22} className="assumptions-icon-badge" aria-hidden="true" />
            <div>
              <h3 className="assumptions-title" id="assumptions-title">
                Important Statutory Assumptions Made
              </h3>
              <p className="assumptions-subtitle">
                Some jurisdictional facts were missing, so the assessment relies on these
                assumptions. Check them before relying on the brief.
              </p>
            </div>
          </div>
          <div className="assumptions-body" style={{ whiteSpace: 'pre-line' }}>
            {assumptions}
          </div>
        </section>
      )}

      <article className="brief-paper-container" aria-label="Legal assessment">
        <div className="brief-paper-header">
          <span>Refirm Legal Drafting Engine</span>
          <span className="confidential-seal">Informational only — not legal advice</span>
        </div>
        <div className="markdown-content">
          <SafeMarkdown>{body}</SafeMarkdown>
        </div>
      </article>
    </div>
  );
}
