import type { PromptExecutionMode, WorkspaceSummaryItem } from '@/lib/workspaces/types';

/** Prompt input state shared by the home bar, assistant panel, and chat dock. */
export interface PromptState {
  input: string;
  setInput: (value: string) => void;
  mode: PromptExecutionMode;
  setMode: (mode: PromptExecutionMode) => void;
  temporary: boolean;
  toggleTemporary: () => void;
  isSending: boolean;
  send: () => void;
  submitText?: (text: string, mode?: PromptExecutionMode) => void;
  /** Matter selector. */
  workspaces: readonly WorkspaceSummaryItem[];
  selectedWorkspaceId: string | null;
  selectedWorkspaceTitle: string | null;
  selectWorkspace: (workspaceId: string) => void;
  createMatter: () => void;
  /** Attach a PDF to the selected matter (disabled without one). */
  attachFile: (() => void) | null;
  isUploading: boolean;
}

export const MAX_PROMPT_LENGTH = 8000;
