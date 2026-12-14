'use client';

import { computePosition, flip, offset, shift } from '@floating-ui/dom';
import { useEditorState, type Editor } from '@tiptap/react';
import { StatutePillarIcon } from '@/components/ui/RefirmIcons';
import {
  AlignCenter,
  AlignJustify,
  AlignLeft,
  AlignRight,
  Bold,
  BookOpen,
  Braces,
  ChevronDown,
  Heading1,
  Heading2,
  Heading3,
  Italic,
  List,
  ListOrdered,
  ListTree,
  MoreHorizontal,
  Quote,
  Redo2,
  RemoveFormatting,
  SeparatorHorizontal,
  Settings2,
  Strikethrough,
  Superscript,
  Table as TableIcon,
  Underline as UnderlineIcon,
  Undo2,
} from 'lucide-react';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { cn } from '@/lib/cn';
import { TOOLBAR_GROUP_ATTRIBUTE, useToolbarOverflow } from '../hooks/useToolbarOverflow';

interface FormattingToolbarProps {
  editor: Editor | null;
  onOpenPageSetup?: () => void;
  onOpenClauseLibrary?: () => void;
  onOpenSmartVariablePicker?: () => void;
}

const FONT_FAMILIES = [
  { label: 'Times New Roman', value: '"Times New Roman", Times, serif' },
  { label: 'Georgia', value: 'Georgia, serif' },
  { label: 'Garamond', value: 'Garamond, "Times New Roman", serif' },
  { label: 'Arial', value: 'Arial, Helvetica, sans-serif' },
  { label: 'Inter', value: 'var(--font-body), Arial, sans-serif' },
] as const;

const FONT_SIZES = [
  '10pt',
  '11pt',
  '12pt',
  '13pt',
  '14pt',
  '16pt',
  '18pt',
  '20pt',
  '24pt',
] as const;

const TEXT_COLORS = [
  { label: 'Black', value: '#111110' },
  { label: 'Charcoal', value: '#3A3A3A' },
  { label: 'Slate', value: '#475569' },
  { label: 'Crimson', value: '#963417' },
  { label: 'Navy', value: '#1E3A8A' },
  { label: 'Forest', value: '#166534' },
] as const;

const HIGHLIGHT_COLORS = [
  { label: 'Yellow', value: '#FEF08A' },
  { label: 'Peach', value: '#FED7AA' },
  { label: 'Mint', value: '#BBF7D0' },
  { label: 'Sky', value: '#BAE6FD' },
  { label: 'Rose', value: '#FECDD3' },
] as const;

const LINE_HEIGHTS = ['1.15', '1.5', '2.0'] as const;

const MENU_ROW_CLASS =
  'flex w-full items-center gap-2 rounded-md px-3 py-1.5 text-left text-xs font-medium text-[#111827] hover:bg-[#f8f9fa]';
const MENU_SECTION_LABEL_CLASS =
  'px-3 pt-1 pb-1 text-[11.5px] font-semibold tracking-wider text-[#6b7280] uppercase';
const MENU_SELECT_CLASS =
  'h-8 w-full rounded-md border border-[#e5e7eb] bg-white px-2 text-xs font-medium text-[#111827] outline-none hover:border-[#d1d5db] focus:border-[#9ca3af]';

interface ToolbarEditorState {
  canUndo: boolean;
  canRedo: boolean;
  blockType: 'p' | 'h1' | 'h2' | 'h3';
  fontFamily: string;
  fontSize: string;
  lineHeight: string;
  isBold: boolean;
  isItalic: boolean;
  isUnderline: boolean;
  isStrike: boolean;
  textColor: string;
  highlightColor: string;
  align: 'left' | 'center' | 'right' | 'justify' | null;
  isBulletList: boolean;
  isOrderedList: boolean;
  isBlockquote: boolean;
  inTable: boolean;
}

const DEFAULT_TOOLBAR_STATE: ToolbarEditorState = {
  canUndo: false,
  canRedo: false,
  blockType: 'p',
  fontFamily: '"Times New Roman", Times, serif',
  fontSize: '14pt',
  lineHeight: '1.5',
  isBold: false,
  isItalic: false,
  isUnderline: false,
  isStrike: false,
  textColor: '#111110',
  highlightColor: '',
  align: 'left',
  isBulletList: false,
  isOrderedList: false,
  isBlockquote: false,
  inTable: false,
};

