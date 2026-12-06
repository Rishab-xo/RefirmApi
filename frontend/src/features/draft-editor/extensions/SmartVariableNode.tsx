'use client';

import { mergeAttributes, Node } from '@tiptap/core';
import {
  NodeViewWrapper,
  ReactNodeViewRenderer,
  useEditorState,
  type NodeViewProps,
} from '@tiptap/react';

export interface SmartVariableSpec {
  variableKey: string;
  label: string;
  fallback: string;
}

export const LEGAL_SMART_VARIABLES: readonly SmartVariableSpec[] = [
  { variableKey: 'client_name', label: 'Client Name', fallback: '[Client Name]' },
  { variableKey: 'opposite_party', label: 'Opposite Party', fallback: '[Opposite Party]' },
  { variableKey: 'court_name', label: 'Court Name', fallback: '[Court Name]' },
  { variableKey: 'case_number', label: 'Case Number', fallback: '[Case Number]' },
  { variableKey: 'cnr_number', label: 'CNR Number', fallback: '[CNR Number]' },
  { variableKey: 'filing_date', label: 'Filing Date', fallback: '[Filing Date]' },
  { variableKey: 'claim_amount', label: 'Claim Amount', fallback: '[Claim Amount]' },
] as const;

export interface SmartVariableAttrs {
  variableKey: string;
  label: string;
  fallback: string;
}

export interface SmartVariableOptions {
  values: Record<string, string>;
}

export interface SmartVariableStorage {
  values: Record<string, string>;
}

declare module '@tiptap/core' {
  interface Commands<ReturnType> {
    smartVariable: {
      /** Inserts an inline dynamic matter field chip. */
      insertSmartVariable: (attrs: SmartVariableAttrs) => ReturnType;
      /** Updates runtime resolved values for inline smart variables. */
      setSmartVariableValues: (values: Record<string, string>) => ReturnType;
    };
  }
  interface Storage {
    smartVariable: SmartVariableStorage;
  }
}

function SmartVariableNodeView({ node, editor }: NodeViewProps) {
  const attrs = node.attrs as SmartVariableAttrs;
  const resolvedValue = useEditorState({
    editor,
    selector: (ctx) => {
      const values = ctx.editor.storage.smartVariable?.values;
      const val = values?.[attrs.variableKey]?.trim();
      return val || '';
    },
  });

  if (resolvedValue) {
    return (
      <NodeViewWrapper as="span" className="legal-smart-variable is-resolved">
        {resolvedValue}
      </NodeViewWrapper>
    );
  }

  return (
    <NodeViewWrapper as="span" className="legal-smart-variable">
      {`{{${attrs.label || attrs.variableKey}}}`}
    </NodeViewWrapper>
  );
}

/**
 * Inline dynamic legal variable chip (`{{Client Name}}`) backed by structured JSON attrs.
 */
export const SmartVariableNode = Node.create<SmartVariableOptions, SmartVariableStorage>({
  name: 'smartVariable',
  group: 'inline',
  inline: true,
  atom: true,
  selectable: true,

  addOptions() {
    return {
      values: {},
    };
  },

  addStorage() {
    return {
      values: this.options.values,
    };
  },

  addAttributes() {
    return {
      variableKey: { default: 'client_name' },
      label: { default: 'Client Name' },
      fallback: { default: '[Client Name]' },
    };
  },

  parseHTML() {
    return [
      {
        tag: 'span[data-type="smart-variable"]',
        getAttrs: (element) => {
          if (typeof element === 'string') return {};
          const el = element as HTMLElement;
          const variableKey = el.dataset.variableKey ?? 'client_name';
          const label = el.dataset.label ?? variableKey;
          return {
            variableKey,
            label,
            fallback: el.dataset.fallback ?? `[${label}]`,
          };
        },
      },
    ];
  },

  renderHTML({ HTMLAttributes, node }) {
    const attrs = node.attrs as SmartVariableAttrs;
    const val = this.storage.values?.[attrs.variableKey]?.trim();
    return [
      'span',
      mergeAttributes(HTMLAttributes, {
        'data-type': 'smart-variable',
        'data-variable-key': attrs.variableKey,
        'data-label': attrs.label,
        'data-fallback': attrs.fallback,
        class: val ? 'legal-smart-variable is-resolved' : 'legal-smart-variable',
      }),
      val || `{{${attrs.label || attrs.variableKey}}}`,
    ];
  },

  renderText({ node }) {
    const attrs = node.attrs as SmartVariableAttrs;
    const val = this.storage.values?.[attrs.variableKey]?.trim();
    return val || attrs.fallback || `{{${attrs.label || attrs.variableKey}}}`;
  },

  addNodeView() {
    return ReactNodeViewRenderer(SmartVariableNodeView);
  },

  addCommands() {
    return {
      insertSmartVariable:
        (attrs) =>
        ({ chain }) =>
          chain()
            .insertContent([
              { type: this.name, attrs },
              { type: 'text', text: ' ' },
            ])
            .focus()
            .run(),
      setSmartVariableValues:
        (values) =>
        ({ tr, dispatch }) => {
          this.storage.values = values;
          if (dispatch) {
            dispatch(tr.setMeta('smartVariableValues', true));
          }
          return true;
        },
    };
  },
});
