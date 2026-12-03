import { clerkMiddleware } from '@clerk/nextjs/server';
import { env } from '@/lib/env';

// Only force HTTPS upgrades when the API itself is HTTPS (a local production build
// talking to http://localhost:8080 would otherwise have its API calls broken).
const upgradeInsecureRequests =
  process.env.NODE_ENV === 'production' && env.apiOrigin.startsWith('https:');

/**
 * Clerk session handling and the Content-Security-Policy.
 * Sign-in is enforced where the data is: in protected layouts/pages
 * (`requireUser`) and by the API — not by URL matching here.
 */
export default clerkMiddleware(() => {}, {
  signInUrl: '/sign-in',
  signUpUrl: '/sign-up',
  /**
   * Strict, nonce-based Content-Security-Policy. Clerk generates a fresh nonce
   * per request, merges in the origins its auth UI needs, and passes the nonce
   * to Next.js so framework scripts are allowed while injected scripts are not.
   */
  contentSecurityPolicy: {
    strict: true,
    directives: {
      'connect-src': [env.apiOrigin],
      'img-src': ['data:', 'blob:'],
      'font-src': ['self'],
      'object-src': ['none'],
      'base-uri': ['self'],
      'frame-ancestors': ['none'],
      ...(upgradeInsecureRequests ? { 'upgrade-insecure-requests': [] } : {}),
    },
  },
});

export const config = {
  matcher: [
    // Every route except Next.js internals and static files.
    '/((?!_next|[^?]*\\.(?:html?|css|js(?!on)|jpe?g|webp|png|gif|svg|ttf|woff2?|ico|csv|docx?|xlsx?|zip|webmanifest)).*)',
  ],
};
