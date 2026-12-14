import { describe, expect, it } from 'vitest';
import {
  canonicalBlockMarkdown,
  documentBlocksToEditorHtml,
  editorHtmlToBlockMarkdown,
  editorHtmlToDocumentBlocks,
} from './documentBlocks';
import type { DocumentBlock } from './types';

function block(overrides: Partial<DocumentBlock> & Pick<DocumentBlock, 'blockId'>): DocumentBlock {
  const raw = overrides.rawContent ?? '';
  return {
    type: 'PARAGRAPH',
    role: 'BOILERPLATE',
    aiBlockKey: null,
    title: null,
    align: 'LEFT',
    locked: false,
    status: 'STATIC',
    rawContent: raw,
    resolvedContent: raw,
    citationsUsed: [],
    provenanceRefs: [],
    meta: {},
    ...overrides,
  };
}

const CAUSE_TITLE = block({
  blockId: 'B01',
  type: 'CAUSE_TITLE',
  role: 'HEADER',
  locked: true,
  rawContent:
    'IN THE HIGH COURT OF {{FACT:court_state}} AT {{FACT:court_city}}\n**{{FACT:petitioner_name}}** ...PETITIONER',
});

const FACTS = block({
  blockId: 'B02',
  type: 'AI_SECTION',
  role: 'AI_BODY',
  aiBlockKey: 'facts',
  title: 'Facts',
  status: 'READY',
  rawContent:
    '## FACTS\n\n1. The petitioner {{FACT:petitioner_name}} was arrested on [FILL: Date of arrest].\n\n2. The FIR No. {{FACT:fir_no}} discloses *no* offence.',
  citationsUsed: ['Arnesh Kumar v. State of Bihar (2014) 8 SCC 273'],
});

const ANNEXURES = block({
  blockId: 'B03',
  type: 'TABLE',
  rawContent:
    '| Annexure | Description | Pages |\n| --- | --- | --- |\n| P-1 | Copy of FIR {{FACT:fir_no}} | 1-4 |\n| P-2 | [FILL: Bail order] | 5-9 |',
});

const VERIFICATION = block({
  blockId: 'B04',
  type: 'VERIFICATION',
  role: 'CLOSING',
  locked: true,
  rawContent:
    'VERIFICATION\n\nVerified at {{FACT:place}} on this ____ day of ______ that the contents are true.',
});

const SERVER_BLOCKS = [CAUSE_TITLE, FACTS, ANNEXURES, VERIFICATION];

/** Pulls one wrapper's inner HTML out of the editor HTML built by `documentBlocksToEditorHtml`. */
function wrapperBody(html: string, blockId: string): string {
  const open = html.indexOf(`data-block-id="${blockId}"`);
  const start = html.indexOf('>', open) + 1;
  const end = html.indexOf('</div>', start);
  return html.slice(start, end);
}

describe('documentBlocksToEditorHtml', () => {
  it('wraps every block with its id, type and lock state, in server order', () => {
    const html = documentBlocksToEditorHtml(SERVER_BLOCKS);
    expect(html.match(/data-type="document-block"/g)).toHaveLength(4);
    expect(html).toContain('data-block-id="B01" data-block-type="CAUSE_TITLE" data-locked="true"');
    expect(html).toContain('data-block-id="B02" data-block-type="AI_SECTION" data-locked="false"');
    expect(html.indexOf('B01')).toBeLessThan(html.indexOf('B04'));
  });

  it('keeps placeholders as literal text and escapes attribute values', () => {
    const html = documentBlocksToEditorHtml([
      block({ blockId: 'x"><script>', title: 'A "quoted" <title>', rawContent: '{{FACT:a_b}}' }),
    ]);
    expect(html).toContain('{{FACT:a_b}}');
    expect(html).toContain('data-block-id="x&quot;&gt;&lt;script&gt;"');
    expect(html).toContain('data-title="A &quot;quoted&quot; &lt;title&gt;"');
  });
});

describe('editorHtmlToDocumentBlocks — untouched canvas', () => {
  it('sends every block back byte-identical and reports not dirty', () => {
    const html = documentBlocksToEditorHtml(SERVER_BLOCKS);
    const result = editorHtmlToDocumentBlocks(html, SERVER_BLOCKS);
    expect(result.blocks).toEqual(SERVER_BLOCKS);
    expect(result.dirty).toBe(false);
    expect(result.changedBlockIds).toEqual([]);
  });

  it('treats Tiptap-normalised HTML of an untouched block as unchanged', () => {
    // Tiptap wraps list items and table cells in <p> and adds a <colgroup>.
    const tiptapHtml =
      '<div data-type="document-block" data-block-id="B03" data-block-type="TABLE" data-locked="false">' +
      '<table><colgroup><col><col><col></colgroup><tbody>' +
      '<tr><th colspan="1" rowspan="1"><p>Annexure</p></th><th colspan="1" rowspan="1"><p>Description</p></th><th colspan="1" rowspan="1"><p>Pages</p></th></tr>' +
      '<tr><td colspan="1" rowspan="1"><p>P-1</p></td><td colspan="1" rowspan="1"><p>Copy of FIR {{FACT:fir_no}}</p></td><td colspan="1" rowspan="1"><p>1-4</p></td></tr>' +
      '<tr><td colspan="1" rowspan="1"><p>P-2</p></td><td colspan="1" rowspan="1"><p>[FILL: Bail order]</p></td><td colspan="1" rowspan="1"><p>5-9</p></td></tr>' +
      '</tbody></table></div>';
    const result = editorHtmlToDocumentBlocks(tiptapHtml, [ANNEXURES]);
    expect(result.blocks[0]).toBe(ANNEXURES);
    expect(result.dirty).toBe(false);
  });
});

