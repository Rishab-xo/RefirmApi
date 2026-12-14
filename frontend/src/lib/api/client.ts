import { env } from '@/lib/env';
import { ApiError, defaultMessageFor, kindForStatus, toSafeServerMessage } from './errors';

/** Matches Clerk's `getToken`; resolves to `null` when the user is signed out. */
export type TokenGetter = (options?: { skipCache?: boolean }) => Promise<string | null>;

export type ResponseType = 'json' | 'text' | 'blob' | 'none';

export type HttpMethod = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';

export interface RequestOptions {
  method?: HttpMethod;
  /** Plain objects/arrays are sent as JSON; `FormData` is sent as multipart. */
  body?: unknown;
  query?: Record<string, string | number | boolean | null | undefined>;
  /** Defaults to `json`. */
  responseType?: ResponseType;
  signal?: AbortSignal;
  /** Milliseconds before the request is aborted. Defaults to 30s. */
  timeoutMs?: number;
}

export interface ApiClient {
  request<T>(path: string, options?: RequestOptions): Promise<T>;
  get<T>(path: string, options?: Omit<RequestOptions, 'method' | 'body'>): Promise<T>;
  post<T>(
    path: string,
    body?: unknown,
    options?: Omit<RequestOptions, 'method' | 'body'>,
  ): Promise<T>;
  patch<T>(
    path: string,
    body?: unknown,
    options?: Omit<RequestOptions, 'method' | 'body'>,
  ): Promise<T>;
  put<T>(
    path: string,
    body?: unknown,
    options?: Omit<RequestOptions, 'method' | 'body'>,
  ): Promise<T>;
  delete<T>(path: string, options?: Omit<RequestOptions, 'method' | 'body'>): Promise<T>;
  /**
   * Fetches a binary file (e.g. a server export) with the same bearer-token and
   * 401-retry handling as `request`, and returns it with the filename taken from
   * `Content-Disposition` (`filename*=` preferred over `filename=`), or `fallbackFilename`.
   */
  requestBlobWithFilename(
    path: string,
    fallbackFilename: string,
    options?: Omit<RequestOptions, 'body' | 'responseType'>,
  ): Promise<BlobWithFilename>;
}

export interface BlobWithFilename {
  blob: Blob;
  filename: string;
}

const DEFAULT_TIMEOUT_MS = 30_000;

/**
 * Builds an API path with every interpolated value URL-encoded, so IDs coming
 * from the URL or user input can never alter the path structure.
 *
 * @example apiPath`/workspaces/${workspaceId}/drafts/${draftId}`
 */
export function apiPath(strings: TemplateStringsArray, ...values: Array<string | number>): string {
  return strings.reduce((acc, part, i) => {
    const value = i < values.length ? encodeURIComponent(String(values[i])) : '';
    return acc + part + value;
  }, '');
}

function buildUrl(path: string, query: RequestOptions['query']): string {
  // Only relative API paths are allowed: the bearer token must never be sent to another origin.
  if (!path.startsWith('/') || path.startsWith('//')) {
    throw new Error(`API paths must be relative and start with "/": ${path}`);
  }

  const url = new URL(env.apiBaseUrl + path);
  if (url.origin !== env.apiOrigin) {
    throw new Error('Refusing to send an API request to a different origin.');
  }

  if (query) {
    for (const [key, value] of Object.entries(query)) {
      if (value !== null && value !== undefined) url.searchParams.set(key, String(value));
    }
  }
  return url.toString();
}

function combineSignals(timeoutMs: number, external?: AbortSignal) {
  const controller = new AbortController();
  let timedOut = false;

  const timer = setTimeout(() => {
    timedOut = true;
    controller.abort();
  }, timeoutMs);

  const onExternalAbort = () => controller.abort();
  if (external) {
    if (external.aborted) controller.abort();
    else external.addEventListener('abort', onExternalAbort, { once: true });
  }

  return {
    signal: controller.signal,
    didTimeout: () => timedOut,
    cleanup: () => {
      clearTimeout(timer);
      external?.removeEventListener('abort', onExternalAbort);
    },
  };
}

async function readErrorBody(response: Response): Promise<unknown> {
  try {
    const type = response.headers.get('content-type') ?? '';
    if (type.includes('application/json')) return await response.json();
  } catch {
    // Ignore unreadable bodies — the status code alone determines the error.
  }
  return null;
}

async function parseBody<T>(response: Response, responseType: ResponseType): Promise<T> {
  if (responseType === 'none' || response.status === 204) return undefined as T;
  if (responseType === 'blob') return (await response.blob()) as T;
  if (responseType === 'text') return (await response.text()) as T;

  const text = await response.text();
  if (text.length === 0) return undefined as T;
  try {
    return JSON.parse(text) as T;
  } catch {
    throw new ApiError('server', defaultMessageFor('server'), response.status);
  }
}

