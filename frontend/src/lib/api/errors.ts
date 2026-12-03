export type ApiErrorKind =
  | 'network'
  | 'timeout'
  | 'aborted'
  | 'unauthorized'
  | 'forbidden'
  | 'not_found'
  | 'conflict'
  | 'validation'
  | 'payload_too_large'
  | 'rate_limited'
  | 'server'
  | 'unknown';

/**
 * Error thrown by the API client.
 *
 * `message` is always safe to show to end users: it is either a fixed,
 * human-written string or a short, validated message from a 4xx response.
 * Server internals (stack traces, SQL, exception class names) never reach it.
 */
export class ApiError extends Error {
  override readonly name = 'ApiError';

  constructor(
    readonly kind: ApiErrorKind,
    message: string,
    /** HTTP status, or 0 when no response was received. */
    readonly status: number = 0,
  ) {
    super(message);
  }
}

export function isApiError(error: unknown): error is ApiError {
  return error instanceof ApiError;
}

export function isAbortError(error: unknown): boolean {
  return isApiError(error) && error.kind === 'aborted';
}

const DEFAULT_MESSAGES: Record<ApiErrorKind, string> = {
  network: 'Could not reach the Refirm servers. Please check your connection and try again.',
  timeout: 'The request took too long. Please try again.',
  aborted: 'The request was cancelled.',
  unauthorized: 'Your session has expired. Please sign in again.',
  forbidden: 'You do not have access to this resource.',
  not_found: 'The requested item could not be found.',
  conflict: 'This action conflicts with existing data.',
  validation: 'Some of the information provided is invalid.',
  payload_too_large: 'The file or request is too large.',
  rate_limited: 'Too many requests. Please wait a moment and try again.',
  server: 'Something went wrong on our side. Please try again shortly.',
  unknown: 'Something went wrong. Please try again.',
};

export function defaultMessageFor(kind: ApiErrorKind): string {
  return DEFAULT_MESSAGES[kind];
}

export function kindForStatus(status: number): ApiErrorKind {
  if (status === 400 || status === 422) return 'validation';
  if (status === 401) return 'unauthorized';
  if (status === 403) return 'forbidden';
  if (status === 404) return 'not_found';
  if (status === 409) return 'conflict';
  if (status === 413) return 'payload_too_large';
  if (status === 429) return 'rate_limited';
  if (status >= 500) return 'server';
  return 'unknown';
}

/** Kinds whose server-provided message may be shown to users (if it passes `toSafeServerMessage`). */
const SERVER_MESSAGE_ALLOWED: ReadonlySet<ApiErrorKind> = new Set([
  'validation',
  'not_found',
  'conflict',
  'payload_too_large',
]);

const UNSAFE_MESSAGE_PATTERN =
  /exception|stack ?trace|\bat [\w$.]+\(|java\.|org\.springframework|sql|jdbc|hibernate|null ?pointer|<\/?[a-z][\s\S]*>/i;

/**
 * Returns the server's message only when it is a short, plain, user-facing
 * string. Anything that looks like internals is discarded.
 */
export function toSafeServerMessage(kind: ApiErrorKind, body: unknown): string | null {
  if (!SERVER_MESSAGE_ALLOWED.has(kind)) return null;
  if (typeof body !== 'object' || body === null) return null;

  const candidate = (body as Record<string, unknown>).message;
  if (typeof candidate !== 'string') return null;

  const message = candidate.trim();
  if (message.length === 0 || message.length > 300) return null;
  if (UNSAFE_MESSAGE_PATTERN.test(message)) return null;
  return message;
}

/** Turns any thrown value into a message that is safe to render. */
export function getErrorMessage(error: unknown): string {
  if (isApiError(error)) return error.message;
  return defaultMessageFor('unknown');
}