describe('editorHtmlToDocumentBlocks — locked blocks', () => {
  it('always sends the server rawContent of a locked block, even if the canvas differs', () => {
    const html = documentBlocksToEditorHtml(SERVER_BLOCKS).replace(
      'IN THE HIGH COURT',
      'IN THE TAMPERED COURT',
    );
    const result = editorHtmlToDocumentBlocks(html, SERVER_BLOCKS);
    expect(result.blocks[0]).toBe(CAUSE_TITLE);
    expect(result.blocks[0]?.rawContent).toContain('{{FACT:court_state}}');
    expect(result.dirty).toBe(false);
  });

  it('re-inserts a locked block deleted from the canvas at its original position', () => {
    const html = documentBlocksToEditorHtml([CAUSE_TITLE, FACTS, ANNEXURES]); // VERIFICATION gone
    const withoutCause = html.slice(
      html.indexOf('<div data-type="document-block" data-block-id="B02"'),
    );
    const result = editorHtmlToDocumentBlocks(withoutCause, SERVER_BLOCKS);
    expect(result.blocks.map((b) => b.blockId)).toEqual(['B01', 'B02', 'B03', 'B04']);
    expect(result.restoredLockedBlockIds).toEqual(['B01', 'B04']);
    expect(result.blocks[3]).toBe(VERIFICATION);
  });
});

describe('editorHtmlToDocumentBlocks — edited unlocked blocks', () => {
  it('keeps {{FACT:...}}, [FILL: ...], numbering and paragraph breaks when one paragraph is edited', () => {
    const html = documentBlocksToEditorHtml(SERVER_BLOCKS).replace(
      'discloses <em>no</em> offence.',
      'discloses <em>no</em> cognisable offence.',
    );
    const result = editorHtmlToDocumentBlocks(html, SERVER_BLOCKS);
    expect(result.changedBlockIds).toEqual(['B02']);
    const facts = result.blocks[1];
    expect(facts?.rawContent).toBe(
      '## FACTS\n\n1. The petitioner {{FACT:petitioner_name}} was arrested on [FILL: Date of arrest].\n\n2. The FIR No. {{FACT:fir_no}} discloses *no* cognisable offence.',
    );
    // Everything except the text is preserved from the server block.
    expect(facts?.citationsUsed).toEqual(FACTS.citationsUsed);
    expect(facts?.aiBlockKey).toBe('facts');
    expect(facts?.type).toBe('AI_SECTION');
    expect(result.blocks[0]).toBe(CAUSE_TITLE);
    expect(result.blocks[2]).toBe(ANNEXURES);
    expect(result.blocks[3]).toBe(VERIFICATION);
  });

  it('keeps an edited Markdown pipe table valid and escapes a typed pipe', () => {
    const html = documentBlocksToEditorHtml([ANNEXURES]).replace('1-4', '1-4 | rev');
    const result = editorHtmlToDocumentBlocks(html, [ANNEXURES]);
    expect(result.blocks[0]?.rawContent).toBe(
      '| Annexure | Description | Pages |\n| --- | --- | --- |\n| P-1 | Copy of FIR {{FACT:fir_no}} | 1-4 \\| rev |\n| P-2 | [FILL: Bail order] | 5-9 |',
    );
  });

  it('never backslash-escapes underscores, brackets or blanks', () => {
    const raw = 'Signed on ____ day at {{FACT:place_of_signing}} [FILL: Name_of_deponent]';
    const edited = documentBlocksToEditorHtml([block({ blockId: 'B9', rawContent: raw })]).replace(
      'Signed on',
      'Duly signed on',
    );
    const result = editorHtmlToDocumentBlocks(edited, [block({ blockId: 'B9', rawContent: raw })]);
    expect(result.blocks[0]?.rawContent).toBe(`Duly ${raw.replace('Signed', 'signed')}`);
  });

  it('keeps single line breaks inside a block as line breaks', () => {
    const raw = 'To,\nThe Station House Officer,\nP.S. {{FACT:police_station}}';
    const html = documentBlocksToEditorHtml([block({ blockId: 'B5', rawContent: raw })]).replace(
      'To,',
      'To:',
    );
    const result = editorHtmlToDocumentBlocks(html, [block({ blockId: 'B5', rawContent: raw })]);
    expect(result.blocks[0]?.rawContent).toBe(raw.replace('To,', 'To:'));
  });

  it('drops pending tracked insertions and keeps pending tracked deletions', () => {
    const html =
      '<div data-type="document-block" data-block-id="B5" data-block-type="PARAGRAPH" data-locked="false">' +
      '<p>The accused <del data-suggestion-id="s1">is not</del><ins data-suggestion-id="s1" class="legal-suggestion-ins">was never</ins> a flight risk.</p></div>';
    const server = block({ blockId: 'B5', rawContent: 'The accused is not a flight risk.' });
    const result = editorHtmlToDocumentBlocks(html, [server]);
    expect(result.blocks[0]).toBe(server);
    expect(result.dirty).toBe(false);
  });
});

