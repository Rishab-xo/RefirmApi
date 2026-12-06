import { auth } from '@clerk/nextjs/server';
import { NextResponse } from 'next/server';
import { sanitizePdfFilename } from '@/features/draft-editor/lib/pdfExport';
import { sanitizeHtml } from '@/features/draft-editor/lib/sanitizeHtml';
import type { LegalPageSizeKey } from '@/features/draft-editor/extensions';

const MAX_HTML_BYTES = 5 * 1024 * 1024; // 5 MB
const GOTENBERG_TIMEOUT_MS = 25_000;

const GOTENBERG_PAPER_DIMENSIONS: Record<LegalPageSizeKey, { width: string; height: string }> = {
  A4: { width: '8.27', height: '11.69' },
  LEGAL: { width: '8.5', height: '14' },
  LETTER: { width: '8.5', height: '11' },
};

interface ExportPdfBody {
  html?: unknown;
  title?: unknown;
  pageSize?: unknown;
  headerLeft?: unknown;
  headerRight?: unknown;
  footerLeft?: unknown;
  footerRight?: unknown;
}

function escapeHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function renderGotenbergSlotHtml(template: string): string {
  const escaped = escapeHtml(template);
  return escaped.replace(
    /\{page\}/gi,
    '<span class="pageNumber"></span> of <span class="totalPages"></span>',
  );
}

function clampHeaderText(raw: unknown): string {
  return typeof raw === 'string' ? raw.trim().slice(0, 500) : '';
}

function buildMarginChromeHtml(
  leftRaw: string,
  rightRaw: string,
  isHeader: boolean,
): string | null {
  const left = leftRaw.trim();
  const right = rightRaw.trim();
  if (!left && !right) return null;

  const paddingRule = isHeader ? 'padding-top: 6mm;' : 'padding-bottom: 6mm;';
  return `<!DOCTYPE html>
<html>
<head><meta charset="utf-8" /></head>
<body style="margin:0; width:100%; font-family:'Times New Roman',serif; font-size:10pt; color:#6b6861;">
  <div style="box-sizing:border-box; width:100%; padding-left:25.4mm; padding-right:25.4mm; ${paddingRule} display:flex; justify-content:space-between; align-items:center; gap:12pt;">
    <span>${left ? renderGotenbergSlotHtml(left) : ''}</span>
    <span>${right ? renderGotenbergSlotHtml(right) : ''}</span>
  </div>
</body>
</html>`;
}

export async function POST(request: Request) {
  const { userId } = await auth();
  if (!userId) {
    return NextResponse.json({ error: 'Authentication required.' }, { status: 401 });
  }

  let body: ExportPdfBody;
  try {
    body = (await request.json()) as ExportPdfBody;
  } catch {
    return NextResponse.json({ error: 'Invalid JSON request body.' }, { status: 400 });
  }

  if (typeof body.html !== 'string' || !body.html.trim()) {
    return NextResponse.json({ error: 'Printable HTML content is required.' }, { status: 400 });
  }

  if (Buffer.byteLength(body.html, 'utf8') > MAX_HTML_BYTES) {
    return NextResponse.json({ error: 'Document HTML exceeds the 5 MB limit.' }, { status: 413 });
  }

  const pageSizeKey: LegalPageSizeKey =
    body.pageSize === 'LEGAL' || body.pageSize === 'LETTER' || body.pageSize === 'A4'
      ? body.pageSize
      : 'A4';
  const paper = GOTENBERG_PAPER_DIMENSIONS[pageSizeKey];

  const title =
    typeof body.title === 'string' && body.title.trim()
      ? body.title.trim().slice(0, 240)
      : 'Untitled_Document';
  const filename = sanitizePdfFilename(title);

  const headerHtml = buildMarginChromeHtml(
    clampHeaderText(body.headerLeft),
    clampHeaderText(body.headerRight),
    true,
  );
  const footerHtml = buildMarginChromeHtml(
    clampHeaderText(body.footerLeft),
    clampHeaderText(body.footerRight),
    false,
  );

  const sanitizedHtml = sanitizeHtml(body.html, {
    pdfStrict: true,
    allowStyleTags: true,
  });

  if (!sanitizedHtml.trim()) {
    return NextResponse.json(
      { error: 'Printable HTML content is empty after sanitization.' },
      { status: 400 },
    );
  }

  const formData = new FormData();
  formData.append('files', new Blob([sanitizedHtml], { type: 'text/html' }), 'index.html');
  if (headerHtml) {
    formData.append('files', new Blob([headerHtml], { type: 'text/html' }), 'header.html');
  }
  if (footerHtml) {
    formData.append('files', new Blob([footerHtml], { type: 'text/html' }), 'footer.html');
  }

  formData.append('paperWidth', paper.width);
  formData.append('paperHeight', paper.height);
  formData.append('marginTop', '1');
  formData.append('marginBottom', '1');
  formData.append('marginLeft', '1');
  formData.append('marginRight', '1');
  formData.append('printBackground', 'true');
  formData.append('preferCssPageSize', 'false');

  const gotenbergUrl = (process.env.GOTENBERG_URL || 'http://localhost:3005').replace(/\/+$/, '');
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), GOTENBERG_TIMEOUT_MS);

  try {
    const gotenbergResponse = await fetch(`${gotenbergUrl}/forms/chromium/convert/html`, {
      method: 'POST',
      body: formData,
      signal: controller.signal,
    });

    if (!gotenbergResponse.ok) {
      return NextResponse.json(
        { error: `Gotenberg conversion failed with status ${gotenbergResponse.status}.` },
        { status: 502 },
      );
    }

    const pdfBuffer = await gotenbergResponse.arrayBuffer();
    return new NextResponse(pdfBuffer, {
      status: 200,
      headers: {
        'Content-Type': 'application/pdf',
        'Content-Disposition': `attachment; filename="${filename}"`,
        'Cache-Control': 'no-store',
      },
    });
  } catch {
    return NextResponse.json({ error: 'GOTENBERG_UNAVAILABLE' }, { status: 503 });
  } finally {
    clearTimeout(timeout);
  }
}
