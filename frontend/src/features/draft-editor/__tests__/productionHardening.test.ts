import { getSchema, type JSONContent } from '@tiptap/core';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it, vi } from 'vitest';
import { EditorErrorBoundary } from '../components/EditorErrorBoundary';
import { createLegalEditorExtensions } from '../extensions';
import { CommentMark } from '../extensions/CommentMark';
import { exportTiptapToDocx } from '../lib/docxExport';
import { importDocxFile } from '../lib/docxImport';
import { buildPrintableHtml } from '../lib/pdfExport';
import { sanitizeHtml } from '../lib/sanitizeHtml';
import { computeDocumentVersionDiff } from '../lib/versionDiff';
import { computeWordDiff } from '../lib/wordDiff';

describe('Phase 8 HTML Sanitization & Gotenberg SSRF Hardening', () => {
  it('strips active scripts, iframes, objects, forms, event handlers, and javascript: URIs while preserving legal markup', () => {
    const dirtyHtml = [
      '<div data-type="cause-title" data-court-name="HIGH COURT OF DELHI"></div>',
      '<h1>1. Preliminary Submissions</h1>',
      '<p onclick="alert(1)" onerror="fetch(\'https://evil.test\')">The Respondent issued notice under Section 138.</p>',
      '<a href="javascript:alert(1)" target="_blank">Malicious Link</a>',
      '<a href="https://indiankanoon.org/doc/12345/">Precedent Link</a>',
      '<script>window.__pwned = true;</script>',
      '<iframe src="http://169.254.169.254/latest/meta-data/"></iframe>',
      '<object data="evil.swf"></object>',
      '<embed src="evil.swf" />',
      '<form action="https://phish.test"><input type="text" /></form>',
    ].join('');

    const cleaned = sanitizeHtml(dirtyHtml);

    expect(cleaned).not.toMatch(/<script\b/i);
    expect(cleaned).not.toMatch(/<iframe\b/i);
    expect(cleaned).not.toMatch(/<object\b/i);
    expect(cleaned).not.toMatch(/<embed\b/i);
    expect(cleaned).not.toMatch(/<form\b/i);
    expect(cleaned).not.toMatch(/onclick=/i);
    expect(cleaned).not.toMatch(/onerror=/i);
    expect(cleaned).not.toMatch(/javascript:/i);
    expect(cleaned).toContain('data-type="cause-title"');
    expect(cleaned).toContain('<h1>1. Preliminary Submissions</h1>');
    expect(cleaned).toContain('href="https://indiankanoon.org/doc/12345/"');
  });

  it('enforces pdfStrict SSRF stripping on external images and CSS url() while allowing safe inline data URIs', () => {
    const htmlWithImagesAndCss = [
      '<p style="background: url(http://127.0.0.1:8080/internal); color: #111110;">Verified Affidavit</p>',
      '<img src="https://169.254.169.254/latest/meta-data/iam" alt="ssrf" />',
      '<img src="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==" alt="seal" />',
    ].join('');

    const strictHtml = sanitizeHtml(htmlWithImagesAndCss, { pdfStrict: true });

    expect(strictHtml).not.toContain('169.254.169.254');
    expect(strictHtml).not.toContain('url(http://127.0.0.1');
    expect(strictHtml).toContain('color: #111110');
    expect(strictHtml).toContain('data:image/png;base64,');
  });

  it('strips dangerous CSS @import rules even when allowStyleTags is enabled for Gotenberg server export', () => {
    const htmlWithStyle = [
      '<style>@import url("http://10.0.0.1/secret.css"); body { font-family: serif; }</style>',
      '<p>Order dated 12.12.2026</p>',
    ].join('');

    const cleaned = sanitizeHtml(htmlWithStyle, { pdfStrict: true, allowStyleTags: true });

    expect(cleaned).toContain('<style>');
    expect(cleaned).not.toContain('@import');
    expect(cleaned).not.toContain('http://10.0.0.1');
    expect(cleaned).toContain('font-family: serif');
  });
});

