'use client';

import {
  ArrowLeft,
  Check,
  ChevronDown,
  FileDown,
  FileText,
  History,
  ListTree,
  Loader2,
  MessageSquare,
  MoreHorizontal,
  PenLine,
  Printer,
  RefreshCw,
  Settings2,
  Sparkles,
  Upload,
} from 'lucide-react';
import { useRef, type ReactNode } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { DropdownMenu, type DropdownMenuItem } from '@/components/ui/DropdownMenu';
import { MatterDossierIcon } from '@/components/ui/RefirmIcons';
import { cn } from '@/lib/cn';
import type {
  CollaborationActiveUser,
  CollaborationConnectionStatus,
} from '../hooks/useCollaboration';
import { useIsNarrowerThan } from '../hooks/useIsNarrowerThan';
import type { DraftStatus, SaveStatus } from '../types/persistence';

export type RightWorkbenchPanel = 'ai' | 'bundle' | 'history' | 'comments' | null;

const DRAFT_STATUSES: readonly DraftStatus[] = ['Draft', 'In Review', 'Final'];

const MENU_CLASS =
  'absolute top-[calc(100%+6px)] right-0 z-50 min-w-[230px] max-w-[calc(100vw-24px)] rounded-lg border border-[#e5e7eb] bg-white p-1 shadow-lg';
const MENU_ITEM_CLASS =
  'flex w-full items-center rounded-md px-3 py-2 text-left text-sm font-medium text-[#111827] hover:bg-[#f8f9fa]';
const MENU_ICON_CLASS = 'shrink-0 text-[#6b7280]';

/** Below this bar width `extraRightControls` move into the More menu (as `extraRightMenuItems`). */
const COMPACT_BAR_WIDTH = 560;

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
  /** Lists `Case bundle` in the More menu (default true). Server drafts pass false. */
  showCaseBundle?: boolean;
  versionCount?: number;
  openCommentCount?: number;
  collabEnabled?: boolean;
  collabStatus?: CollaborationConnectionStatus;
  collabUsers?: CollaborationActiveUser[];
  onAskAi?: () => void;
  askAiOpen?: boolean;
  /** Renders the `Ask AI` assistant toggle (default true). */
  showAskAi?: boolean;
  suggestingMode?: boolean;
  onToggleSuggestingMode?: () => void;
  pendingSuggestionCount?: number;
  outlineOpen?: boolean;
  onToggleOutline?: () => void;
  onOpenPageSetup?: () => void;
  /** Extra items appended to the end of the More (three-dot) menu. */
  moreMenuItems?: DropdownMenuItem[];
  /** Left-side slot rendered after the save status (e.g. a health pill). */
  statusSlot?: ReactNode;
  /** Right-side controls rendered before the Export menu (e.g. Copy). */
  extraRightControls?: ReactNode;
  /**
   * Menu versions of `extraRightControls`. When the bar is too narrow for the controls (a phone,
   * or the editor column squeezed by side panels) they are hidden and these items are listed at
   * the top of the More menu instead.
   */
  extraRightMenuItems?: DropdownMenuItem[];
  /** Right-most slot rendered after the More menu (e.g. a side panel toggle). */
  trailingSlot?: ReactNode;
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

function MenuLabel({
  icon,
  text,
  trailing,
}: {
  icon?: ReactNode;
  text: ReactNode;
  trailing?: ReactNode;
}) {
  return (
    <span className="inline-flex w-full items-center justify-between gap-3">
      <span className="inline-flex min-w-0 items-center gap-2">
        {icon}
        <span className="truncate">{text}</span>
      </span>
      {trailing}
    </span>
  );
}

function CountPill({ count }: { count: number }) {
  if (count <= 0) return null;
  return (
    <span className="rounded-full bg-[#f3f4f6] px-1.5 py-0.5 text-[11px] font-semibold text-[#374151] tabular-nums">
      {count}
    </span>
  );
}

