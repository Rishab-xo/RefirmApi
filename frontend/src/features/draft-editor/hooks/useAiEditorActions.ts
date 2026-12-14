'use client';

import type { Editor } from '@tiptap/core';
import type { Transaction } from '@tiptap/pm/state';
import { useEditorState } from '@tiptap/react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { findDocumentBlockAt } from '../extensions/DocumentBlockNode';
import { getPendingSuggestions, type PendingSuggestionItem } from '../extensions/TrackChanges';
import {
  inferModeForCommand,
  type DraftAiCommandId,
  type DraftTone,
  type RepresentingRole,
} from '../lib/legalDraftPrompts';

import type { CaseBundleItem } from '../types/persistence';

export interface AiAnalysisCard {
  id: string;
  command: DraftAiCommandId;
  title: string;
  content: string;
  isStreaming: boolean;
  error?: string;
}

export interface RunAiCommandOptions {
  command: DraftAiCommandId;
  label?: string;
  customInstruction?: string;
  interactionKind?: 'qa';
  explicitRange?: { from: number; to: number };
}

/** A server-side block command request resolved from the editor selection. */
export interface ServerBlockCommandRequest {
  command: DraftAiCommandId;
  label: string;
  blockId: string;
  blockTitle: string | null;
  /** Plain text of the selection inside the block ('' when only the cursor is placed). */
  selectedText: string;
  customInstruction?: string;
  signal: AbortSignal;
}

/**
 * Routes supported rewrite commands of a server draft to the backend instead of the local
 * streaming route. Commands it does not support (and Q&A) keep using the local route.
 */
export interface ServerBlockCommandRunner {
  supports: (command: DraftAiCommandId) => boolean;
  run: (request: ServerBlockCommandRequest) => Promise<void>;
}

export interface UseAiEditorActionsOptions {
  draftId?: string;
  editor: Editor | null;
  serverBlockCommands?: ServerBlockCommandRunner | null;
  matterVariables?: Record<string, string>;
  caseBundle?: CaseBundleItem[];
  onOpenAiDrawer?: () => void;
  onNotify?: (message: string) => void;
}

const COMMAND_LABELS: Record<DraftAiCommandId, string> = {
  strengthen: 'Strengthen',
  'make-plain': 'Make plain',
  'add-detail': 'Add detail',
  'add-precedent': 'Add precedent',
  draft: 'Draft',
  summarize: 'Summarize',
  review: 'Review',
  custom: 'Custom AI Edit',
};

function stripCodeFences(raw: string): string {
  const trimmed = raw.trim();
  const fenced = /^```(?:markdown|md|text)?\s*\n([\s\S]*?)\n```$/i.exec(trimmed);
  return fenced?.[1]?.trim() ?? trimmed;
}

