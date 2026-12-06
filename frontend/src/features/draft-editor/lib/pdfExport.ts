import { downloadBlob } from '@/lib/download';
import type { LegalPageSizeKey } from '../extensions';
import { sanitizeHtml } from './sanitizeHtml';

export interface PrintableHtmlOptions {
  html: string;
  title: string;
  pageSize: LegalPageSizeKey;
  headerLeft?: string;
  headerRight?: string;
  footerLeft?: string;
  footerRight?: string;
  variableValues?: Record<string, string>;
  /** Inject CSS @page margin boxes for browser-native Print Preview / print fallback (omitted when Gotenberg uses header.html/footer.html). */
  includePrintMarginBoxes?: boolean;
}

export interface PdfExportResult {
  mode: 'gotenberg' | 'browser-print';
}

const CSS_PAGE_SIZE: Record<LegalPageSizeKey, string> = {
  A4: 'A4',
  LEGAL: 'legal',
  LETTER: 'letter',
};

export function sanitizePdfFilename(title: string): string {
  const cleaned = title
    .replace(/\.pdf$/i, '')
    .replace(/[^a-zA-Z0-9-_ ]+/g, '')
    .trim()
    .replace(/\s+/g, '_')
    .slice(0, 80);
  return `${cleaned || 'Untitled_Document'}.pdf`;
}

function escapeHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function decodeHtmlEntities(text: string): string {
  return text
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/&nbsp;/g, ' ');
}

function stripTagsAndDecode(text: string): string {
  // Remove HTML tags BEFORE decoding entities so literal `<Placeholder>` text stays intact.
  return decodeHtmlEntities(text.replace(/<[^>]+>/g, '')).trim();
}

function readHtmlAttr(fragment: string, attrName: string, fallback = ''): string {
  const doubleRe = new RegExp(`\\b${attrName}="([^"]*)"`, 'i');
  const singleRe = new RegExp(`\\b${attrName}='([^']*)'`, 'i');
  const match = doubleRe.exec(fragment) ?? singleRe.exec(fragment);
  if (!match) return fallback;
  const decoded = decodeHtmlEntities(match[1] ?? '').trim();
  return decoded || fallback;
}

