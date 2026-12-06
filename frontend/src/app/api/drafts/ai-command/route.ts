import { auth } from '@clerk/nextjs/server';
import { NextResponse } from 'next/server';
import {
  buildLegalDraftPrompt,
  type DraftAiCommandId,
  type DraftTone,
  type RepresentingRole,
} from '@/features/draft-editor/lib/legalDraftPrompts';

const VALID_COMMANDS = new Set<DraftAiCommandId>([
  'strengthen',
  'make-plain',
  'add-detail',
  'add-precedent',
  'draft',
  'summarize',
  'review',
  'custom',
]);

const VALID_ROLES = new Set<RepresentingRole>([
  'neutral',
  'petitioner',
  'respondent',
  'sender',
  'recipient',
]);

const VALID_TONES = new Set<DraftTone>([
  'formal-court',
  'firm-notice',
  'conciliatory',
  'plain-english',
]);

const MAX_CONTEXT_CHARS = 12_000;
const MAX_TARGET_CHARS = 8_000;
const MAX_REQUEST_BYTES = 256 * 1024;
const UPSTREAM_CONNECT_TIMEOUT_MS = 45_000;

interface AiCommandBody {
  command?: unknown;
  selectedText?: unknown;
  paragraphText?: unknown;
  documentContext?: unknown;
  customInstruction?: unknown;
  representingRole?: unknown;
  tone?: unknown;
  matterVariables?: unknown;
  caseBundle?: unknown;
  interactionKind?: unknown;
}

function sanitizeMatterVariables(raw: unknown): Record<string, string> | undefined {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return undefined;
  const cleaned: Record<string, string> = {};
  let count = 0;
  for (const [k, v] of Object.entries(raw as Record<string, unknown>)) {
    if (count >= 24) break;
    if (typeof v !== 'string') continue;
    const trimmed = v.trim();
    if (trimmed) {
      cleaned[k.slice(0, 80)] = trimmed.slice(0, 400);
      count += 1;
    }
  }
  return Object.keys(cleaned).length > 0 ? cleaned : undefined;
}

function sanitizeCaseBundle(raw: unknown): Array<{ title: string; excerpt: string }> | undefined {
  if (!Array.isArray(raw)) return undefined;
  let remaining = MAX_CONTEXT_CHARS;
  const result: Array<{ title: string; excerpt: string }> = [];
  for (const item of raw.slice(0, 12)) {
    if (!item || typeof item !== 'object' || remaining <= 80) continue;
    const rec = item as Record<string, unknown>;
    const title = typeof rec.title === 'string' ? rec.title.trim().slice(0, 140) : 'Document';
    const excerpt = typeof rec.excerpt === 'string' ? rec.excerpt.trim().slice(0, remaining) : '';
    if (!excerpt) continue;
    result.push({ title, excerpt });
    remaining -= excerpt.length;
  }
  return result.length > 0 ? result : undefined;
}

interface ResolvedProvider {
  kind: 'openai-compatible' | 'gemini';
  endpoint: string;
  apiKey?: string;
  model: string;
  fallbackModel?: string;
}

