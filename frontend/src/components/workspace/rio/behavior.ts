import type { RioAction } from './motion';

type RioActivity = {
  surface: 'home' | 'popup';
  typing: boolean;
  uploading?: boolean;
  sending?: boolean;
  history?: boolean;
  reply?: {
    role: 'user' | 'rio';
    isError?: boolean;
    answerReady?: boolean;
    actionHref?: string;
    onAction?: string;
  };
};

// The request lifecycle takes priority over the user's next draft.
export function rioActionFor(activity: RioActivity): RioAction {
  const { surface, uploading, sending, history, typing, reply } = activity;
  if (uploading) return 'read';
  if (sending) return surface === 'popup' ? 'read' : 'think';
  if (history) return 'think';
  if (typing) return 'listen';
  if (surface === 'home' || reply?.isError || reply?.role === 'user') return 'idle';
  if (!reply) return 'wave';
  if (reply.answerReady) return 'found';
  return reply.actionHref || reply.onAction ? 'point' : 'talk';
}
