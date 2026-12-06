import { describe, expect, it } from 'vitest';
import { countWords, editorHtmlToMarkdown, markdownToEditorHtml } from './markdownBridge';
import { countOccurrences, safeFileName } from './text';

describe('countOccurrences', () => {
  it('counts case-insensitively', () => {
    expect(countOccurrences('Anil Mehta and anil mehta', 'ANIL MEHTA')).toBe(2);
  });

  it('treats regex characters literally', () => {
    expect(countOccurrences('Section 138 (NI Act) (NI Act)', '(NI Act)')).toBe(2);
    expect(countOccurrences('anything', '(')).toBe(0);
  });

  it('returns 0 for empty needles', () => {
    expect(countOccurrences('text', '   ')).toBe(0);
  });
});

describe('safeFileName', () => {
  it('strips unsafe characters', () => {
    expect(safeFileName('Bail / Application: "Sharma" <v>', 3, 'pdf')).toBe(
      'Bail_Application_Sharma_v_v3.pdf',
    );
  });

  it('falls back when nothing is left', () => {
    expect(safeFileName('///', 1, 'md')).toBe('Draft_v1.md');
  });
});

describe('markdownBridge', () => {
  it('converts markdown headings, lists, and strips script tags', () => {
    const html = markdownToEditorHtml('# Cause Title\n\n- Point one\n\n<script>alert(1)</script>');
    expect(html).toContain('<h1>Cause Title</h1>');
    expect(html).toContain('<li>Point one</li>');
    expect(html).not.toContain('<script>');
  });

  it('converts editor HTML back to clean markdown', () => {
    const md = editorHtmlToMarkdown('<h2>Facts</h2><p>First <strong>bold</strong> line.</p>');
    expect(md).toContain('## Facts');
    expect(md).toContain('**bold**');
  });

  it('counts words across empty and multiline text', () => {
    expect(countWords('   ')).toBe(0);
    expect(countWords('Before the Hon\u2019ble\nHigh Court')).toBe(5);
  });
});
