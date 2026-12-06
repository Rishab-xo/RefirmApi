'use client';

import { useAuth, useUser } from '@clerk/nextjs';
import { HocuspocusProvider, WebSocketStatus } from '@hocuspocus/provider';
import { useEffect, useMemo, useRef, useState } from 'react';
import * as Y from 'yjs';

export type CollaborationConnectionStatus = 'offline' | 'connecting' | 'connected' | 'disconnected';

export interface CollaborationActiveUser {
  clientId: number;
  name: string;
  color: string;
}

export interface LegalCollaborationBinding {
  ydoc: Y.Doc;
  provider: HocuspocusProvider;
  user: {
    name: string;
    color: string;
  };
}

export interface UseCollaborationResult {
  enabled: boolean;
  synced: boolean;
  status: CollaborationConnectionStatus;
  ydoc: Y.Doc | null;
  provider: HocuspocusProvider | null;
  binding: LegalCollaborationBinding | null;
  activeUsers: CollaborationActiveUser[];
  currentUser: {
    id: string;
    name: string;
    color: string;
  };
}

const COLLAB_PALETTE = ['#963417', '#0369A1', '#047857', '#7C3AED', '#B45309', '#BE185D'] as const;

function colorForUserId(id: string): string {
  let hash = 0;
  for (let i = 0; i < id.length; i += 1) {
    hash = (hash * 31 + id.charCodeAt(i)) >>> 0;
  }
  return COLLAB_PALETTE[hash % COLLAB_PALETTE.length] ?? '#963417';
}

/**
 * Strictly opt-in self-hosted collaboration hook (`Yjs` + `Hocuspocus v3`).
 * When `NEXT_PUBLIC_COLLAB_WS_URL` is unset, allocates zero Y.Doc/WebSocket instances.
 */
export function useCollaboration(draftId: string): UseCollaborationResult {
  const wsUrl = process.env.NEXT_PUBLIC_COLLAB_WS_URL?.trim() || '';
  const enabled = Boolean(wsUrl && draftId);

  const { user } = useUser();
  const { getToken } = useAuth();
  const getTokenRef = useRef(getToken);
  useEffect(() => {
    getTokenRef.current = getToken;
  }, [getToken]);

  const currentUser = useMemo(() => {
    const id = user?.id ?? 'local-user';
    const name =
      user?.fullName?.trim() ||
      user?.firstName?.trim() ||
      user?.primaryEmailAddress?.emailAddress?.split('@')[0] ||
      'Advocate';
    return {
      id,
      name,
      color: colorForUserId(id),
    };
  }, [user]);

  const currentUserRef = useRef(currentUser);
  useEffect(() => {
    currentUserRef.current = currentUser;
  }, [currentUser]);

  const [session, setSession] = useState<{
    ydoc: Y.Doc;
    provider: HocuspocusProvider;
    initialUser: { name: string; color: string };
  } | null>(null);
  const [synced, setSynced] = useState(false);
  const [status, setStatus] = useState<CollaborationConnectionStatus>(
    enabled ? 'connecting' : 'offline',
  );
  const [activeUsers, setActiveUsers] = useState<CollaborationActiveUser[]>([]);

  useEffect(() => {
    if (!enabled) return;

    let cancelled = false;
    const ydoc = new Y.Doc();
    const provider = new HocuspocusProvider({
      url: wsUrl,
      name: `draft-${draftId}`,
      document: ydoc,
      token: async () => (await getTokenRef.current()) ?? '',
      onSynced: () => {
        if (!cancelled) {
          setSynced(true);
        }
      },
      onStatus: ({ status: wsStatus }) => {
        if (cancelled) return;
        if (wsStatus === WebSocketStatus.Connected) {
          setStatus('connected');
        } else if (wsStatus === WebSocketStatus.Connecting) {
          setStatus('connecting');
        } else {
          setStatus('disconnected');
        }
      },
      onAwarenessUpdate: ({ states }) => {
        if (cancelled) return;
        const users: CollaborationActiveUser[] = [];
        for (const entry of states) {
          const userMeta = entry.user as { name?: string; color?: string } | undefined;
          if (!userMeta?.name) continue;
          users.push({
            clientId: entry.clientId,
            name: userMeta.name,
            color: userMeta.color || '#963417',
          });
        }
        setActiveUsers(users);
      },
    });

    queueMicrotask(() => {
      if (cancelled) return;
      setSynced(false);
      setSession({
        ydoc,
        provider,
        initialUser: {
          name: currentUserRef.current.name,
          color: currentUserRef.current.color,
        },
      });
    });

    return () => {
      cancelled = true;
      setSession(null);
      setSynced(false);
      setActiveUsers([]);
      setStatus('offline');
      // Defer Y.Doc/Provider teardown by one microtask so Tiptap's yCursorPlugin unmounts first.
      queueMicrotask(() => {
        try {
          provider.destroy();
        } catch {
          // Ignore teardown errors if websocket never finished opening
        }
        try {
          ydoc.destroy();
        } catch {
          // Ignore duplicate Y.Doc destroy
        }
      });
    };
  }, [draftId, enabled, wsUrl]);

  // Keep binding stable across Clerk profile hydration so live Editor isn't destroyed & recreated.
  const binding = useMemo<LegalCollaborationBinding | null>(() => {
    if (!enabled || !session) return null;
    return {
      ydoc: session.ydoc,
      provider: session.provider,
      user: session.initialUser,
    };
  }, [enabled, session]);

  if (!enabled) {
    return {
      enabled: false,
      synced: false,
      status: 'offline',
      ydoc: null,
      provider: null,
      binding: null,
      activeUsers: [],
      currentUser,
    };
  }

  return {
    enabled: true,
    synced,
    status,
    ydoc: session?.ydoc ?? null,
    provider: session?.provider ?? null,
    binding,
    activeUsers,
    currentUser,
  };
}
