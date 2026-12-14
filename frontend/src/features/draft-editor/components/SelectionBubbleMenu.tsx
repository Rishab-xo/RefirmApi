'use client';

import { computePosition, flip, offset, shift, type VirtualElement } from '@floating-ui/dom';
import type { Editor } from '@tiptap/core';
import {
  Bold,
  Italic,
  ListPlus,
  MessageSquarePlus,
  Sparkles,
  Underline as UnderlineIcon,
  Wand2,
  X,
} from 'lucide-react';
import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { cn } from '@/lib/cn';
import type { DraftAiCommandId } from '../lib/legalDraftPrompts';
import type { PendingCommentSelection } from '../types/comments';

interface SelectionBubbleMenuProps {
  editor: Editor | null;
  isStreaming: boolean;
  onRunCommand: (options: {
    command: DraftAiCommandId;
    customInstruction?: string;
    explicitRange?: { from: number; to: number };
  }) => void;
  onComment?: (selection: PendingCommentSelection) => void;
  /** Renders the free-form `Ask AI…` prompt (default true). */
  showAskAi?: boolean;
}

export function SelectionBubbleMenu({
  editor,
  isStreaming,
  onRunCommand,
  onComment,
  showAskAi = true,
}: SelectionBubbleMenuProps) {
  const menuRef = useRef<HTMLDivElement>(null);
  const customInputRef = useRef<HTMLInputElement>(null);
  const savedRangeRef = useRef<{ from: number; to: number } | null>(null);

  const [visible, setVisible] = useState(false);
  const [askAiOpen, setAskAiOpen] = useState(false);
  const [customPrompt, setCustomPrompt] = useState('');
  const [coords, setCoords] = useState({ x: 0, y: 0 });

  const hideMenu = useCallback(() => {
    setVisible(false);
    setAskAiOpen(false);
  }, []);

  const updateMenuPosition = useCallback(() => {
    if (!editor || editor.isDestroyed || editor.view.composing || isStreaming) {
      hideMenu();
      return;
    }

    const activeEl = document.activeElement;
    if (
      activeEl instanceof HTMLInputElement ||
      activeEl instanceof HTMLTextAreaElement ||
      activeEl?.closest('.legal-cause-title')
    ) {
      if (!menuRef.current?.contains(activeEl)) {
        hideMenu();
        return;
      }
    }

    if (document.querySelector('.slash-command-menu')) {
      hideMenu();
      return;
    }

    const { from, to, empty } = editor.state.selection;
    if (empty || from >= to) {
      hideMenu();
      return;
    }

    if (editor.isActive('causeTitle') || editor.isActive('tableOfContentsBlock')) {
      hideMenu();
      return;
    }

    const selectedText = editor.state.doc.textBetween(from, to, ' ').trim();
    if (!selectedText) {
      hideMenu();
      return;
    }

    savedRangeRef.current = { from, to };
    const startCoords = editor.view.coordsAtPos(from);
    const endCoords = editor.view.coordsAtPos(to);
    const rect = new DOMRect(
      Math.min(startCoords.left, endCoords.left),
      Math.min(startCoords.top, endCoords.top),
      Math.max(12, Math.abs(endCoords.right - startCoords.left)),
      Math.max(16, Math.abs(endCoords.bottom - startCoords.top)),
    );

    const virtualEl: VirtualElement = {
      getBoundingClientRect: () => rect,
    };

    setVisible(true);
    requestAnimationFrame(() => {
      const el = menuRef.current;
      if (!el) return;
      void computePosition(virtualEl, el, {
        placement: 'top',
        strategy: 'fixed',
        middleware: [offset(10), flip({ padding: 12 }), shift({ padding: 12 })],
      }).then(({ x, y }) => {
        setCoords({ x, y });
      });
    });
  }, [editor, hideMenu, isStreaming]);

  useEffect(() => {
    if (!editor || editor.isDestroyed) return;
    const onSelectionUpdate = () => updateMenuPosition();
    const onBlur = ({ event }: { event: FocusEvent }) => {
      const nextTarget = event.relatedTarget as Node | null;
      if (nextTarget && menuRef.current?.contains(nextTarget)) return;
      if (!askAiOpen) hideMenu();
    };

    editor.on('selectionUpdate', onSelectionUpdate);
    editor.on('transaction', onSelectionUpdate);
    editor.on('blur', onBlur);

    const canvasWrap = editor.view.dom.closest('.legal-editor-canvas-wrap');
    const onReposition = () => {
      if (visible) updateMenuPosition();
    };
    canvasWrap?.addEventListener('scroll', onReposition, { passive: true });
    window.addEventListener('resize', onReposition, { passive: true });

    const onPointerDownOutside = (event: PointerEvent) => {
      if (!askAiOpen) return;
      if (menuRef.current && !menuRef.current.contains(event.target as Node)) {
        hideMenu();
      }
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && visible) {
        hideMenu();
        editor.commands.focus();
      }
    };

    document.addEventListener('pointerdown', onPointerDownOutside);
    document.addEventListener('keydown', onKeyDown);

    return () => {
      editor.off('selectionUpdate', onSelectionUpdate);
      editor.off('transaction', onSelectionUpdate);
      editor.off('blur', onBlur);
      canvasWrap?.removeEventListener('scroll', onReposition);
      window.removeEventListener('resize', onReposition);
      document.removeEventListener('pointerdown', onPointerDownOutside);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [askAiOpen, editor, hideMenu, updateMenuPosition, visible]);

  const handleCustomSubmit = (event: FormEvent) => {
    event.preventDefault();
    const instruction = customPrompt.trim();
    if (!instruction) return;
    const range = savedRangeRef.current ?? undefined;
    setCustomPrompt('');
    hideMenu();
    onRunCommand({
      command: 'custom',
      customInstruction: instruction,
      explicitRange: range,
    });
  };

  if (!editor || !visible) return null;

  return (
    <div
      ref={menuRef}
      role="toolbar"
      aria-label="Selection AI and formatting toolbar"
      style={{ position: 'fixed', left: `${coords.x}px`, top: `${coords.y}px`, zIndex: 1400 }}
      className="flex max-w-[calc(100vw-16px)] flex-col gap-1.5 rounded-xl border border-[#E7E7E4] bg-white/98 p-1 shadow-[0_14px_34px_rgba(17,17,16,0.16)] backdrop-blur-lg"
    >
      <div className="flex flex-wrap items-center gap-0.5">
        <button
          type="button"
          aria-expanded={askAiOpen}
          onMouseDown={(e) => e.preventDefault()}
          onClick={() => {
            hideMenu();
            onRunCommand({
              command: 'strengthen',
              explicitRange: savedRangeRef.current ?? undefined,
            });
          }}
          className="inline-flex h-7 items-center gap-1 rounded-lg px-2 text-xs font-medium text-[#963417] hover:bg-[#FFF5EF]"
        >
          <Sparkles size={13} aria-hidden="true" />
          <span>Strengthen</span>
        </button>

        <button
          type="button"
          aria-expanded={askAiOpen}
          onMouseDown={(e) => e.preventDefault()}
          onClick={() => {
            hideMenu();
            onRunCommand({
              command: 'make-plain',
              explicitRange: savedRangeRef.current ?? undefined,
            });
          }}
          className="inline-flex h-7 items-center gap-1 rounded-lg px-2 text-xs font-medium text-[#111110] hover:bg-[#FAF8F5]"
        >
          <Wand2 size={13} aria-hidden="true" />
          <span>Make plain</span>
        </button>

        <button
          type="button"
          aria-expanded={askAiOpen}
          onMouseDown={(e) => e.preventDefault()}
          onClick={() => {
            hideMenu();
            onRunCommand({
              command: 'add-detail',
              explicitRange: savedRangeRef.current ?? undefined,
            });
          }}
          className="inline-flex h-7 items-center gap-1 rounded-lg px-2 text-xs font-medium text-[#111110] hover:bg-[#FAF8F5]"
        >
          <ListPlus size={13} aria-hidden="true" />
          <span>Add detail</span>
        </button>

        {showAskAi && (
          <button
            type="button"
            aria-expanded={askAiOpen}
            onMouseDown={(e) => e.preventDefault()}
            onClick={() => {
              setAskAiOpen((open) => {
                const next = !open;
                if (next) {
                  requestAnimationFrame(() => customInputRef.current?.focus());
                }
                return next;
              });
            }}
            className={cn(
              'inline-flex h-7 items-center gap-1 rounded-lg px-2 text-xs font-medium transition-colors',
              askAiOpen ? 'bg-[#963417] text-white' : 'text-[#111110] hover:bg-[#FAF8F5]',
            )}
          >
            <span>Ask AI…</span>
          </button>
        )}

        {onComment && (
          <button
            type="button"
            onMouseDown={(e) => e.preventDefault()}
            onClick={() => {
              const range = savedRangeRef.current ?? {
                from: editor.state.selection.from,
                to: editor.state.selection.to,
              };
              const quotedText = editor.state.doc.textBetween(range.from, range.to, ' ').trim();
              if (!quotedText) return;
              hideMenu();
              onComment({ from: range.from, to: range.to, quotedText });
            }}
            className="inline-flex h-7 items-center gap-1 rounded-lg px-2 text-xs font-medium text-[#111110] hover:bg-[#FAF8F5]"
          >
            <MessageSquarePlus size={13} className="text-[#963417]" aria-hidden="true" />
            <span>Comment</span>
          </button>
        )}

        <span className="mx-1 h-4 w-px bg-[#E7E7E4]" aria-hidden="true" />

        <button
          type="button"
          aria-label="Bold"
          aria-pressed={editor.isActive('bold')}
          onMouseDown={(e) => e.preventDefault()}
          onClick={() => editor.chain().focus().toggleBold().run()}
          className={cn(
            'inline-flex h-7 w-7 items-center justify-center rounded-lg text-xs',
            editor.isActive('bold')
              ? 'bg-[#111110] text-white'
              : 'text-[#3A3A3A] hover:bg-[#FAF8F5]',
          )}
        >
          <Bold size={13} aria-hidden="true" />
        </button>

        <button
          type="button"
          aria-label="Italic"
          aria-pressed={editor.isActive('italic')}
          onMouseDown={(e) => e.preventDefault()}
          onClick={() => editor.chain().focus().toggleItalic().run()}
          className={cn(
            'inline-flex h-7 w-7 items-center justify-center rounded-lg text-xs',
            editor.isActive('italic')
              ? 'bg-[#111110] text-white'
              : 'text-[#3A3A3A] hover:bg-[#FAF8F5]',
          )}
        >
          <Italic size={13} aria-hidden="true" />
        </button>

        <button
          type="button"
          aria-label="Underline"
          aria-pressed={editor.isActive('underline')}
          onMouseDown={(e) => e.preventDefault()}
          onClick={() => editor.chain().focus().toggleUnderline().run()}
          className={cn(
            'inline-flex h-7 w-7 items-center justify-center rounded-lg text-xs',
            editor.isActive('underline')
              ? 'bg-[#111110] text-white'
              : 'text-[#3A3A3A] hover:bg-[#FAF8F5]',
          )}
        >
          <UnderlineIcon size={13} aria-hidden="true" />
        </button>
      </div>

      {showAskAi && askAiOpen && (
        <form
          onSubmit={handleCustomSubmit}
          className="flex items-center gap-1 border-t border-[#E7E7E4]/80 pt-1"
        >
          <input
            ref={customInputRef}
            type="text"
            value={customPrompt}
            onChange={(e) => setCustomPrompt(e.target.value)}
            placeholder="e.g. Make more persuasive for bail hearing..."
            aria-label="Custom AI instruction for selected text"
            className="h-7 min-w-[160px] flex-1 rounded-md border border-[#D4D3CE] bg-[#FAF9F6] px-2 text-xs text-[#111110] outline-none focus:border-[#963417] sm:min-w-[240px]"
          />
          <button
            type="submit"
            disabled={!customPrompt.trim()}
            className="inline-flex h-7 items-center rounded-md bg-[#963417] px-2.5 text-xs font-medium text-white disabled:opacity-40"
          >
            Apply
          </button>
          <button
            type="button"
            aria-label="Cancel custom prompt"
            onClick={() => {
              setAskAiOpen(false);
              requestAnimationFrame(() => editor.commands.focus());
            }}
            className="inline-flex h-7 w-7 items-center justify-center rounded-md text-[#3A3A3A]/70 hover:bg-[#FAF8F5]"
          >
            <X size={13} aria-hidden="true" />
          </button>
        </form>
      )}
    </div>
  );
}
