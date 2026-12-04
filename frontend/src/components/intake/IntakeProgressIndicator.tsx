'use client';

import { CheckCircle2, Clock, Cpu, Loader2, ShieldCheck, Sparkles } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { cn } from '@/lib/cn';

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
    <Card className="p-5 shadow-md sm:p-8" role="status" aria-live="polite">
      <div className="mb-6 flex flex-wrap items-center justify-between gap-2 border-b border-gray-100 pb-4">
        <Badge variant="accent">
          <Cpu size={14} aria-hidden="true" />
          <span>Refirm Reasoning Engine</span>
        </Badge>
        <Badge variant="neutral">
          <Clock size={14} aria-hidden="true" />
          <span>{secondsElapsed}s elapsed</span>
        </Badge>
      </div>

      <div className="mb-6 flex flex-col items-center text-center">
        <div
          className="mb-4 inline-flex h-14 w-14 items-center justify-center rounded-full bg-accent-50 text-accent-600"
          aria-hidden="true"
        >
          <Sparkles size={24} />
        </div>
        <Badge variant="accent" className="mb-2">
          {currentStage.badge}
        </Badge>
        <h2 className="mb-1 text-xl font-semibold text-gray-900">{currentStage.title}</h2>
        <p className="max-w-[52ch] text-base text-gray-500" key={currentStage.id}>
          {currentStage.description}
        </p>
      </div>

      <ol className="flex list-none flex-col gap-2.5">
        {PIPELINE_STAGES.map((stage, index) => {
          const isCompleted = index < activeIndex;
          const isCurrent = index === activeIndex;
          return (
            <li
              key={stage.id}
              className={cn(
                'flex items-start gap-3 rounded-md border p-3 transition-colors',
                isCurrent
                  ? 'border-accent-100 bg-accent-50'
                  : isCompleted
                    ? 'border-gray-200 bg-gray-50'
                    : 'border-gray-100 bg-white opacity-70',
              )}
              aria-current={isCurrent ? 'step' : undefined}
            >
              <div className="mt-0.5 shrink-0" aria-hidden="true">
                {isCompleted ? (
                  <CheckCircle2 size={16} className="text-success-700" />
                ) : isCurrent ? (
                  <Loader2 size={16} className="spin text-accent-600" />
                ) : (
                  <span className="mt-1.5 block h-2 w-2 rounded-full bg-gray-300" />
                )}
              </div>
              <div className="min-w-0">
                <div className="text-xs font-semibold text-gray-500">{stage.badge}</div>
                <div className="text-base font-medium text-gray-900">{stage.title}</div>
              </div>
            </li>
          );
        })}
      </ol>

      <div className="mt-6 flex items-center justify-center gap-2 text-xs text-gray-500">
        <ShieldCheck size={14} className="text-success-700" aria-hidden="true" />
        <span>Reasoning across 163 Bare Acts — this usually takes 10–20 seconds.</span>
      </div>
    </Card>
  );
}
