'use client';

import {
  BookOpen,
  Braces,
  FileCheck2,
  FileText,
  Gavel,
  ListPlus,
  ListTree,
  MessageSquareText,
  PenLine,
  SeparatorHorizontal,
  Sparkles,
  Superscript,
  Table as TableIcon,
  Wand2,
} from 'lucide-react';
import {
  forwardRef,
  useEffect,
  useImperativeHandle,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { PrecedentScaleIcon, StatutePillarIcon } from '@/components/ui/RefirmIcons';
import { cn } from '@/lib/cn';
import type { SlashCommandDefinition, SlashCommandId } from '../lib/slashCommands';

export interface SlashCommandMenuHandle {
  onKeyDown: (props: { event: KeyboardEvent }) => boolean;
}

interface SlashCommandMenuProps {
  items: SlashCommandDefinition[];
  command: (item: SlashCommandDefinition) => void;
}

const COMMAND_ICONS: Record<SlashCommandId, ReactNode> = {
  strengthen: <Sparkles size={15} aria-hidden="true" />,
  'make-plain': <Wand2 size={15} aria-hidden="true" />,
  'add-detail': <ListPlus size={15} aria-hidden="true" />,
  'add-precedent': <PrecedentScaleIcon size={15} aria-hidden="true" />,
  draft: <PenLine size={15} aria-hidden="true" />,
  summarize: <MessageSquareText size={15} aria-hidden="true" />,
  review: <FileCheck2 size={15} aria-hidden="true" />,
  table: <TableIcon size={15} aria-hidden="true" />,
  'cause-title': <StatutePillarIcon size={15} aria-hidden="true" />,
  footnote: <Superscript size={15} aria-hidden="true" />,
  'table-of-contents': <ListTree size={15} aria-hidden="true" />,
  'insert-clause': <BookOpen size={15} aria-hidden="true" />,
  'smart-variable': <Braces size={15} aria-hidden="true" />,
  'page-break': <SeparatorHorizontal size={15} aria-hidden="true" />,
  cite: <Gavel size={15} aria-hidden="true" />,
};

export const SlashCommandMenu = forwardRef<SlashCommandMenuHandle, SlashCommandMenuProps>(
  function SlashCommandMenu({ items, command }, ref) {
    const [activeIndex, setActiveIndex] = useState(0);
    const listRef = useRef<HTMLDivElement>(null);

    const boundedIndex = items.length === 0 ? 0 : activeIndex % items.length;

    const sections = useMemo(() => {
      const ai = items.filter((item) => item.section === 'AI Commands');
      const blocks = items.filter((item) => item.section === 'Legal & Document Blocks');
      return [
        { title: 'AI Commands', items: ai },
        { title: 'Legal & Document Blocks', items: blocks },
      ].filter((section) => section.items.length > 0);
    }, [items]);

    useEffect(() => {
      const activeButton = listRef.current?.querySelector<HTMLButtonElement>(
        `[data-slash-index="${boundedIndex}"]`,
      );
      activeButton?.scrollIntoView({ block: 'nearest' });
    }, [boundedIndex]);

    useImperativeHandle(ref, () => ({
      onKeyDown: ({ event }) => {
        if (items.length === 0) return false;

        if (event.key === 'ArrowUp') {
          event.preventDefault();
          setActiveIndex((prev) => (prev + items.length - 1) % items.length);
          return true;
        }
        if (event.key === 'ArrowDown') {
          event.preventDefault();
          setActiveIndex((prev) => (prev + 1) % items.length);
          return true;
        }
        if (event.key === 'Enter') {
          event.preventDefault();
          const selected = items[boundedIndex];
          if (selected) command(selected);
          return true;
        }
        if (event.key === 'Escape') {
          return true;
        }
        return false;
      },
    }));

    let flatCursor = -1;

    return (
      <div
        ref={listRef}
        role="listbox"
        aria-label="Slash commands"
        className="slash-command-menu w-[320px] max-w-[calc(100vw-24px)] max-h-[360px] overflow-y-auto rounded-2xl border border-[#E7E7E4] bg-white/98 p-1.5 shadow-[0_18px_42px_rgba(17,17,16,0.14)] backdrop-blur-xl"
      >
        {items.length === 0 ? (
          <div className="flex items-center gap-2 px-3 py-4 text-xs text-[#3A3A3A]/65">
            <FileText size={14} aria-hidden="true" />
            <span>No matching commands or blocks</span>
          </div>
        ) : (
          sections.map((section, sectionIdx) => (
            <div
              key={section.title}
              className={cn(sectionIdx > 0 && 'mt-1.5 border-t border-[#E7E7E4]/75 pt-1.5')}
            >
              <div className="px-2.5 py-1 text-[11.5px] font-semibold tracking-wider text-[#3A3A3A]/55 uppercase">
                {section.title}
              </div>
              {section.items.map((item) => {
                flatCursor += 1;
                const itemIdx = flatCursor;
                const isActive = itemIdx === boundedIndex;
                return (
                  <button
                    key={item.id}
                    type="button"
                    role="option"
                    aria-selected={isActive}
                    data-slash-index={itemIdx}
                    onMouseEnter={() => setActiveIndex(itemIdx)}
                    onMouseDown={(event) => {
                      event.preventDefault();
                    }}
                    onClick={() => command(item)}
                    className={cn(
                      'flex w-full items-center justify-between gap-2.5 rounded-xl px-2.5 py-2 text-left transition-colors',
                      isActive
                        ? 'bg-[#FAF6F2] text-[#111110]'
                        : 'text-[#232323] hover:bg-[#FAF9F6]',
                    )}
                  >
                    <div className="flex min-w-0 items-center gap-2.5">
                      <span
                        className={cn(
                          'flex h-7 w-7 shrink-0 items-center justify-center rounded-lg border',
                          item.section === 'AI Commands'
                            ? 'border-[#F2D3C2] bg-[#FFF5EF] text-[#963417]'
                            : 'border-[#E7E7E4] bg-white text-[#111110]',
                        )}
                      >
                        {COMMAND_ICONS[item.id]}
                      </span>
                      <div className="min-w-0">
                        <p className="truncate text-sm font-semibold text-[#111110]">
                          {item.label}
                        </p>
                        <p className="truncate text-xs text-[#3A3A3A]/65">
                          {item.description}
                        </p>
                      </div>
                    </div>
                    {isActive && (
                      <kbd className="shrink-0 rounded border border-[#E7E7E4] bg-white px-1.5 py-0.5 font-sans text-[11px] font-medium text-[#3A3A3A]/70">
                        Enter
                      </kbd>
                    )}
                  </button>
                );
              })}
            </div>
          ))
        )}
      </div>
    );
  },
);