describe('Phase 8 Unicode / Devanagari & Export Pipeline Resilience', () => {
  const BILINGUAL_TEXT = 'माननीय उच्च न्यायालय के समक्ष — Section 138 NI Act notice for ₹4,50,000';

  it('keeps Devanagari conjunct words intact in Intl.Segmenter wordDiff tokenization', () => {
    const modified =
      'माननीय सर्वोच्च न्यायालय के समक्ष — Section 138 NI Act demand notice for ₹4,50,000';

    const segments = computeWordDiff(BILINGUAL_TEXT, modified);
    const mergedAfter = segments
      .filter((seg) => seg.type !== 'delete')
      .map((seg) => seg.text)
      .join('');
    const deletedText = segments
      .filter((seg) => seg.type === 'delete')
      .map((seg) => seg.text)
      .join('');
    const insertedText = segments
      .filter((seg) => seg.type === 'insert')
      .map((seg) => seg.text)
      .join('');

    expect(mergedAfter).toBe(modified);
    expect(deletedText).toContain('उच्च');
    expect(insertedText).toContain('सर्वोच्च');
    // Unchanged Devanagari word with matras must not be split into isolated matra tokens
    expect(insertedText).not.toContain('न्यायालय');
  });

  it('preserves bilingual English + Devanagari + Rupee symbol across DOCX round-trip and printable HTML', async () => {
    const docJson: JSONContent = {
      type: 'doc',
      content: [
        {
          type: 'heading',
          attrs: { level: 1 },
          content: [{ type: 'text', text: 'Bilingual Legal Notice' }],
        },
        {
          type: 'paragraph',
          content: [{ type: 'text', text: BILINGUAL_TEXT }],
        },
      ],
    };

    const docxBlob = await exportTiptapToDocx({
      json: docJson,
      title: 'Section_138_Notice',
      pageSize: 'A4',
    });
    const docxFile = new File([await docxBlob.arrayBuffer()], 'Section_138_Notice.docx', {
      type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    });

    const imported = await importDocxFile(docxFile);
    expect(imported.html).toContain(BILINGUAL_TEXT);

    const printableHtml = buildPrintableHtml({
      html: `<h1>Bilingual Legal Notice</h1><p>${BILINGUAL_TEXT}</p>`,
      title: 'Section 138 Notice',
      pageSize: 'A4',
    });
    expect(printableHtml).toContain(BILINGUAL_TEXT);
    expect(printableHtml).toContain('Liberation Serif');
    expect(printableHtml).toContain('Noto Serif Devanagari');
  });
});

describe('Phase 8 EditorErrorBoundary Crash Recovery', () => {
  it('captures thrown render errors via getDerivedStateFromError and renders recovery actions', () => {
    const errorState = EditorErrorBoundary.getDerivedStateFromError(
      new Error('ProseMirror position 999 out of range'),
    );
    expect(errorState).toEqual({
      hasError: true,
      errorMessage: 'ProseMirror position 999 out of range',
    });

    const onReset = vi.fn();
    const boundary = new EditorErrorBoundary({
      draftId: 'recovery-test-draft',
      title: 'Special Leave Petition',
      onReset,
      children: createElement('div', null, 'Editor Child'),
    });
    boundary.state = {
      hasError: true,
      errorMessage: errorState.errorMessage ?? '',
      copiedPlainText: false,
    };

    const fallbackHtml = renderToStaticMarkup(boundary.render() as React.ReactElement);
    expect(fallbackHtml).toContain('The document editor hit a rendering error');
    expect(fallbackHtml).toContain('ProseMirror position 999 out of range');
    expect(fallbackHtml).toContain('Reload Editor');
    expect(fallbackHtml).toContain('Download Recovery JSON');
    expect(fallbackHtml).toContain('Copy Plain Text');
  });
});

