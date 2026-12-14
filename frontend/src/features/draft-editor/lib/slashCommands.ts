export type SlashCommandSection = 'AI Commands' | 'Legal & Document Blocks';

export type SlashCommandId =
  | 'strengthen'
  | 'make-plain'
  | 'add-detail'
  | 'add-precedent'
  | 'draft'
  | 'summarize'
  | 'review'
  | 'table'
  | 'cause-title'
  | 'footnote'
  | 'table-of-contents'
  | 'insert-clause'
  | 'smart-variable'
  | 'page-break'
  | 'cite';

export interface SlashCommandDefinition {
  id: SlashCommandId;
  section: SlashCommandSection;
  label: string;
  description: string;
  keywords: readonly string[];
  tableDimensions?: { rows: number; cols: number };
  /** `/cite <text>`: the judgment search text typed after the trigger. */
  citeQuery?: string;
}

export const AI_SLASH_COMMANDS: readonly SlashCommandDefinition[] = [
  {
    id: 'strengthen',
    section: 'AI Commands',
    label: 'Strengthen',
    description: 'Sharpen the legal language',
    keywords: ['strengthen', 'sharpen', 'stronger', 'ai'],
  },
  {
    id: 'make-plain',
    section: 'AI Commands',
    label: 'Make plain',
    description: 'Plainer, readable English',
    keywords: ['plain', 'simplify', 'readable', 'ai'],
  },
  {
    id: 'add-detail',
    section: 'AI Commands',
    label: 'Add detail',
    description: 'Flesh out with detail & grounds',
    keywords: ['detail', 'grounds', 'expand', 'ai'],
  },
  {
    id: 'add-precedent',
    section: 'AI Commands',
    label: 'Add precedent',
    description: 'Cite relevant case law',
    keywords: ['precedent', 'citation', 'case', 'judgment', 'ai'],
  },
  {
    id: 'draft',
    section: 'AI Commands',
    label: 'Draft',
    description: 'Draft a clause or section',
    keywords: ['draft', 'write', 'section', 'ai'],
  },
  {
    id: 'summarize',
    section: 'AI Commands',
    label: 'Summarize',
    description: 'Summarize document',
    keywords: ['summarize', 'summary', 'brief', 'ai'],
  },
  {
    id: 'review',
    section: 'AI Commands',
    label: 'Review',
    description: 'Review for issues',
    keywords: ['review', 'audit', 'risks', 'check', 'ai'],
  },
] as const;

export const LEGAL_BLOCK_SLASH_COMMANDS: readonly SlashCommandDefinition[] = [
  {
    id: 'table',
    section: 'Legal & Document Blocks',
    label: 'Table',
    description: 'Insert a table (e.g. /table 3×4)',
    keywords: ['table', 'grid', 'rows', 'columns'],
  },
  {
    id: 'cause-title',
    section: 'Legal & Document Blocks',
    label: 'Cause title',
    description: 'Insert court header block at top',
    keywords: ['cause', 'title', 'court', 'heading', 'petition'],
  },
  {
    id: 'footnote',
    section: 'Legal & Document Blocks',
    label: 'Footnote',
    description: 'Insert a footnote',
    keywords: ['footnote', 'citation', 'note'],
  },
  {
    id: 'table-of-contents',
    section: 'Legal & Document Blocks',
    label: 'Table of contents',
    description: 'Insert a live TOC from headings',
    keywords: ['toc', 'table of contents', 'index', 'outline'],
  },
  {
    id: 'insert-clause',
    section: 'Legal & Document Blocks',
    label: 'Insert clause',
    description: 'Insert from the clause library',
    keywords: ['clause', 'boilerplate', 'library', 'arbitration', 'indemnity'],
  },
  {
    id: 'smart-variable',
    section: 'Legal & Document Blocks',
    label: 'Smart variable',
    description: 'Insert a dynamic matter field',
    keywords: ['variable', 'field', 'matter', 'token', 'client'],
  },
  {
    id: 'page-break',
    section: 'Legal & Document Blocks',
    label: 'Page break',
    description: 'Insert a manual page break',
    keywords: ['page', 'break', 'new page'],
  },
] as const;

