'use client';

import {
  ArrowLeft,
  Check,
  ChevronDown,
  Download,
  FileDown,
  FileText,
  GitCompare,
  History,
  ListTree,
  Loader2,
  MessageSquare,
  PenLine,
  Printer,
  RefreshCw,
  Save,
  Settings2,
  SlidersHorizontal,
  Sparkles,
  Upload,
} from 'lucide-react';
import type { ReactNode } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { DropdownMenu, type DropdownMenuItem } from '@/components/ui/DropdownMenu';
import { MatterDossierIcon } from '@/components/ui/RefirmIcons';
import { cn } from '@/lib/cn';
import type {
  CollaborationActiveUser,
  CollaborationConnectionStatus,
} from '../hooks/useCollaboration';
import type { DraftStatus, SaveStatus } from '../types/persistence';

export type RightWorkbenchPanel = 'ai' | 'bundle' | 'history' | 'comments' | null;

interface TopActionBarProps {
  title: string;
  onTitleChange?: (title: string) => void;
  statusLabel?: string;
  draftStatus?: DraftStatus;
  onDraftStatusChange?: (status: DraftStatus) => void;
  saveStatus?: SaveStatus;
  lastSavedAt?: Date | null;
  saveError?: string | null;
  onRetrySave?: () => void;
  isDirty: boolean;
  isSaving?: boolean;
  isImporting?: boolean;
  isExporting?: boolean;
  onBack?: () => void;
  onSave?: () => void;
  onImport?: () => void;
  onExportDocx?: () => void;
  onExportPdf?: () => void;
  onPrintPreview?: () => void;
  extraExportItems?: DropdownMenuItem[];
  onExport?: () => void;
  activeRightPanel?: RightWorkbenchPanel;
  onToggleRightPanel?: (panel: Exclude<RightWorkbenchPanel, null>) => void;
  caseBundleCount?: number;
  versionCount?: number;
  openCommentCount?: number;
  collabEnabled?: boolean;
  collabStatus?: CollaborationConnectionStatus;
  collabUsers?: CollaborationActiveUser[];
  onAskAi?: () => void;
  askAiOpen?: boolean;
  suggestingMode?: boolean;
  onToggleSuggestingMode?: () => void;
  pendingSuggestionCount?: number;
  outlineOpen?: boolean;
  onToggleOutline?: () => void;
  onOpenPageSetup?: () => void;
  /** Optional custom controls (e.g. Authorities toggle, Copy). */
  extraRightControls?: ReactNode;
}

function formatSavedAgo(date: Date | null | undefined): string {
  if (!date) return '';
  const diffSec = Math.max(0, Math.round((Date.now() - date.getTime()) / 1000));
  if (diffSec < 45) return ' · Just now';
  const diffMin = Math.round(diffSec / 60);
  if (diffMin < 60) return ` · ${diffMin}m ago`;
  const diffHr = Math.round(diffMin / 60);
  return ` · ${diffHr}h ago`;
}

/**
 * Document workbench header: back button, editable title, save state, and legal action controls.
 */