function ToolbarIconButton({
  active = false,
  disabled = false,
  label,
  onClick,
  children,
}: {
  active?: boolean;
  disabled?: boolean;
  label: string;
  onClick: () => void;
  children: ReactNode;
}) {
  return (
    <button
      type="button"
      title={label}
      aria-label={label}
      aria-pressed={active}
      disabled={disabled}
      onMouseDown={(event) => {
        // Keep the current editor selection intact while triggering formatting commands.
        event.preventDefault();
      }}
      onClick={onClick}
      className={cn(
        'inline-flex h-8 min-h-8 w-8 min-w-8 shrink-0 items-center justify-center rounded-md text-sm transition-colors disabled:pointer-events-none disabled:opacity-40 pointer-coarse:h-10 pointer-coarse:min-h-10 pointer-coarse:w-10 pointer-coarse:min-w-10',
        active
          ? 'bg-[#111827] text-white'
          : 'text-[#374151] hover:bg-[#f3f4f6] hover:text-[#111827]',
      )}
    >
      {children}
    </button>
  );
}

function ToolbarDivider() {
  return <span className="mx-1 h-5 w-px shrink-0 bg-[#e5e7eb]" aria-hidden="true" />;
}

function MenuDivider() {
  return <div className="my-1.5 h-px bg-[#e5e7eb]" />;
}

type PopoverKind = 'table' | 'more' | null;

/** One button of the formatting row; shown in More when its group does not fit. */
interface ToolbarAction {
  label: string;
  icon: ReactNode;
  active?: boolean;
  disabled?: boolean;
  run: () => void;
}

interface ToolbarGroup {
  id: string;
  actions: ToolbarAction[];
}

interface TableMenuAction {
  label: string;
  run: () => void;
  danger?: boolean;
  separatorBefore?: boolean;
}

/** Undo / redo and bold / italic / underline / strike stay on the row at every width. */
const ALWAYS_VISIBLE_GROUPS = 2;

/**
 * Single-row formatting bar powered by Tiptap v3 `useEditorState`. The row keeps the everyday
 * commands; text style, font, size, colour, highlight, footnotes and inserts live in More. On a
 * narrow bar the row's groups collapse from the right into More instead of scrolling sideways.
 */
