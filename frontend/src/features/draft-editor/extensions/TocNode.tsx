'use client';

import { mergeAttributes, Node } from '@tiptap/core';
import type { TableOfContentData } from '@tiptap/extension-table-of-contents';
import {
  NodeViewWrapper,
  ReactNodeViewRenderer,
  useEditorState,
  type NodeViewProps,
} from '@tiptap/react';
import { ListTree } from 'lucide-react';
import { cn } from '@/lib/cn';

declare module '@tiptap/core' {
  interface Commands<ReturnType> {
    tableOfContentsBlock: {
      /** Inserts a live-updating Table of Contents block at the cursor. */
      insertTableOfContents: () => ReturnType;
    };
  }
}

function TocNodeView({ editor, selected }: NodeViewProps) {
  const headings: TableOfContentData =
    useEditorState({
      editor,
      selector: (ctx) => ctx.editor.storage.tableOfContents?.content ?? [],
      equalityFn: (a, b) => {
        if (a === b) return true;
        if (!a || !b || a.length !== b.length) return false;
        return a.every(
          (item, i) =>
            item.id === b[i]?.id &&
            item.level === b[i]?.level &&
            item.pos === b[i]?.pos &&
            item.textContent === b[i]?.textContent,
        );
      },
    }) ?? [];

  const jumpToHeading = (pos: number, dom?: HTMLElement) => {
    if (dom instanceof Element) {
      dom.scrollIntoView({ behavior: 'smooth', block: 'center' });
    }
    if (editor.isDestroyed) return;
    const clampedPos = Math.min(Math.max(1, pos + 1), editor.state.doc.content.size);
    editor.chain().setTextSelection(clampedPos).focus().run();
  };

  return (
    <NodeViewWrapper
      data-type="table-of-contents-block"
      contentEditable={false}
      className={cn(
        'legal-toc-block my-5 rounded-lg border bg-[#FAF8F5] px-5 py-4 font-sans select-none',
        selected ? 'border-[#963417] ring-2 ring-[#963417]/20' : 'border-[#E7E7E4]',
      )}
    >
      <div className="mb-2.5 flex items-center justify-between border-b border-[#E7E7E4] pb-2">
        <span className="inline-flex items-center gap-2 text-xs font-bold tracking-wider text-[#111110] uppercase">
          <ListTree size={14} className="text-[#963417]" aria-hidden="true" />
          <span>Table of Contents</span>
        </span>
        <span className="text-[11px] text-[#3A3A3A]/60">{headings.length} sections</span>
      </div>

      {headings.length === 0 ? (
        <p className="text-xs text-[#3A3A3A]/65 italic">
          Add Heading 1–3 sections to your draft and they will populate here automatically.
        </p>
      ) : (
        <ol className="flex flex-col gap-1">
          {headings.map((item) => (
            <li
              key={item.id}
              style={{ paddingLeft: `${Math.max(0, item.level - 1) * 16}px` }}
              className="leading-snug"
            >
              <button
                type="button"
                onClick={() => jumpToHeading(item.pos, item.dom)}
                className={cn(
                  'flex w-full items-baseline justify-between gap-2 rounded px-1.5 py-0.5 text-left text-[12.5px] transition-colors hover:bg-white hover:text-[#963417]',
                  item.isActive ? 'font-semibold text-[#963417]' : 'text-[#232323]',
                )}
              >
                <span className="truncate">{item.textContent || 'Untitled section'}</span>
                <span className="shrink-0 text-[10.5px] text-[#3A3A3A]/45">
                  H{item.originalLevel}
                </span>
              </button>
            </li>
          ))}
        </ol>
      )}
    </NodeViewWrapper>
  );
}

/**
 * Live-updating inline TABLE OF CONTENTS block node (`insertTableOfContents()`).
 */
export const TocNode = Node.create({
  name: 'tableOfContentsBlock',
  group: 'block',
  atom: true,
  selectable: true,

  parseHTML() {
    return [{ tag: 'div[data-type="table-of-contents-block"]' }];
  },

  renderHTML({ HTMLAttributes }) {
    return [
      'div',
      mergeAttributes(HTMLAttributes, {
        'data-type': 'table-of-contents-block',
        class: 'legal-toc-block',
      }),
      'Table of Contents',
    ];
  },

  addNodeView() {
    return ReactNodeViewRenderer(TocNodeView);
  },

  addCommands() {
    return {
      insertTableOfContents:
        () =>
        ({ chain }) =>
          chain()
            .insertContent([{ type: this.name }, { type: 'paragraph' }])
            .focus()
            .run(),
    };
  },
});
