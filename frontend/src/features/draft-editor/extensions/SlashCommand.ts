'use client';

import { computePosition, flip, offset, shift, type VirtualElement } from '@floating-ui/dom';
import { Extension, type Editor, type Range } from '@tiptap/core';
import { PluginKey } from '@tiptap/pm/state';
import { ReactRenderer } from '@tiptap/react';
import Suggestion from '@tiptap/suggestion';
import { SlashCommandMenu, type SlashCommandMenuHandle } from '../components/SlashCommandMenu';
import {
  filterSlashCommands,
  type SlashCommandDefinition,
  type SlashCommandId,
} from '../lib/slashCommands';

export interface SlashAiCommandPayload {
  commandId: SlashCommandId;
  label: string;
  selectedText: string;
  paragraphText: string;
}

export interface CreateSlashCommandOptions {
  onAiCommand?: (payload: SlashAiCommandPayload) => void;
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

const SLASH_PLUGIN_KEY = new PluginKey('legalSlashCommand');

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
          shouldShow: ({ editor }) => !editor.view.composing,
          items: ({ query }) => {
            if (this.editor.view.composing || query.includes('\n') || query.length > 28) return [];
            return filterSlashCommands(query);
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