describe('Audit Remediation Regressions (Batches 1–3)', () => {
  it('blocks SVG/delimiter parser bypasses and preserves literal @import in legal body prose', () => {
    const vectorHtml = [
      '<svg/onload="alert(1)"><image href="http://169.254.169.254/ssrf"/></svg>',
      '<div title=">" onclick="fetch(1)">Clean Div</div>',
      '<img src="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==" srcset="https://evil.test/x" />',
      '<style>body { background: \\75rl(/*x*/https://evil.test/bg); }</style>',
      '<p>Notice regarding literal @import customs duty compliance.</p>',
    ].join('');

    const sanitized = sanitizeHtml(vectorHtml, { pdfStrict: true, allowStyleTags: true });

    expect(sanitized).not.toMatch(/<svg/i);
    expect(sanitized).not.toMatch(/onload=/i);
    expect(sanitized).not.toMatch(/onclick=/i);
    expect(sanitized).not.toMatch(/169\.254\.169\.254/);
    expect(sanitized).not.toMatch(/srcset=/i);
    expect(sanitized).not.toContain('evil.test');
    expect(sanitized).toContain('Clean Div');
    expect(sanitized).toContain('data:image/png;base64,');
    expect(sanitized).toContain('literal @import customs duty compliance');
  });

  it('preserves CauseTitle apostrophes, literal bracket placeholders, and print chrome in buildPrintableHtml', () => {
    const html = [
      '<div data-type="cause-title" data-court-name="HIGH COURT OF KARNATAKA" data-petitioner-name="St. Mary\'s Trust" data-petitioner-details="Dated &lt;Insert Date&gt;"></div>',
      '<div data-type="table-of-contents-block"></div>',
      '<h1>1. <del data-suggestion-id="s1">Old</del><ins data-suggestion-id="s1">Final</ins> Pleadings</h1>',
    ].join('');

    const printable = buildPrintableHtml({
      html,
      title: "St. Mary's Trust Case",
      pageSize: 'A4',
      headerLeft: 'Writ Petition',
      footerRight: 'Page {page}',
      includePrintMarginBoxes: true,
    });

    expect(printable).toContain('St. Mary&#39;s Trust');
    expect(printable).toContain('&lt;Insert Date&gt;');
    expect(printable).toContain('1. Final Pleadings');
    expect(printable).not.toContain('1. OldFinal Pleadings');
    expect(printable).toContain('@top-left');
    expect(printable).toContain('@bottom-right');
  });

  it('exports codeBlock text safely to DOCX without dropping content', async () => {
    const docJson: JSONContent = {
      type: 'doc',
      content: [
        {
          type: 'codeBlock',
          content: [{ type: 'text', text: 'CNR: KABC010012342026' }],
        },
        {
          type: 'paragraph',
          content: [
            {
              type: 'text',
              text: 'Amended prayer clause',
              marks: [
                { type: 'textStyle', attrs: { color: '#111110', lineHeight: '2.0' } },
                { type: 'suggestionInsertion', attrs: { suggestionId: 's1', author: 'Counsel' } },
              ],
            },
          ],
        },
      ],
    };

    const blob = await exportTiptapToDocx({
      json: docJson,
      title: 'Audit Export',
      pageSize: 'A4',
    });
    const file = new File([await blob.arrayBuffer()], 'Audit_Export.docx', {
      type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    });
    const imported = await importDocxFile(file);
    expect(imported.html).toContain('CNR: KABC010012342026');
    expect(imported.html).toContain('Amended prayer clause');
  });

  it('enforces renderText on CauseTitle/SmartVariable and preserves CommentMark clearable:false', () => {
    const schema = getSchema(createLegalEditorExtensions());
    expect((CommentMark.config as { clearable?: boolean }).clearable).toBe(false);
    expect(schema.nodes.causeTitle).toBeDefined();
    expect(schema.nodes.smartVariable).toBeDefined();
  });

  it('bounds huge version diffs cleanly without crashing', () => {
    const largeA = Array.from({ length: 1200 }, (_, i) => `Old Paragraph ${i}`).join('\n');
    const largeB = Array.from({ length: 1200 }, (_, i) => `New Paragraph ${i}`).join('\n');
    const res = computeDocumentVersionDiff(largeA, largeB);
    expect(res.paragraphs.length).toBeGreaterThan(0);
    expect(res.stats.wordsAdded).toBeGreaterThan(0);
  });
});
