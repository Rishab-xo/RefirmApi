'use client';

import { computePosition, flip, offset, shift, type VirtualElement } from '@floating-ui/dom';
import { Extension, type Editor, type Range } from '@tiptap/core';
import { isChangeOrigin } from '@tiptap/extension-collaboration';
import { PluginKey, type Transaction } from '@tiptap/pm/state';
import { ReactRenderer } from '@tiptap/react';
import Suggestion from '@tiptap/suggestion';
import { isWeavableBlockKind } from '@/lib/drafting/precedentWeave';
import { SlashCommandMenu, type SlashCommandMenuHandle } from '../components/SlashCommandMenu';
import {
  filterSlashCommands,
  MAX_CITE_QUERY_LENGTH,
  MAX_SLASH_QUERY_LENGTH,
  parseCiteQuery,
  type SlashCommandDefinition,
  type SlashCommandId,
} from '../lib/slashCommands';
import { findDocumentBlockAt, type DocumentBlockAtPosition } from './DocumentBlockNode';

export interface SlashAiCommandPayload {
  commandId: SlashCommandId;
  label: string;
  selectedText: string;
  paragraphText: string;
}

/** `/cite` was chosen: the trigger text is already removed from the block. */
export interface SlashCiteLookupPayload {
  /** Where the trigger was (the cursor), valid until the document changes. */
  insertPos: number;
  /** Search text typed after `/cite`. */
  query: string;
  blockId: string;
  blockType: string;
  blockTitle: string | null;
}

export interface CreateSlashCommandOptions {
  onAiCommand?: (payload: SlashAiCommandPayload) => void;
  /** Whether the host handles `/cite` (server drafts only). */
  isCiteLookupEnabled?: () => boolean;
  onCiteLookup?: (payload: SlashCiteLookupPayload) => void;
  /** Slash commands the host cannot serve; they are left out of the menu. */
  getHiddenCommandIds?: () => readonly SlashCommandId[];
  onOpenClauseLibrary?: (insertPos: number) => void;
  onOpenSmartVariablePicker?: (insertPos: number) => void;
}

declare module '@tiptap/core' {
  interface Commands<ReturnType> {
    slashCommand: {
      /** Updates `/` slash-command React callbacks dynamically without recreating the editor. */
      setSlashCommandCallbacks: (callbacks: CreateSlashCommandOptions) => ReturnType;
    };
  }
  interface Storage {
    slashCommand: CreateSlashCommandOptions;
  }
}

/** The part of the suggestion plugin's state the open rule needs. */
export interface SlashSuggestionSnapshot {
  active: boolean;
  range: Range;
}

const SLASH_PLUGIN_KEY = new PluginKey<SlashSuggestionSnapshot>('legalSlashCommand');

/**
 * True when `transaction` typed the `/` at `triggerFrom`: some insertion in it ends right after
 * that `/`. A `/` already in the text (such as "Sir / Madam") that the cursor is clicked or
 * moved next to is not typed, and neither is one inside pasted text that goes on past it.
 */
export function isSlashTriggerJustTyped(transaction: Transaction, triggerFrom: number): boolean {
  if (!transaction.docChanged) return false;
  const { mapping } = transaction;
  return mapping.maps.some((stepMap, index) => {
    const later = mapping.slice(index + 1);
    let typed = false;
    stepMap.forEach((_oldStart, _oldEnd, newStart, newEnd) => {
      if (newEnd <= newStart) return;
      const insertedFrom = later.map(newStart, 1);
      const insertedTo = later.map(newEnd, -1);
      if (insertedFrom <= triggerFrom && insertedTo === triggerFrom + 1) typed = true;
    });
    return typed;
  });
}

/**
 * Whether the slash menu may show for the `/` match starting at `triggerFrom`.
 * It opens only when the user has just typed that `/` (the match rules already require it to
 * start a line or follow a space), and then stays open while they type the query. Clicking or
 * moving the cursor next to an existing `/`, and collaborators' edits, never open it.
 */
