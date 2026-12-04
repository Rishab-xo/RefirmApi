'use client';

import { Briefcase, ChevronDown, ChevronUp, Lock } from 'lucide-react';
import { DropdownMenu } from '@/components/ui/DropdownMenu';
import { cn } from '@/lib/cn';
import type { PromptExecutionMode, WorkspaceSummaryItem } from '@/lib/workspaces/types';
import { PROMPT_MODES, promptModeLabel } from '@/lib/workspaces/view';

function truncate(value: string, max: number): string {
  return value.length > max ? `${value.slice(0, max - 2)}…` : value;
}

const TRIGGER_CLS =
  'inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-sm font-medium text-gray-700 transition-colors hover:bg-gray-100 hover:text-gray-900';
const POPOVER_CLS =
  'absolute bottom-[calc(100%+8px)] left-0 z-[100] min-w-[260px] rounded-lg border border-gray-200 bg-white p-1.5 shadow-lg';
const ITEM_CLS = 'rounded-md px-3 py-2 text-sm text-gray-800 transition-colors hover:bg-gray-100';

interface ModeMenuProps {
  mode: PromptExecutionMode;
  onChange: (mode: PromptExecutionMode) => void;
  triggerClassName?: string;
  /** The dock opens upwards, so its chevron points up. */
  opensUp?: boolean;
}

export function ModeMenu({ mode, onChange, triggerClassName, opensUp }: ModeMenuProps) {
  const Chevron = opensUp ? ChevronUp : ChevronDown;
  return (
    <DropdownMenu
      wrapperClassName="relative"
      trigger={
        <>
          <span>{promptModeLabel(mode)}</span>
          <Chevron size={13} className="text-gray-500" aria-hidden="true" />
        </>
      }
      triggerLabel={`Mode: ${promptModeLabel(mode)}`}
      triggerClassName={cn(TRIGGER_CLS, triggerClassName)}
      menuClassName={POPOVER_CLS}
      itemClassName={ITEM_CLS}
      selectedClassName="bg-accent-50 text-accent-700"
      items={PROMPT_MODES.map((option) => ({
        key: option.id,
        label: (
          <div className="flex flex-col">
            <span className="font-semibold">{option.label}</span>
            <span className="text-xs text-gray-500">{option.description}</span>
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
}

export function MatterMenu({
  workspaces,
  selectedTitle,
  selectedId,
  onSelect,
  onCreate,
  triggerClassName,
}: MatterMenuProps) {
  const label = selectedTitle ? truncate(selectedTitle, 14) : 'Select Matter';
  return (
    <DropdownMenu
      wrapperClassName="relative"
      trigger={
        <>
          <Briefcase size={13} aria-hidden="true" />
          <span className="max-w-[140px] truncate">{label}</span>
          <ChevronDown size={13} className="text-gray-500" aria-hidden="true" />
        </>
      }
      triggerLabel={`Matter: ${selectedTitle ?? 'none selected'}`}
      triggerClassName={cn(TRIGGER_CLS, triggerClassName)}
      menuClassName={cn(POPOVER_CLS, 'max-h-[280px] min-w-[230px] overflow-y-auto')}
      itemClassName={ITEM_CLS}
      selectedClassName="bg-accent-50 font-semibold text-accent-700"
      items={[
        {
          key: '__create__',
          label: 'Create new matter',
          className: 'font-semibold text-accent-600',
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
  iconSize = 13,
}: TemporaryToggleProps) {
  return (
    <button
      type="button"
      className={cn(
        'inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-medium transition-colors',
        active
          ? 'border-warning-700/40 bg-warning-50 font-semibold text-warning-700'
          : 'border-gray-200 bg-gray-100 text-gray-600 hover:bg-gray-200 hover:text-gray-900',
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

/** Response language indicator (English only today, F11). */
export function LanguageBadge({ className }: { className?: string }) {
  return <span className={cn('text-sm font-medium text-gray-700', className)}>English</span>;
}
