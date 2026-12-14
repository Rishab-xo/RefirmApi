import OfficePaste from '@intevation/tiptap-extension-office-paste';
import { Node, type AnyExtension } from '@tiptap/core';
import Collaboration from '@tiptap/extension-collaboration';
import CollaborationCaret from '@tiptap/extension-collaboration-caret';
import Highlight from '@tiptap/extension-highlight';
import { TableKit } from '@tiptap/extension-table';
import {
  getHierarchicalIndexes,
  TableOfContents,
  type TableOfContentData,
} from '@tiptap/extension-table-of-contents';
import TextAlign from '@tiptap/extension-text-align';
import { TextStyleKit } from '@tiptap/extension-text-style';
import { CharacterCount, Placeholder } from '@tiptap/extensions';
import StarterKit from '@tiptap/starter-kit';
import { Footnote, FootnoteReference, Footnotes } from 'tiptap-footnotes';
import { PAGE_SIZES, PaginationPlus, type PageSize } from 'tiptap-pagination-plus';
import type * as Y from 'yjs';
import { CauseTitleNode } from './CauseTitleNode';
import { CommentMark, findCommentThreadRange, findCommentThreadRangeInDoc } from './CommentMark';
import {
  ALLOW_LOCKED_BLOCK_EDIT_META,
  DocumentBlockNode,
  findDocumentBlockAt,
  type DocumentBlockAtPosition,
} from './DocumentBlockNode';
import { PageBreak } from './PageBreak';
import {
  createSlashCommandExtension,
  type CreateSlashCommandOptions,
  type SlashAiCommandPayload,
  type SlashCiteLookupPayload,
} from './SlashCommand';
import { LEGAL_SMART_VARIABLES, SmartVariableNode } from './SmartVariableNode';
import { TocNode } from './TocNode';
import {
  SuggestionDeletion,
  SuggestionInsertion,
  TrackChanges,
  getPendingSuggestions,
  type PendingSuggestionItem,
} from './TrackChanges';

export const DEFAULT_LEGAL_PLACEHOLDER = 'Start drafting or press "/" for commands...';

export type LegalPageSizeKey = 'A4' | 'LEGAL' | 'LETTER';

export interface LegalPageConfig {
  pageSize: LegalPageSizeKey;
  paginated: boolean;
  headerLeft: string;
  headerRight: string;
  footerLeft: string;
  footerRight: string;
}

export const DEFAULT_PAGE_CONFIG: LegalPageConfig = {
  pageSize: 'A4',
  paginated: true,
  headerLeft: '',
  headerRight: '',
  footerLeft: 'Draft',
  footerRight: 'Page {page}',
};

export const LEGAL_PAGE_SIZE_OPTIONS: Record<LegalPageSizeKey, { label: string; size: PageSize }> =
  {
    A4: { label: 'A4 (210 × 297 mm)', size: PAGE_SIZES.A4 },
    LEGAL: { label: 'Legal (Indian Court)', size: PAGE_SIZES.LEGAL },
    LETTER: { label: 'Letter (8.5 × 11 in)', size: PAGE_SIZES.LETTER },
  };

/** Document topNode extended to allow trailing `footnotes` list required by `tiptap-footnotes`. */
const LegalDocument = Node.create({
  name: 'doc',
  topNode: true,
  // Server drafts are a sequence of `documentBlock` wrappers; local drafts use plain blocks.
  content: '(documentBlock | block)+ footnotes?',
});

export interface CreateLegalEditorExtensionsOptions {
  placeholder?: string;
  pageConfig?: Partial<LegalPageConfig>;
  smartVariableValues?: Record<string, string>;
  slashCommand?: CreateSlashCommandOptions;
  onTocUpdate?: (items: TableOfContentData) => void;
  collaboration?: {
    ydoc: Y.Doc;
    provider: unknown;
    user: { name: string; color: string };
  } | null;
}

