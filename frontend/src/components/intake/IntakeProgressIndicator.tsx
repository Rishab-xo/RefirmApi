'use client';

import { CheckCircle2, Clock, Cpu, Loader2, ShieldCheck, Sparkles } from 'lucide-react';
import { useEffect, useState } from 'react';

const PIPELINE_STAGES = [
  {
    id: 1,
    badge: 'Pass 1: Extraction',
    title: 'Entity-Capacity Mapping & Financial Loss',
    description: 'Classifying primary claimant vs. payment instrument holder & pecuniary value...',
    startsAt: 0,
  },
  {
    id: 2,
    badge: 'Step 2: Retrieval',
    title: 'Deterministic Statutory Pinning',
    description:
      'Querying 15,888 sections across 163 Bare Acts, limitation periods & jurisdictional rules...',
    startsAt: 3,
  },
  {
    id: 3,
    badge: 'Step 3: Forum Binding',
    title: 'Tribunal & Jurisdiction Binding',
    description: 'Identifying the designated tribunal & e-filing portal...',
    startsAt: 7,
  },
  {
    id: 4,
    badge: 'Pass 2: Reasoning',
    title: 'Synthesizing Court-Ready Legal Brief',
    description: 'Applying evidence protocols (BSA Section 63) and drafting the strategy...',
    startsAt: 11,
  },
] as const;

/**
 * Progress display while the pipeline runs. Stage timing is an estimate based
 * on typical latency — the backend does not stream real progress.
 */
export function IntakeProgressIndicator() {
  const [secondsElapsed, setSecondsElapsed] = useState(0);

  useEffect(() => {
    const timer = setInterval(() => setSecondsElapsed((s) => s + 1), 1000);
    return () => clearInterval(timer);
  }, []);

  let activeIndex = 0;
  PIPELINE_STAGES.forEach((stage, index) => {
    if (secondsElapsed >= stage.startsAt) activeIndex = index;
  });
  const currentStage = PIPELINE_STAGES[activeIndex] ?? PIPELINE_STAGES[0];

  return (
    <div className="intake-progress-card pipeline-reasoning-card" role="status" aria-live="polite">
      <div className="reasoning-header-bar">
        <div className="reasoning-model-chip">
          <Cpu size={14} aria-hidden="true" />
          <span>Refirm Reasoning Engine</span>
        </div>
        <div className="reasoning-timer-badge">
          <Clock size={14} aria-hidden="true" />
          <span>{secondsElapsed}s elapsed</span>
        </div>
      </div>

      <div className="intake-progress-visual">
        <div className="progress-glow-ring reasoning-glow">
          <Loader2 className="progress-spinner reasoning-spinner" size={54} aria-hidden="true" />
          <div className="progress-icon-badge reasoning-badge">
            <Sparkles size={26} aria-hidden="true" />
          </div>
        </div>
      </div>

      <div className="intake-progress-content">
        <span className="intake-step-pill reasoning-pill">{currentStage.badge}</span>
        <h3 className="intake-progress-title reasoning-title">{currentStage.title}</h3>
        <p className="intake-progress-message" key={currentStage.id}>
          {currentStage.description}
        </p>

        <ol className="reasoning-pipeline-steps" style={{ listStyle: 'none' }}>
          {PIPELINE_STAGES.map((stage, index) => {
            const isCompleted = index < activeIndex;
            const isCurrent = index === activeIndex;
            return (
              <li
                key={stage.id}
                className={`reasoning-step-item${isCompleted ? ' step-completed' : ''}${isCurrent ? ' step-current' : ''}`}
                aria-current={isCurrent ? 'step' : undefined}
              >
                <div className="step-item-status" aria-hidden="true">
                  {isCompleted ? (
                    <CheckCircle2 size={16} className="step-icon-check" />
                  ) : isCurrent ? (
                    <Loader2 size={16} className="step-icon-spin" />
                  ) : (
                    <span className="step-dot-idle" />
                  )}
                </div>
                <div className="step-item-text">
                  <span className="step-item-badge">{stage.badge}</span>
                  <span className="step-item-title">{stage.title}</span>
                </div>
              </li>
            );
          })}
        </ol>

        <div className="progress-footer-note">
          <ShieldCheck size={14} className="shield-icon" aria-hidden="true" />
          <span>Reasoning across 163 Bare Acts — this usually takes 10–20 seconds.</span>
        </div>
      </div>
    </div>
  );
}
