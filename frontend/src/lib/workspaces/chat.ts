import type { ConversationTurn, NextStepSuggestionCard, PromptCitationItem } from './types';

/**
 * A chat message as shown in the workspace. Messages are loaded from the
 * backend's chat history and kept in memory only — confidential case
 * conversations are never written to browser storage.
 */
export interface ChatMessage {
  id: string;
  role: 'user' | 'assistant';
  text: string;
  /** Heading shown on assistant cards, e.g. "Research". */
  title?: string;
  /** ISO timestamp. */
  timestamp: string | null;
  isError?: boolean;
  nextCards?: NextStepSuggestionCard[];
  citations?: PromptCitationItem[];
}

let sequence = 0;

/** Locally unique message id (not security sensitive). */
export function newMessageId(prefix: string): string {
  sequence += 1;
  return `${prefix}-${Date.now()}-${sequence}`;
}

export function messagesFromHistory(turns: readonly ConversationTurn[] | null | undefined) {
  return (turns ?? []).map<ChatMessage>((turn, index) => {
    const isUser = turn.role === 'USER';
    return {
      id: `history-${index}-${turn.timestamp ?? ''}`,
      role: isUser ? 'user' : 'assistant',
      title: isUser ? undefined : 'Legal Analysis',
      text: turn.message ?? '',
      timestamp: turn.timestamp,
    };
  });
}

/**
 * Combines server history with in-memory messages: the server is the source
 * of truth, but rich extras from this session (next-step cards, citations) are
 * kept when the in-memory list already covers the same turns.
 */
export function mergeHistory(
  server: ChatMessage[],
  local: ChatMessage[] | undefined,
): ChatMessage[] {
  if (!local || local.length === 0) return server;
  if (local.length >= server.length) return local;
  return server.map((message, index) => {
    const existing = local[index];
    return existing && existing.role === message.role
      ? { ...message, nextCards: existing.nextCards, citations: existing.citations }
      : message;
  });
}