/**
 * Assembles the Tiptap v3 open-source (MIT) legal drafting extension suite:
 * - StarterKit (built-in Underline + Link, doc replaced by LegalDocument for footnotes)
 * - TextStyleKit, TableKit, TextAlign, Highlight, Placeholder, CharacterCount
 * - PaginationPlus (live A4/Legal/Letter sheets + headers/footers)
 * - Footnotes, Footnote, FootnoteReference
 * - TableOfContents + inline TocNode
 * - CauseTitleNode, SmartVariableNode, SlashCommand (`/`)
 * - PageBreak & OfficePaste
 */
export function createLegalEditorExtensions(
  optionsOrPlaceholder?: string | CreateLegalEditorExtensionsOptions,
): AnyExtension[] {
  const options: CreateLegalEditorExtensionsOptions =
    typeof optionsOrPlaceholder === 'string'
      ? { placeholder: optionsOrPlaceholder }
      : (optionsOrPlaceholder ?? {});

  const placeholder = options.placeholder ?? DEFAULT_LEGAL_PLACEHOLDER;
  const pageConfig: LegalPageConfig = { ...DEFAULT_PAGE_CONFIG, ...options.pageConfig };
  const initialSize = LEGAL_PAGE_SIZE_OPTIONS[pageConfig.pageSize].size;

  const collaboration = options.collaboration ?? null;

  const baseExtensions: AnyExtension[] = [
    LegalDocument,
    StarterKit.configure({
      document: false,
      trailingNode: false,
      heading: { levels: [1, 2, 3] },
      ...(collaboration ? { undoRedo: false } : {}),
    }),
    TextStyleKit.configure({
      lineHeight: {
        types: ['heading', 'paragraph', 'textStyle'],
      },
    }),
    TextAlign.configure({
      types: ['heading', 'paragraph'],
    }),
    Highlight.configure({
      multicolor: true,
    }),
    TableKit.configure({
      table: {
        resizable: true,
        cellMinWidth: 80,
      },
    }),
    Placeholder.configure({
      placeholder,
    }),
    CharacterCount,
    Footnotes,
    Footnote,
    FootnoteReference,
    TableOfContents.configure({
      getIndex: getHierarchicalIndexes,
      scrollParent: () =>
        (typeof document !== 'undefined'
          ? document.querySelector<HTMLElement>('.legal-editor-canvas-wrap')
          : null) ?? window,
      onUpdate: options.onTocUpdate
        ? (data) => {
            options.onTocUpdate?.(data);
          }
        : undefined,
    }),
    TocNode,
    CauseTitleNode,
    DocumentBlockNode,
    SmartVariableNode.configure({
      values: options.smartVariableValues ?? {},
    }),
    createSlashCommandExtension(options.slashCommand),
    SuggestionInsertion,
    SuggestionDeletion,
    TrackChanges,
    CommentMark,
    PaginationPlus.configure({
      ...initialSize,
      enabled: pageConfig.paginated,
      pageGap: 28,
      pageGapBorderSize: 1,
      pageGapBorderColor: '#e7e7e4',
      pageBreakBackground: '#f4efe8',
      headerLeft: pageConfig.headerLeft,
      headerRight: pageConfig.headerRight,
      footerLeft: pageConfig.footerLeft,
      footerRight: pageConfig.footerRight,
    }),
    PageBreak,
    OfficePaste,
  ];

  if (collaboration) {
    baseExtensions.push(
      Collaboration.configure({
        document: collaboration.ydoc,
      }),
      CollaborationCaret.configure({
        provider: collaboration.provider,
        user: collaboration.user,
      }),
    );
  }

  return baseExtensions;
}

export {
  ALLOW_LOCKED_BLOCK_EDIT_META,
  CauseTitleNode,
  DocumentBlockNode,
  findDocumentBlockAt,
  type DocumentBlockAtPosition,
  CommentMark,
  LEGAL_SMART_VARIABLES,
  OfficePaste,
  PAGE_SIZES,
  PageBreak,
  SmartVariableNode,
  SuggestionDeletion,
  SuggestionInsertion,
  TocNode,
  TrackChanges,
  createSlashCommandExtension,
  findCommentThreadRange,
  findCommentThreadRangeInDoc,
  getPendingSuggestions,
  type PendingSuggestionItem,
  type SlashAiCommandPayload,
  type SlashCiteLookupPayload,
};
