'use client';

import { useAuth } from '@clerk/nextjs';
import { useMemo } from 'react';
import { createApiClient, type ApiClient } from './client';

/**
 * Returns an API client that authenticates with the current Clerk session.
 * Tokens are fetched per request and are never stored or logged by the app.
 */
export function useApiClient(): ApiClient {
  const { getToken } = useAuth();
  return useMemo(() => createApiClient((options) => getToken(options)), [getToken]);
}
