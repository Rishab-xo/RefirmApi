'use client';

import { AlertTriangle, Check, Copy, Download, RotateCcw } from 'lucide-react';
import { Component, type ErrorInfo, type ReactNode } from 'react';
import { Button } from '@/components/ui/Button';
import { sanitizeDocxFilename } from '../lib/docxExport';
import {
  extractPlainTextFromJson,
  loadRecoveryRecord,
  loadVersionSnapshots,
} from '../lib/draftStorage';

export interface EmergencyRecoverySnapshot {
  contentJson?: unknown;
  plainText?: string;
  html?: string;
}

export interface EditorErrorBoundaryProps {
  draftId?: string;
  title?: string;
  getEmergencySnapshot?: () => EmergencyRecoverySnapshot | null;
  onReset?: () => void;
  children: ReactNode;
}

interface EditorErrorBoundaryState {
  hasError: boolean;
  errorMessage: string;
  copiedPlainText: boolean;
}

/**
 * Catches runtime crashes inside the Tiptap/ProseMirror workbench without taking down
 * the page shell, offering one-click JSON recovery download, plain-text copy, and reset.
 */
export class EditorErrorBoundary extends Component<
  EditorErrorBoundaryProps,
  EditorErrorBoundaryState
> {
  override state: EditorErrorBoundaryState = {
    hasError: false,
    errorMessage: '',
    copiedPlainText: false,
  };

  static getDerivedStateFromError(error: unknown): Partial<EditorErrorBoundaryState> {
    return {
      hasError: true,
      errorMessage:
        error instanceof Error && error.message
          ? error.message
          : 'An unexpected error interrupted the document editor.',
    };
  }

  private copyTimer: ReturnType<typeof setTimeout> | null = null;
  private revokeTimer: ReturnType<typeof setTimeout> | null = null;

  override componentWillUnmount(): void {
    if (this.copyTimer) clearTimeout(this.copyTimer);
    if (this.revokeTimer) clearTimeout(this.revokeTimer);
  }

  override componentDidCatch(error: Error, info: ErrorInfo): void {
    console.error('[RefirmDraftEditor] Render error caught by EditorErrorBoundary:', {
      error,
      componentStack: info.componentStack,
    });
  }

  private resolveRecoveryData() {
    const draftId = this.props.draftId || 'default-draft';
    const liveSnapshot = this.props.getEmergencySnapshot?.() ?? null;
    const localRecovery = loadRecoveryRecord(draftId);
    const latestVersion = loadVersionSnapshots(draftId)[0] ?? null;

    const plainText =
      liveSnapshot?.plainText ||
      localRecovery?.payload?.plainText ||
      extractPlainTextFromJson(localRecovery?.payload?.contentJson) ||
      latestVersion?.plainText ||
      '';

    return {
      draftId,
      title: this.props.title || localRecovery?.payload?.title || 'Untitled Legal Draft',
      exportedAt: new Date().toISOString(),
      errorMessage: this.state.errorMessage,
      liveSnapshot,
      localRecovery,
      latestVersion,
      plainText,
    };
  }

  private handleDownloadRecoveryJson = () => {
    const recovery = this.resolveRecoveryData();
    const payload = JSON.stringify(recovery, null, 2);
    const blob = new Blob([payload], { type: 'application/json;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `${sanitizeDocxFilename(recovery.title).replace(/\.docx$/i, '')}-recovery.json`;
    document.body.appendChild(link);
    link.click();
    link.remove();
    if (this.revokeTimer) clearTimeout(this.revokeTimer);
    this.revokeTimer = setTimeout(() => URL.revokeObjectURL(url), 1000);
  };

  private handleCopyPlainText = async () => {
    const { plainText } = this.resolveRecoveryData();
    if (!plainText.trim()) return;
    try {
      await navigator.clipboard?.writeText(plainText);
      this.setState({ copiedPlainText: true });
      if (this.copyTimer) clearTimeout(this.copyTimer);
      this.copyTimer = setTimeout(() => {
        this.setState({ copiedPlainText: false });
      }, 2500);
    } catch {
      // Clipboard write may fail in restricted browser contexts; Download JSON remains available.
    }
  };

  private handleReloadEditor = () => {
    this.setState({ hasError: false, errorMessage: '', copiedPlainText: false });
    this.props.onReset?.();
  };

  override render() {
    if (!this.state.hasError) {
      return this.props.children;
    }

    return (
      <div
        role="alert"
        className="flex flex-1 items-center justify-center bg-[#FAF6F2] p-6 text-[#111110]"
      >
        <div className="w-full max-w-lg rounded-2xl border border-[#E7E7E4] bg-white p-6 shadow-sm">
          <div className="flex items-start gap-3">
            <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-amber-100 text-[#963417]">
              <AlertTriangle size={20} aria-hidden="true" />
            </div>
            <div className="min-w-0">
              <h2 className="text-base font-semibold text-[#111110]">
                The document editor hit a rendering error
              </h2>
              <p className="mt-1 text-xs leading-relaxed text-[#3A3A3A]/80">
                Your recent changes remain preserved in local browser recovery storage. Download a
                recovery snapshot or copy plain text before reloading the editor.
              </p>
            </div>
          </div>

          {this.state.errorMessage && (
            <div className="mt-4 rounded-xl border border-[#E7E7E4] bg-[#FAF6F2] px-3 py-2 font-mono text-[11.5px] break-words text-[#3A3A3A]">
              {this.state.errorMessage}
            </div>
          )}

          <div className="mt-5 flex flex-wrap items-center gap-2">
            <Button variant="primary" size="sm" onClick={this.handleReloadEditor}>
              <RotateCcw size={14} aria-hidden="true" />
              <span>Reload Editor</span>
            </Button>
            <Button variant="secondary" size="sm" onClick={this.handleDownloadRecoveryJson}>
              <Download size={14} aria-hidden="true" />
              <span>Download Recovery JSON</span>
            </Button>
            <Button variant="ghost" size="sm" onClick={() => void this.handleCopyPlainText()}>
              {this.state.copiedPlainText ? (
                <>
                  <Check size={14} aria-hidden="true" />
                  <span>Copied Plain Text</span>
                </>
              ) : (
                <>
                  <Copy size={14} aria-hidden="true" />
                  <span>Copy Plain Text</span>
                </>
              )}
            </Button>
          </div>
        </div>
      </div>
    );
  }
}
