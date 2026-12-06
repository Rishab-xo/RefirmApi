export type CommentVisibility = 'internal' | 'external';

export interface CommentAuthor {
  id: string;
  name: string;
  imageUrl?: string;
}

export interface CommentReply {
  id: string;
  authorId: string;
  authorName: string;
  body: string;
  createdAt: string;
  updatedAt?: string;
}

export interface CommentThread {
  id: string;
  draftId: string;
  quotedText: string;
  visibility: CommentVisibility;
  resolved: boolean;
  resolvedBy?: string;
  resolvedAt?: string;
  createdAt: string;
  updatedAt: string;
  replies: CommentReply[];
}

export interface PendingCommentSelection {
  from: number;
  to: number;
  quotedText: string;
}
