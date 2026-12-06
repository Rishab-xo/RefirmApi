import type { CommentThread } from '../types/comments';

export function commentStorageKey(draftId: string): string {
  return `refirm:draft-comments:${draftId}`;
}

export function loadCommentThreads(draftId: string): CommentThread[] {
  if (typeof window === 'undefined' || !draftId) return [];
  try {
    const raw = window.localStorage.getItem(commentStorageKey(draftId));
    if (!raw) return [];
    const parsed = JSON.parse(raw) as unknown;
    if (!Array.isArray(parsed)) return [];
    return parsed.filter(
      (item): item is CommentThread =>
        typeof item === 'object' &&
        item !== null &&
        typeof (item as CommentThread).id === 'string' &&
        Array.isArray((item as CommentThread).replies),
    );
  } catch {
    return [];
  }
}

export function saveCommentThreads(draftId: string, threads: CommentThread[]): void {
  if (typeof window === 'undefined' || !draftId) return;
  try {
    window.localStorage.setItem(commentStorageKey(draftId), JSON.stringify(threads));
  } catch {
    // Ignore storage quota errors gracefully
  }
}
