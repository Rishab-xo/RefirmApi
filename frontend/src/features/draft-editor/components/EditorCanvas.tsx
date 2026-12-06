'use client';

import { EditorContent, type Editor } from '@tiptap/react';
import '../styles/editor-canvas.css';

interface EditorCanvasProps {
  editor: Editor | null;
}

/**
 * Centered scrollable A4/Legal paper host for PaginationPlus dynamic sheets & Continuous view.
 */
export function EditorCanvas({ editor }: EditorCanvasProps) {
  return (
    <div className="legal-editor-canvas-wrap min-w-0 flex-1 overflow-y-auto px-3 py-5 sm:px-6 sm:py-8">
      <div className="legal-editor-sheet-host">
        <EditorContent editor={editor} />
      </div>
    </div>
  );
}
