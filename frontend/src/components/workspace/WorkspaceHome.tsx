'use client';

import { ArrowUp, Loader2, Paperclip } from 'lucide-react';
import { useState } from 'react';
import { Badge } from '@/components/ui/Badge';
import { cn } from '@/lib/cn';
import { TASK_CARDS, greetingForHour, promptModeLabel, type TaskCard } from '@/lib/workspaces/view';
import { MAX_PROMPT_LENGTH, type PromptState } from './PromptState';
import { LanguageBadge, MatterMenu, ModeMenu, TemporaryToggle } from './PromptControls';

interface WorkspaceHomeProps {
  prompt: PromptState;
  onTask: (task: TaskCard) => void;
}

/** Signed-in landing screen: greeting, prompt bar and task shortcuts. */
export function WorkspaceHome({ prompt, onTask }: WorkspaceHomeProps) {
  // Evaluated once on mount; the workspace is rendered client-side only.
  const [greeting] = useState(() => greetingForHour(new Date().getHours()));
  const canSend = prompt.input.trim().length > 0 && !prompt.isSending;

  return (
    <div className="h-full flex-1 overflow-y-auto">
      <div className="mx-auto flex w-full max-w-[960px] flex-col items-center px-4 py-8 sm:px-6 sm:py-12">
        <div className="mb-6 text-center">
          <h1 className="mb-3 text-2xl leading-tight font-bold tracking-tight text-gray-900 sm:text-3xl">
            {greeting}
            <br />
            What are we working on?
          </h1>
          <div className="flex items-center justify-center gap-2 text-sm text-gray-500">
            <span>Response language:</span>
            <LanguageBadge />
          </div>
        </div>

        <form
          className="relative mx-auto flex min-h-[54px] w-full max-w-[760px] flex-wrap items-center gap-2 rounded-lg border border-gray-200 bg-white px-4 py-2.5 shadow-sm transition-shadow focus-within:border-accent-500 focus-within:shadow-md md:flex-nowrap md:rounded-full md:py-2"
          onSubmit={(event) => {
            event.preventDefault();
            if (canSend) prompt.send();
          }}
        >
          <Badge variant="accent" className="hidden sm:inline-flex">
            {promptModeLabel(prompt.mode)}
          </Badge>
          <ModeMenu mode={prompt.mode} onChange={prompt.setMode} />
          <MatterMenu
            workspaces={prompt.workspaces}
            selectedId={prompt.selectedWorkspaceId}
            selectedTitle={prompt.selectedWorkspaceTitle}
            onSelect={prompt.selectWorkspace}
            onCreate={prompt.createMatter}
          />

          <input
            type="text"
            className="order-first min-w-[120px] flex-[1_0_100%] bg-transparent px-1 py-1.5 text-md text-gray-900 outline-none placeholder:text-gray-400 md:order-none md:flex-1 md:py-0 md:text-base"
            placeholder="Ask about this matter..."
            aria-label="Ask Refirm"
            maxLength={MAX_PROMPT_LENGTH}
            value={prompt.input}
            onChange={(event) => prompt.setInput(event.target.value)}
          />

          <TemporaryToggle active={prompt.temporary} onToggle={prompt.toggleTemporary} />

          <button
            type="button"
            className="inline-flex h-8 w-8 items-center justify-center rounded-full text-gray-500 transition-colors hover:bg-gray-100 hover:text-gray-900 disabled:cursor-not-allowed disabled:opacity-45"
            onClick={prompt.attachFile ?? undefined}
            disabled={!prompt.attachFile || prompt.isUploading}
            aria-label="Attach a PDF to this matter"
            title={
              prompt.attachFile ? 'Attach a PDF to this matter' : 'Select a matter to attach files'
            }
          >
            {prompt.isUploading ? (
              <Loader2 size={16} className="spin" aria-hidden="true" />
            ) : (
              <Paperclip size={16} aria-hidden="true" />
            )}
          </button>

          <button
            type="submit"
            className={cn(
              'inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-full transition-colors',
              canSend
                ? 'bg-gray-900 text-white hover:bg-gray-800'
                : 'cursor-not-allowed bg-gray-200 text-gray-400',
            )}
            disabled={!canSend}
            aria-label="Send"
          >
            <ArrowUp size={16} aria-hidden="true" />
          </button>
        </form>

        <h2 className="mt-10 mb-5 text-center text-xs font-semibold tracking-wider text-gray-400 uppercase">
          START WITH A TASK
        </h2>

        <div className="grid w-full grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {TASK_CARDS.map((task) => (
            <button
              key={task.id}
              type="button"
              className="card card-interactive flex h-full flex-col justify-start gap-2 p-5 text-left"
              onClick={() => onTask(task)}
            >
              <h3 className="text-base font-semibold text-gray-900">{task.title}</h3>
              <p className="text-sm leading-normal text-gray-500">{task.description}</p>
            </button>
          ))}
        </div>

        <p className="mt-6 text-center text-xs text-gray-400">
          Coming soon: Legal document translation · CNR court case tracking
        </p>
      </div>
    </div>
  );
}