/** Strips path separators and control characters so a server filename can't escape the download. */
function sanitizeDownloadFilename(name: string): string {
  const cleaned = name.replace(/[\\/<>:"|?*\u0000-\u001f\u007f]/g, '_').trim();
  return cleaned.replace(/^\.+/, '').slice(0, 200);
}

/**
 * Reads the download filename from a `Content-Disposition` header.
 * Prefers RFC 5987 `filename*=UTF-8''...` over plain `filename=`; returns null when absent or unusable.
 */
export function parseContentDispositionFilename(header: string | null): string | null {
  if (!header) return null;

  const extended = /filename\*\s*=\s*([^;]+)/i.exec(header);
  if (extended?.[1]) {
    const value = extended[1].trim().replace(/^"(.*)"$/, '$1');
    const encoded = value.includes("''") ? value.slice(value.indexOf("''") + 2) : value;
    try {
      const decoded = sanitizeDownloadFilename(decodeURIComponent(encoded));
      if (decoded) return decoded;
    } catch {
      // Malformed percent-encoding: fall through to plain `filename=`.
    }
  }

  const plain = /filename\s*=\s*("((?:[^"\\]|\\.)*)"|[^;]+)/i.exec(header);
  if (plain) {
    const raw = plain[2] !== undefined ? plain[2].replace(/\\(.)/g, '$1') : (plain[1] ?? '').trim();
    const cleaned = sanitizeDownloadFilename(raw);
    if (cleaned) return cleaned;
  }
  return null;
}

export function createApiClient(getToken: TokenGetter): ApiClient {
  /** Sends the request (refreshing the token once on 401) and returns the successful response. */
  async function execute(path: string, options: RequestOptions): Promise<Response> {
    const { method = 'GET', body, query, signal, timeoutMs = DEFAULT_TIMEOUT_MS } = options;

    const url = buildUrl(path, query);

    const send = async (forceFreshToken: boolean): Promise<Response> => {
      const token = await getToken(forceFreshToken ? { skipCache: true } : undefined);

      const headers = new Headers({ Accept: 'application/json, text/plain, */*' });
      if (token) headers.set('Authorization', `Bearer ${token}`);

      let payload: BodyInit | undefined;
      if (body instanceof FormData || body instanceof Blob) {
        payload = body; // Browser sets the multipart boundary itself.
      } else if (body !== undefined) {
        headers.set('Content-Type', 'application/json');
        payload = JSON.stringify(body);
      }

      const { signal: combined, didTimeout, cleanup } = combineSignals(timeoutMs, signal);
      try {
        return await fetch(url, {
          method,
          headers,
          body: payload,
          signal: combined,
          credentials: 'omit', // Auth is the bearer token only; never send cookies cross-origin.
          cache: 'no-store', // Legal data is user-specific and must not be cached by the browser.
          referrerPolicy: 'strict-origin-when-cross-origin',
        });
      } catch {
        if (didTimeout()) throw new ApiError('timeout', defaultMessageFor('timeout'));
        if (signal?.aborted) throw new ApiError('aborted', defaultMessageFor('aborted'));
        throw new ApiError('network', defaultMessageFor('network'));
      } finally {
        cleanup();
      }
    };

    let response = await send(false);

    // A cached token may have just expired: refresh it once and retry.
    if (response.status === 401) {
      response = await send(true);
    }

    if (!response.ok) {
      const kind = kindForStatus(response.status);
      const errorBody = await readErrorBody(response);
      const message = toSafeServerMessage(kind, errorBody) ?? defaultMessageFor(kind);
      throw new ApiError(kind, message, response.status);
    }

    return response;
  }

  async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
    const response = await execute(path, options);
    return parseBody<T>(response, options.responseType ?? 'json');
  }

  async function requestBlobWithFilename(
    path: string,
    fallbackFilename: string,
    options: Omit<RequestOptions, 'body' | 'responseType'> = {},
  ): Promise<BlobWithFilename> {
    const response = await execute(path, options);
    const filename =
      parseContentDispositionFilename(response.headers.get('content-disposition')) ??
      fallbackFilename;
    try {
      return { blob: await response.blob(), filename };
    } catch {
      if (options.signal?.aborted) throw new ApiError('aborted', defaultMessageFor('aborted'));
      throw new ApiError('network', defaultMessageFor('network'));
    }
  }

  return {
    request,
    get: (path, options) => request(path, { ...options, method: 'GET' }),
    post: (path, body, options) => request(path, { ...options, method: 'POST', body }),
    patch: (path, body, options) => request(path, { ...options, method: 'PATCH', body }),
    put: (path, body, options) => request(path, { ...options, method: 'PUT', body }),
    delete: (path, options) => request(path, { ...options, method: 'DELETE' }),
    requestBlobWithFilename,
  };
}
