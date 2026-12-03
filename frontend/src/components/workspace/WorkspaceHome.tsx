'use client';

import { ArrowUp, Loader2, Paperclip } from 'lucide-react';
import { useState } from 'react';
import { TASK_CARDS, greetingForHour, type TaskCard } from '@/lib/workspaces/view';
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
    <div className="canvas-scroll-wrapper home-scroll-wrapper">
      <div className="home-dashboard-canvas">
        <div className="home-greeting-block">
          <h1 className="home-greeting-heading">
            {greeting}
            <br />
            What are we working on?
          </h1>
          <div className="home-lang-selector-row">
            <span>Response Language</span>
            <LanguageBadge className="btn-home-lang-dropdown" />
          </div>
        </div>

        <form
          className="home-central-input-bar"
          onSubmit={(event) => {
            event.preventDefault();
            if (canSend) prompt.send();
          }}
        >
          <ModeMenu
            mode={prompt.mode}
            onChange={prompt.setMode}
            triggerClassName="btn-home-input-dropdown"
          />
          <MatterMenu
            workspaces={prompt.workspaces}
            selectedId={prompt.selectedWorkspaceId}
            selectedTitle={prompt.selectedWorkspaceTitle}
            onSelect={prompt.selectWorkspace}
            onCreate={prompt.createMatter}
            triggerClassName="btn-home-input-dropdown"
          />

          <input
            type="text"
            className="home-bar-input"
            placeholder="Ask about this matter..."
            aria-label="Ask Refirm"
            maxLength={MAX_PROMPT_LENGTH}
            value={prompt.input}
            onChange={(event) => prompt.setInput(event.target.value)}
          />

          <TemporaryToggle
            active={prompt.temporary}
            onToggle={prompt.toggleTemporary}
            className="btn-home-temp-toggle"
          />

          <button
            type="button"
            className="btn-home-bar-icon"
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
            className={`btn-home-bar-send-circle${canSend ? ' can-send' : ''}`}
            disabled={!canSend}
            aria-label="Send"
          >
            <ArrowUp size={16} aria-hidden="true" />
          </button>
        </form>

        <h2 className="home-tasks-tracker-label">START WITH A TASK</h2>

        <div className="home-tasks-3x3-grid">
          {TASK_CARDS.map((task) => (
            <button
              key={task.id}
              type="button"
              className="home-task-card"
              onClick={() => onTask(task)}
            >
              <h3 className="home-task-title">{task.title}</h3>
              <p className="home-task-desc">{task.description}</p>
            </button>
          ))}
        </div>
      </div>
    </div>
  );
}
