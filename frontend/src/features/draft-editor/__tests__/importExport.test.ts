import type { JSONContent } from '@tiptap/core';
import { describe, expect, it } from 'vitest';
import { exportTiptapToDocx, sanitizeDocxFilename } from '../lib/docxExport';
import { importDocxFile } from '../lib/docxImport';
import { buildPrintableHtml, sanitizePdfFilename } from '../lib/pdfExport';

const SAMPLE_LEGAL_JSON: JSONContent = {
  type: 'doc',
  content: [
    {
      type: 'causeTitle',
      attrs: {
        courtName: 'IN THE HIGH COURT OF KARNATAKA AT BENGALURU',
        jurisdiction: '(ORIGINAL WRIT JURISDICTION)',
        caseNumber: 'WRIT PETITION NO. 4021 OF 2026',
        petitionerName: 'Arjun Mehta',
        petitionerDetails: 'S/o Ramesh Mehta, Aged 42 years, Indiranagar, Bengaluru',
        petitionerRole: 'PETITIONER',
        respondentName: 'State of Karnataka',
        respondentDetails: 'Represented by its Principal Secretary, Revenue Department',
        respondentRole: 'RESPONDENT',
      },
    },
    {
      type: 'tableOfContentsBlock',
    },
    {
      type: 'heading',
      attrs: { level: 1, textAlign: 'left' },
      content: [{ type: 'text', text: '1. Synopsis & Jurisdiction' }],
    },
    {
      type: 'paragraph',
      attrs: { textAlign: 'justify', lineHeight: '1.5' },
      content: [
        { type: 'text', text: 'The Petitioner, ' },
        {
          type: 'smartVariable',
          attrs: {
            variableKey: 'client_name',
            label: 'Client Name',
            fallback: '[Client Name]',
          },
        },
        { type: 'text', text: ', invokes Article 226 with ' },
        {
          type: 'text',
          text: 'strict compliance',
          marks: [{ type: 'bold' }, { type: 'underline' }],
        },
        { type: 'text', text: ' and ' },
        {
          type: 'text',
          text: 'precedent authority',
          marks: [
            { type: 'italic' },
            { type: 'highlight', attrs: { color: '#fef08a' } },
            {
              type: 'textStyle',
              attrs: { fontFamily: 'Times New Roman', fontSize: '14pt', color: '#963417' },
            },
          ],
        },
        { type: 'text', text: '.' },
        { type: 'footnoteReference', attrs: { 'data-id': 'fn-uuid-1', referenceNumber: '1' } },
      ],
    },
    {
      type: 'blockquote',
      content: [
        {
          type: 'paragraph',
          content: [{ type: 'text', text: 'Audi alteram partem is a foundational rule.' }],
        },
      ],
    },
    {
      type: 'bulletList',
      content: [
        {
          type: 'listItem',
          content: [
            { type: 'paragraph', content: [{ type: 'text', text: 'First ground of challenge' }] },
          ],
        },
      ],
    },
    {
      type: 'orderedList',
      content: [
        {
          type: 'listItem',
          content: [
            { type: 'paragraph', content: [{ type: 'text', text: 'Prayer for quashing order' }] },
          ],
        },
      ],
    },
    {
      type: 'table',
      content: [
        {
          type: 'tableRow',
          content: [
            {
              type: 'tableHeader',
              content: [{ type: 'paragraph', content: [{ type: 'text', text: 'Date' }] }],
            },
            {
              type: 'tableHeader',
              content: [{ type: 'paragraph', content: [{ type: 'text', text: 'Particulars' }] }],
            },
          ],
        },
        {
          type: 'tableRow',
          content: [
            {
              type: 'tableCell',
              content: [{ type: 'paragraph', content: [{ type: 'text', text: '12 Jan 2026' }] }],
            },
            {
              type: 'tableCell',
              content: [
                { type: 'paragraph', content: [{ type: 'text', text: 'Impugned notice served' }] },
              ],
            },
          ],
        },
      ],
    },
    { type: 'horizontalRule' },
    { type: 'pageBreak' },
    {
      type: 'heading',
      attrs: { level: 2 },
      content: [{ type: 'text', text: '2. Prayer' }],
    },
    {
      type: 'paragraph',
      content: [{ type: 'text', text: 'Issue a writ of certiorari.' }],
    },
    {
      type: 'footnotes',
      content: [
        {
          type: 'footnote',
          attrs: { id: 'fn:1', 'data-id': 'fn-uuid-1' },
          content: [
            {
              type: 'paragraph',
              content: [
                { type: 'text', text: 'Maneka Gandhi v. Union of India, (1978) 1 SCC 248.' },
              ],
            },
          ],
        },
      ],
    },
  ],
};

