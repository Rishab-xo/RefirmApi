'use client';

import { ChevronDown, ChevronUp, Globe, Lock } from 'lucide-react';
import { DropdownMenu } from '@/components/ui/DropdownMenu';
import { MatterDossierIcon } from '@/components/ui/RefirmIcons';
import { cn } from '@/lib/cn';
import type { PromptExecutionMode, WorkspaceSummaryItem } from '@/lib/workspaces/types';
import { PROMPT_MODES, promptModeLabel } from '@/lib/workspaces/view';

function truncate(value: string, max: number): string {
  return value.length > max ? `${value.slice(0, max - 2)}…` : value;
}

const TRIGGER_CLS =
  'inline-flex h-7 items-center gap-1.5 rounded-full border border-[#E7E7E4] bg-[#FAF9F6] px-2.5 text-xs font-medium text-[#3A3A3A] transition-colors hover:border-[#D4D3CE] hover:bg-[#F3F2EF] hover:text-[#111110]';
const POPOVER_BASE_CLS =
  'absolute left-0 z-[100] min-w-[260px] rounded-xl border border-[#E7E7E4] bg-white p-1.5 shadow-lg';
const ITEM_CLS = 'rounded-lg px-3 py-2 text-sm text-[#111110] transition-colors hover:bg-[#F3F2EF]';

interface ModeMenuProps {
  mode: PromptExecutionMode;
  onChange: (mode: PromptExecutionMode) => void;
  triggerClassName?: string;
  /** Optional label override (e.g. 'All' for AUTO inside the Hero composer pill). */
  autoLabel?: string;
  /** Bottom dock opens upward; inline home composer opens downward. */
  opensUp?: boolean;
}

export function ModeMenu({ mode, onChange, triggerClassName, autoLabel, opensUp }: ModeMenuProps) {
  const Chevron = opensUp ? ChevronUp : ChevronDown;
  const currentLabel = mode === 'AUTO' && autoLabel ? autoLabel : promptModeLabel(mode);
  return (
    <DropdownMenu
      wrapperClassName="relative"
      trigger={
        <>
          <span>{currentLabel}</span>
          <Chevron size={12} className="text-[#3A3A3A]/65" aria-hidden="true" />
        </>
      }
      triggerLabel={`Mode: ${currentLabel}`}
      triggerClassName={cn(TRIGGER_CLS, triggerClassName)}
      menuClassName={cn(
        POPOVER_BASE_CLS,
        opensUp ? 'bottom-[calc(100%+8px)]' : 'top-[calc(100%+8px)]',
      )}
      itemClassName={ITEM_CLS}
      selectedClassName="bg-[#963417]/10 text-[#963417]"
      items={PROMPT_MODES.map((option) => ({
        key: option.id,
        label: (
          <div className="flex flex-col">
            <span className="font-semibold">
              {option.id === 'AUTO' && autoLabel ? autoLabel : option.label}
            </span>
            <span className="text-xs text-[#3A3A3A]/75">{option.description}</span>
          </div>
        ),
        selected: option.id === mode,
        onSelect: () => onChange(option.id),
      }))}
    />
  );
}

interface MatterMenuProps {
  workspaces: readonly WorkspaceSummaryItem[];
  selectedTitle: string | null;
  selectedId: string | null;
  onSelect: (workspaceId: string) => void;
  onCreate: () => void;
  triggerClassName?: string;
  opensUp?: boolean;
}