function markdownToCleanPlainText(raw: string): string {
  return stripCodeFences(raw)
    .replace(/^#{1,6}\s+/gm, '')
    .replace(/\*\*(.*?)\*\*/g, '$1')
    .replace(/__(.*?)__/g, '$1')
    .replace(/`([^`]+)`/g, '$1')
    .replace(/^\s*[-*]\s+/gm, '• ')
    .trim();
}

function getParagraphTargetAtSelection(editor: Editor): {
  from: number;
  to: number;
  text: string;
} {
  const { $from } = editor.state.selection;
  for (let d = $from.depth; d >= 1; d -= 1) {
    const node = $from.node(d);
    if (node.isTextblock) {
      const from = $from.start(d);
      const to = $from.end(d);
      return {
        from,
        to,
        text: editor.state.doc.textBetween(from, to, '\n'),
      };
    }
  }
  return { from: $from.pos, to: $from.pos, text: '' };
}

/**
 * Coordinates SSE AI streaming, Representing Role / Tone state, live transaction mapping,
 * and TrackChanges redline application.
 */
export function useAiEditorActions({
  draftId = 'default-draft',
  editor,
  serverBlockCommands = null,
  matterVariables,
  caseBundle,
  onOpenAiDrawer,
  onNotify,
}: UseAiEditorActionsOptions) {
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [representingRole, setRepresentingRole] = useState<RepresentingRole>('neutral');
  const [tone, setTone] = useState<DraftTone>('formal-court');

  const [isStreaming, setIsStreaming] = useState(false);
  const [activeCommand, setActiveCommand] = useState<DraftAiCommandId | null>(null);
  const [streamedText, setStreamedText] = useState('');
  const [targetRange, setTargetRange] = useState<{ from: number; to: number } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [analysisCards, setAnalysisCards] = useState<AiAnalysisCard[]>([]);

  const abortRef = useRef<AbortController | null>(null);
  const activeDraftIdRef = useRef(draftId);
  const liveRangeRef = useRef<{ from: number; to: number } | null>(null);
  const notifyRef = useRef(onNotify);
  const openDrawerRef = useRef(onOpenAiDrawer);
  const serverCommandsRef = useRef(serverBlockCommands);

  useEffect(() => {
    notifyRef.current = onNotify;
    openDrawerRef.current = onOpenAiDrawer;
    serverCommandsRef.current = serverBlockCommands;
  }, [onNotify, onOpenAiDrawer, serverBlockCommands]);

  // Reset AI cards & cancel any in-flight stream when switching drafts.
  useEffect(() => {
    activeDraftIdRef.current = draftId;
    abortRef.current?.abort();
    abortRef.current = null;
    liveRangeRef.current = null;
    queueMicrotask(() => {
      if (activeDraftIdRef.current !== draftId) return;
      setAnalysisCards([]);
      setIsStreaming(false);
      setActiveCommand(null);
      setStreamedText('');
      setTargetRange(null);
      setError(null);
    });
  }, [draftId]);

  useEffect(() => {
    return () => {
      abortRef.current?.abort();
    };
  }, []);

  // Map live target range across any document transactions while an AI stream is running.
  useEffect(() => {
    if (!editor || editor.isDestroyed) return;
    const handleTx = ({ transaction }: { transaction: Transaction }) => {
      if (!transaction.docChanged || !liveRangeRef.current) return;
      const mappedFrom = transaction.mapping.map(liveRangeRef.current.from, 1);
      const mappedTo = transaction.mapping.map(liveRangeRef.current.to, -1);
      liveRangeRef.current = {
        from: mappedFrom,
        to: Math.max(mappedFrom, mappedTo),
      };
    };
    editor.on('transaction', handleTx);
    return () => {
      editor.off('transaction', handleTx);
    };
  }, [editor]);

  const trackedState = useEditorState({
    editor,
    selector: (ctx) => {
      const instance = ctx.editor;
      if (!instance) {
        return {
          suggestingMode: false,
          activeSuggestionId: null as string | null,
          suggestions: [] as PendingSuggestionItem[],
          signature: '',
        };
      }
      const suggestions = getPendingSuggestions(instance);
      const suggestingMode = Boolean(instance.storage.trackChanges?.suggestingMode);
      const activeSuggestionId =
        (instance.storage.trackChanges?.activeSuggestionId as string | null | undefined) ?? null;
      const signature = `${suggestingMode}|${activeSuggestionId ?? ''}|${suggestions
        .map((s) => `${s.id}:${s.from}-${s.to}:${s.preview}`)
        .join(';')}`;
      return { suggestingMode, activeSuggestionId, suggestions, signature };
    },
    equalityFn: (a, b) => a?.signature === b?.signature,
  }) ?? {
    suggestingMode: false,
    activeSuggestionId: null as string | null,
    suggestions: [] as PendingSuggestionItem[],
    signature: '',
  };

  // Click directly on <ins> / <del> in canvas to select that suggestion in ReviewSuggestionBar.
  useEffect(() => {
    if (!editor || editor.isDestroyed) return;
    const dom = editor.view.dom;
    const handleClick = (event: MouseEvent) => {
      const target = event.target;
      if (!(target instanceof HTMLElement)) return;
      const markEl = target.closest<HTMLElement>('[data-suggestion-id]');
      const id = markEl?.dataset.suggestionId?.trim();
      if (id) {
        editor.commands.setActiveSuggestionId(id);
      }
    };
    dom.addEventListener('click', handleClick);
    return () => {
      dom.removeEventListener('click', handleClick);
    };
  }, [editor]);

  const stopStreaming = useCallback(() => {
    abortRef.current?.abort();
    abortRef.current = null;
    liveRangeRef.current = null;
    setIsStreaming(false);
    setActiveCommand(null);
    setStreamedText('');
    setTargetRange(null);
  }, []);

  const focusSuggestion = useCallback(
    (suggestionId: string) => {
      if (!editor || editor.isDestroyed) return;
      const target = trackedState.suggestions.find((s) => s.id === suggestionId);
      editor.commands.setActiveSuggestionId(suggestionId);
      if (target) {
        const clampedFrom = Math.max(0, Math.min(target.from, editor.state.doc.content.size));
        editor.chain().setTextSelection(clampedFrom).focus().run();
        const domAt = editor.view.domAtPos(
          Math.min(clampedFrom + 1, editor.state.doc.content.size),
        );
        const element = domAt.node instanceof HTMLElement ? domAt.node : domAt.node.parentElement;
        element?.scrollIntoView({ behavior: 'smooth', block: 'center' });
      }
    },
    [editor, trackedState.suggestions],
  );

  const navigateSuggestion = useCallback(
    (direction: 'prev' | 'next') => {
      const list = trackedState.suggestions;
      if (list.length === 0) return;
      const currentIdx = list.findIndex((s) => s.id === trackedState.activeSuggestionId);
      const nextIdx =
        currentIdx < 0
          ? 0
          : direction === 'next'
            ? (currentIdx + 1) % list.length
            : (currentIdx - 1 + list.length) % list.length;
      const item = list[nextIdx];
      if (item) focusSuggestion(item.id);
    },
    [focusSuggestion, trackedState.activeSuggestionId, trackedState.suggestions],
  );

  /** Resolves the target block from the selection and hands the command to the server runner. */
  const runServerBlockCommand = useCallback(
    async (
      runner: ServerBlockCommandRunner,
      {
        command,
        label,
        customInstruction,
        explicitRange,
      }: Pick<RunAiCommandOptions, 'command' | 'customInstruction' | 'explicitRange'> & {
        label: string;
      },
    ) => {
      if (!editor || editor.isDestroyed) return;
      const { selection } = editor.state;
      const from = explicitRange ? explicitRange.from : selection.from;
      const to = explicitRange ? explicitRange.to : selection.to;
      const target = findDocumentBlockAt(editor.state, from);
      if (!target || !target.blockId) {
        notifyRef.current?.('Place the cursor inside a draft section to use this AI command.');
        return;
      }
      if (target.locked) {
        notifyRef.current?.(
          `“${target.title ?? 'This section'}” is locked. Unlock it before asking AI to change it.`,
        );
        return;
      }
      if (to > from && findDocumentBlockAt(editor.state, to)?.blockId !== target.blockId) {
        notifyRef.current?.('Select text inside a single section for this AI command.');
        return;
      }
      const selectedText = to > from ? editor.state.doc.textBetween(from, to, '\n') : '';

      abortRef.current?.abort();
      const controller = new AbortController();
      abortRef.current = controller;
      liveRangeRef.current = null;
      setError(null);
      setStreamedText('');
      setTargetRange(null);
      setActiveCommand(command);
      setIsStreaming(true);
      try {
        await runner.run({
          command,
          label,
          blockId: target.blockId,
          blockTitle: target.title,
          selectedText,
          customInstruction,
          signal: controller.signal,
        });
      } catch (err) {
        if (controller.signal.aborted) return;
        const message = err instanceof Error ? err.message : 'Unable to complete AI command.';
        setError(message);
        notifyRef.current?.(message);
      } finally {
        if (abortRef.current === controller) {
          abortRef.current = null;
          setIsStreaming(false);
          setActiveCommand(null);
        }
      }
    },
    [editor],
  );

  const runCommand = useCallback(
    async ({
      command,
      label,
      customInstruction,
      interactionKind,
      explicitRange,
    }: RunAiCommandOptions) => {
      if (!editor || editor.isDestroyed) return;

      const serverCommands = serverCommandsRef.current;
      if (serverCommands && interactionKind !== 'qa' && serverCommands.supports(command)) {
        await runServerBlockCommand(serverCommands, {
          command,
          label: label || COMMAND_LABELS[command] || 'AI Edit',
          customInstruction,
          explicitRange,
        });
        return;
      }

      const selection = editor.state.selection;
      const hasExplicit = Boolean(explicitRange && explicitRange.from < explicitRange.to);
      const hasSelection = hasExplicit || selection.from < selection.to;
      const mode = inferModeForCommand(command, hasSelection, interactionKind);

      let rangeFrom = selection.from;
      let rangeTo = selection.to;
      let selectedText = '';
      let paragraphText = '';

      if (hasExplicit && explicitRange) {
        rangeFrom = Math.max(0, Math.min(explicitRange.from, editor.state.doc.content.size));
        rangeTo = Math.max(rangeFrom, Math.min(explicitRange.to, editor.state.doc.content.size));
        selectedText = editor.state.doc.textBetween(rangeFrom, rangeTo, '\n');
      } else if (selection.from < selection.to) {
        selectedText = editor.state.doc.textBetween(selection.from, selection.to, '\n');
      } else {
        const para = getParagraphTargetAtSelection(editor);
        rangeFrom = para.from;
        rangeTo = para.to;
        paragraphText = para.text;
      }

      if (mode === 'rewrite' && !selectedText.trim() && !paragraphText.trim()) {
        notifyRef.current?.('Select text or place the cursor inside a paragraph first.');
        return;
      }

      // Abort any previous stream only AFTER validating inputs
      abortRef.current?.abort();
      const controller = new AbortController();
      abortRef.current = controller;
      const launchedDraftId = activeDraftIdRef.current;

      const documentContext = editor.getText().slice(0, 12_000);
      const displayLabel = label || COMMAND_LABELS[command] || 'AI Edit';
      const cardId = mode === 'analyze' ? `analysis-${Date.now()}` : null;

      liveRangeRef.current = mode === 'analyze' ? null : { from: rangeFrom, to: rangeTo };

      setError(null);
      setStreamedText('');
      setActiveCommand(command);
      setIsStreaming(true);
      setTargetRange(mode === 'analyze' ? null : { from: rangeFrom, to: rangeTo });

      if (mode === 'analyze' && cardId) {
        setDrawerOpen(true);
        openDrawerRef.current?.();
        setAnalysisCards((prev) => [
          {
            id: cardId,
            command,
            title: displayLabel,
            content: '',
            isStreaming: true,
          },
          ...prev,
        ]);
      }

      let fullOutput = '';
      let reader: ReadableStreamDefaultReader<Uint8Array> | null = null;
      try {
        const activeBundle = (caseBundle ?? [])
          .filter((b) => b.includedInAi && b.excerpt.trim())
          .map((b) => ({ title: b.title, excerpt: b.excerpt }));

        const response = await fetch('/api/drafts/ai-command', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          signal: controller.signal,
          body: JSON.stringify({
            command,
            selectedText,
            paragraphText,
            documentContext,
            customInstruction,
            interactionKind,
            representingRole,
            tone,
            mode,
            matterVariables,
            caseBundle: activeBundle,
          }),
        });

        if (!response.ok || !response.body) {
          let message = `AI request failed (${response.status})`;
          try {
            const payload = (await response.json()) as { message?: string; error?: string };
            message = payload.message || payload.error || message;
          } catch {
            // Keep HTTP status fallback
          }
          throw new Error(message);
        }

        reader = response.body.getReader();
        const decoder = new TextDecoder();
        let buffer = '';

        const processFrameLine = (rawLine: string) => {
          const trimmed = rawLine.trim();
          if (!trimmed.startsWith('data:')) return;
          const jsonText = trimmed.slice(5).trim();
          if (!jsonText || jsonText === '[DONE]') return;

          let parsed: { delta?: string; done?: boolean; error?: string };
          try {
            parsed = JSON.parse(jsonText) as {
              delta?: string;
              done?: boolean;
              error?: string;
            };
          } catch {
            return;
          }
          if (parsed.error) throw new Error(parsed.error);
          if (parsed.delta) {
            fullOutput += parsed.delta;
            setStreamedText(fullOutput);
            if (cardId) {
              setAnalysisCards((prev) =>
                prev.map((c) => (c.id === cardId ? { ...c, content: fullOutput } : c)),
              );
            }
          }
        };

        while (true) {
          const { done, value } = await reader.read();
          if (done) {
            buffer += decoder.decode();
            if (buffer.trim()) {
              processFrameLine(buffer);
            }
            break;
          }
          buffer += decoder.decode(value, { stream: true });

          const frames = buffer.split(/\r?\n/);
          buffer = frames.pop() ?? '';

          for (const frame of frames) {
            processFrameLine(frame);
          }
        }

        if (controller.signal.aborted || activeDraftIdRef.current !== launchedDraftId) {
          return;
        }

        const cleanedOutput = stripCodeFences(fullOutput);
        if (mode === 'analyze' && cardId) {
          setAnalysisCards((prev) =>
            prev.map((c) =>
              c.id === cardId
                ? { ...c, content: cleanedOutput || '(No response)', isStreaming: false }
                : c,
            ),
          );
        } else if (cleanedOutput && !editor.isDestroyed) {
          const suggestionId = `ai-${command}-${Date.now()}`;
          const mapped = liveRangeRef.current ?? { from: rangeFrom, to: rangeTo };
          const docSize = editor.state.doc.content.size;
          const safeFrom = Math.max(0, Math.min(mapped.from, docSize));
          const safeTo = Math.max(safeFrom, Math.min(mapped.to, docSize));

          if (mode === 'rewrite') {
            if (hasSelection && safeFrom >= safeTo) {
              notifyRef.current?.(
                'Selected text was deleted while AI was drafting; skipped redline.',
              );
              return;
            }
            const original =
              editor.state.doc.textBetween(safeFrom, safeTo, '\n') || selectedText || paragraphText;
            const applied = editor.commands.applyAiRedline({
              from: safeFrom,
              to: safeTo,
              originalText: original,
              proposedText: cleanedOutput,
              suggestionId,
              label: `AI · ${displayLabel}`,
            });
            if (!applied) {
              notifyRef.current?.('AI suggested no wording changes for that passage.');
            }
          } else {
            const insertPos = hasSelection ? safeTo : safeFrom;
            editor.commands.insertAiSuggestion({
              pos: insertPos,
              text: cleanedOutput,
              suggestionId,
              label: `AI · ${displayLabel}`,
            });
          }
        }
      } catch (err) {
        if (controller.signal.aborted) {
          if (cardId) {
            setAnalysisCards((prev) =>
              prev.map((c) => (c.id === cardId ? { ...c, isStreaming: false } : c)),
            );
          }
          return;
        }
        const message = err instanceof Error ? err.message : 'Unable to complete AI command.';
        setError(message);
        notifyRef.current?.(message);
        if (cardId) {
          setAnalysisCards((prev) =>
            prev.map((c) => (c.id === cardId ? { ...c, isStreaming: false, error: message } : c)),
          );
        }
      } finally {
        if (reader) {
          await reader.cancel().catch(() => undefined);
          try {
            reader.releaseLock();
          } catch {
            // Reader may already be unlocked on abort
          }
        }
        if (abortRef.current === controller) {
          abortRef.current = null;
          liveRangeRef.current = null;
          setIsStreaming(false);
          setActiveCommand(null);
          setStreamedText('');
          setTargetRange(null);
        }
      }
    },
    [caseBundle, editor, matterVariables, representingRole, runServerBlockCommand, tone],
  );

  const insertTextAsSuggestion = useCallback(
    (text: string, label = 'AI · Assistant') => {
      if (!editor || editor.isDestroyed || !text.trim()) return;
      const cleanPlain = markdownToCleanPlainText(text);
      if (!cleanPlain) return;
      editor.commands.insertAiSuggestion({
        pos: editor.state.selection.from,
        text: cleanPlain,
        suggestionId: `ai-insert-${Date.now()}`,
        label,
      });
      notifyRef.current?.('Inserted into draft as a tracked suggestion');
    },
    [editor],
  );

  return {
    drawerOpen,
    setDrawerOpen,
    representingRole,
    setRepresentingRole,
    tone,
    setTone,
    isStreaming,
    activeCommand,
    activeCommandLabel: activeCommand ? COMMAND_LABELS[activeCommand] : null,
    streamedText,
    targetRange,
    error,
    analysisCards,
    clearAnalysisCards: () => setAnalysisCards([]),
    suggestingMode: trackedState.suggestingMode,
    toggleSuggestingMode: () => editor?.commands.toggleSuggestingMode(),
    pendingSuggestions: trackedState.suggestions,
    activeSuggestionId: trackedState.activeSuggestionId,
    focusSuggestion,
    navigateSuggestion,
    acceptSuggestion: (id: string) => editor?.commands.acceptSuggestion(id),
    rejectSuggestion: (id: string) => editor?.commands.rejectSuggestion(id),
    acceptAllSuggestions: () => editor?.commands.acceptAllSuggestions(),
    rejectAllSuggestions: () => editor?.commands.rejectAllSuggestions(),
    runCommand,
    stopStreaming,
    insertTextAsSuggestion,
  };
}
