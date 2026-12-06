'use client';

import { mergeAttributes, Node } from '@tiptap/core';
import { NodeViewWrapper, ReactNodeViewRenderer, type NodeViewProps } from '@tiptap/react';
import { Trash2 } from 'lucide-react';
import { cn } from '@/lib/cn';

export interface CauseTitleAttrs {
  courtName: string;
  jurisdiction: string;
  caseNumber: string;
  petitionerName: string;
  petitionerDetails: string;
  petitionerRole: string;
  respondentName: string;
  respondentDetails: string;
  respondentRole: string;
}

export const DEFAULT_CAUSE_TITLE_ATTRS: CauseTitleAttrs = {
  courtName: 'IN THE HIGH COURT OF KARNATAKA AT BENGALURU',
  jurisdiction: '(ORIGINAL CIVIL / WRIT JURISDICTION)',
  caseNumber: 'WRIT PETITION NO. ______ OF 2026',
  petitionerName: '[Petitioner Name]',
  petitionerDetails: 'S/o / D/o ______, Aged about __ years, Residing at ______',
  petitionerRole: 'PETITIONER',
  respondentName: '[Respondent Name]',
  respondentDetails: 'Designation / Address ______',
  respondentRole: 'RESPONDENT',
};

declare module '@tiptap/core' {
  interface Commands<ReturnType> {
    causeTitle: {
      /** Inserts an Indian court Cause Title header (at top if none exists yet). */
      insertCauseTitle: (attrs?: Partial<CauseTitleAttrs>) => ReturnType;
      /** Updates the existing Cause Title node's attributes (or inserts a pre-filled one at top). */
      syncCauseTitle: (attrs: Partial<CauseTitleAttrs>) => ReturnType;
    };
  }
}

function CauseTitleNodeView({ node, updateAttributes, deleteNode, selected }: NodeViewProps) {
  const attrs = { ...DEFAULT_CAUSE_TITLE_ATTRS, ...(node.attrs as Partial<CauseTitleAttrs>) };

  const bindField = (key: keyof CauseTitleAttrs) => ({
    value: attrs[key],
    onKeyDown: (event: React.KeyboardEvent<HTMLInputElement | HTMLTextAreaElement>) => {
      event.stopPropagation();
    },
    onChange: (event: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement>) => {
      updateAttributes({ [key]: event.target.value });
    },
  });

  return (
    <NodeViewWrapper
      data-type="cause-title"
      contentEditable={false}
      className={cn(
        'legal-cause-title group relative my-4 rounded-lg border border-transparent px-3 py-4 transition-colors hover:border-[#E7E7E4]',
        selected && 'border-[#963417]/50 bg-[#FAF8F5]/60',
      )}
    >
      <button
        type="button"
        onClick={deleteNode}
        aria-label="Delete cause title"
        title="Delete cause title"
        className="legal-cause-title-delete absolute top-2 right-2 inline-flex h-7 w-7 items-center justify-center rounded-md text-[#3A3A3A]/50 opacity-0 transition-opacity group-hover:opacity-100 hover:bg-red-50 hover:text-red-600 focus:opacity-100"
      >
        <Trash2 size={14} aria-hidden="true" />
      </button>

      <div className="flex flex-col gap-1.5 font-serif text-[13.5pt] leading-snug text-[#111110]">
        <input
          type="text"
          aria-label="Court name"
          {...bindField('courtName')}
          className="w-full bg-transparent text-center font-bold tracking-wide uppercase outline-none focus:bg-[#FAF8F5]"
        />
        <input
          type="text"
          aria-label="Jurisdiction"
          {...bindField('jurisdiction')}
          className="w-full bg-transparent text-center text-[12pt] font-semibold uppercase outline-none focus:bg-[#FAF8F5]"
        />
        <input
          type="text"
          aria-label="Case number"
          {...bindField('caseNumber')}
          className="mt-1 w-full bg-transparent text-center font-bold uppercase outline-none focus:bg-[#FAF8F5]"
        />

        <p className="mt-3 text-left text-[12pt] font-semibold tracking-wide uppercase">
          IN THE MATTER OF:
        </p>

        {/* Petitioner block */}
        <div className="mt-1 grid grid-cols-[1fr_auto] items-end gap-3">
          <div className="flex flex-col gap-0.5">
            <input
              type="text"
              aria-label="Petitioner name"
              {...bindField('petitionerName')}
              className="w-full bg-transparent font-semibold outline-none focus:bg-[#FAF8F5]"
            />
            <input
              type="text"
              aria-label="Petitioner details"
              {...bindField('petitionerDetails')}
              className="w-full bg-transparent text-[12pt] text-[#2F2F2C] outline-none focus:bg-[#FAF8F5]"
            />
          </div>
          <div className="flex items-center gap-1 whitespace-nowrap">
            <span className="text-[12pt]">…</span>
            <input
              type="text"
              aria-label="Petitioner role"
              {...bindField('petitionerRole')}
              className="w-[120px] bg-transparent text-right text-[12pt] font-bold uppercase outline-none focus:bg-[#FAF8F5]"
            />
          </div>
        </div>

        <p className="my-2 text-center text-[12pt] font-bold tracking-widest uppercase">VERSUS</p>

        {/* Respondent block */}
        <div className="grid grid-cols-[1fr_auto] items-end gap-3">
          <div className="flex flex-col gap-0.5">
            <input
              type="text"
              aria-label="Respondent name"
              {...bindField('respondentName')}
              className="w-full bg-transparent font-semibold outline-none focus:bg-[#FAF8F5]"
            />
            <input
              type="text"
              aria-label="Respondent details"
              {...bindField('respondentDetails')}
              className="w-full bg-transparent text-[12pt] text-[#2F2F2C] outline-none focus:bg-[#FAF8F5]"
            />
          </div>
          <div className="flex items-center gap-1 whitespace-nowrap">
            <span className="text-[12pt]">…</span>
            <input
              type="text"
              aria-label="Respondent role"
              {...bindField('respondentRole')}
              className="w-[120px] bg-transparent text-right text-[12pt] font-bold uppercase outline-none focus:bg-[#FAF8F5]"
            />
          </div>
        </div>
      </div>
    </NodeViewWrapper>
  );
}