function buildProviderByKey(pref: string): ResolvedProvider | null {
  if (pref === 'ollama') {
    const base = (process.env.OLLAMA_BASE_URL || 'http://localhost:11434')
      .trim()
      .replace(/\/+$/, '');
    return {
      kind: 'openai-compatible',
      endpoint: `${base}/v1/chat/completions`,
      model: process.env.OLLAMA_MODEL?.trim() || 'llama3.1',
    };
  }
  if (pref === 'openai' && process.env.OPENAI_API_KEY?.trim()) {
    const base = (process.env.OPENAI_BASE_URL || 'https://api.openai.com/v1')
      .trim()
      .replace(/\/+$/, '');
    return {
      kind: 'openai-compatible',
      endpoint: `${base}/chat/completions`,
      apiKey: process.env.OPENAI_API_KEY.trim(),
      model: process.env.OPENAI_MODEL?.trim() || 'gpt-4o-mini',
    };
  }
  if (pref === 'openrouter' && process.env.OPENROUTER_API_KEY?.trim()) {
    return {
      kind: 'openai-compatible',
      endpoint: 'https://openrouter.ai/api/v1/chat/completions',
      apiKey: process.env.OPENROUTER_API_KEY.trim(),
      model: process.env.OPENROUTER_MODEL?.trim() || 'openai/gpt-4o-mini',
    };
  }
  if (pref === 'groq' && process.env.GROQ_API_KEY?.trim()) {
    return {
      kind: 'openai-compatible',
      endpoint: 'https://api.groq.com/openai/v1/chat/completions',
      apiKey: process.env.GROQ_API_KEY.trim(),
      model: process.env.GROQ_DRAFT_MODEL?.trim() || 'openai/gpt-oss-120b',
      fallbackModel: 'llama-3.3-70b-versatile',
    };
  }
  if (pref === 'gemini' && process.env.GEMINI_API_KEY?.trim()) {
    const model = process.env.GEMINI_DRAFT_MODEL?.trim() || 'gemini-2.5-flash';
    return {
      kind: 'gemini',
      endpoint: `https://generativelanguage.googleapis.com/v1beta/models/${model}:streamGenerateContent?alt=sse`,
      apiKey: process.env.GEMINI_API_KEY.trim(),
      model,
    };
  }
  return null;
}

function resolveAiProvider(): ResolvedProvider | null {
  const providerPref = process.env.AI_PROVIDER?.trim().toLowerCase();
  if (providerPref) {
    const explicit = buildProviderByKey(providerPref);
    if (explicit) return explicit;
  }

  if (process.env.OPENAI_API_KEY?.trim()) return buildProviderByKey('openai');
  if (process.env.OPENROUTER_API_KEY?.trim()) return buildProviderByKey('openrouter');
  if (process.env.GROQ_API_KEY?.trim()) return buildProviderByKey('groq');
  if (process.env.GEMINI_API_KEY?.trim()) return buildProviderByKey('gemini');
  if (process.env.OLLAMA_BASE_URL?.trim()) return buildProviderByKey('ollama');

  return null;
}

function encodeSseFrame(payload: Record<string, unknown>): Uint8Array {
  return new TextEncoder().encode(`data: ${JSON.stringify(payload)}\n\n`);
}

async function openUpstreamStream(
  provider: ResolvedProvider,
  systemPrompt: string,
  userPrompt: string,
  requestSignal: AbortSignal,
): Promise<Response> {
  const combinedSignal =
    typeof AbortSignal.any === 'function'
      ? AbortSignal.any([requestSignal, AbortSignal.timeout(UPSTREAM_CONNECT_TIMEOUT_MS)])
      : requestSignal;

  if (provider.kind === 'gemini') {
    return fetch(provider.endpoint, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        ...(provider.apiKey ? { 'x-goog-api-key': provider.apiKey } : {}),
      },
      signal: combinedSignal,
      body: JSON.stringify({
        systemInstruction: { parts: [{ text: systemPrompt }] },
        contents: [{ role: 'user', parts: [{ text: userPrompt }] }],
        generationConfig: { temperature: 0.3 },
      }),
    });
  }

  const callOpenAi = (model: string) =>
    fetch(provider.endpoint, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        ...(provider.apiKey ? { Authorization: `Bearer ${provider.apiKey}` } : {}),
      },
      signal: combinedSignal,
      body: JSON.stringify({
        model,
        stream: true,
        temperature: 0.3,
        messages: [
          { role: 'system', content: systemPrompt },
          { role: 'user', content: userPrompt },
        ],
      }),
    });

  const first = await callOpenAi(provider.model);
  if (
    !first.ok &&
    provider.fallbackModel &&
    (first.status === 400 || first.status === 404 || first.status === 422)
  ) {
    await first.body?.cancel().catch(() => undefined);
    return callOpenAi(provider.fallbackModel);
  }
  return first;
}

