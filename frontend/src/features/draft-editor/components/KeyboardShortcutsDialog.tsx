'use client';

import { useId } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogBody, DialogCard, DialogFooter, DialogHeader } from '@/components/ui/Dialog';

interface ShortcutGroup {
  title: string;
  items: Array<{ action: string; keys: string }>;
}

const SHORTCUT_GROUPS: ShortcutGroup[] = [
  {
    title: 'Commands & Navigation',
    items: [
      { action: 'Open Slash Command Palette', keys: '/' },
      { action: 'Open Keyboard Shortcuts', keys: 'Ctrl / Cmd + /' },
      { action: 'Undo / Redo', keys: 'Ctrl / Cmd + Z / Shift + Z' },
    ],
  },
  {
    title: 'Formatting & Legal Blocks',
    items: [
      { action: 'Bold / Italic / Underline', keys: 'Ctrl / Cmd + B / I / U' },
      { action: 'Strikethrough', keys: 'Ctrl / Cmd + Shift + S' },
      { action: 'Heading 1 / 2 / 3', keys: 'Ctrl / Cmd + Alt + 1 / 2 / 3' },
      { action: 'Insert Page Break', keys: 'Ctrl / Cmd + Enter' },
    ],
  },
  {
    title: 'Lists & Court Tables',
    items: [
      { action: 'Indent List Item / Next Table Cell', keys: 'Tab' },
      { action: 'Outdent List Item / Previous Table Cell', keys: 'Shift + Tab' },
    ],
  },
];

interface KeyboardShortcutsDialogProps {
  open: boolean;
  onClose: () => void;
}

/**
 * Displays Refirm Draft Editor keyboard shortcuts (accessible via Mod+/ or footer ? button).
 */
export function KeyboardShortcutsDialog({ open, onClose }: KeyboardShortcutsDialogProps) {
  const titleId = useId();

  return (
    <Dialog
      open={open}
      onClose={onClose}
      labelledBy={titleId}
      className="app-dialog !w-[min(520px,calc(100vw-32px))]"
    >
      <DialogCard className="flex max-h-[90dvh] max-w-lg flex-col overflow-hidden">
        <DialogHeader title="Editor Keyboard Shortcuts" titleId={titleId} onClose={onClose} />
        <DialogBody className="flex-1 space-y-4 overflow-y-auto text-xs text-[#3A3A3A]">
          {SHORTCUT_GROUPS.map((group) => (
            <section key={group.title} aria-label={group.title}>
              <h3 className="mb-2 text-[11px] font-semibold tracking-wider text-[#3A3A3A]/70 uppercase">
                {group.title}
              </h3>
              <div className="divide-y divide-[#E7E7E4] rounded-xl border border-[#E7E7E4] bg-[#FAF6F2]/50">
                {group.items.map((item) => (
                  <div
                    key={item.action}
                    className="flex items-center justify-between gap-3 px-3 py-2"
                  >
                    <span className="font-medium text-[#111110]">{item.action}</span>
                    <kbd className="shrink-0 rounded-md border border-[#E7E7E4] bg-white px-2 py-0.5 font-mono text-[11px] text-[#3A3A3A] shadow-2xs">
                      {item.keys}
                    </kbd>
                  </div>
                ))}
              </div>
            </section>
          ))}
        </DialogBody>
        <DialogFooter>
          <Button variant="primary" size="sm" onClick={onClose}>
            Done
          </Button>
        </DialogFooter>
      </DialogCard>
    </Dialog>
  );
}
