import type { JSONContent } from '@tiptap/core';
import {
  AlignmentType,
  BorderStyle,
  DeletedTextRun,
  Document,
  ExternalHyperlink,
  Footer,
  FootnoteReferenceRun,
  Header,
  HeadingLevel,
  HighlightColor,
  InsertedTextRun,
  LevelFormat,
  Packer,
  PageBreak,
  PageNumber,
  Paragraph,
  ShadingType,
  Table,
  TableCell,
  TableRow,
  TabStopType,
  TextRun,
  UnderlineType,
  WidthType,
  type IParagraphOptions,
  type IRunOptions,
  type ParagraphChild,
} from 'docx';
import { downloadBlob } from '@/lib/download';
import { DEFAULT_CAUSE_TITLE_ATTRS, type CauseTitleAttrs } from '../extensions/CauseTitleNode';
import type { LegalPageSizeKey } from '../extensions';

export { downloadBlob };

export interface ExportDocxOptions {
  json: JSONContent;
  title: string;
  pageSize: LegalPageSizeKey;
  headerLeft?: string;
  headerRight?: string;
  footerLeft?: string;
  footerRight?: string;
  variableValues?: Record<string, string>;
}

const ONE_INCH_TWIPS = 1440;

const PAGE_DIMENSIONS_TWIPS: Record<LegalPageSizeKey, { width: number; height: number }> = {
  A4: { width: 11906, height: 16838 },
  LEGAL: { width: 12240, height: 20160 },
  LETTER: { width: 12240, height: 15840 },
};

const DEFAULT_FONT_FAMILY = 'Times New Roman';
const DEFAULT_FONT_HALF_POINTS = 28; // 14pt legal serif default

const ALIGNMENT_MAP: Record<string, (typeof AlignmentType)[keyof typeof AlignmentType]> = {
  left: AlignmentType.LEFT,
  center: AlignmentType.CENTER,
  right: AlignmentType.RIGHT,
  justify: AlignmentType.BOTH,
};

type DocxBlock = Paragraph | Table;

interface ExtractedFootnotes {
  /** Word sequential ID ("1", "2", ...) -> footnote paragraphs */
  docxFootnotes: Record<string, { children: Paragraph[] }>;
  /** Tiptap footnote data-id -> Word sequential numeric ID */
  idToWordNumber: Map<string, number>;
  /** Footnotes declared in doc without a matching inline reference */
  unreferencedFootnotes: JSONContent[];
}

export function sanitizeDocxFilename(title: string): string {
  const cleaned = title
    .replace(/\.docx$/i, '')
    .replace(/[^a-zA-Z0-9-_ ]+/g, '')
    .trim()
    .replace(/\s+/g, '_')
    .slice(0, 80);
  return `${cleaned || 'Untitled_Document'}.docx`;
}

function normalizeHexColor(value: unknown): string | undefined {
  if (typeof value !== 'string') return undefined;
  const trimmed = value.trim().replace(/^#/, '');
  if (/^[0-9a-fA-F]{6}$/.test(trimmed)) return trimmed.toUpperCase();
  if (/^[0-9a-fA-F]{3}$/.test(trimmed)) {
    return trimmed
      .split('')
      .map((ch) => ch + ch)
      .join('')
      .toUpperCase();
  }
  const rgbMatch = /^rgb\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*\)$/i.exec(value.trim());
  if (rgbMatch) {
    return [rgbMatch[1], rgbMatch[2], rgbMatch[3]]
      .map((n) =>
        Math.min(255, Math.max(0, Number(n)))
          .toString(16)
          .padStart(2, '0'),
      )
      .join('')
      .toUpperCase();
  }
  return undefined;
}

function parseFontSizeHalfPoints(value: unknown): number | undefined {
  if (typeof value !== 'string') return undefined;
  const match = /^(\d+(?:\.\d+)?)\s*(pt|px)?$/i.exec(value.trim());
  if (!match) return undefined;
  const numeric = Number(match[1]);
  if (!Number.isFinite(numeric) || numeric <= 0) return undefined;
  const unit = (match[2] ?? 'pt').toLowerCase();
  const pt = unit === 'px' ? numeric * 0.75 : numeric;
  return Math.max(12, Math.round(pt * 2));
}

