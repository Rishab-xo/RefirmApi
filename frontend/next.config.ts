import type { NextConfig } from 'next';

/**
 * Static security headers applied to every response.
 *
 * The Content-Security-Policy is NOT set here: it needs a fresh per-request
 * nonce, so it is generated in `src/proxy.ts` (via Clerk's CSP support).
 */
const securityHeaders = [
  // Forbid embedding this app in frames on other origins (clickjacking).
  { key: 'X-Frame-Options', value: 'DENY' },
  // Stop browsers from MIME-sniffing responses into executable types.
  { key: 'X-Content-Type-Options', value: 'nosniff' },
  // Never leak full URLs (which can contain workspace IDs) to other origins.
  { key: 'Referrer-Policy', value: 'strict-origin-when-cross-origin' },
  // Deny powerful browser features the app does not use.
  {
    key: 'Permissions-Policy',
    value: 'camera=(), microphone=(), geolocation=(), payment=(), usb=(), interest-cohort=()',
  },
  // Isolate the browsing context from cross-origin windows.
  { key: 'Cross-Origin-Opener-Policy', value: 'same-origin-allow-popups' },
  // Force HTTPS for two years once served over HTTPS (ignored on plain http://localhost).
  { key: 'Strict-Transport-Security', value: 'max-age=63072000; includeSubDomains; preload' },
];

const nextConfig: NextConfig = {
  reactStrictMode: true,
  // Don't advertise the framework in an `X-Powered-By` header.
  poweredByHeader: false,
  // Paths from the original React app, kept working for existing links and bookmarks.
  async redirects() {
    return [
      { source: '/workspace', destination: '/workspaces', permanent: true },
      {
        source: '/workspace/:workspaceId',
        destination: '/workspaces/:workspaceId',
        permanent: true,
      },
      { source: '/input', destination: '/workspaces?tab=home', permanent: true },
      { source: '/arguments', destination: '/workspaces?tab=free-arguments', permanent: true },
    ];
  },
  async headers() {
    return [{ source: '/:path*', headers: securityHeaders }];
  },
};

export default nextConfig;
