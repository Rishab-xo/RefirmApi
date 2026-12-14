'use client';

import { useEffect, useId, useRef, useState, type ReactNode } from 'react';

export interface DropdownMenuItem {
  key: string;
  label: ReactNode;
  onSelect: () => void;
  className?: string;
  /** Marks the currently selected value. */
  selected?: boolean;
  /** Renders a 1px hairline divider above this item. */
  separatorBefore?: boolean;
}

interface DropdownMenuProps {
  /** Content of the trigger button. */
  trigger: ReactNode;
  triggerClassName: string;
  /** Accessible name of the trigger when its content is not descriptive. */
  triggerLabel?: string;
  menuClassName: string;
  itemClassName: string;
  /** Class added to the selected item. */
  selectedClassName?: string;
  items: DropdownMenuItem[];
  wrapperClassName?: string;
}

/**
 * Keyboard- and screen-reader-accessible dropdown. Closes on selection,
 * Escape, or a click outside; arrow keys move between items.
 */
export function DropdownMenu({
  trigger,
  triggerClassName,
  triggerLabel,
  menuClassName,
  itemClassName,
  selectedClassName = 'active',
  items,
  wrapperClassName = 'dock-dropdown-wrap',
}: DropdownMenuProps) {
  const [open, setOpen] = useState(false);
  const wrapRef = useRef<HTMLDivElement>(null);
  const buttonRef = useRef<HTMLButtonElement>(null);
  const menuId = useId();

  useEffect(() => {
    if (!open) return;
    const onPointerDown = (event: PointerEvent) => {
      if (!wrapRef.current?.contains(event.target as Node)) setOpen(false);
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setOpen(false);
        buttonRef.current?.focus();
      }
    };
    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    // Move focus into the menu for keyboard users.
    wrapRef.current?.querySelector<HTMLElement>('[role="menuitem"]')?.focus();
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [open]);

  const moveFocus = (direction: 1 | -1) => {
    const nodes = Array.from(
      wrapRef.current?.querySelectorAll<HTMLElement>('[role="menuitem"]') ?? [],
    );
    if (nodes.length === 0) return;
    const index = nodes.indexOf(document.activeElement as HTMLElement);
    const next = nodes[(index + direction + nodes.length) % nodes.length];
    next?.focus();
  };

  return (
    <div ref={wrapRef} className={wrapperClassName}>
      <button
        ref={buttonRef}
        type="button"
        className={triggerClassName}
        aria-haspopup="menu"
        aria-expanded={open}
        aria-controls={open ? menuId : undefined}
        aria-label={triggerLabel}
        onClick={() => setOpen((value) => !value)}
      >
        {trigger}
      </button>
      {open && (
        <ul
          id={menuId}
          role="menu"
          className={`${menuClassName} dropdown-menu-list`}
          onKeyDown={(event) => {
            if (event.key === 'ArrowDown') {
              event.preventDefault();
              moveFocus(1);
            } else if (event.key === 'ArrowUp') {
              event.preventDefault();
              moveFocus(-1);
            }
          }}
        >
          {items.flatMap((item) => [
            ...(item.separatorBefore
              ? [
                  <li
                    key={`${item.key}__separator`}
                    role="separator"
                    className="my-1 h-px bg-[#e5e7eb]"
                  />,
                ]
              : []),
            <li key={item.key} role="none">
              <button
                type="button"
                role="menuitem"
                className={[itemClassName, item.className, item.selected ? selectedClassName : '']
                  .filter(Boolean)
                  .join(' ')}
                aria-current={item.selected ? 'true' : undefined}
                onClick={() => {
                  setOpen(false);
                  buttonRef.current?.focus();
                  item.onSelect();
                }}
              >
                {item.label}
              </button>
            </li>,
          ])}
        </ul>
      )}
    </div>
  );
}