export function TopActionBar({
  title,
  onTitleChange,
  statusLabel = 'Draft',
  draftStatus,
  onDraftStatusChange,
  saveStatus,
  lastSavedAt,
  saveError,
  onRetrySave,
  isDirty,
  isSaving = false,
  isImporting = false,
  isExporting = false,
  onBack,
  onSave,
  onImport,
  onExportDocx,
  onExportPdf,
  onPrintPreview,
  extraExportItems,
  onExport,
  activeRightPanel,
  onToggleRightPanel,
  caseBundleCount = 0,
  versionCount = 0,
  openCommentCount = 0,
  collabEnabled = false,
  collabStatus = 'offline',
  collabUsers = [],
  onAskAi,
  askAiOpen = false,
  suggestingMode = false,
  onToggleSuggestingMode,
  pendingSuggestionCount = 0,
  outlineOpen = false,
  onToggleOutline,
  onOpenPageSetup,
  extraRightControls,
}: TopActionBarProps) {
  const effectiveSaveStatus: SaveStatus =
    saveStatus ?? (isSaving ? 'saving' : isDirty ? 'unsaved' : 'saved');
  const aiPanelActive = activeRightPanel === 'ai' || askAiOpen;

  const toolItems: DropdownMenuItem[] = [
    ...(onToggleOutline
      ? [
          {
            key: 'outline',
            label: (
              <span className="inline-flex w-full items-center justify-between gap-2">
                <span className="inline-flex items-center gap-2">
                  <ListTree size={14} className="text-[#963417]" aria-hidden="true" />
                  <span>Document Outline</span>
                </span>
                {outlineOpen && <Check size={13} className="text-[#963417]" aria-hidden="true" />}
              </span>
            ),
            selected: outlineOpen,
            onSelect: onToggleOutline,
          },
        ]
      : []),
    ...(onOpenPageSetup
      ? [
          {
            key: 'page-setup',
            label: (
              <span className="inline-flex items-center gap-2">
                <Settings2 size={14} className="text-[#3A3A3A]" aria-hidden="true" />
                <span>Page Setup &amp; Headers</span>
              </span>
            ),
            onSelect: onOpenPageSetup,
          },
        ]
      : []),
    ...(onImport
      ? [
          {
            key: 'import-docx',
            label: (
              <span className="inline-flex items-center gap-2">
                <Upload size={14} className="text-[#3A3A3A]" aria-hidden="true" />
                <span>{isImporting ? 'Importing…' : 'Import Word (.docx)'}</span>
              </span>
            ),
            onSelect: onImport,
          },
        ]
      : []),
    ...(onToggleRightPanel
      ? [
          {
            key: 'bundle',
            label: (
              <span className="inline-flex w-full items-center justify-between gap-2">
                <span className="inline-flex items-center gap-2">
                  <MatterDossierIcon size={14} className="text-[#963417]" aria-hidden="true" />
                  <span>Case Bundle</span>
                </span>
                {caseBundleCount > 0 && (
                  <span className="rounded-full bg-[#963417]/12 px-1.5 py-0.5 text-[10px] font-bold text-[#963417] tabular-nums">
                    {caseBundleCount}
                  </span>
                )}
              </span>
            ),
            selected: activeRightPanel === 'bundle',
            onSelect: () => onToggleRightPanel('bundle'),
          },
          {
            key: 'history',
            label: (
              <span className="inline-flex w-full items-center justify-between gap-2">
                <span className="inline-flex items-center gap-2">
                  <History size={14} className="text-[#3A3A3A]" aria-hidden="true" />
                  <span>Version History</span>
                </span>
                {versionCount > 0 && (
                  <span className="rounded-full bg-[#E7E7E4] px-1.5 py-0.5 text-[10px] font-bold text-[#232323] tabular-nums">
                    {versionCount}
                  </span>
                )}
              </span>
            ),
            selected: activeRightPanel === 'history',
            onSelect: () => onToggleRightPanel('history'),
          },
          {
            key: 'comments',
            label: (
              <span className="inline-flex w-full items-center justify-between gap-2">
                <span className="inline-flex items-center gap-2">
                  <MessageSquare size={14} className="text-[#3A3A3A]" aria-hidden="true" />
                  <span>Comments</span>
                </span>
                {openCommentCount > 0 && (
                  <span className="rounded-full bg-amber-100 px-1.5 py-0.5 text-[10px] font-bold text-amber-900 tabular-nums">
                    {openCommentCount}
                  </span>
                )}
              </span>
            ),
            selected: activeRightPanel === 'comments',
            onSelect: () => onToggleRightPanel('comments'),
          },
        ]
      : []),
  ];

  const toolsBadgeCount =
    (activeRightPanel === 'bundle' ||
    activeRightPanel === 'history' ||
    activeRightPanel === 'comments' ||
    outlineOpen
      ? 1
      : 0) + openCommentCount;

  const exportItems: DropdownMenuItem[] = [
    ...(onExportDocx
      ? [
          {
            key: 'docx',
            label: (
              <span className="inline-flex items-center gap-2">
                <FileText size={14} className="text-[#963417]" aria-hidden="true" />
                <span>Export as Word (.docx)</span>
              </span>
            ),
            onSelect: onExportDocx,
          },
        ]
      : []),
    ...(onExportPdf
      ? [
          {
            key: 'pdf',
            label: (
              <span className="inline-flex items-center gap-2">
                <FileDown size={14} className="text-[#963417]" aria-hidden="true" />
                <span>Export as Court PDF (.pdf)</span>
              </span>
            ),
            onSelect: onExportPdf,
          },
        ]
      : []),
    ...(onPrintPreview
      ? [
          {
            key: 'print',
            label: (
              <span className="inline-flex items-center gap-2">
                <Printer size={14} className="text-[#3A3A3A]/75" aria-hidden="true" />
                <span>Print Preview</span>
              </span>
            ),
            onSelect: onPrintPreview,
          },
        ]
      : []),
    ...(extraExportItems ?? []),
  ];
  return (
    <header className="flex flex-wrap items-center justify-between gap-2 border-b border-[#E7E7E4]/85 bg-white px-3 py-1.5 sm:px-4">
      <div className="flex min-w-0 flex-1 items-center gap-1.5 sm:gap-2">
        {onBack && (
          <Button variant="ghost" size="sm" onClick={onBack} aria-label="Back to drafts">
            <ArrowLeft size={15} aria-hidden="true" />
            <span className="hidden sm:inline">Drafts</span>
          </Button>
        )}

        <div className="min-w-0 flex-1">
          {onTitleChange ? (
            <input
              type="text"
              aria-label="Document title"
              maxLength={140}
              value={title}
              onChange={(event) => onTitleChange(event.target.value)}
              placeholder="Untitled Document"
              className="w-full min-w-0 truncate rounded-md border border-transparent bg-transparent px-1.5 py-0.5 text-sm font-semibold text-[#111110] outline-none hover:border-[#E7E7E4] focus:border-[#D4D3CE] focus:bg-[#FAF9F6] sm:text-[15px]"
            />
          ) : (
            <h2 className="truncate px-1 text-sm font-semibold text-[#111110] sm:text-[15px]">
              {title || 'Untitled Document'}
            </h2>
          )}
          <p className="flex items-center gap-1 truncate px-1.5 text-[11px] text-[#3A3A3A]/65">
            <span className="hidden sm:inline">Legal Document ·</span>
            {effectiveSaveStatus === 'error' ? (
              <button
                type="button"
                onClick={onRetrySave ?? onSave}
                title={saveError ?? 'Retry save'}
                className="inline-flex items-center gap-1 font-medium text-rose-700 hover:underline"
              >
                <RefreshCw size={10} aria-hidden="true" />
                <span>Save failed · Retry Save</span>
              </button>
            ) : effectiveSaveStatus === 'saving' ? (
              <span className="font-medium text-[#3A3A3A]/80">Saving…</span>
            ) : effectiveSaveStatus === 'unsaved' ? (
              <span className="font-medium text-[#963417]">Unsaved changes</span>
            ) : (
              <span className="text-[#3A3A3A]/65">Saved{formatSavedAgo(lastSavedAt)}</span>
            )}
          </p>
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-1.5">
        {onDraftStatusChange && draftStatus ? (
          <select
            aria-label="Draft status"
            value={draftStatus}
            onChange={(e) => onDraftStatusChange(e.target.value as DraftStatus)}
            className="hidden h-7 rounded-full border border-[#E7E7E4] bg-[#FAF9F6] px-2.5 text-[11.5px] font-medium text-[#232323] outline-none hover:border-[#D4D3CE] focus:border-[#963417] sm:inline-block"
          >
            <option value="Draft">Draft</option>
            <option value="In Review">In Review</option>
            <option value="Final">Final</option>
          </select>
        ) : (
          <Badge variant="neutral" className="hidden sm:inline-flex">
            {statusLabel}
          </Badge>
        )}

        {onToggleSuggestingMode && (
          <button
            type="button"
            aria-pressed={suggestingMode}
            title={
              suggestingMode
                ? 'Suggesting mode active (edits tracked as redlines)'
                : 'Switch to Suggesting mode (track manual edits as redlines)'
            }
            onClick={onToggleSuggestingMode}
            className={cn(
              'inline-flex h-8 items-center gap-1.5 rounded-lg border px-2.5 text-xs font-medium transition-colors',
              suggestingMode
                ? 'border-emerald-300 bg-emerald-50 text-emerald-800 hover:bg-emerald-100'
                : 'border-[#E7E7E4] bg-white text-[#3A3A3A] hover:bg-[#FAF8F5]',
            )}
          >
            {suggestingMode ? (
              <GitCompare size={13} aria-hidden="true" />
            ) : (
              <PenLine size={13} aria-hidden="true" />
            )}
            <span className="hidden md:inline">{suggestingMode ? 'Suggesting' : 'Editing'}</span>
            {pendingSuggestionCount > 0 && (
              <span className="inline-flex h-4 min-w-4 items-center justify-center rounded-full bg-[#963417] px-1 text-[10px] font-bold text-white tabular-nums">
                {pendingSuggestionCount}
              </span>
            )}
          </button>
        )}

        {collabEnabled && (
          <div
            title={`Live collaboration: ${collabStatus} (${collabUsers.length} active)`}
            className="hidden items-center gap-1.5 rounded-full border border-[#E7E7E4] bg-[#FAF9F6] px-2 py-0.5 text-[11px] sm:inline-flex"
          >
            <span
              className={cn(
                'h-2 w-2 rounded-full',
                collabStatus === 'connected'
                  ? 'bg-emerald-500'
                  : collabStatus === 'connecting'
                    ? 'bg-amber-500 animate-pulse'
                    : 'bg-gray-400',
              )}
              aria-hidden="true"
            />
            {collabUsers.length === 0 ? (
              <span className="text-[#3A3A3A]/75 capitalize">{collabStatus}</span>
            ) : (
              <div className="flex items-center -space-x-1">
                {collabUsers.slice(0, 4).map((u) => {
                  const initials = u.name
                    .split(/\s+/)
                    .filter(Boolean)
                    .slice(0, 2)
                    .map((p) => p[0]?.toUpperCase() ?? '')
                    .join('');
                  return (
                    <span
                      key={u.clientId}
                      title={u.name}
                      style={{ backgroundColor: u.color }}
                      className="inline-flex h-5 w-5 items-center justify-center rounded-full border border-white text-[9px] font-bold text-white"
                    >
                      {initials || 'A'}
                    </span>
                  );
                })}
                {collabUsers.length > 4 && (
                  <span className="inline-flex h-5 items-center justify-center rounded-full bg-[#E7E7E4] px-1.5 text-[9.5px] font-semibold text-[#111110]">
                    +{collabUsers.length - 4}
                  </span>
                )}
              </div>
            )}
          </div>
        )}

        {onToggleOutline && (
          <Button
            variant={outlineOpen ? 'primary' : 'ghost'}
            size="sm"
            aria-pressed={outlineOpen}
            title="Toggle Document Outline"
            onClick={onToggleOutline}
            className="hidden 2xl:inline-flex"
          >
            <ListTree size={14} aria-hidden="true" />
            <span>Outline</span>
          </Button>
        )}

        {onOpenPageSetup && (
          <Button
            variant="ghost"
            size="sm"
            title="Page Setup & Headers"
            onClick={onOpenPageSetup}
            className="hidden 2xl:inline-flex"
          >
            <Settings2 size={14} aria-hidden="true" />
            <span>Page Setup</span>
          </Button>
        )}

        {extraRightControls}

        {onImport && (
          <Button
            variant="ghost"
            size="sm"
            disabled={isImporting}
            title="Import Word (.docx)"
            onClick={onImport}
            className="hidden 2xl:inline-flex"
          >
            {isImporting ? (
              <Loader2 size={14} className="animate-spin" aria-hidden="true" />
            ) : (
              <Upload size={14} aria-hidden="true" />
            )}
            <span>{isImporting ? 'Importing…' : 'Import'}</span>
          </Button>
        )}

        {exportItems.length > 0 ? (
          <DropdownMenu
            wrapperClassName="relative"
            triggerLabel="Export document"
            trigger={
              <>
                {isExporting ? (
                  <Loader2 size={14} className="animate-spin" aria-hidden="true" />
                ) : (
                  <Download size={14} aria-hidden="true" />
                )}
                <span className="hidden sm:inline">{isExporting ? 'Exporting…' : 'Export'}</span>
                <ChevronDown size={13} aria-hidden="true" />
              </>
            }
            triggerClassName={cn(
              'btn btn-secondary btn-sm',
              isExporting && 'pointer-events-none opacity-60',
            )}
            menuClassName="absolute top-[calc(100%+6px)] right-0 z-50 min-w-[225px] max-w-[calc(100vw-24px)] rounded-lg border border-[#E7E7E4] bg-white p-1.5 shadow-lg"
            itemClassName="flex w-full items-center rounded-md px-3 py-2 text-left text-[13px] font-medium text-[#111110] hover:bg-[#FAF8F5]"
            items={isExporting ? [] : exportItems}
          />
        ) : (
          onExport && (
            <Button variant="secondary" size="sm" title="Export document" onClick={onExport}>
              <Download size={14} aria-hidden="true" />
              <span className="hidden sm:inline">Export</span>
            </Button>
          )
        )}

        {toolItems.length > 0 && (
          <DropdownMenu
            wrapperClassName="relative 2xl:hidden"
            triggerLabel="Document tools and panels"
            trigger={
              <>
                <SlidersHorizontal size={14} aria-hidden="true" />
                <span className="hidden sm:inline">Tools</span>
                {toolsBadgeCount > 0 && (
                  <span className="inline-flex h-4 min-w-4 items-center justify-center rounded-full bg-[#963417]/12 px-1 text-[10px] font-bold text-[#963417] tabular-nums">
                    {toolsBadgeCount}
                  </span>
                )}
                <ChevronDown size={12} aria-hidden="true" />
              </>
            }
            triggerClassName="btn btn-ghost btn-sm"
            menuClassName="absolute top-[calc(100%+6px)] right-0 z-50 min-w-[230px] max-w-[calc(100vw-24px)] rounded-xl border border-[#E7E7E4] bg-white p-1.5 shadow-lg"
            itemClassName="flex w-full items-center rounded-md px-3 py-2 text-left text-[13px] font-medium text-[#111110] hover:bg-[#FAF8F5]"
            items={toolItems}
          />
        )}

        {onToggleRightPanel && (
          <div className="hidden 2xl:flex 2xl:items-center 2xl:gap-1.5">
            <Button
              variant={activeRightPanel === 'bundle' ? 'primary' : 'ghost'}
              size="sm"
              aria-pressed={activeRightPanel === 'bundle'}
              title="Matter Fields & Case Bundle"
              onClick={() => onToggleRightPanel('bundle')}
            >
              <MatterDossierIcon size={14} aria-hidden="true" />
              <span>Case Bundle</span>
              {caseBundleCount > 0 && (
                <span
                  className={cn(
                    'inline-flex h-4 min-w-4 items-center justify-center rounded-full px-1 text-[10px] font-bold tabular-nums',
                    activeRightPanel === 'bundle'
                      ? 'bg-white/20 text-white'
                      : 'bg-[#963417]/12 text-[#963417]',
                  )}
                >
                  {caseBundleCount}
                </span>
              )}
            </Button>

            <Button
              variant={activeRightPanel === 'history' ? 'primary' : 'ghost'}
              size="sm"
              aria-pressed={activeRightPanel === 'history'}
              title="Version History & Visual Diff"
              onClick={() => onToggleRightPanel('history')}
            >
              <History size={14} aria-hidden="true" />
              <span>History</span>
              {versionCount > 0 && (
                <span
                  className={cn(
                    'inline-flex h-4 min-w-4 items-center justify-center rounded-full px-1 text-[10px] font-bold tabular-nums',
                    activeRightPanel === 'history'
                      ? 'bg-white/20 text-white'
                      : 'bg-[#E7E7E4] text-[#232323]',
                  )}
                >
                  {versionCount}
                </span>
              )}
            </Button>

            <Button
              variant={activeRightPanel === 'comments' ? 'primary' : 'ghost'}
              size="sm"
              aria-pressed={activeRightPanel === 'comments'}
              title="Anchored Inline Comments"
              onClick={() => onToggleRightPanel('comments')}
            >
              <MessageSquare size={14} aria-hidden="true" />
              <span>Comments</span>
              {openCommentCount > 0 && (
                <span
                  className={cn(
                    'inline-flex h-4 min-w-4 items-center justify-center rounded-full px-1 text-[10px] font-bold tabular-nums',
                    activeRightPanel === 'comments'
                      ? 'bg-white/20 text-white'
                      : 'bg-amber-100 text-amber-900',
                  )}
                >
                  {openCommentCount}
                </span>
              )}
            </Button>
          </div>
        )}

        {(onToggleRightPanel || onAskAi) && (
          <Button
            variant={aiPanelActive ? 'primary' : 'secondary'}
            size="sm"
            aria-pressed={aiPanelActive}
            title="Toggle AI Drafting Assistant"
            onClick={() => {
              if (onToggleRightPanel) onToggleRightPanel('ai');
              else onAskAi?.();
            }}
          >
            <Sparkles size={14} aria-hidden="true" />
            <span className="hidden md:inline">Ask AI</span>
          </Button>
        )}

        {(onSave || onRetrySave) && (
          <Button
            variant={
              effectiveSaveStatus === 'unsaved' || effectiveSaveStatus === 'error'
                ? 'primary'
                : 'secondary'
            }
            size="sm"
            disabled={effectiveSaveStatus === 'saving' || effectiveSaveStatus === 'saved'}
            onClick={() => {
              if (onRetrySave && effectiveSaveStatus === 'error') onRetrySave();
              else onSave?.();
            }}
          >
            {effectiveSaveStatus === 'saving' ? (
              <Loader2 size={14} className="animate-spin" aria-hidden="true" />
            ) : effectiveSaveStatus === 'saved' ? (
              <Check size={14} aria-hidden="true" />
            ) : (
              <Save size={14} aria-hidden="true" />
            )}
            <span>
              {effectiveSaveStatus === 'saving'
                ? 'Saving…'
                : effectiveSaveStatus === 'saved'
                  ? 'Saved'
                  : 'Save'}
            </span>
          </Button>
        )}
      </div>
    </header>
  );
}
