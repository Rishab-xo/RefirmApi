import type { PromptExecutionMode } from './types';

/** Screens inside the workspace, selected by the `?tab=` URL parameter. */
export type WorkspaceView =
  'home' | 'matter' | 'chat' | 'drafting' | 'documents' | 'review' | 'free-arguments';

const TAB_ALIASES: Record<string, WorkspaceView> = {
  home: 'home',
  matter: 'matter',
  hub: 'matter',
  chat: 'chat',
  research: 'chat',
  drafting: 'drafting',
  documents: 'documents',
  review: 'review',
  'free-arguments': 'free-arguments',
  arguments: 'free-arguments',
  'arguments-studio': 'free-arguments',
};

export function parseWorkspaceView(tab: string | null): WorkspaceView {
  return (tab && TAB_ALIASES[tab]) || 'home';
}

/** Builds a workspace URL; the workspace id is always encoded as one path segment. */
export function workspaceHref(
  workspaceId: string | null | undefined,
  view: WorkspaceView,
  extra?: Record<string, string>,
): string {
  const params = new URLSearchParams({ tab: view, ...extra });
  const base = workspaceId ? `/workspaces/${encodeURIComponent(workspaceId)}` : '/workspaces';
  return `${base}?${params.toString()}`;
}

export interface PromptModeOption {
  id: PromptExecutionMode;
  label: string;
}

export const PROMPT_MODES: readonly PromptModeOption[] = [
  { id: 'AUTO', label: 'Auto' },
  { id: 'DRAFT', label: 'Draft' },
  { id: 'RESEARCH', label: 'Research' },
  { id: 'QUERY', label: 'Query' },
  { id: 'REVIEW', label: 'Review' },
];

export function promptModeLabel(mode: PromptExecutionMode): string {
  return PROMPT_MODES.find((m) => m.id === mode)?.label ?? 'Auto';
}

export type TaskAction =
  | { kind: 'prompt'; mode: PromptExecutionMode; initialPrompt: string }
  | { kind: 'view'; view: WorkspaceView };

export interface TaskCard {
  id: string;
  title: string;
  description: string;
  action: TaskAction;
}

export const TASK_CARDS: readonly TaskCard[] = [
  {
    id: 'research-issue',
    title: 'Research a legal issue',
    description: 'Get the applicable law, provisions and current legal position',
    action: { kind: 'prompt', mode: 'RESEARCH', initialPrompt: 'Research legal position on: ' },
  },
  {
    id: 'find-judgments',
    title: 'Find judgments for my argument',
    description: 'Find cases that support or weaken your argument',
    action: {
      kind: 'prompt',
      mode: 'RESEARCH',
      initialPrompt: 'Find supporting and distinguishing precedents for: ',
    },
  },
  {
    id: 'draft-facts',
    title: 'Draft from my facts',
    description: 'Turn your facts into the right legal draft',
    action: { kind: 'prompt', mode: 'DRAFT', initialPrompt: 'Draft from these facts: ' },
  },
  {
    id: 'review-doc',
    title: 'Review a document or filing',
    description: 'Spot weak points, risks and missing protections',
    action: { kind: 'view', view: 'documents' },
  },
  {
    id: 'prepare-hearing',
    title: 'Prepare for a hearing',
    description: 'Build arguments, anticipate counters and prepare authorities',
    action: { kind: 'view', view: 'free-arguments' },
  },
  {
    id: 'track-case',
    title: 'Track your case',
    description: 'Enter a CNR to follow hearings, orders and case status',
    action: { kind: 'view', view: 'matter' },
  },
  {
    id: 'draft-template',
    title: 'Draft with a verified legal template',
    description: 'Use a verified legal structure instead of drafting from scratch.',
    action: { kind: 'view', view: 'drafting' },
  },
  {
    id: 'ocr-document',
    title: 'Make a scanned document searchable',
    description: 'Clean up scanned PDFs and extract searchable text',
    action: { kind: 'view', view: 'documents' },
  },
  {
    id: 'translate-document',
    title: 'Translate a legal document',
    description: 'Translate while preserving legal meaning and structure',
    action: { kind: 'view', view: 'documents' },
  },
];

export function greetingForHour(hour: number): string {
  if (hour < 12) return 'Good morning.';
  if (hour < 17) return 'Good afternoon.';
  return 'Good evening.';
}

/** dd/mm/yyyy, or '' for missing/invalid dates. */
export function formatDateDmy(value: string | null | undefined): string {
  if (!value) return '';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return '';
  const day = String(date.getDate()).padStart(2, '0');
  const month = String(date.getMonth() + 1).padStart(2, '0');
  return `${day}/${month}/${date.getFullYear()}`;
}

/** e.g. "5 Oct 2026", or '' for missing/invalid dates. */
export function formatDateShort(value: string | null | undefined): string {
  if (!value) return '';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return '';
  return date.toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' });
}

export function formatTime(value: string | null | undefined): string {
  if (!value) return '';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return '';
  return date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}
