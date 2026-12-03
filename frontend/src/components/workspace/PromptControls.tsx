'use client';

import { Briefcase, ChevronDown, ChevronUp, Lock } from 'lucide-react';
import { DropdownMenu } from '@/components/ui/DropdownMenu';
import type { PromptExecutionMode, WorkspaceSummaryItem } from '@/lib/workspaces/types';
import { PROMPT_MODES, promptModeLabel } from '@/lib/workspaces/view';

function truncate(value: string, max: number): string {
  return value.length > max ? `${value.slice(0, max - 2)}…` : value;
}

interface ModeMenuProps {
  mode: PromptExecutionMode;
  onChange: (mode: PromptExecutionMode) => void;
  triggerClassName: string;
  /** The dock opens upwards, so its chevron points up. */
  opensUp?: boolean;
}

export function ModeMenu({ mode, onChange, triggerClassName, opensUp }: ModeMenuProps) {
  const Chevron = opensUp ? ChevronUp : ChevronDown;
  return (
    <DropdownMenu
      trigger={
        <>
          <span>{promptModeLabel(mode)}</span>
          <Chevron size={13} className="selector-chevron" aria-hidden="true" />
        </>
      }
      triggerLabel={`Mode: ${promptModeLabel(mode)}`}
      triggerClassName={triggerClassName}
      menuClassName="dock-menu-popover mode-popover"
      itemClassName="popover-menu-item"
      selectedClassName="active-purple"
      items={PROMPT_MODES.map((option) => ({
        key: option.id,
        label: option.label,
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
  triggerClassName: string;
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
      trigger={
        <>
          <Briefcase size={13} aria-hidden="true" />
          <span className="truncate-text">{label}</span>
          <ChevronDown size={13} className="selector-chevron" aria-hidden="true" />
        </>
      }
      triggerLabel={`Matter: ${selectedTitle ?? 'none selected'}`}
      triggerClassName={triggerClassName}
      menuClassName="dock-menu-popover matter-popover"
      itemClassName="popover-menu-item"
      selectedClassName="active-matter"
      items={[
        {
          key: '__create__',
          label: 'Create new matter',
          className: 'new-matter-item',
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
  className: string;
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
      className={`${className}${active ? ' active' : ''}`}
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

/** Response language selector. Only English is available today. */
export function LanguageBadge({ className }: { className: string }) {
  return (
    <button
      type="button"
      className={className}
      disabled
      title="More response languages are coming soon"
      aria-label="Response language: English. More languages coming soon"
    >
      <span>English</span>
      <ChevronDown size={12} aria-hidden="true" />
    </button>
  );
}
