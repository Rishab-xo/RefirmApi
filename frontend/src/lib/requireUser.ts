import 'server-only';
import { auth } from '@clerk/nextjs/server';

/**
 * Server-side guard for signed-in areas. Unauthenticated visitors are
 * redirected to /sign-in. Call it in every protected layout/page (resource-
 * based checks, as Clerk recommends, rather than URL matching in the proxy).
 * The API enforces authentication independently.
 */
export async function requireUser(): Promise<string> {
  const { userId } = await auth.protect();
  return userId;
}
