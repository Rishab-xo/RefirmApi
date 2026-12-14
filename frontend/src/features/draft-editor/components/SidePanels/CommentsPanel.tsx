'use client';

import {
  ArrowLeft,
  CheckCircle2,
  Eye,
  Lock,
  MessageSquare,
  Pencil,
  RotateCcw,
  Send,
  Trash2,
  X,
} from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { Button } from '@/components/ui/Button';
import { cn } from '@/lib/cn';
import type {
  CommentThread,
  CommentVisibility,
  PendingCommentSelection,
} from '../../types/comments';

interface CommentsPanelProps {
  open: boolean;
  onClose: () => void;
  /** Shows a Back button that returns to the host's own side panel. */
  onBack?: () => void;
  threads: CommentThread[];
  activeThreadId: string | null;
  anchoredThreadIds: Set<string>;
  currentAuthorId: string;
  pendingSelection: PendingCommentSelection | null;
  onCancelPending: () => void;
  onCreateThread: (input: {
    from: number;
    to: number;
    quotedText: string;
    body: string;
    visibility: CommentVisibility;
  }) => void;
  onFocusThread: (threadId: string) => void;
  onAddReply: (threadId: string, body: string) => void;
  onEditReply: (threadId: string, replyId: string, body: string) => void;
  onToggleResolve: (threadId: string) => void;
  onUpdateVisibility: (threadId: string, visibility: CommentVisibility) => void;
  onDeleteThread: (threadId: string) => void;
}

type CommentFilter = 'open' | 'resolved' | 'all';

function formatRelativeTime(iso: string): string {
  const ts = Date.parse(iso);
  if (!Number.isFinite(ts)) return '';
  const sec = Math.max(0, Math.round((Date.now() - ts) / 1000));
  if (sec < 60) return 'Just now';
  const min = Math.round(sec / 60);
  if (min < 60) return `${min}m ago`;
  const hr = Math.round(min / 60);
  if (hr < 24) return `${hr}h ago`;
  return `${Math.round(hr / 24)}d ago`;
}

/**
 * Right-side Anchored Inline Comments panel:
 * filter tabs, pending selection composer, threaded replies, Resolve/Reopen, and visibility tags.
 */