function formatCssMarginString(template: string | undefined): string {
  if (!template?.trim()) return '';
  const escaped = template
    .trim()
    .replace(/\\/g, '\\\\')
    .replace(/"/g, '\\"')
    .replace(/\r?\n/g, ' ');
  return `"${escaped.replace(/\{page\}/gi, '" counter(page) "')}"`;
}

/**
 * Removes balanced `<div ...>` blocks matching `markerRegex` from raw HTML strings.
 * Safe in both browser and Node/Vitest environments when DOMParser is not used.
 */
function stripBalancedElements(html: string, openingTagPattern: RegExp): string {
  let output = html;
  let guard = 0;
  while (guard < 500) {
    guard += 1;
    openingTagPattern.lastIndex = 0;
    const match = openingTagPattern.exec(output);
    if (!match || match.index === undefined) break;

    const startIdx = match.index;
    const tagNameMatch = /^<([a-z0-9]+)/i.exec(match[0]);
    const tagName = tagNameMatch?.[1]?.toLowerCase() ?? 'div';

    let depth = 1;
    const cursor = startIdx + match[0].length;
    const tagScan = new RegExp(`<(\\/)?${tagName}\\b[^>]*>`, 'gi');
    tagScan.lastIndex = cursor;

    let endIdx = -1;
    while (depth > 0) {
      const nextTag = tagScan.exec(output);
      if (!nextTag) {
        endIdx = startIdx + match[0].length;
        break;
      }
      if (nextTag[1] === '/') {
        depth -= 1;
      } else if (!nextTag[0].endsWith('/>')) {
        depth += 1;
      }
      if (depth === 0) {
        endIdx = nextTag.index + nextTag[0].length;
      }
    }

    output = output.slice(0, startIdx) + output.slice(endIdx);
  }
  return output;
}

function resolveSmartVariablesInHtml(
  html: string,
  variableValues?: Record<string, string>,
): string {
  if (!variableValues) return html;
  return html.replace(
    /<span\b[^>]*data-type=["']smart-variable["'][^>]*>[\s\S]*?<\/span>/gi,
    (fullTag) => {
      const key = readHtmlAttr(fullTag, 'data-variable-key');
      const fallback = readHtmlAttr(fullTag, 'data-fallback');
      const label = readHtmlAttr(fullTag, 'data-label');
      const resolved = key ? variableValues[key]?.trim() : '';
      if (resolved) {
        return `<span class="legal-smart-variable is-resolved">${escapeHtml(resolved)}</span>`;
      }
      const textFallback = fallback || (label ? `[${label}]` : '');
      return textFallback
        ? `<span class="legal-smart-variable">${escapeHtml(textFallback)}</span>`
        : fullTag;
    },
  );
}

function formatMultilineHtml(text: string): string {
  return escapeHtml(text).replace(/\r?\n/g, '<br />');
}

function renderCauseTitleInHtml(html: string): string {
  return html.replace(
    /<div\b[^>]*data-type=["']cause-title["'][^>]*>[\s\S]*?<\/div>/gi,
    (block) => {
      const courtName = readHtmlAttr(block, 'data-court-name');
      const jurisdiction = readHtmlAttr(block, 'data-jurisdiction');
      const caseNumber = readHtmlAttr(block, 'data-case-number');
      const petName = readHtmlAttr(block, 'data-petitioner-name');
      const petDetails = readHtmlAttr(block, 'data-petitioner-details');
      const petRole = readHtmlAttr(block, 'data-petitioner-role', 'PETITIONER');
      const resName = readHtmlAttr(block, 'data-respondent-name');
      const resDetails = readHtmlAttr(block, 'data-respondent-details');
      const resRole = readHtmlAttr(block, 'data-respondent-role', 'RESPONDENT');

      if (!courtName && !caseNumber && !petName && !resName) return block;

      return `
<div data-type="cause-title" class="legal-cause-title">
  ${courtName ? `<p class="ct-court">${escapeHtml(courtName)}</p>` : ''}
  ${jurisdiction ? `<p class="ct-jurisdiction">${escapeHtml(jurisdiction)}</p>` : ''}
  ${caseNumber ? `<p class="ct-case">${escapeHtml(caseNumber)}</p>` : ''}
  <p class="ct-matter">IN THE MATTER OF:</p>
  <div class="ct-party-row">
    <div>
      <div class="ct-party-name">${escapeHtml(petName)}</div>
      <div class="ct-party-details">${formatMultilineHtml(petDetails)}</div>
    </div>
    <div class="ct-party-role">… ${escapeHtml(petRole)}</div>
  </div>
  <p class="ct-versus">VERSUS</p>
  <div class="ct-party-row">
    <div>
      <div class="ct-party-name">${escapeHtml(resName)}</div>
      <div class="ct-party-details">${formatMultilineHtml(resDetails)}</div>
    </div>
    <div class="ct-party-role">… ${escapeHtml(resRole)}</div>
  </div>
</div>`.trim();
    },
  );
}

function hydrateTocBlocksInHtml(html: string): string {
  if (!html.includes('table-of-contents-block')) return html;

  const headings: { level: number; text: string }[] = [];
  const headingRegex = /<h([1-3])\b[^>]*>([\s\S]*?)<\/h\1>/gi;
  let match: RegExpExecArray | null;
  while ((match = headingRegex.exec(html)) !== null) {
    // Exclude deleted suggestion text from headings before rendering printable TOC
    const cleanedInner = (match[2] ?? '').replace(/<del\b[^>]*>[\s\S]*?<\/del>/gi, '');
    const text = stripTagsAndDecode(cleanedInner);
    if (text) headings.push({ level: Number(match[1]), text });
  }

  const tocBody =
    headings.length === 0
      ? '<p class="ct-toc-empty">(No section headings in document)</p>'
      : `<ol class="ct-toc-list">${headings
          .map(
            (h) =>
              `<li style="padding-left:${Math.max(0, h.level - 1) * 18}px">${escapeHtml(h.text)}</li>`,
          )
          .join('')}</ol>`;

  return html.replace(
    /<div\b[^>]*data-type=["']table-of-contents-block["'][^>]*>[\s\S]*?<\/div>/gi,
    `<div data-type="table-of-contents-block" class="legal-toc-block"><div class="ct-toc-title">Table of Contents</div>${tocBody}</div>`,
  );
}

function stripEditorRuntimeArtifacts(rawHtml: string): string {
  let cleaned = rawHtml;
  // Remove PaginationPlus runtime wrapper / spacer / header / footer widgets if present
  cleaned = stripBalancedElements(
    cleaned,
    /<div\b[^>]*(?:data-rm-pagination=["']true["']|class=["'][^"']*\b(?:rm-page-break|rm-pagination-gap|rm-page-header|rm-page-footer|rm-first-page-header|rm-br-decoration|column-resize-handle)\b[^"']*["'])[^>]*>/i,
  );
  // Remove interactive delete buttons inside CauseTitle or editor controls
  cleaned = stripBalancedElements(
    cleaned,
    /<button\b[^>]*class=["'][^"']*\blegal-cause-title-delete\b[^"']*["'][^>]*>/i,
  );
  // Remove trailing break spacer lines injected by PaginationPlus
  cleaned = cleaned.replace(
    /<span\b[^>]*class=["'][^"']*\bcolumn-resize-handle\b[^"']*["'][^>]*><\/span>/gi,
    '',
  );
  // Unwrap inline comment highlight spans cleanly while keeping inner document text intact
  cleaned = cleaned.replace(
    /<span\b[^>]*data-comment-thread-id=["'][^"']*["'][^>]*>([\s\S]*?)<\/span>/gi,
    '$1',
  );
  return cleaned;
}

function promoteTableHeadersInHtml(html: string): string {
  return html.replace(/<table\b([^>]*)>([\s\S]*?)<\/table>/gi, (fullTable, tableAttrs, inner) => {
    if (/<thead\b/i.test(inner)) return fullTable;
    const updatedInner = inner.replace(
      /<tbody\b([^>]*)>\s*(<tr\b[^>]*>[\s\S]*?<\/tr>)([\s\S]*?)<\/tbody>/i,
      (tbodyMatch: string, tbodyAttrs: string, firstRow: string, restRows: string) => {
        if (!/<th\b/i.test(firstRow) || /<td\b/i.test(firstRow)) return tbodyMatch;
        return `<thead>${firstRow}</thead><tbody${tbodyAttrs}>${restRows}</tbody>`;
      },
    );
    return `<table${tableAttrs}>${updatedInner}</table>`;
  });
}

/**
 * Builds a standalone self-contained HTML5 document for Gotenberg Chromium rendering or browser printing.
 * Strips PaginationPlus runtime spacers/controls and applies court-ready @page & Indian Cause Title styles.
 */
export function buildPrintableHtml(options: PrintableHtmlOptions): string {
  const cssSize = CSS_PAGE_SIZE[options.pageSize] ?? 'A4';
  const safeTitle = escapeHtml(options.title || 'Untitled Document');
  const printMarginCss = options.includePrintMarginBoxes
    ? [
        options.headerLeft?.trim()
          ? `@top-left { content: ${formatCssMarginString(options.headerLeft)}; font-size: 9.5pt; color: #6b6861; }`
          : '',
        options.headerRight?.trim()
          ? `@top-right { content: ${formatCssMarginString(options.headerRight)}; font-size: 9.5pt; color: #6b6861; }`
          : '',
        options.footerLeft?.trim()
          ? `@bottom-left { content: ${formatCssMarginString(options.footerLeft)}; font-size: 9.5pt; color: #6b6861; }`
          : '',
        options.footerRight?.trim()
          ? `@bottom-right { content: ${formatCssMarginString(options.footerRight)}; font-size: 9.5pt; color: #6b6861; }`
          : '',
      ]
        .filter(Boolean)
        .join('\n      ')
    : '';

  let bodyHtml = stripEditorRuntimeArtifacts(options.html || '<p></p>');
  bodyHtml = resolveSmartVariablesInHtml(bodyHtml, options.variableValues);
  bodyHtml = renderCauseTitleInHtml(bodyHtml);
  bodyHtml = hydrateTocBlocksInHtml(bodyHtml);
  bodyHtml = promoteTableHeadersInHtml(bodyHtml);
  bodyHtml = sanitizeHtml(bodyHtml, { pdfStrict: true });

  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <title>${safeTitle}</title>
  <style>
    @page {
      size: ${cssSize};
      margin: 25.4mm;
      ${printMarginCss}
    }

    *, *::before, *::after {
      box-sizing: border-box;
    }

    html, body {
      margin: 0;
      padding: 0;
      background: #ffffff;
      color: #111110;
      font-family:
        'Times New Roman', 'Liberation Serif', 'Noto Serif Devanagari', 'Noto Sans Devanagari',
        'Noto Sans Kannada', 'Noto Sans', Georgia, serif;
      font-size: 14pt;
      line-height: 1.5;
      -webkit-print-color-adjust: exact;
      print-color-adjust: exact;
    }

    p {
      margin: 0 0 0.75rem 0;
    }

    h1, h2, h3 {
      color: #111110;
      font-weight: 700;
      break-after: avoid;
      page-break-after: avoid;
    }

    h1 { font-size: 20pt; line-height: 1.25; margin: 1.2rem 0 0.6rem; }
    h2 { font-size: 16pt; line-height: 1.3; margin: 1.05rem 0 0.5rem; }
    h3 { font-size: 14pt; line-height: 1.35; margin: 0.9rem 0 0.45rem; }

    ul {
      margin: 0 0 0.75rem 0;
      padding-left: 1.75rem;
      list-style-type: disc;
    }

    ol {
      margin: 0 0 0.75rem 0;
      padding-left: 1.75rem;
      list-style-type: decimal;
    }

    li { margin-bottom: 0.25rem; }

    blockquote {
      margin: 0.9rem 0;
      border-left: 3px solid #963417;
      padding-left: 1rem;
      color: #3a3a3a;
    }

    hr {
      margin: 1.25rem 0;
      border: 0;
      border-top: 1px solid #d4d3ce;
    }

    table {
      width: 100%;
      margin: 1rem 0;
      border-collapse: collapse;
      table-layout: fixed;
    }

    thead {
      display: table-header-group;
    }

    tr {
      break-inside: avoid;
      page-break-inside: avoid;
    }

    th, td {
      border: 1px solid #c9c7c0;
      padding: 8px 10px;
      vertical-align: top;
      text-align: left;
      overflow-wrap: break-word;
    }

    th {
      background-color: #faf8f5;
      font-weight: 700;
    }

    td p, th p {
      margin-bottom: 0;
    }

    .legal-page-break {
      break-after: page;
      page-break-after: always;
      height: 0;
      margin: 0;
      border: 0;
    }

    .legal-cause-title {
      margin: 0.5rem 0 1.25rem;
      padding: 0;
      border: 0;
      color: #111110;
    }

    .legal-cause-title .ct-court {
      text-align: center;
      font-weight: 700;
      text-transform: uppercase;
      letter-spacing: 0.03em;
      margin-bottom: 0.25rem;
    }

    .legal-cause-title .ct-jurisdiction {
      text-align: center;
      font-weight: 600;
      font-size: 12pt;
      text-transform: uppercase;
      margin-bottom: 0.35rem;
    }

    .legal-cause-title .ct-case {
      text-align: center;
      font-weight: 700;
      text-transform: uppercase;
      margin-bottom: 1rem;
    }

    .legal-cause-title .ct-matter {
      font-size: 12pt;
      font-weight: 600;
      text-transform: uppercase;
      margin-bottom: 0.5rem;
    }

    .legal-cause-title .ct-party-row {
      display: flex;
      justify-content: space-between;
      align-items: flex-end;
      gap: 1rem;
      margin-bottom: 0.5rem;
    }

    .legal-cause-title .ct-party-name {
      font-weight: 700;
    }

    .legal-cause-title .ct-party-details {
      font-size: 12pt;
      color: #2f2f2c;
    }

    .legal-cause-title .ct-party-role {
      font-size: 12pt;
      font-weight: 700;
      text-transform: uppercase;
      white-space: nowrap;
    }

    .legal-cause-title .ct-versus {
      text-align: center;
      font-size: 12pt;
      font-weight: 700;
      letter-spacing: 0.12em;
      text-transform: uppercase;
      margin: 0.65rem 0;
    }

    .legal-toc-block {
      margin: 1rem 0 1.25rem;
      padding: 0.75rem 1rem;
      border: 1px solid #d4d3ce;
      border-radius: 6px;
    }

    .legal-toc-block .ct-toc-title {
      font-size: 11pt;
      font-weight: 700;
      letter-spacing: 0.06em;
      text-transform: uppercase;
      border-bottom: 1px solid #e7e7e4;
      padding-bottom: 0.35rem;
      margin-bottom: 0.5rem;
    }

    .legal-toc-block .ct-toc-list {
      margin: 0;
      padding-left: 1.25rem;
      font-size: 12pt;
    }

    .legal-toc-block .ct-toc-empty {
      margin: 0;
      font-size: 11pt;
      font-style: italic;
      color: #6b6861;
    }

    .legal-smart-variable {
      border: 0;
      background: transparent;
      padding: 0;
      color: #111110;
    }

    .legal-suggestion-ins {
      background-color: #ecfdf5;
      color: #065f46;
      text-decoration: underline;
      text-decoration-color: #059669;
    }

    .legal-suggestion-del {
      background-color: #fef2f2;
      color: #b91c1c;
      text-decoration: line-through;
    }

    sup[data-footnote-id], a.footnote-ref {
      color: #111110;
      font-weight: 600;
      text-decoration: none;
    }

    ol.footnotes {
      margin-top: 24pt;
      padding-top: 10pt;
      padding-left: 18pt;
      font-size: 11pt;
      line-height: 1.4;
      border-top: 1px solid #111110;
    }
  </style>
</head>
<body>
${bodyHtml}
</body>
</html>`;
}

/**
 * Triggers a clean browser print dialog on a standalone printable HTML document using a hidden iframe.
 */
export function printHtmlDocument(printableHtml: string): Promise<void> {
  return new Promise((resolve) => {
    const iframe = document.createElement('iframe');
    iframe.setAttribute('aria-hidden', 'true');
    iframe.style.position = 'fixed';
    iframe.style.right = '0';
    iframe.style.bottom = '0';
    iframe.style.width = '0';
    iframe.style.height = '0';
    iframe.style.border = '0';
    iframe.style.visibility = 'hidden';

    let cleaned = false;
    const cleanup = () => {
      if (cleaned) return;
      cleaned = true;
      setTimeout(() => {
        iframe.remove();
        resolve();
      }, 300);
    };

    iframe.onload = () => {
      try {
        const win = iframe.contentWindow;
        if (!win) {
          cleanup();
          window.print();
          return;
        }
        win.addEventListener('afterprint', cleanup, { once: true });
        win.focus();
        win.print();
        // Fallback cleanup if browser doesn't fire afterprint reliably
        setTimeout(cleanup, 1500);
      } catch {
        cleanup();
        window.print();
      }
    };

    iframe.srcdoc = printableHtml;
    document.body.appendChild(iframe);
  });
}

/**
 * Exports the draft to a court-ready PDF via Next.js `/api/drafts/export-pdf` (Gotenberg 9).
 * Falls back transparently to browser print preview with printable HTML if Gotenberg returns 503.
 */
export async function exportToPdf(options: PrintableHtmlOptions): Promise<PdfExportResult> {
  const printableHtml = buildPrintableHtml(options);

  try {
    const response = await fetch('/api/drafts/export-pdf', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        html: printableHtml,
        title: options.title,
        pageSize: options.pageSize,
        headerLeft: options.headerLeft ?? '',
        headerRight: options.headerRight ?? '',
        footerLeft: options.footerLeft ?? '',
        footerRight: options.footerRight ?? '',
      }),
    });

    if (response.ok && response.headers.get('content-type')?.includes('application/pdf')) {
      const pdfBlob = await response.blob();
      downloadBlob(pdfBlob, sanitizePdfFilename(options.title));
      return { mode: 'gotenberg' };
    }

    if (response.status === 503) {
      await printHtmlDocument(buildPrintableHtml({ ...options, includePrintMarginBoxes: true }));
      return { mode: 'browser-print' };
    }

    let message = `PDF export failed (${response.status})`;
    try {
      const data = (await response.json()) as { error?: string };
      if (data?.error) message = data.error;
    } catch {
      // Ignore JSON parse failures on error responses
    }
    throw new Error(message);
  } catch (error) {
    if (error instanceof TypeError) {
      // Network/connection failure -> automatic browser print fallback
      await printHtmlDocument(buildPrintableHtml({ ...options, includePrintMarginBoxes: true }));
      return { mode: 'browser-print' };
    }
    throw error;
  }
}
