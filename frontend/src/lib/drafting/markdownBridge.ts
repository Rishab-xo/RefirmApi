import { marked } from 'marked';
import TurndownService from 'turndown';

const BASE_TURNDOWN_OPTIONS: TurndownService.Options = {
  headingStyle: 'atx',
  bulletListMarker: '-',
  codeBlockStyle: 'fenced',
};

/**
 * Creates a Turndown instance with the shared legal-editor rules (tables, page breaks,
 * TOC, cause title, smart variables). `options` override the base Turndown options.
 */
export function createLegalTurndownService(options: TurndownService.Options = {}): TurndownService {
  const service = new TurndownService({ ...BASE_TURNDOWN_OPTIONS, ...options });
  registerLegalRules(service);
  return service;
}

function registerLegalRules(turndown: TurndownService): void {
  // Preserve table structure cleanly in Markdown exports when possible.
  turndown.addRule('tableCellSpacing', {
    filter: ['th', 'td'],
    replacement(content) {
      return ` ${content.replace(/\n+/g, ' ').trim()} |`;
    },
  });

  turndown.addRule('tableRow', {
    filter: 'tr',
    replacement(content, node) {
      const row = `|${content}\n`;
      const isHeader =
        node.parentNode?.nodeName === 'THEAD' ||
        (node.parentNode?.firstChild === node &&
          Array.from(node.childNodes).some((c) => c.nodeName === 'TH'));
      if (isHeader) {
        const cols = Array.from(node.childNodes).filter(
          (c) => c.nodeName === 'TH' || c.nodeName === 'TD',
        ).length;
        const divider = cols > 0 ? `|${' --- |'.repeat(cols)}\n` : '';
        return row + divider;
      }
      return row;
    },
  });

  turndown.addRule('tableBlock', {
    filter: 'table',
    replacement(content) {
      return `\n\n${content.trim()}\n\n`;
    },
  });

  turndown.addRule('pageBreakBlock', {
    filter: (node) => node.nodeName === 'DIV' && node.getAttribute('data-type') === 'page-break',
    replacement() {
      return '\n\n---\n\n';
    },
  });

  turndown.addRule('tocBlock', {
    filter: (node) =>
      node.nodeName === 'DIV' && node.getAttribute('data-type') === 'table-of-contents-block',
    replacement() {
      return '\n\n[Table of Contents]\n\n';
    },
  });

  turndown.addRule('causeTitleBlock', {
    filter: (node) => node.nodeName === 'DIV' && node.getAttribute('data-type') === 'cause-title',
    replacement(_content, node) {
      const el = node as HTMLElement;
      const lines = [
        el.dataset.courtName,
        el.dataset.jurisdiction,
        el.dataset.caseNumber,
        'IN THE MATTER OF:',
        el.dataset.petitionerName &&
          `${el.dataset.petitionerName} (${el.dataset.petitionerDetails ?? ''}) ... ${el.dataset.petitionerRole ?? 'PETITIONER'}`,
        'VERSUS',
        el.dataset.respondentName &&
          `${el.dataset.respondentName} (${el.dataset.respondentDetails ?? ''}) ... ${el.dataset.respondentRole ?? 'RESPONDENT'}`,
      ].filter(Boolean);
      return `\n\n${lines.join('\n\n')}\n\n`;
    },
  });

  turndown.addRule('smartVariableInline', {
    filter: (node) =>
      node.nodeName === 'SPAN' && node.getAttribute('data-type') === 'smart-variable',
    replacement(content) {
      return content;
    },
  });
}

const turndown = createLegalTurndownService();

/** Counts words from plain text cleanly across English and Devanagari text. */
export function countWords(text: string): number {
  const trimmed = text.trim();
  if (!trimmed) return 0;
  return trimmed.split(/\s+/).length;
}

/** Strips unsafe HTML tags/attributes from converted markup before mounting into Tiptap. */
function stripUnsafeHtml(html: string): string {
  return html
    .replace(/<script[\s\S]*?<\/script>/gi, '')
    .replace(/<iframe[\s\S]*?<\/iframe>/gi, '')
    .replace(/\son\w+\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/gi, '')
    .replace(/javascript:/gi, '');
}

/**
 * Converts backend template Markdown into clean HTML for the Tiptap v3 editor.
 * Preserves headings, lists, tables, emphasis, and [FILL: ...] / [AI DRAFT BLOCK: ...] cues.
 */
export function markdownToEditorHtml(markdown: string, options: { breaks?: boolean } = {}): string {
  const source = markdown.trim();
  if (!source) return '<p></p>';
  const rendered = marked.parse(source, {
    gfm: true,
    breaks: options.breaks ?? false,
    async: false,
  });
  return stripUnsafeHtml(typeof rendered === 'string' ? rendered : '<p></p>');
}

/** Converts Tiptap HTML back to Markdown for copy, .md export, and PDF export. */
export function editorHtmlToMarkdown(html: string): string {
  const trimmed = html.trim();
  if (!trimmed || trimmed === '<p></p>') return '';
  return turndown.turndown(trimmed).trim();
}