export function CommentsPanel({
  open,
  onClose,
  onBack,
  threads,
  activeThreadId,
  anchoredThreadIds,
  currentAuthorId,
  pendingSelection,
  onCancelPending,
  onCreateThread,
  onFocusThread,
  onAddReply,
  onEditReply,
  onToggleResolve,
  onUpdateVisibility,
  onDeleteThread,
}: CommentsPanelProps) {
  const [filter, setFilter] = useState<CommentFilter>('open');
  const [newBody, setNewBody] = useState('');
  const [newVisibility, setNewVisibility] = useState<CommentVisibility>('internal');
  const [replyDrafts, setReplyDrafts] = useState<Record<string, string>>({});
  const [editingReply, setEditingReply] = useState<{
    threadId: string;
    replyId: string;
    body: string;
  } | null>(null);
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null);

  if (!open) return null;

  const openCount = threads.filter((t) => !t.resolved).length;
  const resolvedCount = threads.length - openCount;

  const visibleThreads = threads.filter((t) => {
    if (filter === 'open') return !t.resolved;
    if (filter === 'resolved') return t.resolved;
    return true;
  });

  const handleSubmitPending = (event?: FormEvent) => {
    event?.preventDefault();
    if (!pendingSelection || !newBody.trim()) return;
    onCreateThread({
      from: pendingSelection.from,
      to: pendingSelection.to,
      quotedText: pendingSelection.quotedText,
      body: newBody,
      visibility: newVisibility,
    });
    setNewBody('');
    setNewVisibility('internal');
  };

  return (
    <aside
      aria-label="Inline Comments"
      className="fixed inset-y-0 right-0 z-30 flex h-full w-full min-w-0 flex-col border-l border-[#E7E7E4] bg-white shadow-xl sm:static sm:z-auto sm:w-[350px] sm:shrink-0 sm:shadow-none"
    >
      <div className="flex items-center justify-between border-b border-[#E7E7E4]/85 px-4 py-3">
        <div className="flex items-center gap-2">
          {onBack && (
            <Button
              variant="ghost"
              size="sm"
              onClick={onBack}
              aria-label="Back to the side panel"
              title="Back"
            >
              <ArrowLeft size={14} aria-hidden="true" />
              <span>Back</span>
            </Button>
          )}
          <span className="inline-flex h-6 w-6 items-center justify-center rounded-md bg-[#FFF5EF] text-[#963417]">
            <MessageSquare size={14} aria-hidden="true" />
          </span>
          <div>
            <h3 className="text-sm font-semibold text-[#111110]">Comments</h3>
            <p className="text-xs text-[#3A3A3A]/65">
              {openCount} open · {resolvedCount} resolved
            </p>
          </div>
        </div>
        <Button variant="ghost" size="sm" iconOnly aria-label="Close comments" onClick={onClose}>
          <X size={15} aria-hidden="true" />
        </Button>
      </div>

      {/* Filter Pills */}
      <div
        role="tablist"
        aria-label="Filter comment threads"
        className="flex items-center gap-1 border-b border-[#E7E7E4]/85 bg-[#FAF9F6] px-3.5 py-2"
      >
        {(
          [
            { key: 'open', label: `Open (${openCount})` },
            { key: 'resolved', label: `Resolved (${resolvedCount})` },
            { key: 'all', label: `All (${threads.length})` },
          ] as const
        ).map((tab) => (
          <button
            key={tab.key}
            type="button"
            role="tab"
            aria-selected={filter === tab.key}
            onClick={() => setFilter(tab.key)}
            className={cn(
              'rounded-full px-2.5 py-1 text-xs font-medium transition-colors',
              filter === tab.key
                ? 'bg-[#111110] text-white'
                : 'text-[#3A3A3A]/75 hover:bg-white hover:text-[#111110]',
            )}
          >
            {tab.label}
          </button>
        ))}
      </div>

      <div className="flex-1 space-y-3 overflow-y-auto px-3.5 py-3">
        {/* Pending New Comment Composer */}
        {pendingSelection && (
          <form
            onSubmit={handleSubmitPending}
            className="space-y-2 rounded-xl border border-[#963417]/40 bg-[#FFF8F4] p-3"
          >
            <div className="flex items-center justify-between gap-2">
              <span className="text-xs font-semibold tracking-wide text-[#963417] uppercase">
                New Comment
              </span>
              <div className="flex items-center gap-1 rounded-full border border-[#E7E7E4] bg-white p-0.5 text-[11.5px]">
                <button
                  type="button"
                  onClick={() => setNewVisibility('internal')}
                  className={cn(
                    'inline-flex items-center gap-1 rounded-full px-2 py-0.5 font-medium',
                    newVisibility === 'internal'
                      ? 'bg-amber-100 text-amber-900'
                      : 'text-[#3A3A3A]/70',
                  )}
                >
                  <Lock size={10} aria-hidden="true" />
                  <span>Internal</span>
                </button>
                <button
                  type="button"
                  onClick={() => setNewVisibility('external')}
                  className={cn(
                    'inline-flex items-center gap-1 rounded-full px-2 py-0.5 font-medium',
                    newVisibility === 'external' ? 'bg-sky-100 text-sky-900' : 'text-[#3A3A3A]/70',
                  )}
                >
                  <Eye size={10} aria-hidden="true" />
                  <span>Client-Visible</span>
                </button>
              </div>
            </div>

            <blockquote className="line-clamp-2 border-l-2 border-[#963417] pl-2 text-xs text-[#3A3A3A] italic">
              “{pendingSelection.quotedText}”
            </blockquote>

            <textarea
              rows={3}
              value={newBody}
              onChange={(e) => setNewBody(e.target.value)}
              onKeyDown={(e) => {
                if ((e.metaKey || e.ctrlKey) && e.key === 'Enter') {
                  e.preventDefault();
                  handleSubmitPending();
                }
              }}
              placeholder="Add legal review note or instruction… (Ctrl+Enter to post)"
              aria-label="New comment text"
              className="w-full resize-none rounded-lg border border-[#D4D3CE] bg-white px-2.5 py-1.5 text-xs text-[#111110] outline-none focus:border-[#963417]"
            />

            <div className="flex items-center justify-end gap-1.5">
              <Button
                type="button"
                variant="ghost"
                size="sm"
                onClick={() => {
                  setNewBody('');
                  onCancelPending();
                }}
              >
                Cancel
              </Button>
              <Button type="submit" variant="primary" size="sm" disabled={!newBody.trim()}>
                <Send size={12} aria-hidden="true" />
                <span>Comment</span>
              </Button>
            </div>
          </form>
        )}

        {/* Thread Cards */}
        {visibleThreads.length === 0 && !pendingSelection ? (
          <div className="rounded-xl border border-dashed border-[#E7E7E4] bg-[#FAF9F6] p-4 text-xs leading-relaxed text-[#3A3A3A]/70">
            Select any passage in the draft and click <strong>Comment</strong> in the selection bar
            to anchor internal review notes or client-visible remarks.
          </div>
        ) : (
          visibleThreads.map((thread) => {
            const isActive = thread.id === activeThreadId;
            const isAnchored = anchoredThreadIds.has(thread.id);
            const replyText = replyDrafts[thread.id] ?? '';

            return (
              <div
                key={thread.id}
                className={cn(
                  'rounded-xl border p-3 text-xs transition-colors',
                  isActive
                    ? 'border-[#963417]/60 bg-[#FFF9F5]'
                    : 'border-[#E7E7E4] bg-white hover:border-[#D4D3CE]',
                  thread.resolved && 'opacity-80',
                )}
              >
                {/* Header row */}
                <div className="mb-2 flex items-center justify-between gap-1.5">
                  <button
                    type="button"
                    onClick={() =>
                      onUpdateVisibility(
                        thread.id,
                        thread.visibility === 'internal' ? 'external' : 'internal',
                      )
                    }
                    title="Click to toggle visibility"
                    className={cn(
                      'inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[11.5px] font-semibold',
                      thread.visibility === 'external'
                        ? 'bg-sky-50 text-sky-800 hover:bg-sky-100'
                        : 'bg-amber-50 text-amber-800 hover:bg-amber-100',
                    )}
                  >
                    {thread.visibility === 'external' ? (
                      <Eye size={10} aria-hidden="true" />
                    ) : (
                      <Lock size={10} aria-hidden="true" />
                    )}
                    <span>{thread.visibility === 'external' ? 'Client-Visible' : 'Internal'}</span>
                  </button>

                  <div className="flex items-center gap-1">
                    <button
                      type="button"
                      onClick={() => onToggleResolve(thread.id)}
                      className={cn(
                        'inline-flex items-center gap-1 rounded-md px-1.5 py-0.5 text-xs font-medium',
                        thread.resolved
                          ? 'bg-emerald-50 text-emerald-800 hover:bg-emerald-100'
                          : 'text-[#3A3A3A]/75 hover:bg-[#FAF8F5]',
                      )}
                    >
                      {thread.resolved ? (
                        <>
                          <RotateCcw size={11} aria-hidden="true" />
                          <span>Reopen</span>
                        </>
                      ) : (
                        <>
                          <CheckCircle2 size={11} aria-hidden="true" />
                          <span>Resolve</span>
                        </>
                      )}
                    </button>

                    {confirmDeleteId === thread.id ? (
                      <Button
                        variant="danger"
                        size="sm"
                        onClick={() => {
                          setConfirmDeleteId(null);
                          onDeleteThread(thread.id);
                        }}
                      >
                        Confirm
                      </Button>
                    ) : (
                      <button
                        type="button"
                        aria-label="Delete comment thread"
                        onClick={() => {
                          if (thread.replies.length > 1) {
                            setConfirmDeleteId(thread.id);
                          } else {
                            onDeleteThread(thread.id);
                          }
                        }}
                        className="inline-flex h-6 w-6 items-center justify-center rounded text-[#3A3A3A]/50 hover:bg-rose-50 hover:text-rose-700"
                      >
                        <Trash2 size={12} aria-hidden="true" />
                      </button>
                    )}
                  </div>
                </div>

                {/* Quoted excerpt button scrolls to anchored text */}
                <button
                  type="button"
                  onClick={() => onFocusThread(thread.id)}
                  className="mb-2 block w-full border-l-2 border-[#D4D3CE] pl-2 text-left text-xs text-[#3A3A3A]/80 italic hover:border-[#963417] hover:text-[#111110]"
                >
                  <span className="line-clamp-2">“{thread.quotedText}”</span>
                </button>

                {!isAnchored && (
                  <p className="mb-2 inline-flex rounded bg-gray-100 px-1.5 py-0.5 text-[11px] font-medium text-gray-600">
                    Anchored text removed
                  </p>
                )}

                {/* Replies */}
                <div className="space-y-2">
                  {thread.replies.map((reply) => {
                    const isEditingThis =
                      editingReply?.threadId === thread.id && editingReply?.replyId === reply.id;

                    return (
                      <div key={reply.id} className="rounded-lg bg-[#FAF9F6] px-2.5 py-2">
                        <div className="flex items-center justify-between gap-2 text-[11.5px] text-[#3A3A3A]/65">
                          <span className="font-semibold text-[#111110]">{reply.authorName}</span>
                          <div className="flex items-center gap-1">
                            <span>{formatRelativeTime(reply.createdAt)}</span>
                            {reply.authorId === currentAuthorId && !isEditingThis && (
                              <button
                                type="button"
                                aria-label="Edit reply"
                                onClick={() =>
                                  setEditingReply({
                                    threadId: thread.id,
                                    replyId: reply.id,
                                    body: reply.body,
                                  })
                                }
                                className="rounded p-0.5 hover:bg-white hover:text-[#111110]"
                              >
                                <Pencil size={10} aria-hidden="true" />
                              </button>
                            )}
                          </div>
                        </div>

                        {isEditingThis ? (
                          <form
                            className="mt-1.5 space-y-1.5"
                            onSubmit={(e) => {
                              e.preventDefault();
                              if (!editingReply.body.trim()) return;
                              onEditReply(thread.id, reply.id, editingReply.body);
                              setEditingReply(null);
                            }}
                          >
                            <textarea
                              rows={2}
                              value={editingReply.body}
                              onChange={(e) =>
                                setEditingReply((prev) =>
                                  prev ? { ...prev, body: e.target.value } : null,
                                )
                              }
                              className="w-full resize-none rounded border border-[#D4D3CE] bg-white px-2 py-1 text-xs outline-none focus:border-[#963417]"
                            />
                            <div className="flex justify-end gap-1">
                              <Button
                                type="button"
                                variant="ghost"
                                size="sm"
                                onClick={() => setEditingReply(null)}
                              >
                                Cancel
                              </Button>
                              <Button type="submit" variant="primary" size="sm">
                                Save
                              </Button>
                            </div>
                          </form>
                        ) : (
                          <p className="mt-1 whitespace-pre-wrap text-xs leading-snug text-[#232323]">
                            {reply.body}
                          </p>
                        )}
                      </div>
                    );
                  })}
                </div>

                {/* Reply composer */}
                <form
                  className="mt-2.5 flex items-center gap-1.5"
                  onSubmit={(e) => {
                    e.preventDefault();
                    if (!replyText.trim()) return;
                    onAddReply(thread.id, replyText);
                    setReplyDrafts((prev) => ({ ...prev, [thread.id]: '' }));
                  }}
                >
                  <input
                    type="text"
                    value={replyText}
                    onChange={(e) =>
                      setReplyDrafts((prev) => ({ ...prev, [thread.id]: e.target.value }))
                    }
                    placeholder="Reply to thread…"
                    aria-label="Reply to comment thread"
                    className="h-7 flex-1 rounded-lg border border-[#D4D3CE] bg-[#FAF9F6] px-2 text-xs text-[#111110] outline-none focus:border-[#963417] focus:bg-white"
                  />
                  <Button type="submit" variant="secondary" size="sm" disabled={!replyText.trim()}>
                    Reply
                  </Button>
                </form>
              </div>
            );
          })
        )}
      </div>
    </aside>
  );
}
