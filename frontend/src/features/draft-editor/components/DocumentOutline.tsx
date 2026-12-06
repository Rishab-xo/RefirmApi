'use client';

import type { TableOfContentData } from '@tiptap/extension-table-of-contents';
import type { Editor } from '@tiptap/react';
import { ListTree, X } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { cn } from '@/lib/cn';

interface DocumentOutlineProps {
  editor: Editor | null;
  items: TableOfContentData;
  onClose: () => void;
}

/**
 * Collapsible live Document Outline sidebar powered by `@tiptap/extension-table-of-contents`.
 */
export function DocumentOutline({ editor, items, onClose }: DocumentOutlineProps) {
  const jumpTo = (pos: number, dom?: HTMLElement) => {
    if (dom instanceof Element) {
      dom.scrollIntoView({ behavior: 'smooth', block: 'center' });
    }
    if (!editor || editor.isDestroyed) return;
    const clampedPos = Math.min(Math.max(1, pos + 1), editor.state.doc.content.size);
    editor.chain().setTextSelection(clampedPos).focus().run();
  };

  return (
    <aside
      aria-label="Document outline"
      className="fixed inset-y-0 left-0 z-30 flex w-[260px] flex-col border-r border-[#E7E7E4]/85 bg-white shadow-xl sm:static sm:z-auto sm:w-[240px] sm:shrink-0 sm:shadow-none"
    >
      <div className="flex items-center justify-between border-b border-[#E7E7E4]/85 px-3 py-2.5">
        <span className="inline-flex items-center gap-1.5 text-xs font-semibold tracking-wider text-[#111110] uppercase">
          <ListTree size={14} className="text-[#963417]" aria-hidden="true" />
          <span>Outline</span>
        </span>
        <Button variant="ghost" size="sm" iconOnly aria-label="Close outline" onClick={onClose}>
          <X size={14} aria-hidden="true" />
        </Button>
      </div>

      <nav aria-label="Headings" className="flex-1 overflow-y-auto p-2.5">
        {items.length === 0 ? (
          <p className="rounded-lg bg-[#FAF9F6] p-3 text-xs leading-relaxed text-[#3A3A3A]/70">
            Add Heading 1–3 sections to see a live clickable outline of your document.
          </p>
        ) : (
          <ul className="flex flex-col gap-0.5">
            {items.map((item) => (
              <li key={item.id} style={{ paddingLeft: `${Math.max(0, item.level - 1) * 12}px` }}>
                <button
                  type="button"
                  onClick={() => jumpTo(item.pos, item.dom)}
                  className={cn(
                    'flex w-full items-center justify-between gap-2 rounded-lg px-2.5 py-1.5 text-left text-xs transition-colors',
                    item.isActive
                      ? 'bg-[#FDE6D8]/70 font-semibold text-[#963417]'
                      : 'text-[#3A3A3A] hover:bg-[#FAF6F2] hover:text-[#111110]',
                  )}
                >
                  <span className="truncate">{item.textContent || 'Untitled heading'}</span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </nav>
    </aside>
  );
}
