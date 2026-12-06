'use client';

import { ArrowRight, RotateCcw, Send } from 'lucide-react';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { Field, Textarea } from '@/components/ui/Field';
import { PageHeader } from '@/components/ui/PageHeader';
import { PrecedentScaleIcon } from '@/components/ui/RefirmIcons';
import { StateView } from '@/components/ui/StateView';
import { getErrorMessage, isAbortError, useApiClient } from '@/lib/api';
import { submitPipelineBrief } from '@/lib/intake/api';
import { IntakeProgressIndicator } from './IntakeProgressIndicator';
import { LegalBriefViewer } from './LegalBriefViewer';

const MAX_NARRATIVE_LENGTH = 10_000;

const EXAMPLE_DISPUTES = [
  'My landlord in South Delhi is refusing to refund my ₹65,000 security deposit after I vacated the apartment on time.',
  'Purchased a 3BHK flat from Apex Builders in Gurugram, but my father paid the 10 Lakh booking amount from his SBI account. Possession delayed by 2 years.',
  'Bank debited ₹42,000 via unauthorized fraudulent POS transaction and refused chargeback despite reporting within 24 hours.',
];

type Phase =
  | { kind: 'idle' }
  | { kind: 'submitting' }
  | { kind: 'error'; message: string }
  | { kind: 'complete'; brief: string };

/**
 * Two-pass legal intake: the user describes a dispute in plain language and
 * receives a structured, statute-grounded pre-litigation assessment.
 */
export function IntakeOrchestrator() {
  const client = useApiClient();
  const textareaId = useId();
  const [narrative, setNarrative] = useState('');
  const [phase, setPhase] = useState<Phase>({ kind: 'idle' });
  const requestRef = useRef<AbortController | null>(null);

  useEffect(() => () => requestRef.current?.abort(), []);

  const trimmed = narrative.trim();
  const isSubmitting = phase.kind === 'submitting';

  const submit = async () => {
    // Guard against double submission (double clicks, Enter + click).
    if (!trimmed || requestRef.current) return;

    const controller = new AbortController();
    requestRef.current = controller;
    setPhase({ kind: 'submitting' });

    try {
      const result = await submitPipelineBrief(
        client,
        { userNarrative: trimmed },
        controller.signal,
      );
      setPhase({ kind: 'complete', brief: result.brief });
    } catch (error) {
      if (controller.signal.aborted || isAbortError(error)) return;
      setPhase({ kind: 'error', message: getErrorMessage(error) });
    } finally {
      if (requestRef.current === controller) requestRef.current = null;
    }
  };

  const handleSubmit = (event: FormEvent) => {
    event.preventDefault();
    void submit();
  };

  const restart = () => {
    requestRef.current?.abort();
    requestRef.current = null;
    setNarrative('');
    setPhase({ kind: 'idle' });
  };

  return (
    <div className="fade-in mx-auto max-w-[820px]">
      {phase.kind === 'idle' && (
        <PageHeader
          eyebrow="Pre-Litigation Assessment"
          title="AI Case Intake"
          subtitle="Describe your legal dispute in plain language to receive a statute-grounded assessment across 163 Indian Bare Acts."
        />
      )}

      {phase.kind === 'submitting' && <IntakeProgressIndicator />}

      {phase.kind === 'complete' && (
        <LegalBriefViewer brief={phase.brief} narrative={trimmed} onRestart={restart} />
      )}

      {phase.kind === 'error' && (
        <Card className="fade-in shadow-md">
          <StateView
            kind="error"
            title="We couldn't create the assessment"
            text={phase.message}
            action={
              <>
                <Button variant="primary" onClick={submit}>
                  <ArrowRight size={16} aria-hidden="true" />
                  <span>Try again</span>
                </Button>
                <Button variant="secondary" onClick={restart}>
                  <RotateCcw size={16} aria-hidden="true" />
                  <span>Start over</span>
                </Button>
              </>
            }
          />
        </Card>
      )}

      {phase.kind === 'idle' && (
        <Card className="p-5 sm:p-8">
          <div className="mb-5 flex items-start gap-4">
            <div
              className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-[#963417]/10 text-[#963417]"
              aria-hidden="true"
            >
              <PrecedentScaleIcon size={22} />
            </div>
            <div className="min-w-0">
              <Badge variant="accent" className="mb-1.5">
                Two-Pass Pipeline
              </Badge>
              <h2 className="font-display text-xl leading-tight font-semibold tracking-tight text-[#111110]">
                Describe your legal dispute
              </h2>
            </div>
          </div>

          <p className="mb-6 text-sm leading-relaxed text-[#3A3A3A]/75 sm:text-base">
            Detail the parties involved (who paid vs. who suffered the breach), key dates, and
            financial amounts so Refirm can extract structured facts and governing provisions.
          </p>

          <form onSubmit={handleSubmit}>
            <Field label="Dispute narrative" htmlFor={textareaId} required className="mb-4">
              <Textarea
                id={textareaId}
                value={narrative}
                onChange={(event) => setNarrative(event.target.value)}
                placeholder="e.g., I bought a flat from Apex Builders in Gurugram, but my father paid the 10 Lakh booking amount from his SBI account. The builder is 2 years delayed..."
                rows={7}
                maxLength={MAX_NARRATIVE_LENGTH}
                required
              />
            </Field>

            <div className="flex flex-col-reverse gap-3 sm:flex-row sm:items-center sm:justify-between">
              <span className="text-xs text-[#3A3A3A]/65">
                {trimmed.length.toLocaleString('en-IN')} /{' '}
                {MAX_NARRATIVE_LENGTH.toLocaleString('en-IN')} characters
              </span>
              <Button
                type="submit"
                variant="primary"
                size="lg"
                className="w-full sm:w-auto"
                disabled={!trimmed || isSubmitting}
                title={trimmed ? undefined : 'Please describe your dispute first'}
              >
                <span>Get legal assessment</span>
                <Send size={16} aria-hidden="true" />
              </Button>
            </div>
          </form>

          <div className="mt-6 border-t border-[#E7E7E4] pt-5">
            <p className="mb-3 text-sm font-semibold text-[#111110]">
              Or select a sample situation:
            </p>
            <div className="flex flex-col gap-2">
              {EXAMPLE_DISPUTES.map((example) => (
                <button
                  key={example}
                  type="button"
                  className="w-full truncate rounded-xl border border-[#E7E7E4] bg-[#FAF9F6] px-3.5 py-2.5 text-left text-sm text-[#3A3A3A] transition-colors hover:border-[#963417]/30 hover:bg-[#F3F2EF] hover:text-[#111110]"
                  title={example}
                  onClick={() => setNarrative(example)}
                >
                  {example}
                </button>
              ))}
            </div>
          </div>
        </Card>
      )}
    </div>
  );
}
