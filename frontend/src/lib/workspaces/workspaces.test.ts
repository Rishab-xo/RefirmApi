import { describe, expect, it } from 'vitest';
import { mergeHistory, messagesFromHistory, type ChatMessage } from './chat';
import { parseWorkspaceView, workspaceHref } from './view';

describe('parseWorkspaceView', () => {
  it('maps known tabs and legacy aliases', () => {
    expect(parseWorkspaceView('chat')).toBe('chat');
    expect(parseWorkspaceView('hub')).toBe('matter');
    expect(parseWorkspaceView('arguments')).toBe('free-arguments');
    expect(parseWorkspaceView('research')).toBe('chat');
  });

  it('falls back to home for missing or unknown tabs', () => {
    expect(parseWorkspaceView(null)).toBe('home');
    expect(parseWorkspaceView('<script>')).toBe('home');
  });
});

describe('workspaceHref', () => {
  it('encodes the workspace id and adds the tab', () => {
    expect(workspaceHref('a/b', 'chat')).toBe('/workspaces/a%2Fb?tab=chat');
    expect(workspaceHref(null, 'home')).toBe('/workspaces?tab=home');
    expect(workspaceHref('id', 'free-arguments', { sheetId: 's1' })).toBe(
      '/workspaces/id?tab=free-arguments&sheetId=s1',
    );
  });
});

describe('chat history', () => {
  const server = messagesFromHistory([
    { role: 'USER', message: 'Question', timestamp: '2026-11-01T10:00:00Z' },
    { role: 'AI', message: 'Answer', timestamp: '2026-11-01T10:00:05Z' },
  ]);

  it('converts backend turns into messages', () => {
    expect(server.map((m) => [m.role, m.text])).toEqual([
      ['user', 'Question'],
      ['assistant', 'Answer'],
    ]);
  });

  it('uses the server history when nothing is in memory', () => {
    expect(mergeHistory(server, undefined)).toBe(server);
  });

  it('keeps in-memory messages that already cover the server history', () => {
    const local: ChatMessage[] = [...server, { ...server[0]!, id: 'pending' }];
    expect(mergeHistory(server, local)).toBe(local);
  });

  it('keeps session-only extras when the server has more turns', () => {
    const cards = [
      {
        id: 'c1',
        iconType: 'DRAFT',
        label: 'Draft',
        actionType: 'INITIALIZE_TEMPLATE_DRAFT',
        templateId: 't1',
        followupPrompt: null,
        creditCostBadge: null,
      },
    ];
    const local: ChatMessage[] = [server[0]!];
    const longerServer = [...server];
    const withCards: ChatMessage[] = [{ ...server[0]!, nextCards: cards }];
    expect(mergeHistory(longerServer, withCards)[0]?.nextCards).toEqual(cards);
    expect(mergeHistory(longerServer, local)).toHaveLength(2);
  });
});