export function FormattingToolbar({
  editor,
  onOpenPageSetup,
  onOpenClauseLibrary,
  onOpenSmartVariablePicker,
}: FormattingToolbarProps) {
  const [openMenu, setOpenMenu] = useState<PopoverKind>(null);
  const [menuCoords, setMenuCoords] = useState<{ x: number; y: number }>({ x: -9999, y: -9999 });
  const toolbarRef = useRef<HTMLDivElement>(null);
  const popoverRef = useRef<HTMLDivElement>(null);
  const tableTriggerRef = useRef<HTMLButtonElement>(null);
  const moreTriggerRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (!openMenu) return;

    const updatePosition = () => {
      const anchor = openMenu === 'table' ? tableTriggerRef.current : moreTriggerRef.current;
      const floating = popoverRef.current;
      if (!anchor || !floating) return;
      void computePosition(anchor, floating, {
        strategy: 'fixed',
        placement: openMenu === 'more' ? 'bottom-end' : 'bottom-start',
        middleware: [offset(6), flip({ padding: 8 }), shift({ padding: 8 })],
      }).then(({ x, y }) => {
        setMenuCoords({ x, y });
      });
    };

    const rafId = requestAnimationFrame(updatePosition);

    const onPointerDown = (event: PointerEvent) => {
      const target = event.target as Node;
      if (toolbarRef.current?.contains(target) || popoverRef.current?.contains(target)) {
        return;
      }
      setOpenMenu(null);
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setOpenMenu(null);
    };
    const toolbarEl = toolbarRef.current;
    toolbarEl?.addEventListener('scroll', updatePosition, { passive: true });
    window.addEventListener('resize', updatePosition, { passive: true });
    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      cancelAnimationFrame(rafId);
      toolbarEl?.removeEventListener('scroll', updatePosition);
      window.removeEventListener('resize', updatePosition);
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [openMenu]);

  const state =
    useEditorState({
      editor,
      selector: (ctx): ToolbarEditorState => {
        const instance = ctx.editor;
        if (!instance) return DEFAULT_TOOLBAR_STATE;

        const textAttrs = instance.getAttributes('textStyle') as {
          fontFamily?: string;
          fontSize?: string;
          color?: string;
          lineHeight?: string;
        };
        const highlightAttrs = instance.getAttributes('highlight') as { color?: string };
        const paragraphAttrs = instance.getAttributes('paragraph') as { lineHeight?: string };
        const headingAttrs = instance.getAttributes('heading') as { lineHeight?: string };

        const blockType: ToolbarEditorState['blockType'] = instance.isActive('heading', {
          level: 1,
        })
          ? 'h1'
          : instance.isActive('heading', { level: 2 })
            ? 'h2'
            : instance.isActive('heading', { level: 3 })
              ? 'h3'
              : 'p';

        const align: ToolbarEditorState['align'] = instance.isActive({ textAlign: 'center' })
          ? 'center'
          : instance.isActive({ textAlign: 'right' })
            ? 'right'
            : instance.isActive({ textAlign: 'justify' })
              ? 'justify'
              : instance.isActive({ textAlign: 'left' })
                ? 'left'
                : null;

        return {
          canUndo: instance.can().undo(),
          canRedo: instance.can().redo(),
          blockType,
          fontFamily: textAttrs.fontFamily || '"Times New Roman", Times, serif',
          fontSize: textAttrs.fontSize || '14pt',
          lineHeight:
            headingAttrs.lineHeight || paragraphAttrs.lineHeight || textAttrs.lineHeight || '1.5',
          isBold: instance.isActive('bold'),
          isItalic: instance.isActive('italic'),
          isUnderline: instance.isActive('underline'),
          isStrike: instance.isActive('strike'),
          textColor: textAttrs.color || '#111110',
          highlightColor: highlightAttrs.color || '',
          align,
          isBulletList: instance.isActive('bulletList'),
          isOrderedList: instance.isActive('orderedList'),
          isBlockquote: instance.isActive('blockquote'),
          inTable: instance.isActive('table'),
        };
      },
    }) ?? DEFAULT_TOOLBAR_STATE;

  const toggleMenu = (target: Exclude<PopoverKind, null>) => {
    setOpenMenu((prev) => {
      if (prev === target) return null;
      setMenuCoords({ x: -9999, y: -9999 });
      return target;
    });
  };

  const toggleHeading = (level: 1 | 2 | 3) => {
    editor?.chain().focus().toggleHeading({ level }).run();
  };

  const buttonGroups: ToolbarGroup[] = [
    {
      id: 'history',
      actions: [
        {
          label: 'Undo',
          icon: <Undo2 size={15} aria-hidden="true" />,
          disabled: !state.canUndo,
          run: () => editor?.chain().focus().undo().run(),
        },
        {
          label: 'Redo',
          icon: <Redo2 size={15} aria-hidden="true" />,
          disabled: !state.canRedo,
          run: () => editor?.chain().focus().redo().run(),
        },
      ],
    },
    {
      id: 'marks',
      actions: [
        {
          label: 'Bold',
          icon: <Bold size={15} aria-hidden="true" />,
          active: state.isBold,
          run: () => editor?.chain().focus().toggleBold().run(),
        },
        {
          label: 'Italic',
          icon: <Italic size={15} aria-hidden="true" />,
          active: state.isItalic,
          run: () => editor?.chain().focus().toggleItalic().run(),
        },
        {
          label: 'Underline',
          icon: <UnderlineIcon size={15} aria-hidden="true" />,
          active: state.isUnderline,
          run: () => editor?.chain().focus().toggleUnderline().run(),
        },
        {
          label: 'Strikethrough',
          icon: <Strikethrough size={15} aria-hidden="true" />,
          active: state.isStrike,
          run: () => editor?.chain().focus().toggleStrike().run(),
        },
      ],
    },
    {
      id: 'headings',
      actions: [
        {
          label: 'Heading 1',
          icon: <Heading1 size={15} aria-hidden="true" />,
          active: state.blockType === 'h1',
          run: () => toggleHeading(1),
        },
        {
          label: 'Heading 2',
          icon: <Heading2 size={15} aria-hidden="true" />,
          active: state.blockType === 'h2',
          run: () => toggleHeading(2),
        },
        {
          label: 'Heading 3',
          icon: <Heading3 size={15} aria-hidden="true" />,
          active: state.blockType === 'h3',
          run: () => toggleHeading(3),
        },
      ],
    },
    {
      id: 'lists',
      actions: [
        {
          label: 'Bulleted list',
          icon: <List size={15} aria-hidden="true" />,
          active: state.isBulletList,
          run: () => editor?.chain().focus().toggleBulletList().run(),
        },
        {
          label: 'Numbered list',
          icon: <ListOrdered size={15} aria-hidden="true" />,
          active: state.isOrderedList,
          run: () => editor?.chain().focus().toggleOrderedList().run(),
        },
        {
          label: 'Quote',
          icon: <Quote size={15} aria-hidden="true" />,
          active: state.isBlockquote,
          run: () => editor?.chain().focus().toggleBlockquote().run(),
        },
      ],
    },
    {
      id: 'alignment',
      actions: [
        {
          label: 'Align left',
          icon: <AlignLeft size={15} aria-hidden="true" />,
          active: state.align === 'left',
          run: () => editor?.chain().focus().setTextAlign('left').run(),
        },
        {
          label: 'Align center',
          icon: <AlignCenter size={15} aria-hidden="true" />,
          active: state.align === 'center',
          run: () => editor?.chain().focus().setTextAlign('center').run(),
        },
        {
          label: 'Align right',
          icon: <AlignRight size={15} aria-hidden="true" />,
          active: state.align === 'right',
          run: () => editor?.chain().focus().setTextAlign('right').run(),
        },
        {
          label: 'Justify',
          icon: <AlignJustify size={15} aria-hidden="true" />,
          active: state.align === 'justify',
          run: () => editor?.chain().focus().setTextAlign('justify').run(),
        },
      ],
    },
  ];

  const tableActions: TableMenuAction[] = [
    {
      label: 'Insert 3×3 table',
      run: () =>
        editor?.chain().focus().insertTable({ rows: 3, cols: 3, withHeaderRow: true }).run(),
    },
    ...(state.inTable
      ? [
          {
            label: 'Add Row Below',
            separatorBefore: true,
            run: () => editor?.chain().focus().addRowAfter().run(),
          },
          { label: 'Add Col After', run: () => editor?.chain().focus().addColumnAfter().run() },
          { label: 'Delete Row', run: () => editor?.chain().focus().deleteRow().run() },
          { label: 'Delete Col', run: () => editor?.chain().focus().deleteColumn().run() },
          {
            label: 'Delete Table',
            danger: true,
            run: () => editor?.chain().focus().deleteTable().run(),
          },
        ]
      : []),
  ];

  // The button groups, then the table menu, collapse from the right into More.
  const tableGroupIndex = buttonGroups.length;
  const visibleGroupCount = useToolbarOverflow(
    toolbarRef,
    moreTriggerRef,
    tableGroupIndex + 1,
    ALWAYS_VISIBLE_GROUPS,
  );
  const overflowActions = buttonGroups.slice(visibleGroupCount).flatMap((group) => group.actions);
  const tableInOverflow = visibleGroupCount <= tableGroupIndex;

  const renderTableActions = () =>
    tableActions.map((action) => (
      <div key={action.label}>
        {action.separatorBefore && <MenuDivider />}
        <button
          type="button"
          onMouseDown={(event) => event.preventDefault()}
          onClick={() => {
            action.run();
            setOpenMenu(null);
          }}
          className={
            action.danger
              ? 'flex w-full items-center rounded-md px-3 py-1.5 text-left text-xs font-medium text-red-600 hover:bg-red-50 pointer-coarse:py-2.5'
              : cn(MENU_ROW_CLASS, 'pointer-coarse:py-2.5')
          }
        >
          {action.label}
        </button>
      </div>
    ));

  return (
    <div
      ref={toolbarRef}
      role="toolbar"
      aria-label="Document formatting toolbar"
      className="relative z-20 flex h-[42px] shrink-0 flex-nowrap items-center gap-0.5 overflow-hidden border-b border-[#e5e7eb] bg-white px-3 pointer-coarse:h-[50px] sm:px-4"
    >
      {buttonGroups.slice(0, visibleGroupCount).map((group, index) => (
        <div
          key={group.id}
          {...{ [TOOLBAR_GROUP_ATTRIBUTE]: index }}
          className="flex shrink-0 items-center gap-0.5"
        >
          {index > 0 && <ToolbarDivider />}
          {group.actions.map((action) => (
            <ToolbarIconButton
              key={action.label}
              label={action.label}
              active={action.active}
              disabled={action.disabled}
              onClick={action.run}
            >
              {action.icon}
            </ToolbarIconButton>
          ))}
        </div>
      ))}

      {/* Table Menu */}
      {!tableInOverflow && (
        <div
          {...{ [TOOLBAR_GROUP_ATTRIBUTE]: tableGroupIndex }}
          className="relative flex shrink-0 items-center gap-0.5"
        >
          <ToolbarDivider />
          <button
            ref={tableTriggerRef}
            type="button"
            title="Table options"
            aria-label="Table options"
            aria-expanded={openMenu === 'table'}
            onMouseDown={(event) => event.preventDefault()}
            onClick={() => toggleMenu('table')}
            className={cn(
              'inline-flex h-8 min-h-8 min-w-8 items-center gap-1 rounded-md px-2 text-xs font-medium transition-colors pointer-coarse:h-10 pointer-coarse:min-h-10',
              state.inTable || openMenu === 'table'
                ? 'bg-[#111827] text-white'
                : 'text-[#374151] hover:bg-[#f3f4f6] hover:text-[#111827]',
            )}
          >
            <TableIcon size={14} aria-hidden="true" />
            <ChevronDown size={12} aria-hidden="true" />
          </button>

          {openMenu === 'table' &&
            typeof document !== 'undefined' &&
            createPortal(
              <div
                ref={popoverRef}
                style={{
                  position: 'fixed',
                  left: `${menuCoords.x}px`,
                  top: `${menuCoords.y}px`,
                  zIndex: 1450,
                }}
                className="min-w-[180px] rounded-lg border border-[#e5e7eb] bg-white p-1 shadow-lg"
              >
                {renderTableActions()}
              </div>,
              document.body,
            )}
        </div>
      )}

      {/* Spacer keeps More pinned to the right edge of the row. */}
      <span className="min-w-0 flex-1" aria-hidden="true" />

      {/* More formatting: text style, font, size, colour, highlight, footnote, inserts, spacing */}
      <div className="relative shrink-0">
        <button
          ref={moreTriggerRef}
          type="button"
          title="More formatting options"
          aria-label="More formatting options"
          aria-expanded={openMenu === 'more'}
          onMouseDown={(event) => event.preventDefault()}
          onClick={() => toggleMenu('more')}
          className={cn(
            'inline-flex h-8 min-h-8 w-8 min-w-8 items-center justify-center rounded-md transition-colors pointer-coarse:h-10 pointer-coarse:min-h-10 pointer-coarse:w-10 pointer-coarse:min-w-10',
            openMenu === 'more'
              ? 'bg-[#111827] text-white'
              : 'text-[#374151] hover:bg-[#f3f4f6] hover:text-[#111827]',
          )}
        >
          <MoreHorizontal size={15} aria-hidden="true" />
        </button>

        {openMenu === 'more' &&
          typeof document !== 'undefined' &&
          createPortal(
            <div
              ref={popoverRef}
              style={{
                position: 'fixed',
                left: `${menuCoords.x}px`,
                top: `${menuCoords.y}px`,
                zIndex: 1450,
              }}
              className="max-h-[min(75vh,640px)] w-[248px] overflow-y-auto rounded-lg border border-[#e5e7eb] bg-white p-1 shadow-lg"
            >
              {/* Row buttons that did not fit on a narrow toolbar */}
              {overflowActions.length > 0 && (
                <>
                  <div className={MENU_SECTION_LABEL_CLASS}>Formatting</div>
                  <div className="flex flex-wrap gap-0.5 px-2 pb-1.5">
                    {overflowActions.map((action) => (
                      <ToolbarIconButton
                        key={action.label}
                        label={action.label}
                        active={action.active}
                        disabled={action.disabled}
                        onClick={action.run}
                      >
                        {action.icon}
                      </ToolbarIconButton>
                    ))}
                  </div>
                  <MenuDivider />
                </>
              )}
              {tableInOverflow && (
                <>
                  <div className={MENU_SECTION_LABEL_CLASS}>Table</div>
                  {renderTableActions()}
                  <MenuDivider />
                </>
              )}

              {/* Text style, font and size */}
              <div className={MENU_SECTION_LABEL_CLASS}>Text</div>
              <div className="flex flex-col gap-1.5 px-3 pb-1.5">
                <select
                  aria-label="Text block style"
                  value={state.blockType}
                  onChange={(event) => {
                    if (!editor) return;
                    const next = event.target.value;
                    if (next === 'p') editor.chain().focus().setParagraph().run();
                    else
                      editor
                        .chain()
                        .focus()
                        .toggleHeading({ level: Number(next[1]) as 1 | 2 | 3 })
                        .run();
                  }}
                  className={MENU_SELECT_CLASS}
                >
                  <option value="p">Paragraph</option>
                  <option value="h1">Heading 1</option>
                  <option value="h2">Heading 2</option>
                  <option value="h3">Heading 3</option>
                </select>
                <div className="flex items-center gap-1.5">
                  <select
                    aria-label="Font family"
                    value={state.fontFamily}
                    onChange={(event) => {
                      if (!editor) return;
                      editor.chain().focus().setFontFamily(event.target.value).run();
                    }}
                    className={cn(MENU_SELECT_CLASS, 'min-w-0 flex-1')}
                  >
                    {FONT_FAMILIES.map((font) => (
                      <option key={font.label} value={font.value}>
                        {font.label}
                      </option>
                    ))}
                  </select>
                  <select
                    aria-label="Font size"
                    value={state.fontSize}
                    onChange={(event) => {
                      if (!editor) return;
                      editor.chain().focus().setFontSize(event.target.value).run();
                    }}
                    className={cn(MENU_SELECT_CLASS, 'w-[72px] shrink-0')}
                  >
                    {FONT_SIZES.map((size) => (
                      <option key={size} value={size}>
                        {size}
                      </option>
                    ))}
                  </select>
                </div>
              </div>

              <MenuDivider />

              {/* Text colour & highlight */}
              <div className="px-3 py-1">
                <div className="mb-1.5 flex items-center justify-between text-[11.5px] font-semibold tracking-wider text-[#6b7280] uppercase">
                  <span>Text Color</span>
                  <button
                    type="button"
                    onMouseDown={(event) => event.preventDefault()}
                    onClick={() => editor?.chain().focus().unsetColor().run()}
                    className="text-xs font-medium tracking-normal text-[#374151] normal-case hover:underline"
                  >
                    Reset
                  </button>
                </div>
                <div className="mb-2.5 flex items-center gap-1.5">
                  {TEXT_COLORS.map((swatch) => (
                    <button
                      key={swatch.value}
                      type="button"
                      title={swatch.label}
                      aria-label={`Text color ${swatch.label}`}
                      onMouseDown={(event) => event.preventDefault()}
                      onClick={() => {
                        editor?.chain().focus().setColor(swatch.value).run();
                        setOpenMenu(null);
                      }}
                      style={{ backgroundColor: swatch.value }}
                      className={cn(
                        'h-6 w-6 rounded-full border transition-transform hover:scale-110',
                        state.textColor === swatch.value
                          ? 'border-[#111827] ring-2 ring-[#111827]/25'
                          : 'border-black/15',
                      )}
                    />
                  ))}
                </div>

                <div className="mb-1.5 flex items-center justify-between text-[11.5px] font-semibold tracking-wider text-[#6b7280] uppercase">
                  <span>Highlight</span>
                  <button
                    type="button"
                    onMouseDown={(event) => event.preventDefault()}
                    onClick={() => {
                      editor?.chain().focus().unsetHighlight().run();
                      setOpenMenu(null);
                    }}
                    className="text-xs font-medium tracking-normal text-[#374151] normal-case hover:underline"
                  >
                    Clear
                  </button>
                </div>
                <div className="flex items-center gap-1.5 pb-1">
                  {HIGHLIGHT_COLORS.map((swatch) => (
                    <button
                      key={swatch.value}
                      type="button"
                      title={`Highlight ${swatch.label}`}
                      aria-label={`Highlight ${swatch.label}`}
                      onMouseDown={(event) => event.preventDefault()}
                      onClick={() => {
                        editor?.chain().focus().toggleHighlight({ color: swatch.value }).run();
                        setOpenMenu(null);
                      }}
                      style={{ backgroundColor: swatch.value }}
                      className={cn(
                        'h-6 w-6 rounded-md border transition-transform hover:scale-110',
                        state.highlightColor === swatch.value
                          ? 'border-[#111827] ring-2 ring-[#111827]/25'
                          : 'border-black/15',
                      )}
                    />
                  ))}
                </div>
              </div>

              <MenuDivider />

              {/* Inserts */}
              <button
                type="button"
                onMouseDown={(event) => event.preventDefault()}
                onClick={() => {
                  editor?.chain().focus().addFootnote().run();
                  setOpenMenu(null);
                }}
                className={MENU_ROW_CLASS}
              >
                <Superscript size={14} aria-hidden="true" />
                <span>Insert Footnote</span>
              </button>

              <button
                type="button"
                onMouseDown={(event) => event.preventDefault()}
                onClick={() => {
                  editor?.chain().focus().setPageBreak().run();
                  setOpenMenu(null);
                }}
                className={cn(MENU_ROW_CLASS, 'justify-between')}
              >
                <span className="inline-flex items-center gap-2">
                  <SeparatorHorizontal size={14} aria-hidden="true" />
                  <span>Insert Page Break</span>
                </span>
                <span className="text-[11.5px] text-[#6b7280]">Ctrl+Enter</span>
              </button>

              <button
                type="button"
                onMouseDown={(event) => event.preventDefault()}
                onClick={() => {
                  editor?.chain().focus().insertCauseTitle().run();
                  setOpenMenu(null);
                }}
                className={MENU_ROW_CLASS}
              >
                <StatutePillarIcon size={14} aria-hidden="true" />
                <span>Insert Cause Title</span>
              </button>

              {onOpenClauseLibrary && (
                <button
                  type="button"
                  onMouseDown={(event) => event.preventDefault()}
                  onClick={() => {
                    setOpenMenu(null);
                    onOpenClauseLibrary();
                  }}
                  className={MENU_ROW_CLASS}
                >
                  <BookOpen size={14} aria-hidden="true" />
                  <span>Insert Clause…</span>
                </button>
              )}

              {onOpenSmartVariablePicker && (
                <button
                  type="button"
                  onMouseDown={(event) => event.preventDefault()}
                  onClick={() => {
                    setOpenMenu(null);
                    onOpenSmartVariablePicker();
                  }}
                  className={MENU_ROW_CLASS}
                >
                  <Braces size={14} aria-hidden="true" />
                  <span>Insert Smart Variable…</span>
                </button>
              )}

              <button
                type="button"
                onMouseDown={(event) => event.preventDefault()}
                onClick={() => {
                  editor?.chain().focus().insertTableOfContents().run();
                  setOpenMenu(null);
                }}
                className={MENU_ROW_CLASS}
              >
                <ListTree size={14} aria-hidden="true" />
                <span>Insert Table of Contents</span>
              </button>

              <button
                type="button"
                onMouseDown={(event) => event.preventDefault()}
                onClick={() => {
                  editor?.chain().focus().unsetAllMarks().clearNodes().run();
                  setOpenMenu(null);
                }}
                className={MENU_ROW_CLASS}
              >
                <RemoveFormatting size={14} aria-hidden="true" />
                <span>Clear Formatting</span>
              </button>

              {onOpenPageSetup && (
                <button
                  type="button"
                  onMouseDown={(event) => event.preventDefault()}
                  onClick={() => {
                    setOpenMenu(null);
                    onOpenPageSetup();
                  }}
                  className={MENU_ROW_CLASS}
                >
                  <Settings2 size={14} aria-hidden="true" />
                  <span>Page Setup…</span>
                </button>
              )}

              <MenuDivider />
              <div className={MENU_SECTION_LABEL_CLASS}>Line Spacing</div>
              <div className="flex items-center gap-1 px-2 pb-1">
                {LINE_HEIGHTS.map((lh) => (
                  <button
                    key={lh}
                    type="button"
                    onMouseDown={(event) => event.preventDefault()}
                    onClick={() => {
                      editor?.chain().focus().setLineHeight(lh).run();
                      setOpenMenu(null);
                    }}
                    className={cn(
                      'flex-1 rounded-md px-2 py-1 text-xs font-medium transition-colors',
                      state.lineHeight === lh
                        ? 'bg-[#111827] text-white'
                        : 'bg-[#f8f9fa] text-[#374151] hover:bg-[#f3f4f6]',
                    )}
                  >
                    {lh}
                  </button>
                ))}
              </div>
            </div>,
            document.body,
          )}
      </div>
    </div>
  );
}