export function MatterMenu({
  workspaces,
  selectedTitle,
  selectedId,
  onSelect,
  onCreate,
  triggerClassName,
  opensUp,
}: MatterMenuProps) {
  const label = selectedTitle ? truncate(selectedTitle, 16) : 'Select Matter';
  const Chevron = opensUp ? ChevronUp : ChevronDown;
  return (
    <DropdownMenu
      wrapperClassName="relative"
      trigger={
        <>
          <MatterDossierIcon size={12} className="text-[#3A3A3A]/70" aria-hidden="true" />
          <span className="max-w-[105px] truncate sm:max-w-[140px]">{label}</span>
          <Chevron size={12} className="text-[#3A3A3A]/65" aria-hidden="true" />
        </>
      }
      triggerLabel={`Matter: ${selectedTitle ?? 'none selected'}`}
      triggerClassName={cn(TRIGGER_CLS, triggerClassName)}
      menuClassName={cn(
        POPOVER_BASE_CLS,
        opensUp ? 'bottom-[calc(100%+8px)]' : 'top-[calc(100%+8px)]',
        'max-h-[280px] min-w-[230px] overflow-y-auto',
      )}
      itemClassName={ITEM_CLS}
      selectedClassName="bg-[#963417]/10 font-semibold text-[#963417]"
      items={[
        {
          key: '__create__',
          label: '+ Create new matter',
          className: 'font-semibold text-[#963417]',
          onSelect: onCreate,
        },
        ...workspaces.map((ws) => ({
          key: ws.workspaceId,
          label: ws.title || 'Untitled Matter',
          selected: ws.workspaceId === selectedId,
          onSelect: () => onSelect(ws.workspaceId),
        })),
      ]}
    />
  );
}

/** Compact response language selector tucked inside composer toolbar. */
export function LanguageMenu({ opensUp }: { opensUp?: boolean }) {
  const Chevron = opensUp ? ChevronUp : ChevronDown;
  return (
    <DropdownMenu
      wrapperClassName="relative"
      trigger={
        <>
          <Globe size={12} className="text-[#3A3A3A]/65" aria-hidden="true" />
          <span className="hidden sm:inline">Response language:</span>
          <span className="font-semibold text-[#111110]">English</span>
          <Chevron size={12} className="text-[#3A3A3A]/65" aria-hidden="true" />
        </>
      }
      triggerLabel="Response language: English"
      triggerClassName={cn(
        TRIGGER_CLS,
        'border-transparent bg-transparent text-[#3A3A3A]/80 hover:border-[#E7E7E4] hover:bg-[#FAF9F6]',
      )}
      menuClassName={cn(
        POPOVER_BASE_CLS,
        opensUp ? 'bottom-[calc(100%+8px)]' : 'top-[calc(100%+8px)]',
        'min-w-[220px]',
      )}
      itemClassName={ITEM_CLS}
      selectedClassName="bg-[#963417]/10 font-semibold text-[#963417]"
      items={[
        {
          key: 'en',
          label: (
            <div className="flex flex-col">
              <span className="font-semibold">English</span>
              <span className="text-xs text-[#3A3A3A]/70">Active response language</span>
            </div>
          ),
          selected: true,
          onSelect: () => {},
        },
      ]}
    />
  );
}

interface TemporaryToggleProps {
  active: boolean;
  onToggle: () => void;
  className?: string;
  iconSize?: number;
}

export function TemporaryToggle({
  active,
  onToggle,
  className,
  iconSize = 12,
}: TemporaryToggleProps) {
  return (
    <button
      type="button"
      className={cn(
        'inline-flex h-7 items-center gap-1.5 rounded-full border px-2.5 text-xs font-medium transition-colors',
        active
          ? 'border-[#963417]/35 bg-[#963417]/10 font-semibold text-[#963417]'
          : 'border-[#E7E7E4] bg-[#FAF9F6] text-[#3A3A3A]/80 hover:border-[#D4D3CE] hover:bg-[#F3F2EF] hover:text-[#111110]',
        className,
      )}
      aria-pressed={active}
      onClick={onToggle}
      title={
        active
          ? 'Temporary mode is on: this chat will not be saved to history'
          : 'Turn on temporary mode (not saved to history)'
      }
    >
      <Lock size={iconSize} aria-hidden="true" />
      <span>Temporary</span>
    </button>
  );
}

/** Response language indicator (kept exported for compatibility). */
export function LanguageBadge({ className }: { className?: string }) {
  return <span className={cn('text-xs font-medium text-[#3A3A3A]', className)}>English</span>;
}
