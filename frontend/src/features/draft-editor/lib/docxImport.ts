import { sanitizeHtml } from './sanitizeHtml';

const MAX_DOCX_BYTES = 15 * 1024 * 1024; // 15 MB

export interface DocxImportResult {
  html: string;
  warnings: string[];
  suggestedTitle: string;
}

function cleanTrailingEmptyParagraphs(html: string): string {
  const cleaned = html.replace(/(?:\s*<p>(?:<br\s*\/?>|&nbsp;|\s)*<\/p>\s*)+$/gi, '').trim();
  return cleaned || '<p></p>';
}

function extractSuggestedTitle(filename: string): string {
  const withoutExtension = filename.replace(/\.docx$/i, '').trim();
  const normalized = withoutExtension.replace(/[_]+/g, ' ').replace(/\s+/g, ' ').trim();
  return normalized || 'Imported Document';
}

/**
 * Validates and converts a Word (.docx) file to clean HTML using MIT/BSD-2-Clause `mammoth`.
 * Preserves legal underlines, headings, lists, and tables while surfacing conversion warnings.
 */
export async function importDocxFile(file: File): Promise<DocxImportResult> {
  if (!file || !file.name.toLowerCase().endsWith('.docx')) {
    throw new Error('Please select a valid Word (.docx) file.');
  }
  if (file.size <= 0) {
    throw new Error('The selected .docx file is empty.');
  }
  if (file.size > MAX_DOCX_BYTES) {
    throw new Error('The selected .docx file exceeds the 15 MB import limit.');
  }

  const mammoth = await import('mammoth');
  const arrayBuffer = await file.arrayBuffer();
  const input =
    typeof window === 'undefined' && typeof Buffer !== 'undefined'
      ? { buffer: Buffer.from(arrayBuffer) }
      : { arrayBuffer };

  const result = await mammoth.convertToHtml(input, {
    styleMap: [
      'u => u',
      "p[style-name='Title'] => h1:fresh",
      "p[style-name='Subtitle'] => h2:fresh",
    ],
  });

  const warnings = Array.from(
    new Set(
      result.messages
        .filter((msg) => msg.type === 'warning' || msg.type === 'error')
        .map((msg) => msg.message.trim())
        .filter(Boolean),
    ),
  );

  return {
    html: cleanTrailingEmptyParagraphs(sanitizeHtml(result.value)),
    warnings,
    suggestedTitle: extractSuggestedTitle(file.name),
  };
}