function extractDeltaFromUpstreamJson(
  providerKind: ResolvedProvider['kind'],
  rawJson: string,
): { delta?: string; error?: string } {
  try {
    const parsed = JSON.parse(rawJson) as Record<string, unknown>;
    if (parsed.error && typeof parsed.error === 'object') {
      const errObj = parsed.error as { message?: unknown };
      return {
        error:
          typeof errObj.message === 'string' && errObj.message.trim()
            ? errObj.message.trim().slice(0, 200)
            : 'Upstream AI stream reported an error.',
      };
    }

    if (providerKind === 'gemini') {
      const candidates = parsed.candidates as Array<{
        content?: { parts?: Array<{ text?: string; thought?: boolean }> };
      }>;
      const parts = candidates?.[0]?.content?.parts ?? [];
      const delta = parts
        .filter((part) => !part.thought && typeof part.text === 'string')
        .map((part) => part.text ?? '')
        .join('');
      return delta ? { delta } : {};
    }

    const choices = parsed.choices as Array<{ delta?: { content?: string } }>;
    const content = choices?.[0]?.delta?.content;
    return typeof content === 'string' && content ? { delta: content } : {};
  } catch {
    return {};
  }
}

export async function POST(request: Request) {
  const { userId } = await auth();
  if (!userId) {
    return NextResponse.json({ error: 'Authentication required.' }, { status: 401 });
  }

  let rawText = '';
  try {
    rawText = await request.text();
  } catch {
    return NextResponse.json({ error: 'Unable to read request body.' }, { status: 400 });
  }

  if (Buffer.byteLength(rawText, 'utf8') > MAX_REQUEST_BYTES) {
    return NextResponse.json(
      { error: 'AI command payload exceeds 256 KB limit.' },
      { status: 413 },
    );
  }

  let bodyUnknown: unknown;
  try {
    bodyUnknown = JSON.parse(rawText);
  } catch {
    return NextResponse.json({ error: 'Invalid JSON request body.' }, { status: 400 });
  }

  if (!bodyUnknown || typeof bodyUnknown !== 'object' || Array.isArray(bodyUnknown)) {
    return NextResponse.json({ error: 'JSON request body must be an object.' }, { status: 400 });
  }

  const body = bodyUnknown as AiCommandBody;

  const command =
    typeof body.command === 'string' && VALID_COMMANDS.has(body.command as DraftAiCommandId)
      ? (body.command as DraftAiCommandId)
      : null;
  if (!command) {
    return NextResponse.json({ error: 'Unsupported AI command.' }, { status: 400 });
  }

  const customInstruction =
    typeof body.customInstruction === 'string'
      ? body.customInstruction.trim().slice(0, MAX_TARGET_CHARS)
      : '';
  if (command === 'custom' && !customInstruction) {
    return NextResponse.json(
      { error: 'Custom AI command requires an instruction.' },
      { status: 400 },
    );
  }

  const provider = resolveAiProvider();
  if (!provider) {
    return NextResponse.json(
      {
        error: 'AI_PROVIDER_NOT_CONFIGURED',
        message: 'AI drafting provider is not configured on this server.',
      },
      { status: 503 },
    );
  }

  const representingRole: RepresentingRole =
    typeof body.representingRole === 'string' &&
    VALID_ROLES.has(body.representingRole as RepresentingRole)
      ? (body.representingRole as RepresentingRole)
      : 'neutral';

  const tone: DraftTone =
    typeof body.tone === 'string' && VALID_TONES.has(body.tone as DraftTone)
      ? (body.tone as DraftTone)
      : 'formal-court';

  const interactionKind = body.interactionKind === 'qa' ? 'qa' : undefined;

  const prompt = buildLegalDraftPrompt({
    command,
    selectedText:
      typeof body.selectedText === 'string' ? body.selectedText.slice(0, MAX_TARGET_CHARS) : '',
    paragraphText:
      typeof body.paragraphText === 'string' ? body.paragraphText.slice(0, MAX_TARGET_CHARS) : '',
    documentContext:
      typeof body.documentContext === 'string'
        ? body.documentContext.slice(0, MAX_CONTEXT_CHARS)
        : '',
    customInstruction,
    interactionKind,
    representingRole,
    tone,
    matterVariables: sanitizeMatterVariables(body.matterVariables),
    caseBundle: sanitizeCaseBundle(body.caseBundle),
  });

  let upstreamResponse: Response;
  try {
    upstreamResponse = await openUpstreamStream(
      provider,
      prompt.systemPrompt,
      prompt.userPrompt,
      request.signal,
    );
  } catch (error) {
    const timedOut = error instanceof Error && error.name === 'TimeoutError';
    return NextResponse.json(
      {
        error: timedOut ? 'AI_UPSTREAM_TIMEOUT' : 'AI_UPSTREAM_UNREACHABLE',
        message: timedOut
          ? 'AI provider timed out while starting the response.'
          : 'Unable to reach configured AI provider.',
      },
      { status: timedOut ? 504 : 502 },
    );
  }

  if (!upstreamResponse.ok || !upstreamResponse.body) {
    await upstreamResponse.body?.cancel().catch(() => undefined);
    const clientStatus =
      upstreamResponse.status === 429
        ? 429
        : upstreamResponse.status >= 400 &&
            upstreamResponse.status < 500 &&
            upstreamResponse.status !== 401 &&
            upstreamResponse.status !== 403
          ? 400
          : 502;
    return NextResponse.json(
      {
        error: 'AI_UPSTREAM_ERROR',
        message:
          upstreamResponse.status === 429
            ? 'AI provider rate limit exceeded. Please try again shortly.'
            : `AI provider request failed (upstream status ${upstreamResponse.status}).`,
      },
      { status: clientStatus },
    );
  }

  const reader = upstreamResponse.body.getReader();
  const decoder = new TextDecoder();
  let streamClosed = false;

  const stream = new ReadableStream<Uint8Array>({
    async start(controller) {
      let buffer = '';
      const processLine = (rawLine: string): boolean => {
        const trimmed = rawLine.trim();
        if (!trimmed.startsWith('data:')) return true;
        const dataPayload = trimmed.slice(5).trim();
        if (!dataPayload || dataPayload === '[DONE]') return true;

        const { delta, error } = extractDeltaFromUpstreamJson(provider.kind, dataPayload);
        if (error) {
          if (!streamClosed) {
            controller.enqueue(encodeSseFrame({ error }));
          }
          return false;
        }
        if (delta && !streamClosed) {
          controller.enqueue(encodeSseFrame({ delta }));
        }
        return true;
      };

      try {
        while (!streamClosed) {
          const { done, value } = await reader.read();
          if (done) {
            buffer += decoder.decode();
            if (buffer.trim()) {
              processLine(buffer);
            }
            break;
          }
          buffer += decoder.decode(value, { stream: true });

          const lines = buffer.split(/\r?\n/);
          buffer = lines.pop() ?? '';

          for (const line of lines) {
            if (!processLine(line)) {
              streamClosed = true;
              break;
            }
          }
        }
        if (!streamClosed) {
          controller.enqueue(encodeSseFrame({ done: true }));
        }
      } catch (error) {
        if (!request.signal.aborted && !streamClosed) {
          controller.enqueue(
            encodeSseFrame({
              error: error instanceof Error ? error.message : 'Streaming interrupted.',
            }),
          );
        }
      } finally {
        reader.releaseLock();
        if (!streamClosed) {
          streamClosed = true;
          try {
            controller.close();
          } catch {
            // Controller may already be closed on concurrent cancel
          }
        }
      }
    },
    cancel() {
      streamClosed = true;
      void reader.cancel().catch(() => undefined);
    },
  });

  return new NextResponse(stream, {
    status: 200,
    headers: {
      'Content-Type': 'text/event-stream; charset=utf-8',
      'Cache-Control': 'no-cache, no-transform',
      Connection: 'keep-alive',
    },
  });
}