function parseFontFamily(value: unknown): string | undefined {
  if (typeof value !== 'string' || !value.trim()) return undefined;
  for (const part of value.split(',')) {
    const cleaned = part.replace(/['"]/g, '').trim();
    if (!cleaned || /^var\(/i.test(cleaned)) continue;
    return cleaned;
  }
  return undefined;
}

function parseLineSpacingTwips(value: unknown): number | undefined {
  if (typeof value !== 'string' && typeof value !== 'number') return undefined;
  const raw = String(value).trim();
  if (!raw) return undefined;
  const mult = Number.parseFloat(raw);
  if (!Number.isFinite(mult) || mult <= 0 || mult > 5) return undefined;
  return Math.round(mult * 240);
}

function extractNodeLineSpacingTwips(node: JSONContent): number | undefined {
  const fromNodeAttr = parseLineSpacingTwips(node.attrs?.lineHeight);
  if (fromNodeAttr) return fromNodeAttr;
  for (const child of node.content ?? []) {
    for (const mark of child.marks ?? []) {
      if (mark.type === 'textStyle') {
        const fromMark = parseLineSpacingTwips(mark.attrs?.lineHeight);
        if (fromMark) return fromMark;
      }
    }
  }
  return undefined;
}

function mapHighlightColor(
  value: unknown,
): (typeof HighlightColor)[keyof typeof HighlightColor] | undefined {
  if (typeof value !== 'string' || !value.trim()) return HighlightColor.YELLOW;
  const v = value.trim().toLowerCase();
  if (v === 'none' || v === 'transparent') return undefined;
  if (v.includes('green') || v === '#bbf7d0' || v === '#dcfce7') return HighlightColor.GREEN;
  if (v.includes('cyan') || v.includes('blue') || v === '#bae6fd' || v === '#bfdbfe') {
    return HighlightColor.CYAN;
  }
  if (v.includes('pink') || v.includes('magenta') || v === '#fbcfe8' || v === '#fecdd3') {
    return HighlightColor.MAGENTA;
  }
  if (v === '#fed7aa' || v.includes('orange') || v.includes('peach')) {
    return HighlightColor.YELLOW;
  }
  if (v.includes('red') || v === '#fecaca') return HighlightColor.RED;
  if (v.includes('gray') || v.includes('grey') || v === '#e5e7eb') {
    return HighlightColor.LIGHT_GRAY;
  }
  return HighlightColor.YELLOW;
}

interface ExtractedMarksMeta {
  runOptions: Partial<IRunOptions>;
  linkHref?: string;
  suggestionType?: 'insertion' | 'deletion';
  suggestionAuthor?: string;
}

function extractMarksRunOptions(marks?: JSONContent['marks']): ExtractedMarksMeta {
  if (!marks || marks.length === 0) return { runOptions: {} };

  let bold = false;
  let italics = false;
  let underline = false;
  let strike = false;
  let highlight: (typeof HighlightColor)[keyof typeof HighlightColor] | undefined;
  let font: string | undefined;
  let size: number | undefined;
  let textColor: string | undefined;
  let suggestionColor: string | undefined;
  let linkHref: string | undefined;
  let suggestionType: 'insertion' | 'deletion' | undefined;
  let suggestionAuthor: string | undefined;

  for (const mark of marks) {
    switch (mark.type) {
      case 'bold':
        bold = true;
        break;
      case 'italic':
        italics = true;
        break;
      case 'underline':
        underline = true;
        break;
      case 'strike':
        strike = true;
        break;
      case 'highlight':
        highlight = mapHighlightColor(mark.attrs?.color);
        break;
      case 'link': {
        const href = typeof mark.attrs?.href === 'string' ? mark.attrs.href.trim() : '';
        if (/^(?:https?:|mailto:)/i.test(href)) {
          linkHref = href;
        }
        underline = true;
        textColor = textColor ?? '963417';
        break;
      }
      case 'suggestionInsertion':
        underline = true;
        suggestionColor = '065F46';
        suggestionType = 'insertion';
        suggestionAuthor =
          typeof mark.attrs?.author === 'string' && mark.attrs.author.trim()
            ? mark.attrs.author.trim()
            : 'Refirm AI';
        break;
      case 'suggestionDeletion':
        strike = true;
        suggestionColor = 'B91C1C';
        suggestionType = 'deletion';
        suggestionAuthor =
          typeof mark.attrs?.author === 'string' && mark.attrs.author.trim()
            ? mark.attrs.author.trim()
            : 'Refirm AI';
        break;
      case 'comment':
        // Inline review comments must never alter exported MS Word formatting.
        break;
      case 'textStyle':
        font = parseFontFamily(mark.attrs?.fontFamily) ?? font;
        size = parseFontSizeHalfPoints(mark.attrs?.fontSize) ?? size;
        textColor = normalizeHexColor(mark.attrs?.color) ?? textColor;
        break;
      default:
        break;
    }
  }

  const finalColor = suggestionColor ?? textColor;
  return {
    runOptions: {
      ...(bold ? { bold: true } : {}),
      ...(italics ? { italics: true } : {}),
      ...(underline ? { underline: { type: UnderlineType.SINGLE } } : {}),
      ...(strike ? { strike: true } : {}),
      ...(highlight ? { highlight } : {}),
      font: font ?? DEFAULT_FONT_FAMILY,
      size: size ?? DEFAULT_FONT_HALF_POINTS,
      ...(finalColor ? { color: finalColor } : {}),
    },
    linkHref,
    suggestionType,
    suggestionAuthor,
  };
}

function extractPlainText(
  node: JSONContent | undefined,
  variableValues?: Record<string, string>,
  skipDeletions = false,
): string {
  if (!node) return '';
  if (skipDeletions && node.marks?.some((m) => m.type === 'suggestionDeletion')) {
    return '';
  }
  if (node.type === 'smartVariable') {
    const key = String(node.attrs?.variableKey ?? '');
    const label = String(node.attrs?.label ?? key);
    const fallback = String(node.attrs?.fallback ?? `[${label || key}]`);
    return variableValues?.[key]?.trim() || fallback;
  }
  if (typeof node.text === 'string') return node.text;
  if (!node.content) return '';
  return node.content.map((c) => extractPlainText(c, variableValues, skipDeletions)).join('');
}

interface HeadingEntry {
  level: number;
  text: string;
}

function collectHeadings(
  node: JSONContent,
  variableValues?: Record<string, string>,
  acc: HeadingEntry[] = [],
): HeadingEntry[] {
  if (node.type === 'heading') {
    const text = extractPlainText(node, variableValues, true).trim();
    if (text) {
      acc.push({
        level: Math.min(3, Math.max(1, Number(node.attrs?.level ?? 1))),
        text,
      });
    }
    return acc;
  }
  for (const child of node.content ?? []) {
    collectHeadings(child, variableValues, acc);
  }
  return acc;
}

function buildHeaderFooterRuns(template: string, fontSize = 20): TextRun[] {
  const parts = template.split(/(\{page\})/gi);
  const runs: TextRun[] = [];
  for (const part of parts) {
    if (!part) continue;
    if (part.toLowerCase() === '{page}') {
      runs.push(
        new TextRun({
          children: [PageNumber.CURRENT],
          font: DEFAULT_FONT_FAMILY,
          size: fontSize,
          color: '6B6861',
        }),
      );
    } else {
      runs.push(
        new TextRun({
          text: part,
          font: DEFAULT_FONT_FAMILY,
          size: fontSize,
          color: '6B6861',
        }),
      );
    }
  }
  return runs;
}

function createHeaderOrFooterParagraph(
  leftText: string | undefined,
  rightText: string | undefined,
  contentWidthTwips: number,
): Paragraph | null {
  const left = leftText?.trim() ?? '';
  const right = rightText?.trim() ?? '';
  if (!left && !right) return null;

  if (left && right) {
    return new Paragraph({
      tabStops: [{ type: TabStopType.RIGHT, position: contentWidthTwips }],
      children: [
        ...buildHeaderFooterRuns(left),
        new TextRun({ text: '\t' }),
        ...buildHeaderFooterRuns(right),
      ],
    });
  }

  return new Paragraph({
    alignment: right ? AlignmentType.RIGHT : AlignmentType.LEFT,
    children: buildHeaderFooterRuns(right || left),
  });
}

interface DocxExportState {
  revisionCounter: number;
  orderedListCounter: number;
  hasRevisions: boolean;
}

function buildStyledRun(
  text: string,
  marks: JSONContent['marks'],
  overrideRunOptions: Partial<IRunOptions> | undefined,
  exportState: DocxExportState,
): ParagraphChild {
  const meta = extractMarksRunOptions(marks);
  const mergedOpts: IRunOptions = {
    font: DEFAULT_FONT_FAMILY,
    size: DEFAULT_FONT_HALF_POINTS,
    ...meta.runOptions,
    ...overrideRunOptions,
    text,
  };

  if (meta.suggestionType === 'insertion') {
    exportState.hasRevisions = true;
    const revId = ++exportState.revisionCounter;
    return new InsertedTextRun({
      id: revId,
      author: meta.suggestionAuthor ?? 'Refirm AI',
      date: new Date().toISOString(),
      ...mergedOpts,
    });
  }

  if (meta.suggestionType === 'deletion') {
    exportState.hasRevisions = true;
    const revId = ++exportState.revisionCounter;
    return new DeletedTextRun({
      id: revId,
      author: meta.suggestionAuthor ?? 'Refirm AI',
      date: new Date().toISOString(),
      ...mergedOpts,
    });
  }

  const run = new TextRun(mergedOpts);
  if (meta.linkHref) {
    return new ExternalHyperlink({
      link: meta.linkHref,
      children: [run],
    });
  }
  return run;
}

function convertInlineNodes(
  nodes: JSONContent[] | undefined,
  options: ExportDocxOptions,
  idToWordNumber: Map<string, number>,
  exportState: DocxExportState,
  overrideRunOptions?: Partial<IRunOptions>,
): ParagraphChild[] {
  if (!nodes || nodes.length === 0) return [];

  const children: ParagraphChild[] = [];
  for (const node of nodes) {
    if (node.type === 'text') {
      children.push(buildStyledRun(node.text ?? '', node.marks, overrideRunOptions, exportState));
    } else if (node.type === 'hardBreak') {
      const meta = extractMarksRunOptions(node.marks);
      children.push(new TextRun({ ...meta.runOptions, break: 1 }));
    } else if (node.type === 'smartVariable') {
      const key = String(node.attrs?.variableKey ?? '');
      const label = String(node.attrs?.label ?? key);
      const fallback = String(node.attrs?.fallback ?? `[${label || key}]`);
      const resolved = options.variableValues?.[key]?.trim();
      children.push(
        buildStyledRun(resolved || fallback, node.marks, overrideRunOptions, exportState),
      );
    } else if (node.type === 'footnoteReference') {
      const dataId = String(node.attrs?.['data-id'] ?? node.attrs?.id ?? '');
      const wordId = dataId ? idToWordNumber.get(dataId) : undefined;
      if (wordId !== undefined) {
        children.push(new FootnoteReferenceRun(wordId));
      } else if (node.attrs?.referenceNumber) {
        children.push(
          buildStyledRun(
            `[${String(node.attrs.referenceNumber)}]`,
            node.marks,
            { superScript: true, ...overrideRunOptions },
            exportState,
          ),
        );
      }
    } else if (node.content) {
      children.push(
        ...convertInlineNodes(
          node.content,
          options,
          idToWordNumber,
          exportState,
          overrideRunOptions,
        ),
      );
    }
  }
  return children;
}

function extractFootnotes(
  json: JSONContent,
  options: ExportDocxOptions,
  exportState: DocxExportState,
): ExtractedFootnotes {
  const footnoteNodesByDataId = new Map<string, JSONContent>();
  const footnotesOrdered: JSONContent[] = [];

  const collectFootnotesList = (node: JSONContent) => {
    if (node.type === 'footnotes') {
      for (const fn of node.content ?? []) {
        if (fn.type === 'footnote') {
          footnotesOrdered.push(fn);
          const dataId = String(fn.attrs?.['data-id'] ?? fn.attrs?.id ?? '');
          if (dataId && !footnoteNodesByDataId.has(dataId)) {
            footnoteNodesByDataId.set(dataId, fn);
          }
        }
      }
      return;
    }
    for (const child of node.content ?? []) {
      collectFootnotesList(child);
    }
  };
  collectFootnotesList(json);

  const idToWordNumber = new Map<string, number>();
  const referencedIds = new Set<string>();
  const walkReferences = (node: JSONContent) => {
    if (node.type === 'footnotes') return;
    if (node.type === 'footnoteReference') {
      const dataId = String(node.attrs?.['data-id'] ?? node.attrs?.id ?? '');
      if (dataId && footnoteNodesByDataId.has(dataId) && !idToWordNumber.has(dataId)) {
        const nextNum = idToWordNumber.size + 1;
        idToWordNumber.set(dataId, nextNum);
        referencedIds.add(dataId);
      }
      return;
    }
    for (const child of node.content ?? []) {
      walkReferences(child);
    }
  };
  walkReferences(json);

  const docxFootnotes: Record<string, { children: Paragraph[] }> = {};
  for (const [dataId, num] of idToWordNumber.entries()) {
    const fnNode = footnoteNodesByDataId.get(dataId);
    const fnParagraphs: Paragraph[] = [];
    for (const child of fnNode?.content ?? []) {
      const runs = convertInlineNodes(child.content, options, idToWordNumber, exportState, {
        size: 20, // 10pt for Word footnotes
      });
      const baseOpts = buildParagraphOptions(child, {});
      fnParagraphs.push(
        new Paragraph({
          ...baseOpts,
          children: runs.length > 0 ? runs : [new TextRun('')],
        }),
      );
    }
    if (fnParagraphs.length === 0) {
      fnParagraphs.push(new Paragraph({ children: [new TextRun('')] }));
    }
    docxFootnotes[String(num)] = { children: fnParagraphs };
  }

  const unreferencedFootnotes = footnotesOrdered.filter((fn) => {
    const dataId = String(fn.attrs?.['data-id'] ?? fn.attrs?.id ?? '');
    return !dataId || !referencedIds.has(dataId);
  });

  return { docxFootnotes, idToWordNumber, unreferencedFootnotes };
}

function buildCauseTitleBlocks(node: JSONContent, contentWidthTwips: number): DocxBlock[] {
  const attrs: CauseTitleAttrs = {
    ...DEFAULT_CAUSE_TITLE_ATTRS,
    ...((node.attrs ?? {}) as Partial<CauseTitleAttrs>),
  };

  const noBorder = { style: BorderStyle.NONE, size: 0, color: 'FFFFFF' } as const;
  const invisibleBorders = {
    top: noBorder,
    bottom: noBorder,
    left: noBorder,
    right: noBorder,
    insideHorizontal: noBorder,
    insideVertical: noBorder,
  };

  const leftColTwips = Math.round(contentWidthTwips * 0.72);
  const rightColTwips = contentWidthTwips - leftColTwips;

  const multilineRuns = (text: string, fontOpts: Partial<IRunOptions>): TextRun[] => {
    const lines = text.split(/\r?\n/);
    const runs: TextRun[] = [];
    lines.forEach((line, idx) => {
      if (idx > 0) runs.push(new TextRun({ ...fontOpts, break: 1 }));
      runs.push(new TextRun({ ...fontOpts, text: line }));
    });
    return runs;
  };

  const partyRowTable = (name: string, details: string, role: string) =>
    new Table({
      width: { size: contentWidthTwips, type: WidthType.DXA },
      borders: invisibleBorders,
      rows: [
        new TableRow({
          cantSplit: true,
          children: [
            new TableCell({
              width: { size: leftColTwips, type: WidthType.DXA },
              children: [
                new Paragraph({
                  spacing: { after: 40 },
                  children: [
                    new TextRun({
                      text: name,
                      bold: true,
                      font: DEFAULT_FONT_FAMILY,
                      size: 26,
                    }),
                  ],
                }),
                new Paragraph({
                  spacing: { after: 80 },
                  children: multilineRuns(details, {
                    font: DEFAULT_FONT_FAMILY,
                    size: 24,
                  }),
                }),
              ],
            }),
            new TableCell({
              width: { size: rightColTwips, type: WidthType.DXA },
              children: [
                new Paragraph({
                  alignment: AlignmentType.RIGHT,
                  children: [
                    new TextRun({
                      text: `… ${role.toUpperCase()}`,
                      bold: true,
                      font: DEFAULT_FONT_FAMILY,
                      size: 24,
                    }),
                  ],
                }),
              ],
            }),
          ],
        }),
      ],
    });

  return [
    new Paragraph({
      alignment: AlignmentType.CENTER,
      keepNext: true,
      spacing: { after: 60 },
      children: [
        new TextRun({
          text: attrs.courtName.toUpperCase(),
          bold: true,
          font: DEFAULT_FONT_FAMILY,
          size: 28,
        }),
      ],
    }),
    new Paragraph({
      alignment: AlignmentType.CENTER,
      keepNext: true,
      spacing: { after: 60 },
      children: [
        new TextRun({
          text: attrs.jurisdiction.toUpperCase(),
          bold: true,
          font: DEFAULT_FONT_FAMILY,
          size: 24,
        }),
      ],
    }),
    new Paragraph({
      alignment: AlignmentType.CENTER,
      keepNext: true,
      spacing: { after: 180 },
      children: [
        new TextRun({
          text: attrs.caseNumber.toUpperCase(),
          bold: true,
          font: DEFAULT_FONT_FAMILY,
          size: 26,
        }),
      ],
    }),
    new Paragraph({
      keepNext: true,
      spacing: { before: 80, after: 120 },
      children: [
        new TextRun({
          text: 'IN THE MATTER OF:',
          bold: true,
          font: DEFAULT_FONT_FAMILY,
          size: 24,
        }),
      ],
    }),
    partyRowTable(attrs.petitionerName, attrs.petitionerDetails, attrs.petitionerRole),
    new Paragraph({
      alignment: AlignmentType.CENTER,
      keepNext: true,
      spacing: { before: 140, after: 140 },
      children: [
        new TextRun({
          text: 'VERSUS',
          bold: true,
          font: DEFAULT_FONT_FAMILY,
          size: 24,
        }),
      ],
    }),
    partyRowTable(attrs.respondentName, attrs.respondentDetails, attrs.respondentRole),
    new Paragraph({ spacing: { after: 160 }, children: [] }),
  ];
}

function buildTableBlock(
  tableNode: JSONContent,
  options: ExportDocxOptions,
  idToWordNumber: Map<string, number>,
  exportState: DocxExportState,
  contentWidthTwips: number,
): Table {
  const rowNodes = (tableNode.content ?? []).filter((r) => r.type === 'tableRow');
  const firstRow = rowNodes[0];
  const colCount =
    firstRow?.content?.reduce(
      (sum, cell) => sum + Math.max(1, Number(cell.attrs?.colspan ?? 1)),
      0,
    ) || 1;
  const defaultColTwips = Math.max(720, Math.floor(contentWidthTwips / colCount));

  const cellBorder = { style: BorderStyle.SINGLE, size: 6, color: 'C9C7C0' } as const;

  const rows = rowNodes.map((rowNode, rowIndex) => {
    const cellNodes = (rowNode.content ?? []).filter(
      (c) => c.type === 'tableCell' || c.type === 'tableHeader',
    );
    const isHeaderRow = rowIndex === 0 && cellNodes.some((cell) => cell.type === 'tableHeader');

    const totalPx = cellNodes.reduce((sum, cell) => {
      const colwidth = Array.isArray(cell.attrs?.colwidth) ? cell.attrs.colwidth : null;
      const cellPx = colwidth
        ? colwidth.reduce(
            (s: number, w: unknown) => s + (typeof w === 'number' && w > 0 ? w : 100),
            0,
          )
        : 0;
      return sum + cellPx;
    }, 0);

    const cells = cellNodes.map((cellNode) => {
      const isHeaderCell = cellNode.type === 'tableHeader';
      const colspan = Math.max(1, Number(cellNode.attrs?.colspan ?? 1));
      const rowspan = Math.max(1, Number(cellNode.attrs?.rowspan ?? 1));

      let cellTwips = defaultColTwips * colspan;
      if (totalPx > 0 && Array.isArray(cellNode.attrs?.colwidth)) {
        const cellPx = cellNode.attrs.colwidth.reduce(
          (s: number, w: unknown) => s + (typeof w === 'number' && w > 0 ? w : 100),
          0,
        );
        if (cellPx > 0) {
          cellTwips = Math.max(480, Math.round((cellPx / totalPx) * contentWidthTwips));
        }
      }

      const cellBlocks = convertNodesToDocxBlocks(
        cellNode.content ?? [],
        options,
        idToWordNumber,
        exportState,
        Math.max(480, cellTwips - 280),
        { insideTableHeader: isHeaderCell, insideTableCell: !isHeaderCell },
      );

      const cellChildren = cellBlocks.length > 0 ? cellBlocks : [new Paragraph({ children: [] })];

      return new TableCell({
        width: { size: cellTwips, type: WidthType.DXA },
        columnSpan: colspan > 1 ? colspan : undefined,
        rowSpan: rowspan > 1 ? rowspan : undefined,
        shading: isHeaderCell
          ? { fill: 'FAF8F5', type: ShadingType.CLEAR, color: 'auto' }
          : undefined,
        margins: { top: 100, bottom: 100, left: 140, right: 140 },
        borders: {
          top: cellBorder,
          bottom: cellBorder,
          left: cellBorder,
          right: cellBorder,
        },
        children: cellChildren,
      });
    });

    return new TableRow({
      tableHeader: isHeaderRow,
      cantSplit: true,
      children: cells,
    });
  });

  return new Table({
    width: { size: contentWidthTwips, type: WidthType.DXA },
    rows,
  });
}

interface ConvertContext {
  listType?: 'bullet' | 'ordered';
  listLevel?: number;
  listIndentOnly?: boolean;
  orderedListInstance?: number;
  insideBlockquote?: boolean;
  insideTableHeader?: boolean;
  insideTableCell?: boolean;
}

function buildParagraphOptions(
  node: JSONContent,
  context: ConvertContext,
): Partial<IParagraphOptions> {
  const align = node.attrs?.textAlign ? ALIGNMENT_MAP[String(node.attrs.textAlign)] : undefined;
  const lineSpacing = extractNodeLineSpacingTwips(node);

  const opts: Record<string, unknown> = {
    spacing: {
      after: context.insideTableHeader || context.insideTableCell ? 40 : 140,
      ...(lineSpacing ? { line: lineSpacing } : { line: 360 }),
    },
  };

  if (align) opts.alignment = align;

  if (context.listType && context.listIndentOnly) {
    const lvl = Math.min(8, context.listLevel ?? 0);
    opts.indent = { left: 720 * (lvl + 1) };
  } else if (context.listType === 'bullet') {
    opts.bullet = { level: Math.min(8, context.listLevel ?? 0) };
  } else if (context.listType === 'ordered') {
    opts.numbering = {
      reference: 'legal-ordered-list',
      level: Math.min(8, context.listLevel ?? 0),
      instance: context.orderedListInstance ?? 1,
    };
  }

  if (context.insideBlockquote) {
    const baseIndent = context.listType ? 720 * ((context.listLevel ?? 0) + 1) + 360 : 480;
    opts.indent = { left: baseIndent };
    opts.border = {
      left: { style: BorderStyle.SINGLE, size: 18, color: '963417', space: 12 },
    };
  }

  return opts as Partial<IParagraphOptions>;
}

function convertNodesToDocxBlocks(
  nodes: JSONContent[],
  options: ExportDocxOptions,
  idToWordNumber: Map<string, number>,
  exportState: DocxExportState,
  contentWidthTwips: number,
  context: ConvertContext = {},
): DocxBlock[] {
  const blocks: DocxBlock[] = [];

  for (const node of nodes) {
    switch (node.type) {
      case 'footnotes':
        // Rendered natively via Word document footnotes collection
        break;

      case 'paragraph': {
        const children = convertInlineNodes(
          node.content,
          options,
          idToWordNumber,
          exportState,
          context.insideTableHeader ? { bold: true } : undefined,
        );
        blocks.push(
          new Paragraph({
            ...buildParagraphOptions(node, context),
            children: children.length > 0 ? children : [new TextRun('')],
          }),
        );
        break;
      }

      case 'heading': {
        const levelNum = Math.min(3, Math.max(1, Number(node.attrs?.level ?? 1)));
        const headingLevel =
          levelNum === 1
            ? HeadingLevel.HEADING_1
            : levelNum === 2
              ? HeadingLevel.HEADING_2
              : HeadingLevel.HEADING_3;
        const defaultSize = levelNum === 1 ? 40 : levelNum === 2 ? 32 : 28;
        const align = node.attrs?.textAlign
          ? ALIGNMENT_MAP[String(node.attrs.textAlign)]
          : undefined;
        const lineSpacing = extractNodeLineSpacingTwips(node);
        const children = convertInlineNodes(node.content, options, idToWordNumber, exportState, {
          bold: true,
          size: defaultSize,
        });
        blocks.push(
          new Paragraph({
            heading: headingLevel,
            keepNext: true,
            spacing: {
              before: levelNum === 1 ? 260 : 200,
              after: 120,
              ...(lineSpacing ? { line: lineSpacing } : {}),
            },
            ...(align ? { alignment: align } : {}),
            children,
          }),
        );
        break;
      }

      case 'codeBlock': {
        const rawCode = extractPlainText(node, options.variableValues);
        const codeLines = rawCode.split(/\r?\n/);
        const codeRuns: TextRun[] = [];
        codeLines.forEach((line, idx) => {
          if (idx > 0) codeRuns.push(new TextRun({ font: 'Courier New', size: 20, break: 1 }));
          codeRuns.push(new TextRun({ text: line, font: 'Courier New', size: 20 }));
        });
        blocks.push(
          new Paragraph({
            spacing: { before: 100, after: 140, line: 280 },
            shading: { fill: 'FAF8F5', type: ShadingType.CLEAR, color: 'auto' },
            border: {
              left: { style: BorderStyle.SINGLE, size: 12, color: 'D4D3CE', space: 10 },
            },
            children: codeRuns.length > 0 ? codeRuns : [new TextRun('')],
          }),
        );
        break;
      }

      case 'bulletList': {
        const nextLevel = context.listType ? (context.listLevel ?? 0) + 1 : 0;
        for (const listItem of node.content ?? []) {
          if (listItem.type === 'listItem' && listItem.content) {
            listItem.content.forEach((child, idx) => {
              blocks.push(
                ...convertNodesToDocxBlocks(
                  [child],
                  options,
                  idToWordNumber,
                  exportState,
                  contentWidthTwips,
                  {
                    ...context,
                    listType: 'bullet',
                    listLevel: nextLevel,
                    listIndentOnly: idx > 0,
                  },
                ),
              );
            });
          }
        }
        break;
      }

      case 'orderedList': {
        const nextLevel = context.listType ? (context.listLevel ?? 0) + 1 : 0;
        const listInstance = context.orderedListInstance ?? ++exportState.orderedListCounter;
        for (const listItem of node.content ?? []) {
          if (listItem.type === 'listItem' && listItem.content) {
            listItem.content.forEach((child, idx) => {
              blocks.push(
                ...convertNodesToDocxBlocks(
                  [child],
                  options,
                  idToWordNumber,
                  exportState,
                  contentWidthTwips,
                  {
                    ...context,
                    listType: 'ordered',
                    listLevel: nextLevel,
                    orderedListInstance: listInstance,
                    listIndentOnly: idx > 0,
                  },
                ),
              );
            });
          }
        }
        break;
      }

      case 'blockquote': {
        if (node.content) {
          blocks.push(
            ...convertNodesToDocxBlocks(
              node.content,
              options,
              idToWordNumber,
              exportState,
              contentWidthTwips,
              {
                ...context,
                insideBlockquote: true,
              },
            ),
          );
        }
        break;
      }

      case 'horizontalRule': {
        blocks.push(
          new Paragraph({
            spacing: { before: 160, after: 160 },
            border: {
              bottom: { style: BorderStyle.SINGLE, size: 6, color: 'D4D3CE', space: 1 },
            },
            children: [],
          }),
        );
        break;
      }

      case 'pageBreak': {
        blocks.push(new Paragraph({ children: [new PageBreak()] }));
        break;
      }

      case 'table': {
        blocks.push(buildTableBlock(node, options, idToWordNumber, exportState, contentWidthTwips));
        break;
      }

      case 'causeTitle': {
        blocks.push(...buildCauseTitleBlocks(node, contentWidthTwips));
        break;
      }

      case 'tableOfContentsBlock': {
        const headings = collectHeadings(options.json, options.variableValues);
        blocks.push(
          new Paragraph({
            spacing: { before: 180, after: 100 },
            border: {
              bottom: { style: BorderStyle.SINGLE, size: 6, color: 'D4D3CE', space: 4 },
            },
            children: [
              new TextRun({
                text: 'TABLE OF CONTENTS',
                bold: true,
                font: DEFAULT_FONT_FAMILY,
                size: 26,
              }),
            ],
          }),
        );
        if (headings.length === 0) {
          blocks.push(
            new Paragraph({
              spacing: { after: 160 },
              children: [
                new TextRun({
                  text: '(No section headings in document)',
                  italics: true,
                  color: '6B6861',
                  font: DEFAULT_FONT_FAMILY,
                  size: 24,
                }),
              ],
            }),
          );
        } else {
          for (const entry of headings) {
            blocks.push(
              new Paragraph({
                indent: { left: Math.max(0, entry.level - 1) * 360 },
                spacing: { after: 60 },
                children: [
                  new TextRun({
                    text: entry.text,
                    bold: entry.level === 1,
                    font: DEFAULT_FONT_FAMILY,
                    size: 24,
                  }),
                ],
              }),
            );
          }
        }
        break;
      }

      default: {
        if (node.content) {
          blocks.push(
            ...convertNodesToDocxBlocks(
              node.content,
              options,
              idToWordNumber,
              exportState,
              contentWidthTwips,
              context,
            ),
          );
        }
        break;
      }
    }
  }

  return blocks;
}

/**
 * Walks Tiptap JSON and builds a court-ready MS Word (.docx) Blob using the MIT `docx` library.
 * Preserves Indian Cause Titles, tables with repeating headers, native footnotes, lists,
 * SmartVariables, page breaks, page dimensions, and {page} headers/footers.
 */
export async function exportTiptapToDocx(options: ExportDocxOptions): Promise<Blob> {
  const pageDims = PAGE_DIMENSIONS_TWIPS[options.pageSize] ?? PAGE_DIMENSIONS_TWIPS.A4;
  const contentWidthTwips = pageDims.width - ONE_INCH_TWIPS * 2;
  const exportState: DocxExportState = {
    revisionCounter: 0,
    orderedListCounter: 0,
    hasRevisions: false,
  };

  const { docxFootnotes, idToWordNumber, unreferencedFootnotes } = extractFootnotes(
    options.json,
    options,
    exportState,
  );

  const bodyBlocks = convertNodesToDocxBlocks(
    options.json.content ?? [],
    options,
    idToWordNumber,
    exportState,
    contentWidthTwips,
  );

  // Append any orphan footnotes safely as formatted endnotes rather than dropping text
  if (unreferencedFootnotes.length > 0) {
    bodyBlocks.push(
      new Paragraph({
        spacing: { before: 240, after: 80 },
        border: { top: { style: BorderStyle.SINGLE, size: 6, color: '111110', space: 6 } },
        children: [new TextRun({ text: 'Notes', bold: true, font: DEFAULT_FONT_FAMILY, size: 22 })],
      }),
    );
    unreferencedFootnotes.forEach((fn, idx) => {
      const text = extractPlainText(fn, options.variableValues).trim();
      if (!text) return;
      bodyBlocks.push(
        new Paragraph({
          spacing: { after: 60 },
          children: [
            new TextRun({
              text: `${idx + 1}. ${text}`,
              font: DEFAULT_FONT_FAMILY,
              size: 20,
            }),
          ],
        }),
      );
    });
  }

  if (bodyBlocks.length === 0) {
    bodyBlocks.push(new Paragraph({ children: [new TextRun('')] }));
  }

  const headerParagraph = createHeaderOrFooterParagraph(
    options.headerLeft,
    options.headerRight,
    contentWidthTwips,
  );
  const footerParagraph = createHeaderOrFooterParagraph(
    options.footerLeft,
    options.footerRight,
    contentWidthTwips,
  );

  const doc = new Document({
    title: options.title || 'Untitled Document',
    creator: 'Refirm Legal Draft Editor',
    ...(exportState.hasRevisions ? { features: { trackRevisions: true } } : {}),
    ...(Object.keys(docxFootnotes).length > 0 ? { footnotes: docxFootnotes } : {}),
    numbering: {
      config: [
        {
          reference: 'legal-ordered-list',
          levels: Array.from({ length: 9 }, (_, level) => ({
            level,
            format:
              level % 3 === 0
                ? LevelFormat.DECIMAL
                : level % 3 === 1
                  ? LevelFormat.LOWER_LETTER
                  : LevelFormat.LOWER_ROMAN,
            text: `%${level + 1}.`,
            alignment: AlignmentType.START,
            style: {
              paragraph: {
                indent: { left: 720 * (level + 1), hanging: 360 },
              },
            },
          })),
        },
      ],
    },
    styles: {
      default: {
        document: {
          run: {
            font: DEFAULT_FONT_FAMILY,
            size: DEFAULT_FONT_HALF_POINTS,
            color: '111110',
          },
        },
      },
    },
    sections: [
      {
        properties: {
          page: {
            size: {
              width: pageDims.width,
              height: pageDims.height,
            },
            margin: {
              top: ONE_INCH_TWIPS,
              right: ONE_INCH_TWIPS,
              bottom: ONE_INCH_TWIPS,
              left: ONE_INCH_TWIPS,
            },
          },
        },
        ...(headerParagraph
          ? { headers: { default: new Header({ children: [headerParagraph] }) } }
          : {}),
        ...(footerParagraph
          ? { footers: { default: new Footer({ children: [footerParagraph] }) } }
          : {}),
        children: bodyBlocks,
      },
    ],
  });

  return Packer.toBlob(doc);
}
