'use client';

import { AlertOctagon, ArrowRight, RotateCcw, Scale, Send } from 'lucide-react';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { getErrorMessage, isAbortError, useApiClient } from '@/lib/api';
import { submitPipelineBrief } from '@/lib/intake/api';
import { IntakeProgressIndicator } from './IntakeProgressIndicator';
import { LegalBriefViewer } from './LegalBriefViewer';
import '@/styles/IntakeWorkflow.css';
import '@/styles/JudgmentsPage.css';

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
    <div className="intake-workflow-wrapper fade-in">
      {phase.kind === 'submitting' && <IntakeProgressIndicator />}

      {phase.kind === 'complete' && <LegalBriefViewer brief={phase.brief} onRestart={restart} />}

      {phase.kind === 'error' && (
        <div className="intake-error-card fade-in" role="alert">
          <div className="error-icon-badge" aria-hidden="true">
            <AlertOctagon size={28} />
          </div>
          <h3 className="error-title">Unable to Generate Legal Battle Plan</h3>
          <p className="error-message">{phase.message}</p>
          <div className="error-actions">
            <button type="button" className="brief-btn brief-btn-primary" onClick={submit}>
              <ArrowRight size={16} aria-hidden="true" />
              <span>Try Again</span>
            </button>
            <button type="button" className="brief-btn brief-btn-secondary" onClick={restart}>
              <RotateCcw size={16} aria-hidden="true" />
              <span>Start Over</span>
            </button>
          </div>
        </div>
      )}

      {phase.kind === 'idle' && (
        <div className="intake-idle-card">
          <div className="intake-card-header">
            <div className="intake-icon-badge" aria-hidden="true">
              <Scale size={24} />
            </div>
            <div>
              <span className="intake-badge">Two-Pass Reasoning Pipeline</span>
              <h1 className="intake-card-title">Describe Your Legal Dispute</h1>
            </div>
          </div>

          <p className="intake-prompt-desc">
            Provide the facts in plain language. Detail the parties involved (who paid vs. who
            suffered the breach), and relevant dates and financial amounts. Our pipeline will
            extract structured facts, pin governing statutes from 163 Bare Acts, and formulate a
            court-ready strategic battle plan.
          </p>

          <form onSubmit={handleSubmit}>
            <div style={{ marginBottom: 16 }}>
              <label
                htmlFor={textareaId}
                style={{
                  display: 'block',
                  fontSize: '0.85rem',
                  fontWeight: 600,
                  color: '#444',
                  marginBottom: 6,
                }}
              >
                Dispute Narrative{' '}
                <span style={{ color: '#e65100' }} aria-hidden="true">
                  *
                </span>
              </label>
              <textarea
                id={textareaId}
                className="intake-story-textarea"
                value={narrative}
                onChange={(event) => setNarrative(event.target.value)}
                placeholder="e.g., I bought a flat from Apex Builders in Gurugram, but my father paid the 10 Lakh booking amount from his SBI account. The builder is 2 years delayed..."
                rows={7}
                maxLength={MAX_NARRATIVE_LENGTH}
                required
              />
            </div>

            <div className="intake-idle-footer">
              <span className="intake-counter-hint">
                {trimmed.length.toLocaleString('en-IN')} /{' '}
                {MAX_NARRATIVE_LENGTH.toLocaleString('en-IN')} characters
              </span>
              <button
                type="submit"
                className="intake-submit-btn"
                disabled={!trimmed || isSubmitting}
                title={trimmed ? undefined : 'Please describe your dispute first'}
              >
                <span>Synthesize Legal Battle Plan</span>
                <Send size={18} aria-hidden="true" />
              </button>
            </div>
          </form>

          <div className="intake-suggestions">
            <p className="intake-suggestions-label">Or select a sample situation:</p>
            <div className="intake-chips-container">
              {EXAMPLE_DISPUTES.map((example) => (
                <button
                  key={example}
                  type="button"
                  className="intake-chip"
                  title={example}
                  onClick={() => setNarrative(example)}
                >
                  {example.slice(0, 60)}…
                </button>
              ))}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