export function shouldOpenSlashMenu(args: {
  transaction: Transaction;
  triggerFrom: number;
  previous: SlashSuggestionSnapshot | undefined;
  remoteChange: boolean;
}): boolean {
  const { transaction, triggerFrom, previous, remoteChange } = args;
  if (previous?.active) {
    if (remoteChange) return true;
    if (transaction.mapping.map(previous.range.from) === triggerFrom) return true;
  }
  return !remoteChange && isSlashTriggerJustTyped(transaction, triggerFrom);
}

function updateFloatingPosition(
  element: HTMLElement,
  clientRect: (() => DOMRect | null) | null | undefined,
) {
  const rect = clientRect?.();
  if (!rect) return;

  const virtualReference: VirtualElement = {
    getBoundingClientRect: () => rect,
  };

  void computePosition(virtualReference, element, {
    placement: 'bottom-start',
    strategy: 'fixed',
    middleware: [offset(8), flip({ padding: 12 }), shift({ padding: 12 })],
  }).then(({ x, y }) => {
    element.style.left = `${x}px`;
    element.style.top = `${y}px`;
  });
}

/**
 * The server block `/cite` may act on at `pos`: an unlocked AI_SECTION / PARAGRAPH wrapper.
 * Locked, formal (cause title, affidavit…) and non-server content never qualify.
 */
export function citeTargetBlockAt(
  state: Editor['state'],
  pos: number,
): DocumentBlockAtPosition | null {
  const block = findDocumentBlockAt(state, pos);
  if (!block?.blockId) return null;
  return isWeavableBlockKind(block.blockType, block.locked) ? block : null;
}

function isCiteAvailable(editor: Editor, callbacks: CreateSlashCommandOptions): boolean {
  if (!callbacks.onCiteLookup || !callbacks.isCiteLookupEnabled?.()) return false;
  return citeTargetBlockAt(editor.state, editor.state.selection.from) !== null;
}

/**
 * Runs `/cite`: removes the whole `/cite …` trigger from the block first, then hands the search
 * text and target block to the host. Returns false (and changes nothing) when the cursor is not
 * in a block `/cite` may act on.
 */
export function executeCiteCommand(
  editor: Editor,
  range: Range,
  citeQuery: string,
  callbacks: CreateSlashCommandOptions,
): boolean {
  const target = citeTargetBlockAt(editor.state, range.from);
  if (!target || !callbacks.onCiteLookup) return false;
  editor.chain().focus().deleteRange(range).run();
  callbacks.onCiteLookup({
    insertPos: editor.state.selection.from,
    query: citeQuery,
    blockId: target.blockId,
    blockType: target.blockType,
    blockTitle: target.title,
  });
  return true;
}

function executeSlashCommand(
  editor: Editor,
  range: Range,
  item: SlashCommandDefinition,
  callbacks: CreateSlashCommandOptions,
) {
  const { state } = editor;
  const { from, to, $from } = state.selection;
  const selectedText = from !== to ? state.doc.textBetween(from, to, ' ').trim() : '';
  const blockStart = $from.depth >= 1 ? $from.start($from.depth) : 0;
  const blockEnd = $from.depth >= 1 ? $from.end($from.depth) : state.doc.content.size;
  const beforeRange = state.doc.textBetween(blockStart, Math.max(blockStart, range.from), ' ');
  const afterRange = state.doc.textBetween(Math.min(blockEnd, range.to), blockEnd, ' ');
  const paragraphText = `${beforeRange}${afterRange}`.trim();

  if (item.section === 'AI Commands') {
    editor.chain().focus().deleteRange(range).run();
    callbacks.onAiCommand?.({
      commandId: item.id,
      label: item.label,
      selectedText,
      paragraphText,
    });
    return;
  }

  switch (item.id) {
    case 'cite':
      executeCiteCommand(editor, range, item.citeQuery ?? '', callbacks);
      break;
    case 'table': {
      const rows = item.tableDimensions?.rows ?? 3;
      const cols = item.tableDimensions?.cols ?? 3;
      editor
        .chain()
        .focus()
        .deleteRange(range)
        .insertTable({ rows, cols, withHeaderRow: true })
        .run();
      break;
    }
    case 'cause-title':
      editor.chain().focus().deleteRange(range).insertCauseTitle().run();
      break;
    case 'footnote':
      editor.chain().focus().deleteRange(range).addFootnote().run();
      break;
    case 'table-of-contents':
      editor.chain().focus().deleteRange(range).insertTableOfContents().run();
      break;
    case 'page-break':
      editor.chain().focus().deleteRange(range).setPageBreak().run();
      break;
    case 'insert-clause':
      editor.chain().focus().deleteRange(range).run();
      callbacks.onOpenClauseLibrary?.(editor.state.selection.from);
      break;
    case 'smart-variable':
      editor.chain().focus().deleteRange(range).run();
      callbacks.onOpenSmartVariablePicker?.(editor.state.selection.from);
      break;
  }
}