describe('editorHtmlToDocumentBlocks — structure changes', () => {
  it('turns text outside any section into a new PARAGRAPH block with a server-assigned id', () => {
    const html = `${documentBlocksToEditorHtml([FACTS])}<p>Additional submission.</p>`;
    const result = editorHtmlToDocumentBlocks(html, [FACTS]);
    expect(result.createdCount).toBe(1);
    expect(result.blocks[1]).toMatchObject({
      blockId: '',
      type: 'PARAGRAPH',
      locked: false,
      rawContent: 'Additional submission.',
    });
    expect(result.dirty).toBe(true);
  });

  it('treats a pasted duplicate wrapper as a new block instead of a duplicate id', () => {
    const one = documentBlocksToEditorHtml([ANNEXURES]);
    const result = editorHtmlToDocumentBlocks(one + one, [ANNEXURES]);
    expect(result.blocks.map((b) => b.blockId)).toEqual(['B03', '']);
  });

  it('reports removed unlocked blocks', () => {
    const html = documentBlocksToEditorHtml([CAUSE_TITLE, ANNEXURES, VERIFICATION]);
    const result = editorHtmlToDocumentBlocks(html, SERVER_BLOCKS);
    expect(result.removedBlockIds).toEqual(['B02']);
    expect(result.dirty).toBe(true);
  });

  it('keeps an empty pending AI section as an empty, unchanged block', () => {
    const pending = block({
      blockId: 'B7',
      type: 'AI_SECTION',
      status: 'PENDING_AI',
      title: 'Grounds',
    });
    const result = editorHtmlToDocumentBlocks(documentBlocksToEditorHtml([pending]), [pending]);
    expect(result.blocks[0]).toBe(pending);
    expect(canonicalBlockMarkdown('')).toBe('');
  });
});

describe('editorHtmlToBlockMarkdown', () => {
  it('uses * emphasis and ** strong, which the court exporter parses', () => {
    expect(editorHtmlToBlockMarkdown('<p><em>a</em> and <strong>b</strong></p>')).toBe(
      '*a* and **b**',
    );
  });

  it('round-trips multi-paragraph Markdown', () => {
    const raw = 'First para.\n\nSecond para with {{FACT:x}}.\n\n### Heading\n\nThird.';
    expect(canonicalBlockMarkdown(raw)).toBe(raw);
  });
});

it('wrapperBody helper finds the right wrapper', () => {
  expect(wrapperBody(documentBlocksToEditorHtml(SERVER_BLOCKS), 'B04')).toContain('VERIFICATION');
});

describe('round-trip stability', () => {
  it('sends an untouched tight list back verbatim even though Tiptap wraps items in <p>', () => {
    const tight = block({ blockId: 'L1', rawContent: '- Copy of FIR\n- Copy of arrest memo' });
    const tiptapHtml =
      '<div data-type="document-block" data-block-id="L1" data-block-type="PARAGRAPH" data-locked="false">' +
      '<ul><li><p>Copy of FIR</p></li><li><p>Copy of arrest memo</p></li></ul></div>';
    const result = editorHtmlToDocumentBlocks(tiptapHtml, [tight]);
    expect(result.blocks[0]).toBe(tight);
    expect(result.dirty).toBe(false);
  });

  it('is idempotent: a saved edit is not re-saved on the next autosave', () => {
    const edited = documentBlocksToEditorHtml(SERVER_BLOCKS).replace(
      'discloses',
      'clearly discloses',
    );
    const first = editorHtmlToDocumentBlocks(edited, SERVER_BLOCKS);
    expect(first.dirty).toBe(true);
    // The server stores the payload; the unchanged canvas is then compared against it.
    const second = editorHtmlToDocumentBlocks(edited, first.blocks);
    expect(second.dirty).toBe(false);
    expect(second.blocks).toEqual(first.blocks);
  });
});
