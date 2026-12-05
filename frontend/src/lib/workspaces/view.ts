import type { PromptExecutionMode } from './types';

/** Screens inside the workspace, selected by the `?tab=` URL parameter. */
export type WorkspaceView =
  | 'home'
  | 'matter'
  | 'case-tracking'
  | 'chat'
  | 'drafting'
  | 'documents'
  | 'review'
  | 'free-arguments';

const TAB_ALIASES: Record<string, WorkspaceView> = {
  home: 'home',
  matter: 'matter',
  hub: 'matter',
  'case-tracking': 'case-tracking',
  tracking: 'case-tracking',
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
  description: string;
}

export const PROMPT_MODES: readonly PromptModeOption[] = [
  { id: 'AUTO', label: 'Auto', description: 'Chooses the right workflow for your request' },
  { id: 'DRAFT', label: 'Draft', description: 'Creates or edits structured legal pleadings' },
  { id: 'RESEARCH', label: 'Research', description: 'Searches judgments and statutory provisions' },
  { id: 'QUERY', label: 'Query', description: 'Answers questions from your matter files' },
  { id: 'REVIEW', label: 'Review', description: 'Audits clauses, risks and timelines' },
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
    title: 'Research a Legal Issue',
    description: 'Get the applicable law, provisions and current legal position',
    action: { kind: 'prompt', mode: 'RESEARCH', initialPrompt: 'Research legal position on: ' },
  },
  {
    id: 'find-judgments',
    title: 'Find Judgments for my Argument',
    description: 'Search and analyse relevant judgments',
    action: {
      kind: 'prompt',
      mode: 'RESEARCH',
      initialPrompt: 'Find supporting and distinguishing precedents for: ',
    },
  },
  {
    id: 'draft-facts',
    title: 'Draft from my Facts',
    description: 'Turn your facts into a legal draft',
    action: { kind: 'prompt', mode: 'DRAFT', initialPrompt: 'Draft from these facts: ' },
  },
  {
    id: 'upload-review-doc',
    title: 'Upload & Review a Document',
    description: 'Extract insights from PDFs and spot key points',
    action: { kind: 'view', view: 'documents' },
  },
  {
    id: 'prepare-hearing',
    title: 'Prepare for a Hearing',
    description: 'Build arguments, anticipate counter arguments',
    action: { kind: 'view', view: 'free-arguments' },
  },
  {
    id: 'draft-template',
    title: 'Draft with a Verified Legal Template',
    description: 'Use a vetted template instead of starting from scratch',
    action: { kind: 'view', view: 'drafting' },
  },
];

export function greetingForHour(hour: number, firstName?: string | null): string {
  const salutation = hour < 12 ? 'Good morning' : hour < 17 ? 'Good afternoon' : 'Good evening';
  const trimmed = firstName?.trim();
  return trimmed ? `${salutation}, ${trimmed}.` : `${salutation}.`;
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
