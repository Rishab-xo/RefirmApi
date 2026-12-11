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
  Highlighter,
  Italic,
  List,
  ListOrdered,
  ListTree,
  MoreHorizontal,
  Palette,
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
        'inline-flex h-[34px] min-h-[34px] w-[34px] min-w-[34px] shrink-0 items-center justify-center rounded-lg text-sm transition-colors disabled:pointer-events-none disabled:opacity-40',
        active
          ? 'bg-[#111110] text-white shadow-xs'
          : 'text-[#3A3A3A] hover:bg-[#F3EFEA] hover:text-[#111110]',
      )}
    >
      {children}
    </button>
  );
}

type PopoverKind = 'color' | 'table' | 'more' | null;

/**
 * Word-style single horizontal toolbar powered by Tiptap v3 `useEditorState`.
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
  const colorTriggerRef = useRef<HTMLButtonElement>(null);
  const tableTriggerRef = useRef<HTMLButtonElement>(null);
  const moreTriggerRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (!openMenu) return;

    const updatePosition = () => {
      const anchor =
        openMenu === 'color'
          ? colorTriggerRef.current
          : openMenu === 'table'
            ? tableTriggerRef.current
            : moreTriggerRef.current;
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

  return (
    <div
      ref={toolbarRef}
      role="toolbar"
      aria-label="Document formatting toolbar"
      className="relative z-20 flex flex-nowrap items-center gap-1 overflow-x-auto border-b border-[#E7E7E4]/85 bg-white/95 px-3 py-1.5 backdrop-blur-md sm:px-4 2xl:flex-wrap"
    >
      <ToolbarIconButton
        label="Undo"
        disabled={!state.canUndo}
        onClick={() => editor?.chain().focus().undo().run()}
      >
        <Undo2 size={15} aria-hidden="true" />
      </ToolbarIconButton>
      <ToolbarIconButton
        label="Redo"
        disabled={!state.canRedo}
        onClick={() => editor?.chain().focus().redo().run()}
      >
        <Redo2 size={15} aria-hidden="true" />
      </ToolbarIconButton>

      <span className="mx-1 h-5 w-px shrink-0 bg-[#E7E7E4]" aria-hidden="true" />

      {/* Block type selector */}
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
        className="h-[34px] shrink-0 rounded-lg border border-[#E7E7E4] bg-white px-2 text-xs font-medium text-[#111110] outline-none hover:border-[#D4D3CE]"
      >
        <option value="p">Paragraph</option>
        <option value="h1">Heading 1</option>
        <option value="h2">Heading 2</option>
        <option value="h3">Heading 3</option>
      </select>

      {/* Font family selector */}
      <select
        aria-label="Font family"
        value={state.fontFamily}
        onChange={(event) => {
          if (!editor) return;
          editor.chain().focus().setFontFamily(event.target.value).run();
        }}
        className="hidden h-[34px] max-w-[138px] shrink-0 rounded-lg border border-[#E7E7E4] bg-white px-2 text-xs font-medium text-[#111110] outline-none hover:border-[#D4D3CE] sm:inline-block"
      >
        {FONT_FAMILIES.map((font) => (
          <option key={font.label} value={font.value}>
            {font.label}
          </option>
        ))}
      </select>

      {/* Font size selector */}
      <select
        aria-label="Font size"
        value={state.fontSize}
        onChange={(event) => {
          if (!editor) return;
          editor.chain().focus().setFontSize(event.target.value).run();
        }}
        className="hidden h-[34px] shrink-0 rounded-lg border border-[#E7E7E4] bg-white px-1.5 text-xs font-medium text-[#111110] outline-none hover:border-[#D4D3CE] md:inline-block"
      >
        {FONT_SIZES.map((size) => (
          <option key={size} value={size}>
            {size}
          </option>
        ))}
      </select>

      <span className="mx-1 h-5 w-px shrink-0 bg-[#E7E7E4]" aria-hidden="true" />

      {/* Inline formatting */}
      <ToolbarIconButton
        label="Bold"
        active={state.isBold}
        onClick={() => editor?.chain().focus().toggleBold().run()}
      >
        <Bold size={15} aria-hidden="true" />
      </ToolbarIconButton>
      <ToolbarIconButton
        label="Italic"
        active={state.isItalic}
        onClick={() => editor?.chain().focus().toggleItalic().run()}
      >
        <Italic size={15} aria-hidden="true" />
      </ToolbarIconButton>
      <ToolbarIconButton
        label="Underline"
        active={state.isUnderline}
        onClick={() => editor?.chain().focus().toggleUnderline().run()}
      >
        <UnderlineIcon size={15} aria-hidden="true" />
      </ToolbarIconButton>
      <ToolbarIconButton
        label="Strikethrough"
        active={state.isStrike}
        onClick={() => editor?.chain().focus().toggleStrike().run()}
      >
        <Strikethrough size={15} aria-hidden="true" />
      </ToolbarIconButton>

      {/* Text Color & Highlight Swatches Popover */}
      <div className="relative shrink-0">
        <button
          ref={colorTriggerRef}
          type="button"
          title="Text color & highlight"
          aria-label="Text color and highlight"
          aria-expanded={openMenu === 'color'}
          onMouseDown={(event) => event.preventDefault()}
          onClick={() => toggleMenu('color')}
          className={cn(
            'inline-flex h-[34px] min-h-[34px] min-w-[34px] items-center gap-1 rounded-lg px-2 text-xs font-medium transition-colors',
            openMenu === 'color' || state.highlightColor
              ? 'bg-[#F3EFEA] text-[#111110]'
              : 'text-[#3A3A3A] hover:bg-[#F3EFEA] hover:text-[#111110]',
          )}
        >
          <Palette size={14} style={{ color: state.textColor }} aria-hidden="true" />
          <Highlighter
            size={13}
            className={state.highlightColor ? 'text-[#963417]' : 'text-[#3A3A3A]/65'}
            aria-hidden="true"
          />
          <ChevronDown size={12} aria-hidden="true" />
        </button>

        {openMenu === 'color' &&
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
              className="w-[216px] rounded-xl border border-[#E7E7E4] bg-white p-3 shadow-lg"
            >
              <div className="mb-2 flex items-center justify-between text-[11px] font-semibold text-[#3A3A3A]/70 uppercase">
                <span>Text Color</span>
                <button
                  type="button"
                  onMouseDown={(event) => event.preventDefault()}
                  onClick={() => editor?.chain().focus().unsetColor().run()}
                  className="text-[11px] font-medium text-[#963417] normal-case hover:underline"
                >
                  Reset
                </button>
              </div>
              <div className="mb-3 flex items-center gap-1.5">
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
                        ? 'border-[#111110] ring-2 ring-[#963417]/35'
                        : 'border-black/15',
                    )}
                  />
                ))}
              </div>

              <div className="mb-2 flex items-center justify-between text-[11px] font-semibold text-[#3A3A3A]/70 uppercase">
                <span>Highlight</span>
                <button
                  type="button"
                  onMouseDown={(event) => event.preventDefault()}
                  onClick={() => {
                    editor?.chain().focus().unsetHighlight().run();
                    setOpenMenu(null);
                  }}
                  className="text-[11px] font-medium text-[#963417] normal-case hover:underline"
                >
                  Clear
                </button>
              </div>
              <div className="flex items-center gap-1.5">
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
                        ? 'border-[#111110] ring-2 ring-[#963417]/35'
                        : 'border-black/15',
                    )}
                  />
                ))}
              </div>
            </div>,
            document.body,
          )}
      </div>

      <span className="mx-1 h-5 w-px shrink-0 bg-[#E7E7E4]" aria-hidden="true" />

      {/* Alignment */}
      <ToolbarIconButton
        label="Align left"
        active={state.align === 'left'}
        onClick={() => editor?.chain().focus().setTextAlign('left').run()}
      >
        <AlignLeft size={15} aria-hidden="true" />
      </ToolbarIconButton>
      <ToolbarIconButton
        label="Align center"
        active={state.align === 'center'}
        onClick={() => editor?.chain().focus().setTextAlign('center').run()}
      >
        <AlignCenter size={15} aria-hidden="true" />
      </ToolbarIconButton>
      <ToolbarIconButton
        label="Align right"
        active={state.align === 'right'}
        onClick={() => editor?.chain().focus().setTextAlign('right').run()}
      >
        <AlignRight size={15} aria-hidden="true" />
      </ToolbarIconButton>
      <ToolbarIconButton
        label="Justify"
        active={state.align === 'justify'}
        onClick={() => editor?.chain().focus().setTextAlign('justify').run()}
      >
        <AlignJustify size={15} aria-hidden="true" />
      </ToolbarIconButton>

      <span className="mx-1 h-5 w-px shrink-0 bg-[#E7E7E4]" aria-hidden="true" />

      {/* Lists */}
      <ToolbarIconButton
        label="Bulleted list"
        active={state.isBulletList}
        onClick={() => editor?.chain().focus().toggleBulletList().run()}
      >
        <List size={15} aria-hidden="true" />
      </ToolbarIconButton>
      <ToolbarIconButton
        label="Numbered list"
        active={state.isOrderedList}
        onClick={() => editor?.chain().focus().toggleOrderedList().run()}
      >
        <ListOrdered size={15} aria-hidden="true" />
      </ToolbarIconButton>

      <ToolbarIconButton
        label="Insert footnote"
        onClick={() => editor?.chain().focus().addFootnote().run()}
      >
        <Superscript size={15} aria-hidden="true" />
      </ToolbarIconButton>

      {/* Table Menu */}
      <div className="relative shrink-0">
        <button
          ref={tableTriggerRef}
          type="button"
          title="Table options"
          aria-label="Table options"
          aria-expanded={openMenu === 'table'}
          onMouseDown={(event) => event.preventDefault()}
          onClick={() => toggleMenu('table')}
          className={cn(
            'inline-flex h-[34px] min-h-[34px] min-w-[34px] items-center gap-1 rounded-lg px-2 text-xs font-medium transition-colors',
            state.inTable || openMenu === 'table'
              ? 'bg-[#111110] text-white'
              : 'text-[#3A3A3A] hover:bg-[#F3EFEA] hover:text-[#111110]',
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
              className="min-w-[180px] rounded-xl border border-[#E7E7E4] bg-white p-1.5 shadow-lg"
            >
              <button
                type="button"
                onMouseDown={(event) => event.preventDefault()}
                onClick={() => {
                  editor
                    ?.chain()
                    .focus()
                    .insertTable({ rows: 3, cols: 3, withHeaderRow: true })
                    .run();
                  setOpenMenu(null);
                }}
                className="flex w-full items-center rounded-lg px-3 py-1.5 text-left text-xs font-medium text-[#111110] hover:bg-[#FAF6F2]"
              >
                Insert 3×3 table
              </button>
              {state.inTable && (
                <>
                  <div className="my-1 h-px bg-[#E7E7E4]" />
                  <button
                    type="button"
                    onMouseDown={(event) => event.preventDefault()}
                    onClick={() => {
                      editor?.chain().focus().addRowAfter().run();
                      setOpenMenu(null);
                    }}
                    className="flex w-full items-center rounded-lg px-3 py-1.5 text-left text-xs text-[#3A3A3A] hover:bg-[#FAF6F2]"
                  >
                    Add Row Below
                  </button>
                  <button
                    type="button"
                    onMouseDown={(event) => event.preventDefault()}
                    onClick={() => {
                      editor?.chain().focus().addColumnAfter().run();
                      setOpenMenu(null);
                    }}
                    className="flex w-full items-center rounded-lg px-3 py-1.5 text-left text-xs text-[#3A3A3A] hover:bg-[#FAF6F2]"
                  >
                    Add Col After
                  </button>
                  <button
                    type="button"
                    onMouseDown={(event) => event.preventDefault()}
                    onClick={() => {
                      editor?.chain().focus().deleteRow().run();
                      setOpenMenu(null);
                    }}
                    className="flex w-full items-center rounded-lg px-3 py-1.5 text-left text-xs text-[#3A3A3A] hover:bg-[#FAF6F2]"
                  >
                    Delete Row
                  </button>
                  <button
                    type="button"
                    onMouseDown={(event) => event.preventDefault()}
                    onClick={() => {
                      editor?.chain().focus().deleteColumn().run();
                      setOpenMenu(null);
                    }}
                    className="flex w-full items-center rounded-lg px-3 py-1.5 text-left text-xs text-[#3A3A3A] hover:bg-[#FAF6F2]"
                  >
                    Delete Col
                  </button>
                  <button
                    type="button"
                    onMouseDown={(event) => event.preventDefault()}
                    onClick={() => {
                      editor?.chain().focus().deleteTable().run();
                      setOpenMenu(null);
                    }}
                    className="flex w-full items-center rounded-lg px-3 py-1.5 text-left text-xs font-medium text-red-600 hover:bg-red-50"
                  >
                    Delete Table
                  </button>
                </>
              )}
            </div>,
            document.body,
          )}
      </div>

      {/* Overflow (...) Menu: Page Break, Clear Formatting, Line Spacing */}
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
            'inline-flex h-[34px] min-h-[34px] w-[34px] min-w-[34px] items-center justify-center rounded-lg transition-colors',
            openMenu === 'more'
              ? 'bg-[#111110] text-white'
              : 'text-[#3A3A3A] hover:bg-[#F3EFEA] hover:text-[#111110]',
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
              className="min-w-[205px] rounded-xl border border-[#E7E7E4] bg-white p-1.5 shadow-lg"
            >
              <button
                type="button"
                onMouseDown={(event) => event.preventDefault()}
                onClick={() => {
                  editor?.chain().focus().setPageBreak().run();
                  setOpenMenu(null);
                }}
                className="flex w-full items-center justify-between gap-2 rounded-lg px-3 py-1.5 text-left text-xs font-medium text-[#111110] hover:bg-[#FAF6F2]"
              >
                <span className="inline-flex items-center gap-2">
                  <SeparatorHorizontal size={14} aria-hidden="true" />
                  <span>Insert Page Break</span>
                </span>
                <span className="text-[10.5px] text-[#3A3A3A]/55">Ctrl+Enter</span>
              </button>

              <button
                type="button"
                onMouseDown={(event) => event.preventDefault()}
                onClick={() => {
                  editor?.chain().focus().insertCauseTitle().run();
                  setOpenMenu(null);
                }}
                className="flex w-full items-center gap-2 rounded-lg px-3 py-1.5 text-left text-xs font-medium text-[#111110] hover:bg-[#FAF6F2]"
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
                  className="flex w-full items-center gap-2 rounded-lg px-3 py-1.5 text-left text-xs font-medium text-[#111110] hover:bg-[#FAF6F2]"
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
                  className="flex w-full items-center gap-2 rounded-lg px-3 py-1.5 text-left text-xs font-medium text-[#111110] hover:bg-[#FAF6F2]"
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
                className="flex w-full items-center gap-2 rounded-lg px-3 py-1.5 text-left text-xs font-medium text-[#111110] hover:bg-[#FAF6F2]"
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
                className="flex w-full items-center gap-2 rounded-lg px-3 py-1.5 text-left text-xs font-medium text-[#111110] hover:bg-[#FAF6F2]"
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
                  className="flex w-full items-center gap-2 rounded-lg px-3 py-1.5 text-left text-xs font-medium text-[#111110] hover:bg-[#FAF6F2]"
                >
                  <Settings2 size={14} aria-hidden="true" />
                  <span>Page Setup…</span>
                </button>
              )}

              <div className="my-1.5 h-px bg-[#E7E7E4]" />
              <div className="px-3 py-1 text-[10.5px] font-semibold tracking-wider text-[#3A3A3A]/60 uppercase">
                Line Spacing
              </div>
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
                        ? 'bg-[#111110] text-white'
                        : 'bg-[#FAF6F2] text-[#3A3A3A] hover:bg-[#F3EFEA]',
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
