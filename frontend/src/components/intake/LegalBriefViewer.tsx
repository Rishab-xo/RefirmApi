'use client';

import { useAuth, useClerk } from '@clerk/nextjs';
import { AlertTriangle, Check, Copy, FileDown, Loader2, RotateCcw } from 'lucide-react';
import { useRouter } from 'next/navigation';
import { useState } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { MatterDossierIcon } from '@/components/ui/RefirmIcons';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import { useToast } from '@/components/ui/Toast';
import { useCopyToClipboard } from '@/hooks/useCopyToClipboard';
import { getErrorMessage, useApiClient } from '@/lib/api';
import { downloadBlob } from '@/lib/download';
import { exportBriefPdf } from '@/lib/intake/api';
import { parseBriefAssumptions } from '@/lib/intake/parseBrief';
import { createQuickConsult, submitWorkspacePrompt } from '@/lib/workspaces/api';

interface LegalBriefViewerProps {
  brief: string;
  narrative: string;
  onRestart: () => void;
}

export function LegalBriefViewer({ brief, narrative, onRestart }: LegalBriefViewerProps) {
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
      if (narrative.trim()) {
        await submitWorkspacePrompt(client, workspace.workspaceId, {
          promptText: narrative.trim(),
          executionMode: 'AUTO',
          responseLanguage: 'English',
          temporary: false,
        });
      }
      router.push(`/workspaces/${encodeURIComponent(workspace.workspaceId)}?tab=chat`);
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
    <div className="fade-in flex flex-col gap-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <Badge variant="success">Status: Triage &amp; Strategy Complete</Badge>

        <div className="flex flex-wrap items-center gap-2">
          <Button
            variant="primary"
            size="sm"
            onClick={handleOpenWorkspace}
            disabled={isOpeningWorkspace}
          >
            {isOpeningWorkspace ? (
              <Loader2 size={14} className="spin" aria-hidden="true" />
            ) : (
              <MatterDossierIcon size={14} aria-hidden="true" />
            )}
            <span>{isOpeningWorkspace ? 'Continuing…' : 'Continue in workspace'}</span>
          </Button>

          <Button
            variant="secondary"
            size="sm"
            onClick={() => copy(brief, 'Copied the legal assessment', 'brief')}
          >
            {copiedKey === 'brief' ? (
              <Check size={14} aria-hidden="true" />
            ) : (
              <Copy size={14} aria-hidden="true" />
            )}
            <span>{copiedKey === 'brief' ? 'Copied' : 'Copy brief'}</span>
          </Button>

          <Button variant="secondary" size="sm" onClick={handleExportPdf} disabled={isExporting}>
            {isExporting ? (
              <Loader2 size={14} className="spin" aria-hidden="true" />
            ) : (
              <FileDown size={14} aria-hidden="true" />
            )}
            <span>{isExporting ? 'Preparing PDF…' : 'Export PDF'}</span>
          </Button>

          <Button variant="ghost" size="sm" onClick={onRestart}>
            <RotateCcw size={14} aria-hidden="true" />
            <span>Start new case</span>
          </Button>
        </div>
      </div>

      {exportError && (
        <div
          className="rounded-md border border-danger-600/20 bg-danger-50 px-4 py-3 text-sm font-medium text-danger-700"
          role="alert"
        >
          PDF export failed: {exportError}
        </div>
      )}

      {assumptions && (
        <section
          className="rounded-lg border border-warning-700/25 bg-warning-50 p-5"
          aria-labelledby="assumptions-title"
        >
          <div className="mb-3 flex items-start gap-3">
            <AlertTriangle
              size={20}
              className="mt-0.5 shrink-0 text-warning-700"
              aria-hidden="true"
            />
            <div>
              <h2 className="text-lg font-semibold text-gray-900" id="assumptions-title">
                Important Statutory Assumptions Made
              </h2>
              <p className="text-sm text-warning-700">
                Some jurisdictional facts were missing, so the assessment relies on these
                assumptions. Check them before relying on the brief.
              </p>
            </div>
          </div>
          <div className="text-base leading-normal whitespace-pre-line text-gray-800">
            {assumptions}
          </div>
        </section>
      )}

      <article className="paper" aria-label="Legal assessment">
        <div className="mb-5 flex flex-wrap items-center justify-between gap-2 border-b border-gray-200 pb-3 text-xs font-semibold text-gray-500">
          <span>Refirm Legal Drafting Engine</span>
          <Badge variant="neutral">Informational only — not legal advice</Badge>
        </div>
        <div className="prose max-w-none text-base leading-relaxed text-gray-800 [&_h1]:mt-6 [&_h1]:mb-3 [&_h1]:text-xl [&_h1]:font-bold [&_h1]:text-gray-900 [&_h2]:mt-5 [&_h2]:mb-2 [&_h2]:text-lg [&_h2]:font-semibold [&_h2]:text-gray-900 [&_h3]:mt-4 [&_h3]:mb-2 [&_h3]:text-md [&_h3]:font-semibold [&_h3]:text-gray-900 [&_li]:mb-1.5 [&_ol]:mb-3 [&_ol]:list-decimal [&_ol]:pl-5 [&_p]:mb-3 [&_strong]:font-semibold [&_strong]:text-gray-900 [&_ul]:mb-3 [&_ul]:list-disc [&_ul]:pl-5">
          <SafeMarkdown>{body}</SafeMarkdown>
        </div>
      </article>
    </div>
  );
}