/**
 * Tiptap v3 `/` Slash Command extension using `@tiptap/suggestion` + `@floating-ui/dom`.
 */
export function createSlashCommandExtension(initialCallbacks: CreateSlashCommandOptions = {}) {
  return Extension.create<Record<string, never>, CreateSlashCommandOptions>({
    name: 'slashCommand',

    addStorage() {
      return { ...initialCallbacks };
    },

    addCommands() {
      return {
        setSlashCommandCallbacks:
          (callbacks) =>
          ({ dispatch }) => {
            if (dispatch) {
              Object.assign(this.storage, callbacks);
            }
            return true;
          },
      };
    },

    addProseMirrorPlugins() {
      const storage = this.storage;

      return [
        Suggestion<SlashCommandDefinition>({
          editor: this.editor,
          pluginKey: SLASH_PLUGIN_KEY,
          char: '/',
          startOfLine: false,
          allowSpaces: true,
          shouldShow: ({ editor, range, transaction }) =>
            !editor.view.composing &&
            shouldOpenSlashMenu({
              transaction,
              triggerFrom: range.from,
              // Read during this transaction's apply, so this is the state before it.
              previous: SLASH_PLUGIN_KEY.getState(editor.state),
              remoteChange: isChangeOrigin(transaction),
            }),
          items: ({ query, editor }) => {
            const maxLength =
              parseCiteQuery(query) !== null ? MAX_CITE_QUERY_LENGTH : MAX_SLASH_QUERY_LENGTH;
            if (editor.view.composing || query.includes('\n') || query.length > maxLength) {
              return [];
            }
            return filterSlashCommands(query, {
              citeEnabled: isCiteAvailable(editor, storage),
              hiddenCommandIds: storage.getHiddenCommandIds?.(),
            });
          },
          command: ({ editor, range, props }) => {
            executeSlashCommand(editor, range, props, storage);
          },
          render: () => {
            let component: ReactRenderer<SlashCommandMenuHandle> | null = null;
            let container: HTMLDivElement | null = null;

            return {
              onStart: (props) => {
                container = document.createElement('div');
                container.style.position = 'fixed';
                container.style.zIndex = '1500';
                container.style.top = '0px';
                container.style.left = '0px';
                document.body.appendChild(container);

                component = new ReactRenderer(SlashCommandMenu, {
                  props: {
                    items: props.items,
                    command: props.command,
                  },
                  editor: props.editor,
                });

                container.appendChild(component.element);
                updateFloatingPosition(container, props.clientRect);
              },

              onUpdate: (props) => {
                component?.updateProps({
                  items: props.items,
                  command: props.command,
                });
                if (container) {
                  updateFloatingPosition(container, props.clientRect);
                }
              },

              onKeyDown: (props) => {
                if (props.event.key === 'Escape') {
                  return true;
                }
                return component?.ref?.onKeyDown(props) ?? false;
              },

              onExit: () => {
                container?.remove();
                container = null;
                component?.destroy();
                component = null;
              },
            };
          },
        }),
      ];
    },
  });
}