/**
 * Document workbench header: one calm row with back, title, version, save state and slots on
 * the left; Copy, Export and a More menu (all secondary document tools) on the right.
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
  showCaseBundle = true,
  versionCount = 0,
  openCommentCount = 0,
  collabEnabled = false,
  collabStatus = 'offline',
  collabUsers = [],
  onAskAi,
  askAiOpen = false,
  showAskAi = true,
  suggestingMode = false,
  onToggleSuggestingMode,
  pendingSuggestionCount = 0,
  outlineOpen = false,
  onToggleOutline,
  onOpenPageSetup,
  moreMenuItems,
  statusSlot,
  extraRightControls,
  extraRightMenuItems,
  trailingSlot,
}: TopActionBarProps) {
  const headerRef = useRef<HTMLElement>(null);
  const compactBar = useIsNarrowerThan(headerRef, COMPACT_BAR_WIDTH);
  const effectiveSaveStatus: SaveStatus =
    saveStatus ?? (isSaving ? 'saving' : isDirty ? 'unsaved' : 'saved');
  const aiPanelActive = activeRightPanel === 'ai' || askAiOpen;
  const showCollaborators = collabEnabled && collabUsers.length >= 2;

  // ── Export menu: exports first, then Import below a hairline. ──
  const exportItems: DropdownMenuItem[] = [
    ...(onExportPdf
      ? [
          {
            key: 'pdf',
            label: (
              <MenuLabel
                icon={<FileDown size={14} className={MENU_ICON_CLASS} aria-hidden="true" />}
                text="Export as Court PDF (.pdf)"
              />
            ),
            onSelect: onExportPdf,
          },
        ]
      : []),
    ...(onExportDocx
      ? [
          {
            key: 'docx',
            label: (
              <MenuLabel
                icon={<FileText size={14} className={MENU_ICON_CLASS} aria-hidden="true" />}
                text="Export as Word (.docx)"
              />
            ),
            onSelect: onExportDocx,
          },
        ]
      : []),
    ...(extraExportItems ?? []),
    ...(onPrintPreview
      ? [
          {
            key: 'print',
            label: (
              <MenuLabel
                icon={<Printer size={14} className={MENU_ICON_CLASS} aria-hidden="true" />}
                text="Print Preview"
              />
            ),
            onSelect: onPrintPreview,
          },
        ]
      : []),
  ];

  const exportMenuItems: DropdownMenuItem[] = [
    ...exportItems,
    ...(onImport
      ? [
          {
            key: 'import-docx',
            separatorBefore: exportItems.length > 0,
            label: (
              <MenuLabel
                icon={
                  isImporting ? (
                    <Loader2
                      size={14}
                      className={cn(MENU_ICON_CLASS, 'animate-spin')}
                      aria-hidden="true"
                    />
                  ) : (
                    <Upload size={14} className={MENU_ICON_CLASS} aria-hidden="true" />
                  )
                }
                text={isImporting ? 'Importing…' : 'Import Word (.docx)'}
              />
            ),
            onSelect: () => {
              if (!isImporting) onImport();
            },
          },
        ]
      : []),
  ];

  // ── More menu: document tools, then mode and status. ──
  const toolItems: DropdownMenuItem[] = [
    ...(onToggleOutline
      ? [
          {
            key: 'outline',
            label: (
              <MenuLabel
                icon={<ListTree size={14} className={MENU_ICON_CLASS} aria-hidden="true" />}
                text="Outline"
                trailing={
                  outlineOpen ? (
                    <Check size={13} className="text-[#111827]" aria-hidden="true" />
                  ) : undefined
                }
              />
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
              <MenuLabel
                icon={<Settings2 size={14} className={MENU_ICON_CLASS} aria-hidden="true" />}
                text="Page setup"
              />
            ),
            onSelect: onOpenPageSetup,
          },
        ]
      : []),
    ...(onToggleRightPanel
      ? [
          {
            key: 'comments',
            label: (
              <MenuLabel
                icon={<MessageSquare size={14} className={MENU_ICON_CLASS} aria-hidden="true" />}
                text="Comments"
                trailing={<CountPill count={openCommentCount} />}
              />
            ),
            selected: activeRightPanel === 'comments',
            onSelect: () => onToggleRightPanel('comments'),
          },
          {
            key: 'history',
            label: (
              <MenuLabel
                icon={<History size={14} className={MENU_ICON_CLASS} aria-hidden="true" />}
                text="Version history"
                trailing={<CountPill count={versionCount} />}
              />
            ),
            selected: activeRightPanel === 'history',
            onSelect: () => onToggleRightPanel('history'),
          },
          ...(showCaseBundle
            ? [
                {
                  key: 'bundle',
                  label: (
                    <MenuLabel
                      icon={
                        <MatterDossierIcon
                          size={14}
                          className={MENU_ICON_CLASS}
                          aria-hidden="true"
                        />
                      }
                      text="Case bundle"
                      trailing={<CountPill count={caseBundleCount} />}
                    />
                  ),
                  selected: activeRightPanel === 'bundle',
                  onSelect: () => onToggleRightPanel('bundle'),
                },
              ]
            : []),
        ]
      : []),
  ];

  const modeItems: DropdownMenuItem[] = [
    ...(onToggleSuggestingMode
      ? [
          {
            key: 'suggesting-mode',
            label: (
              <MenuLabel
                icon={<PenLine size={14} className={MENU_ICON_CLASS} aria-hidden="true" />}
                text="Suggesting mode"
                trailing={
                  <span className="inline-flex items-center gap-1.5">
                    <CountPill count={pendingSuggestionCount} />
                    {suggestingMode && (
                      <Check size={13} className="text-[#111827]" aria-hidden="true" />
                    )}
                  </span>
                }
              />
            ),
            selected: suggestingMode,
            onSelect: onToggleSuggestingMode,
          },
        ]
      : []),
    ...(onDraftStatusChange && draftStatus
      ? DRAFT_STATUSES.map((status) => ({
          key: `status-${status}`,
          label: (
            <MenuLabel
              icon={
                <span className="inline-flex w-[14px] justify-center" aria-hidden="true">
                  {draftStatus === status && <Check size={13} className="text-[#111827]" />}
                </span>
              }
              text={`Status: ${status}`}
            />
          ),
          selected: draftStatus === status,
          onSelect: () => onDraftStatusChange(status),
        }))
      : []),
  ];

  const extraMoreItems = moreMenuItems ?? [];
  const overflowControlItems = compactBar ? (extraRightMenuItems ?? []) : [];
  const moreItems: DropdownMenuItem[] = [
    ...overflowControlItems,
    ...toolItems.map((item, index) =>
      index === 0 && overflowControlItems.length > 0 ? { ...item, separatorBefore: true } : item,
    ),
    ...modeItems.map((item, index) =>
      index === 0 && toolItems.length > 0 ? { ...item, separatorBefore: true } : item,
    ),
    ...extraMoreItems,
  ];

  return (
    <header
      ref={headerRef}
      className="@container/topbar flex h-[50px] shrink-0 items-center justify-between gap-2 border-b border-[#e5e7eb] bg-white px-3 sm:px-4"
    >
      {/* ── Left: back, title, version, save status, status slot ──
          "Saved · …" follows the bar's own width (container query), not the window's, so it
          drops out when the chat and side panels squeeze the editor column. */}
      <div className="flex min-w-0 flex-1 items-center gap-1.5 sm:gap-2">
        {onBack && (
          <Button variant="ghost" size="sm" onClick={onBack} aria-label="Back to drafts">
            <ArrowLeft size={15} aria-hidden="true" />
            <span className="hidden sm:inline">Drafts</span>
          </Button>
        )}

        <div className="max-w-[420px] min-w-[64px] flex-1">
          {onTitleChange ? (
            <input
              type="text"
              aria-label="Document title"
              maxLength={140}
              value={title}
              title={title || 'Untitled Document'}
              onChange={(event) => onTitleChange(event.target.value)}
              placeholder="Untitled Document"
              className="w-full min-w-0 truncate rounded-md border border-transparent bg-transparent px-1.5 py-0.5 text-sm font-semibold text-[#111827] outline-none hover:border-[#e5e7eb] focus:border-[#d1d5db] focus:bg-[#f8f9fa] sm:text-[15px]"
            />
          ) : (
            <h2
              className="truncate px-1 text-sm font-semibold text-[#111827] sm:text-[15px]"
              title={title || 'Untitled Document'}
            >
              {title || 'Untitled Document'}
            </h2>
          )}
        </div>

        {onToggleRightPanel ? (
          <button
            type="button"
            title="Version history"
            aria-label={`Version ${statusLabel}: open version history`}
            aria-pressed={activeRightPanel === 'history'}
            onClick={() => onToggleRightPanel('history')}
            className={cn(
              'hidden h-6 shrink-0 items-center gap-0.5 rounded-full border px-2 text-xs font-medium tabular-nums transition-colors sm:inline-flex',
              activeRightPanel === 'history'
                ? 'border-[#111827] bg-[#111827] text-white'
                : 'border-[#e5e7eb] bg-white text-[#374151] hover:bg-[#f8f9fa]',
            )}
          >
            <span>{statusLabel}</span>
            <ChevronDown size={12} aria-hidden="true" />
          </button>
        ) : (
          <Badge variant="neutral" className="hidden shrink-0 sm:inline-flex">
            {statusLabel}
          </Badge>
        )}

        <span className="inline-flex shrink-0 items-center text-xs whitespace-nowrap">
          {effectiveSaveStatus === 'error' ? (
            <button
              type="button"
              onClick={onRetrySave ?? onSave}
              title={saveError ?? 'Retry save'}
              className="inline-flex items-center gap-1 font-medium text-rose-700 hover:underline"
            >
              <RefreshCw size={11} aria-hidden="true" />
              <span>Save failed · Retry</span>
            </button>
          ) : effectiveSaveStatus === 'saving' ? (
            <span className="inline-flex items-center gap-1 text-[#6b7280]">
              <Loader2 size={11} className="animate-spin" aria-hidden="true" />
              <span>Saving…</span>
            </span>
          ) : effectiveSaveStatus === 'unsaved' ? (
            onSave ? (
              <button
                type="button"
                onClick={onSave}
                title="Save now (Ctrl+S)"
                className="font-medium text-[#374151] hover:text-[#111827] hover:underline"
              >
                <span className="hidden @lg/topbar:inline">Unsaved · </span>
                Save
              </button>
            ) : (
              <span className="font-medium text-[#374151]">Unsaved changes</span>
            )
          ) : (
            <span className="hidden text-[#6b7280] @3xl/topbar:inline">
              Saved{formatSavedAgo(lastSavedAt)}
            </span>
          )}
        </span>

        {statusSlot}
      </div>

      {/* ── Right: collaborators, Copy, Ask AI, Export, More, trailing slot ── */}
      <div className="flex shrink-0 items-center gap-1.5">
        {showCollaborators && (
          <div
            title={`Live collaboration: ${collabStatus} (${collabUsers.length} active)`}
            className="hidden items-center gap-1.5 sm:inline-flex"
          >
            <span
              className={cn(
                'h-2 w-2 rounded-full',
                collabStatus === 'connected'
                  ? 'bg-emerald-500'
                  : collabStatus === 'connecting'
                    ? 'animate-pulse bg-amber-500'
                    : 'bg-gray-400',
              )}
              aria-hidden="true"
            />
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
                    className="inline-flex h-6 w-6 items-center justify-center rounded-full border-2 border-white text-[9px] font-bold text-white"
                  >
                    {initials || 'A'}
                  </span>
                );
              })}
              {collabUsers.length > 4 && (
                <span className="inline-flex h-6 items-center justify-center rounded-full border-2 border-white bg-[#f3f4f6] px-1.5 text-[9.5px] font-semibold text-[#111827]">
                  +{collabUsers.length - 4}
                </span>
              )}
            </div>
          </div>
        )}

        {!(compactBar && extraRightMenuItems?.length) && extraRightControls}

        {showAskAi && (onToggleRightPanel || onAskAi) && (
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

        {exportMenuItems.length > 0 ? (
          <DropdownMenu
            wrapperClassName="relative"
            triggerLabel="Export or import document"
            trigger={
              <>
                {isExporting || isImporting ? (
                  <Loader2 size={14} className="animate-spin" aria-hidden="true" />
                ) : (
                  <FileDown size={14} className="@lg/topbar:hidden" aria-hidden="true" />
                )}
                <span className={cn(!isExporting && 'hidden @lg/topbar:inline')}>
                  {isExporting ? 'Exporting…' : 'Export'}
                </span>
                <ChevronDown size={13} aria-hidden="true" />
              </>
            }
            triggerClassName={cn(
              'btn btn-primary btn-sm',
              isExporting && 'pointer-events-none opacity-60',
            )}
            menuClassName={MENU_CLASS}
            itemClassName={MENU_ITEM_CLASS}
            items={isExporting ? [] : exportMenuItems}
          />
        ) : (
          onExport && (
            <Button variant="primary" size="sm" title="Export document" onClick={onExport}>
              <span>Export</span>
            </Button>
          )
        )}

        {moreItems.length > 0 && (
          <DropdownMenu
            wrapperClassName="relative"
            triggerLabel="More document actions"
            trigger={<MoreHorizontal size={16} aria-hidden="true" />}
            triggerClassName="btn btn-ghost btn-sm btn-icon"
            menuClassName={MENU_CLASS}
            itemClassName={MENU_ITEM_CLASS}
            selectedClassName="bg-[#f8f9fa]"
            items={moreItems}
          />
        )}

        {trailingSlot}
      </div>
    </header>
  );
}
