import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiPath, createApiClient, parseContentDispositionFilename } from './client';
import { ApiError, toSafeServerMessage } from './errors';

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json' },
  });
}

afterEach(() => vi.unstubAllGlobals());

describe('apiPath', () => {
  it('encodes interpolated values so they cannot change the path', () => {
    expect(apiPath`/workspaces/${'../admin?x=1#y'}/drafts`).toBe(
      '/workspaces/..%2Fadmin%3Fx%3D1%23y/drafts',
    );
  });
});

describe('createApiClient', () => {
  it('sends the bearer token only to the API origin, without cookies', async () => {
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse(200, { ok: true }));
    vi.stubGlobal('fetch', fetchMock);
    const client = createApiClient(async () => 'token-123');

    await expect(client.get('/judgments/topics')).resolves.toEqual({ ok: true });
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(url).toBe('https://api.example.test/api/v1.0/judgments/topics');
    expect(new Headers(init.headers).get('Authorization')).toBe('Bearer token-123');
    expect(init.credentials).toBe('omit');
  });

  it('refuses absolute or protocol-relative paths', async () => {
    const fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);
    const client = createApiClient(async () => 'token');
    await expect(client.get('https://evil.example/steal')).rejects.toThrow();
    await expect(client.get('//evil.example/steal')).rejects.toThrow();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('retries once with a fresh token after a 401', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse(401, {}))
      .mockResolvedValueOnce(jsonResponse(200, { ok: true }));
    vi.stubGlobal('fetch', fetchMock);
    const getToken = vi.fn().mockResolvedValue('token');
    const client = createApiClient(getToken);

    await client.get('/x');
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(getToken).toHaveBeenLastCalledWith({ skipCache: true });
  });

  it('never exposes server internals in error messages', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        jsonResponse(500, {
          message: 'java.lang.NullPointerException at com.app.Foo(Foo.java:12)',
        }),
      ),
    );
    const client = createApiClient(async () => null);
    const error = await client.get('/x').catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect((error as ApiError).kind).toBe('server');
    expect((error as ApiError).message).not.toMatch(/java|NullPointer/);
  });

  it('maps network failures to a friendly error', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));
    const client = createApiClient(async () => null);
    const error = await client.get('/x').catch((e: unknown) => e);
    expect((error as ApiError).kind).toBe('network');
  });
});

describe('toSafeServerMessage', () => {
  it('passes short validation messages through', () => {
    expect(toSafeServerMessage('validation', { message: 'Title is required' })).toBe(
      'Title is required',
    );
  });

  it('drops messages that look like internals or HTML', () => {
    expect(toSafeServerMessage('validation', { message: 'SQL error near SELECT' })).toBeNull();
    expect(toSafeServerMessage('validation', { message: '<b>x</b>' })).toBeNull();
    expect(toSafeServerMessage('server', { message: 'Anything' })).toBeNull();
  });
});

describe('parseContentDispositionFilename', () => {
  it('prefers RFC 5987 filename* over filename', () => {
    expect(
      parseContentDispositionFilename(
        `attachment; filename="fallback.pdf"; filename*=UTF-8''Bail%20%E0%A4%85.pdf`,
      ),
    ).toBe('Bail अ.pdf');
  });

  it('reads a quoted or bare filename', () => {
    expect(parseContentDispositionFilename('attachment; filename="Draft v3.docx"')).toBe(
      'Draft v3.docx',
    );
    expect(parseContentDispositionFilename('attachment; filename=draft.pdf')).toBe('draft.pdf');
  });

  it('neutralises path separators and returns null when absent', () => {
    expect(parseContentDispositionFilename('attachment; filename="../../etc/x.pdf"')).toBe(
      '_.._etc_x.pdf',
    );
    expect(parseContentDispositionFilename('attachment')).toBeNull();
    expect(parseContentDispositionFilename(null)).toBeNull();
  });
});

describe('requestBlobWithFilename', () => {
  it('returns the blob with the server filename, retrying once on 401', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse(401, {}))
      .mockResolvedValueOnce(
        new Response(new Blob(['%PDF']), {
          status: 200,
          headers: { 'content-disposition': 'attachment; filename="Bail_Application.pdf"' },
        }),
      );
    vi.stubGlobal('fetch', fetchMock);
    const getToken = vi.fn().mockResolvedValue('token');
    const client = createApiClient(getToken);

    const result = await client.requestBlobWithFilename('/x/export/pdf', 'fallback.pdf');
    expect(result.filename).toBe('Bail_Application.pdf');
    expect(await result.blob.text()).toBe('%PDF');
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(getToken).toHaveBeenLastCalledWith({ skipCache: true });
  });

  it('falls back to the given filename when the header is missing', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(new Blob(['x']))));
    const client = createApiClient(async () => 'token');
    const result = await client.requestBlobWithFilename('/x', 'draft.docx');
    expect(result.filename).toBe('draft.docx');
  });
});
