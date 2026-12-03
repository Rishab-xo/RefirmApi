import type { MetadataRoute } from 'next';

/** Public pages may be indexed; private and auth pages may not. */
export default function robots(): MetadataRoute.Robots {
  return {
    rules: {
      userAgent: '*',
      allow: '/',
      disallow: ['/workspaces', '/sign-in', '/sign-up'],
    },
  };
}