/**
 * `/cite`: inline judgment lookup. Offered only on server drafts, inside an unlocked
 * AI_SECTION / PARAGRAPH block (see `filterSlashCommands` `citeEnabled`).
 */
export const CITE_SLASH_COMMAND: SlashCommandDefinition = {
  id: 'cite',
  section: 'Legal & Document Blocks',
  label: 'Cite judgment',
  description: 'Search a judgment to cite or weave here',
  keywords: ['cite', 'judgment', 'precedent', 'case law', 'authority'],
};

/** `cite` or `cite <search text>` typed after `/`. */
const CITE_QUERY_RE = /^cite(?:\s+([\s\S]*))?$/i;

/** Max `/…` query length; `/cite <case name>` may be longer than a command name. */
export const MAX_SLASH_QUERY_LENGTH = 28;
export const MAX_CITE_QUERY_LENGTH = 120;

/** Returns the search text of a `/cite …` query, or null when the query is not a cite trigger. */
export function parseCiteQuery(query: string): string | null {
  const match = CITE_QUERY_RE.exec(query.trimStart());
  return match ? (match[1] ?? '').trim() : null;
}

const TABLE_DIM_RE = /^table(?:\s+(\d{1,2})\s*[x×]\s*(\d{1,2}))?$/i;

/** Parses `/table 3x4` or `/table 3×4` into clamped table dimensions. */
export function parseTableDimensions(query: string): { rows: number; cols: number } | null {
  const trimmed = query.trim();
  const match = TABLE_DIM_RE.exec(trimmed);
  if (!match || !match[1] || !match[2]) return null;
  const rows = Math.min(12, Math.max(1, Number(match[1])));
  const cols = Math.min(8, Math.max(1, Number(match[2])));
  return { rows, cols };
}

export interface FilterSlashCommandsOptions {
  /** Offer `/cite` (server draft, cursor in an unlocked AI_SECTION / PARAGRAPH block). */
  citeEnabled?: boolean;
  /** Commands the host cannot serve (e.g. `summarize` / `review` on server drafts). */
  hiddenCommandIds?: readonly SlashCommandId[];
}

/** AI commands whose results render only in the client-side AI Assistant drawer. */
export const DRAWER_ONLY_SLASH_COMMAND_IDS: readonly SlashCommandId[] = ['summarize', 'review'];

/**
 * Filters AI and legal-block slash commands, including `/table RxC` dimension shortcuts and,
 * when enabled, `/cite <judgment>` (which then is the only match, carrying its search text).
 */
export function filterSlashCommands(
  query: string,
  options: FilterSlashCommandsOptions = {},
): SlashCommandDefinition[] {
  const normalized = query.trim().toLowerCase();
  const dims = parseTableDimensions(normalized);
  const hidden = new Set(options.hiddenCommandIds ?? []);
  const all = (
    options.citeEnabled
      ? [...AI_SLASH_COMMANDS, ...LEGAL_BLOCK_SLASH_COMMANDS, CITE_SLASH_COMMAND]
      : [...AI_SLASH_COMMANDS, ...LEGAL_BLOCK_SLASH_COMMANDS]
  ).filter((item) => !hidden.has(item.id));

  if (!normalized) return all;

  const citeQuery = options.citeEnabled ? parseCiteQuery(query) : null;
  if (citeQuery !== null) return [{ ...CITE_SLASH_COMMAND, citeQuery }];

  if (dims) {
    return all
      .filter((item) => item.id === 'table')
      .map((item) => ({
        ...item,
        description: `Insert a ${dims.rows}×${dims.cols} table`,
        tableDimensions: dims,
      }));
  }

  return all.filter(
    (item) =>
      item.label.toLowerCase().includes(normalized) ||
      item.description.toLowerCase().includes(normalized) ||
      item.keywords.some((kw) => kw.includes(normalized)),
  );
}
