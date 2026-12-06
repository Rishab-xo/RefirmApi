'use client';

import { useUser } from '@clerk/nextjs';
import type { Editor } from '@tiptap/core';
import { useEditorState } from '@tiptap/react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { findCommentThreadRange } from '../extensions/CommentMark';
import { loadCommentThreads, saveCommentThreads } from '../lib/commentStorage';
import type { CommentAuthor, CommentThread, CommentVisibility } from '../types/comments';

function makeId(prefix: string): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

export interface UseDraftCommentsOptions {
  draftId: string;
  editor: Editor | null;
  onFocusCommentsPanel?: () => void;
}

/**
 * Manages anchored inline comment threads for a legal draft, with Clerk user attribution,
 * localStorage persistence, and bidirectional editor mark synchronization.
 */
export function useDraftComments({
  draftId,
  editor,
  onFocusCommentsPanel,
}: UseDraftCommentsOptions) {
  const { user } = useUser();

  const currentAuthor: CommentAuthor = {
    id: user?.id ?? 'local-user',
    name:
      user?.fullName?.trim() ||
      user?.firstName?.trim() ||
      user?.primaryEmailAddress?.emailAddress?.split('@')[0] ||
      'Advocate',
    imageUrl: user?.imageUrl,
  };

  const [threads, setThreads] = useState<CommentThread[]>([]);
  const [activeThreadId, setActiveThreadId] = useState<string | null>(null);
  const threadsRef = useRef<CommentThread[]>([]);
  const draftIdRef = useRef(draftId);

  useEffect(() => {
    draftIdRef.current = draftId;
    const loaded = loadCommentThreads(draftId);
    threadsRef.current = loaded;
    queueMicrotask(() => {
      if (draftIdRef.current !== draftId) return;
      setThreads(loaded);
      setActiveThreadId(null);
    });
    if (editor && !editor.isDestroyed) {
      editor.commands.setActiveCommentThread(null);
    }
  }, [draftId, editor]);

  const persistThreads = useCallback(
    (updater: (prev: CommentThread[]) => CommentThread[]) => {
      const next = updater(threadsRef.current);
      threadsRef.current = next;
      setThreads(next);
      saveCommentThreads(draftId, next);
    },
    [draftId],
  );

  // Clicking an inline `.legal-comment-mark` opens CommentsPanel and focuses that threadId.
  useEffect(() => {
    if (!editor || editor.isDestroyed) return;
    const dom = editor.view.dom;
    const handleClick = (event: MouseEvent) => {
      const target = event.target;
      if (!(target instanceof HTMLElement)) return;
      const markEl = target.closest<HTMLElement>('[data-comment-thread-id]');
      const threadId = markEl?.dataset.commentThreadId?.trim();
      if (!threadId) return;

      setActiveThreadId(threadId);
      editor.commands.setActiveCommentThread(threadId);
      onFocusCommentsPanel?.();
    };
    dom.addEventListener('click', handleClick);
    return () => {
      dom.removeEventListener('click', handleClick);
    };
  }, [editor, onFocusCommentsPanel]);

  const focusThreadInEditor = useCallback(
    (threadId: string) => {
      setActiveThreadId(threadId);
      if (!editor || editor.isDestroyed) return;
      editor.commands.setActiveCommentThread(threadId);
      const range = findCommentThreadRange(editor, threadId);
      if (!range) return;

      editor.chain().setTextSelection(range.from).focus().run();
      const domAt = editor.view.domAtPos(Math.min(range.from + 1, editor.state.doc.content.size));
      const el = domAt.node instanceof HTMLElement ? domAt.node : domAt.node.parentElement;
      el?.scrollIntoView({ behavior: 'smooth', block: 'center' });
    },
    [editor],
  );

  const addThread = useCallback(
    (input: {
      quotedText: string;
      body: string;
      visibility?: CommentVisibility;
      from: number;
      to: number;
    }) => {
      const cleanBody = input.body.trim();
      if (!cleanBody) return null;

      if (!editor || editor.isDestroyed) return null;
      const docSize = editor.state.doc.content.size;
      const safeFrom = Math.max(0, Math.min(input.from, docSize));
      const safeTo = Math.max(safeFrom, Math.min(input.to, docSize));
      if (safeFrom >= safeTo) return null;

      // Re-align slightly drifted selection if quoted text moved nearby
      let targetFrom = safeFrom;
      let targetTo = safeTo;
      const quote = input.quotedText.trim();
      if (quote && editor.state.doc.textBetween(targetFrom, targetTo, ' ').trim() !== quote) {
        const windowStart = Math.max(0, safeFrom - 200);
        const windowEnd = Math.min(docSize, safeTo + 200);
        const nearby = editor.state.doc.textBetween(windowStart, windowEnd, '\n');
        const relIdx = nearby.indexOf(quote);
        if (relIdx !== -1) {
          targetFrom = Math.min(docSize, windowStart + relIdx);
          targetTo = Math.min(docSize, targetFrom + quote.length);
        }
      }

      const now = new Date().toISOString();
      const threadId = makeId('thread');
      const visibility: CommentVisibility = input.visibility ?? 'internal';

      const applied = editor.commands.setCommentThread({
        threadId,
        visibility,
        from: targetFrom,
        to: targetTo,
      });
      if (!applied) return null;

      const newThread: CommentThread = {
        id: threadId,
        draftId,
        quotedText: quote,
        visibility,
        resolved: false,
        createdAt: now,
        updatedAt: now,
        replies: [
          {
            id: makeId('reply'),
            authorId: currentAuthor.id,
            authorName: currentAuthor.name,
            body: cleanBody,
            createdAt: now,
          },
        ],
      };

      persistThreads((prev) => [newThread, ...prev]);
      setActiveThreadId(threadId);
      return newThread;
    },
    [currentAuthor.id, currentAuthor.name, draftId, editor, persistThreads],
  );

  const addReply = useCallback(
    (threadId: string, body: string) => {
      const cleanBody = body.trim();
      if (!cleanBody) return;
      const now = new Date().toISOString();
      persistThreads((prev) =>
        prev.map((thread) =>
          thread.id === threadId
            ? {
                ...thread,
                updatedAt: now,
                replies: [
                  ...thread.replies,
                  {
                    id: makeId('reply'),
                    authorId: currentAuthor.id,
                    authorName: currentAuthor.name,
                    body: cleanBody,
                    createdAt: now,
                  },
                ],
              }
            : thread,
        ),
      );
    },
    [currentAuthor.id, currentAuthor.name, persistThreads],
  );

  const editReply = useCallback(
    (threadId: string, replyId: string, body: string) => {
      const cleanBody = body.trim();
      if (!cleanBody) return;
      const now = new Date().toISOString();
      persistThreads((prev) =>
        prev.map((thread) =>
          thread.id === threadId
            ? {
                ...thread,
                updatedAt: now,
                replies: thread.replies.map((reply) =>
                  reply.id === replyId ? { ...reply, body: cleanBody, updatedAt: now } : reply,
                ),
              }
            : thread,
        ),
      );
    },
    [persistThreads],
  );

  const toggleResolveThread = useCallback(
    (threadId: string) => {
      const target = threadsRef.current.find((t) => t.id === threadId);
      if (!target) return;
      const nextResolved = !target.resolved;
      const now = new Date().toISOString();

      editor?.commands.updateCommentThreadState(threadId, { resolved: nextResolved });

      persistThreads((prev) =>
        prev.map((thread) =>
          thread.id === threadId
            ? {
                ...thread,
                resolved: nextResolved,
                resolvedBy: nextResolved ? currentAuthor.name : undefined,
                resolvedAt: nextResolved ? now : undefined,
                updatedAt: now,
              }
            : thread,
        ),
      );
    },
    [currentAuthor.name, editor, persistThreads],
  );

  const updateThreadVisibility = useCallback(
    (threadId: string, visibility: CommentVisibility) => {
      const now = new Date().toISOString();
      editor?.commands.updateCommentThreadState(threadId, { visibility });
      persistThreads((prev) =>
        prev.map((thread) =>
          thread.id === threadId ? { ...thread, visibility, updatedAt: now } : thread,
        ),
      );
    },
    [editor, persistThreads],
  );

  const deleteThread = useCallback(
    (threadId: string) => {
      editor?.commands.unsetCommentThread(threadId);
      persistThreads((prev) => prev.filter((thread) => thread.id !== threadId));
      setActiveThreadId((curr) => (curr === threadId ? null : curr));
    },
    [editor, persistThreads],
  );

  const openCount = threads.filter((t) => !t.resolved).length;
  const resolvedCount = threads.length - openCount;

  const anchoredSignature =
    useEditorState({
      editor,
      selector: (ctx) => {
        const instance = ctx.editor;
        if (!instance || instance.isDestroyed) return '';
        const present: string[] = [];
        instance.state.doc.descendants((node) => {
          if (!node.isText) return;
          for (const mark of node.marks) {
            if (mark.type.name === 'comment' && typeof mark.attrs.threadId === 'string') {
              if (!present.includes(mark.attrs.threadId)) {
                present.push(mark.attrs.threadId);
              }
            }
          }
        });
        return present.sort().join('|');
      },
    }) ?? '';

  const anchoredThreadIds = new Set(anchoredSignature ? anchoredSignature.split('|') : []);

  return {
    currentAuthor,
    threads,
    activeThreadId,
    setActiveThreadId,
    anchoredThreadIds,
    openCount,
    resolvedCount,
    focusThreadInEditor,
    addThread,
    addReply,
    editReply,
    toggleResolveThread,
    updateThreadVisibility,
    deleteThread,
  };
}
