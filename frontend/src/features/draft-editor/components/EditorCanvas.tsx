'use client';

import { EditorContent, type Editor } from '@tiptap/react';
import { useRef } from 'react';
import { useFitToWidthZoom } from '../hooks/useFitToWidthZoom';
import '../styles/editor-canvas.css';

interface EditorCanvasProps {
  editor: Editor | null;
}

/**
 * Centered scrollable A4/Legal paper host for PaginationPlus dynamic sheets & Continuous view.
 * When the column is narrower than the paper (chat and side panels open), the sheet is scaled
 * down to fit, like a word processor's "fit to width"; the document itself is unchanged.
 */
export function EditorCanvas({ editor }: EditorCanvasProps) {
  const scrollRef = useRef<HTMLDivElement>(null);
  const hostRef = useRef<HTMLDivElement>(null);
  const zoom = useFitToWidthZoom(scrollRef, hostRef, editor);

  return (
    <div
      ref={scrollRef}
      className="legal-editor-canvas-wrap min-w-0 flex-1 overflow-y-auto px-3 py-5 sm:px-6 sm:py-8"
    >
      <div
        ref={hostRef}
        className="legal-editor-sheet-host"
        style={zoom < 1 ? { zoom } : undefined}
        data-canvas-zoom={zoom}
      >
        <EditorContent editor={editor} />
      </div>
    </div>
  );
}
