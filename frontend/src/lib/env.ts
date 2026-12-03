/**
 * Validated public configuration.
 *
 * `NEXT_PUBLIC_*` values are inlined into the client bundle at build time, so
 * they must only ever hold non-secret data. Each one is read with a literal
 * `process.env.NEXT_PUBLIC_…` expression — Next.js cannot inline dynamic lookups.
 *
 * Validation runs at module load so a misconfigured deployment fails loudly at
 * startup instead of silently sending requests to the wrong place.
 */

function parseApiBaseUrl(raw: string | undefined): URL {
  if (!raw) {
    throw new Error('NEXT_PUBLIC_API_BASE_URL is not set. Copy .env.example to .env.local.');
  }

  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new Error(`NEXT_PUBLIC_API_BASE_URL is not a valid URL: "${raw}"`);
  }

  if (url.protocol !== 'https:' && url.protocol !== 'http:') {
    throw new Error('NEXT_PUBLIC_API_BASE_URL must use http or https.');
  }

  const isLocalhost = url.hostname === 'localhost' || url.hostname === '127.0.0.1';
  if (process.env.NODE_ENV === 'production' && url.protocol !== 'https:' && !isLocalhost) {
    // Auth tokens and case data must never travel over plain HTTP in production.
    throw new Error('NEXT_PUBLIC_API_BASE_URL must use https in production.');
  }

  if (url.username || url.password || url.search || url.hash) {
    throw new Error(
      'NEXT_PUBLIC_API_BASE_URL must not contain credentials, a query string or a fragment.',
    );
  }

  return url;
}

const apiBaseUrl = parseApiBaseUrl(process.env.NEXT_PUBLIC_API_BASE_URL);

export const env = {
  /** API base URL without a trailing slash, e.g. `https://api.refirm.in/api/v1.0`. */
  apiBaseUrl: apiBaseUrl.href.replace(/\/+$/, ''),
  /** Origin of the API, used for the CSP `connect-src` allow-list. */
  apiOrigin: apiBaseUrl.origin,
} as const;