describe('Phase 4 DOCX / PDF Import & Export', () => {
  it('exports a rich legal Tiptap JSON document into a valid ZIP-header .docx Blob', async () => {
    const blob = await exportTiptapToDocx({
      json: SAMPLE_LEGAL_JSON,
      title: 'Writ Petition Draft (Final)',
      pageSize: 'LEGAL',
      headerLeft: 'Writ Petition 4021/2026',
      footerLeft: 'Draft',
      footerRight: 'Page {page}',
      variableValues: { client_name: 'Arjun Mehta' },
    });

    expect(blob.size).toBeGreaterThan(1500);
    const bytes = new Uint8Array(await blob.arrayBuffer());
    // DOCX is a ZIP container starting with ASCII "PK" (0x50, 0x4B)
    expect(bytes[0]).toBe(0x50);
    expect(bytes[1]).toBe(0x4b);
    expect(sanitizeDocxFilename('Writ Petition: Final/Draft')).toBe(
      'Writ_Petition_FinalDraft.docx',
    );
    expect(sanitizePdfFilename('')).toBe('Untitled_Document.pdf');
  });

  it('round-trips a generated .docx file through importDocxFile', async () => {
    const blob = await exportTiptapToDocx({
      json: SAMPLE_LEGAL_JSON,
      title: 'Arjun_Mehta_Petition',
      pageSize: 'A4',
      variableValues: { client_name: 'Arjun Mehta' },
    });
    const file = new File([await blob.arrayBuffer()], 'Arjun_Mehta_Petition.docx', {
      type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    });

    const imported = await importDocxFile(file);
    expect(imported.suggestedTitle).toBe('Arjun Mehta Petition');
    expect(imported.html).toContain('IN THE HIGH COURT OF KARNATAKA AT BENGALURU');
    expect(imported.html).toContain('Arjun Mehta');
    expect(imported.html).toContain('Issue a writ of certiorari.');
  });

  it('rejects non-.docx files and empty .docx files cleanly', async () => {
    const pdfFile = new File(['%PDF-1.7'], 'pleading.pdf', { type: 'application/pdf' });
    await expect(importDocxFile(pdfFile)).rejects.toThrow(/valid Word \(\.docx\) file/i);

    const emptyDocx = new File([], 'empty.docx', {
      type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    });
    await expect(importDocxFile(emptyDocx)).rejects.toThrow(/empty/i);
  });

  it('buildPrintableHtml configures @page size, renders Cause Title, and strips PaginationPlus spacers', () => {
    const rawHtml = `
      <div class="rm-page-header" data-rm-pagination="true"><span>Draft Header</span></div>
      <div class="rm-page-break" data-rm-pagination="true"><div class="rm-pagination-gap">gap</div></div>
      <div data-type="cause-title"
           data-court-name="IN THE SUPREME COURT OF INDIA"
           data-jurisdiction="(CIVIL APPELLATE JURISDICTION)"
           data-case-number="SLP (C) NO. 101 OF 2026"
           data-petitioner-name="Priya Nair"
           data-petitioner-details="Chennai"
           data-petitioner-role="PETITIONER"
           data-respondent-name="Union of India"
           data-respondent-details="New Delhi"
           data-respondent-role="RESPONDENT">
        <button class="legal-cause-title-delete">Delete</button>
      </div>
      <p>Filed for <span data-type="smart-variable" data-variable-key="client_name" data-label="Client Name" data-fallback="[Client Name]">{{Client Name}}</span>.</p>
      <table><tbody><tr><th>Sr.</th><th>Event</th></tr><tr><td>1</td><td>Notice issued</td></tr></tbody></table>
    `;

    const a4Html = buildPrintableHtml({
      html: rawHtml,
      title: 'Supreme Court Petition',
      pageSize: 'A4',
      variableValues: { client_name: 'Priya Nair' },
    });
    expect(a4Html).toContain('size: A4;');
    expect(a4Html).toContain('IN THE SUPREME COURT OF INDIA');
    expect(a4Html).toContain('VERSUS');
    expect(a4Html).toContain('Priya Nair');
    expect(a4Html).toContain('<thead><tr><th>Sr.</th><th>Event</th></tr></thead>');
    expect(a4Html).not.toContain('rm-pagination-gap');
    expect(a4Html).not.toContain('legal-cause-title-delete');

    const legalHtml = buildPrintableHtml({
      html: '<p>Test</p>',
      title: 'Legal Size Filing',
      pageSize: 'LEGAL',
    });
    expect(legalHtml).toContain('size: legal;');
  });
});