/**
 * Custom Indian Court Cause Title block node with structured Tiptap JSON persistence & semantic HTML output.
 */
export const CauseTitleNode = Node.create({
  name: 'causeTitle',
  group: 'block',
  atom: true,
  isolating: true,
  selectable: true,

  addAttributes() {
    return {
      courtName: { default: DEFAULT_CAUSE_TITLE_ATTRS.courtName },
      jurisdiction: { default: DEFAULT_CAUSE_TITLE_ATTRS.jurisdiction },
      caseNumber: { default: DEFAULT_CAUSE_TITLE_ATTRS.caseNumber },
      petitionerName: { default: DEFAULT_CAUSE_TITLE_ATTRS.petitionerName },
      petitionerDetails: { default: DEFAULT_CAUSE_TITLE_ATTRS.petitionerDetails },
      petitionerRole: { default: DEFAULT_CAUSE_TITLE_ATTRS.petitionerRole },
      respondentName: { default: DEFAULT_CAUSE_TITLE_ATTRS.respondentName },
      respondentDetails: { default: DEFAULT_CAUSE_TITLE_ATTRS.respondentDetails },
      respondentRole: { default: DEFAULT_CAUSE_TITLE_ATTRS.respondentRole },
    };
  },

  parseHTML() {
    return [
      {
        tag: 'div[data-type="cause-title"]',
        getAttrs: (element) => {
          if (typeof element === 'string') return {};
          const el = element as HTMLElement;
          return {
            courtName:
              'courtName' in el.dataset
                ? (el.dataset.courtName ?? '')
                : DEFAULT_CAUSE_TITLE_ATTRS.courtName,
            jurisdiction:
              'jurisdiction' in el.dataset
                ? (el.dataset.jurisdiction ?? '')
                : DEFAULT_CAUSE_TITLE_ATTRS.jurisdiction,
            caseNumber:
              'caseNumber' in el.dataset
                ? (el.dataset.caseNumber ?? '')
                : DEFAULT_CAUSE_TITLE_ATTRS.caseNumber,
            petitionerName:
              'petitionerName' in el.dataset
                ? (el.dataset.petitionerName ?? '')
                : DEFAULT_CAUSE_TITLE_ATTRS.petitionerName,
            petitionerDetails:
              'petitionerDetails' in el.dataset
                ? (el.dataset.petitionerDetails ?? '')
                : DEFAULT_CAUSE_TITLE_ATTRS.petitionerDetails,
            petitionerRole:
              'petitionerRole' in el.dataset
                ? (el.dataset.petitionerRole ?? '')
                : DEFAULT_CAUSE_TITLE_ATTRS.petitionerRole,
            respondentName:
              'respondentName' in el.dataset
                ? (el.dataset.respondentName ?? '')
                : DEFAULT_CAUSE_TITLE_ATTRS.respondentName,
            respondentDetails:
              'respondentDetails' in el.dataset
                ? (el.dataset.respondentDetails ?? '')
                : DEFAULT_CAUSE_TITLE_ATTRS.respondentDetails,
            respondentRole:
              'respondentRole' in el.dataset
                ? (el.dataset.respondentRole ?? '')
                : DEFAULT_CAUSE_TITLE_ATTRS.respondentRole,
          };
        },
      },
    ];
  },

  renderHTML({ HTMLAttributes, node }) {
    const attrs = { ...DEFAULT_CAUSE_TITLE_ATTRS, ...(node.attrs as Partial<CauseTitleAttrs>) };
    return [
      'div',
      mergeAttributes(HTMLAttributes, {
        'data-type': 'cause-title',
        'data-court-name': attrs.courtName,
        'data-jurisdiction': attrs.jurisdiction,
        'data-case-number': attrs.caseNumber,
        'data-petitioner-name': attrs.petitionerName,
        'data-petitioner-details': attrs.petitionerDetails,
        'data-petitioner-role': attrs.petitionerRole,
        'data-respondent-name': attrs.respondentName,
        'data-respondent-details': attrs.respondentDetails,
        'data-respondent-role': attrs.respondentRole,
        class: 'legal-cause-title',
      }),
      ['p', { style: 'text-align:center;font-weight:bold;' }, attrs.courtName],
      ['p', { style: 'text-align:center;font-weight:bold;' }, attrs.jurisdiction],
      ['p', { style: 'text-align:center;font-weight:bold;' }, attrs.caseNumber],
      ['p', {}, 'IN THE MATTER OF:'],
      ['p', {}, `${attrs.petitionerName} (${attrs.petitionerDetails}) … ${attrs.petitionerRole}`],
      ['p', { style: 'text-align:center;font-weight:bold;' }, 'VERSUS'],
      ['p', {}, `${attrs.respondentName} (${attrs.respondentDetails}) … ${attrs.respondentRole}`],
    ];
  },

  renderText({ node }) {
    const attrs = { ...DEFAULT_CAUSE_TITLE_ATTRS, ...(node.attrs as Partial<CauseTitleAttrs>) };
    return [
      attrs.courtName,
      attrs.jurisdiction,
      attrs.caseNumber,
      'IN THE MATTER OF:',
      `${attrs.petitionerName}${attrs.petitionerDetails ? ` (${attrs.petitionerDetails})` : ''} … ${attrs.petitionerRole}`,
      'VERSUS',
      `${attrs.respondentName}${attrs.respondentDetails ? ` (${attrs.respondentDetails})` : ''} … ${attrs.respondentRole}`,
    ]
      .filter((line) => line.trim().length > 0)
      .join('\n');
  },

  addNodeView() {
    return ReactNodeViewRenderer(CauseTitleNodeView);
  },

  addCommands() {
    return {
      insertCauseTitle:
        (attrs) =>
        ({ state, chain }) => {
          let hasCauseTitle = false;
          state.doc.descendants((child) => {
            if (child.type.name === this.name) {
              hasCauseTitle = true;
              return false;
            }
            return true;
          });

          const payload = {
            type: this.name,
            attrs: { ...DEFAULT_CAUSE_TITLE_ATTRS, ...attrs },
          };

          if (!hasCauseTitle) {
            return chain()
              .insertContentAt(0, [payload, { type: 'paragraph' }])
              .focus()
              .run();
          }

          return chain()
            .insertContent([payload, { type: 'paragraph' }])
            .focus()
            .run();
        },
      syncCauseTitle:
        (attrs) =>
        ({ state, tr, dispatch, commands }) => {
          let foundPos: number | null = null;
          let existingAttrs: Partial<CauseTitleAttrs> = {};
          state.doc.descendants((child, pos) => {
            if (child.type.name === this.name) {
              foundPos = pos;
              existingAttrs = child.attrs as Partial<CauseTitleAttrs>;
              return false;
            }
            return true;
          });

          if (foundPos !== null) {
            const nextAttrs: CauseTitleAttrs = {
              ...DEFAULT_CAUSE_TITLE_ATTRS,
              ...existingAttrs,
              ...Object.fromEntries(
                Object.entries(attrs).filter(([, v]) => typeof v === 'string' && v.trim() !== ''),
              ),
            };
            tr.setNodeMarkup(foundPos, undefined, nextAttrs);
            dispatch?.(tr);
            return true;
          }

          return commands.insertCauseTitle(attrs);
        },
    };
  },
});
