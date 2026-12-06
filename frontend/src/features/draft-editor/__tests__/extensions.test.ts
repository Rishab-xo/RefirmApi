import { getSchema } from '@tiptap/core';
import type { TableOfContentData } from '@tiptap/extension-table-of-contents';
import { describe, expect, it } from 'vitest';
import { createLegalEditorExtensions } from '../extensions';
import { clauseToTiptapNodes, LEGAL_CLAUSES } from '../lib/clauseLibrary';
import { filterSlashCommands, parseTableDimensions } from '../lib/slashCommands';

describe('createLegalEditorExtensions (Phase 1-3)', () => {
  it('registers PaginationPlus, Footnotes, TOC, CauseTitle, SmartVariable, and SlashCommand into a valid schema', () => {
    const tocUpdates: TableOfContentData[] = [];
    const extensions = createLegalEditorExtensions({
      placeholder: 'Custom placeholder...',
      pageConfig: { pageSize: 'LEGAL', footerLeft: 'Court Draft' },
      smartVariableValues: { client_name: 'Rohan Sharma' },
      onTocUpdate: (items) => tocUpdates.push(items),
    });

    const names = extensions.map((ext) => ext.name);

    expect(names).toContain('doc');
    expect(names).toContain('starterKit');
    expect(names).toContain('textStyleKit');
    expect(names).toContain('textAlign');
    expect(names).toContain('highlight');
    expect(names).toContain('tableKit');
    expect(names).toContain('placeholder');
    expect(names).toContain('characterCount');
    expect(names).toContain('footnotes');
    expect(names).toContain('footnote');
    expect(names).toContain('footnoteReference');
    expect(names).toContain('tableOfContents');
    expect(names).toContain('tableOfContentsBlock');
    expect(names).toContain('causeTitle');
    expect(names).toContain('smartVariable');
    expect(names).toContain('slashCommand');
    expect(names).toContain('PaginationPlus');
    expect(names).toContain('pageBreak');
    expect(names).toContain('office-paste');

    expect(new Set(names).size).toBe(names.length);

    const schema = getSchema(extensions);
    const docNode = schema.nodes.doc;
    const causeTitleNode = schema.nodes.causeTitle;
    const smartVariableNode = schema.nodes.smartVariable;
    const paragraphNode = schema.nodes.paragraph;

    expect(docNode).toBeDefined();
    expect(causeTitleNode).toBeDefined();
    expect(smartVariableNode).toBeDefined();
    expect(paragraphNode).toBeDefined();
    if (!docNode || !causeTitleNode || !smartVariableNode || !paragraphNode) {
      throw new Error('Expected Phase 3 custom nodes to exist in schema');
    }

    // Round-trip structured attributes for CauseTitleNode and SmartVariableNode via JSON.
    const doc = docNode.create(null, [
      causeTitleNode.create({
        courtName: 'IN THE SUPREME COURT OF INDIA',
        petitionerName: 'Anil Mehta',
      }),
      paragraphNode.create(null, [
        schema.text('Filed by '),
        smartVariableNode.create({
          variableKey: 'client_name',
          label: 'Client Name',
          fallback: '[Client Name]',
        }),
      ]),
    ]);

    const json = doc.toJSON();
    const restored = schema.nodeFromJSON(json);
    expect(restored.child(0).attrs.courtName).toBe('IN THE SUPREME COURT OF INDIA');
    expect(restored.child(0).attrs.petitionerName).toBe('Anil Mehta');
    expect(restored.child(1).child(1).attrs.variableKey).toBe('client_name');
  });

  it('filters slash commands cleanly and parses /table RxC dimensions', () => {
    expect(filterSlashCommands('')).toHaveLength(14);

    const strengthenMatches = filterSlashCommands('stren');
    expect(strengthenMatches.map((item) => item.id)).toEqual(['strengthen']);

    expect(parseTableDimensions('table 3x4')).toEqual({ rows: 3, cols: 4 });
    expect(parseTableDimensions('table 5×2')).toEqual({ rows: 5, cols: 2 });

    const tableShortcut = filterSlashCommands('table 3x4');
    expect(tableShortcut).toHaveLength(1);
    expect(tableShortcut[0]?.id).toBe('table');
    expect(tableShortcut[0]?.tableDimensions).toEqual({ rows: 3, cols: 4 });
  });

  it('validates all 8 Indian legal clauses and converts them to ProseMirror nodes', () => {
    expect(LEGAL_CLAUSES).toHaveLength(8);
    const schema = getSchema(createLegalEditorExtensions());

    for (const clause of LEGAL_CLAUSES) {
      const jsonNodes = clauseToTiptapNodes(clause);
      expect(jsonNodes.length).toBeGreaterThanOrEqual(2);
      for (const rawNode of jsonNodes) {
        const pmNode = schema.nodeFromJSON(rawNode);
        expect(pmNode.textContent.length).toBeGreaterThan(0);
      }
    }
  });
});
