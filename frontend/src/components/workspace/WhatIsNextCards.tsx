import { ArrowRight, BookOpen, FileText, MessageSquare, Scale, Sparkles } from 'lucide-react';
import type { NextStepSuggestionCard } from '@/lib/workspaces/types';
import '@/styles/WhatIsNextCards.css';

function CardIcon({ type }: { type: NextStepSuggestionCard['iconType'] }) {
  switch (type) {
    case 'DRAFT':
      return <FileText size={16} color="#4f46e5" aria-hidden="true" />;
    case 'ARGS':
      return <Scale size={16} color="#d97706" aria-hidden="true" />;
    case 'BOOK_RESEARCH':
      return <BookOpen size={16} color="#059669" aria-hidden="true" />;
    default:
      return <MessageSquare size={16} color="#9333ea" aria-hidden="true" />;
  }
}

interface WhatIsNextCardsProps {
  cards: readonly NextStepSuggestionCard[];
  onAction: (card: NextStepSuggestionCard) => void;
  disabled?: boolean;
}

/** Suggested next actions returned with an assistant answer. */
export function WhatIsNextCards({ cards, onAction, disabled }: WhatIsNextCardsProps) {
  if (cards.length === 0) return null;

  return (
    <div className="what-is-next-container">
      <div className="what-next-label">
        <Sparkles size={13} color="#f59e0b" aria-hidden="true" />
        <span>What&apos;s next? (Lawyer Action Directives)</span>
      </div>

      <div className="next-cards-grid">
        {cards.map((card) => (
          <button
            key={card.id}
            type="button"
            className="next-card-item"
            disabled={disabled}
            onClick={() => onAction(card)}
          >
            <div className="card-top">
              <div className="card-icon-wrap">
                <CardIcon type={card.iconType} />
              </div>
              {card.creditCostBadge && (
                <span className="card-credit-pill">{card.creditCostBadge}</span>
              )}
            </div>
            <span className="card-main-label">{card.label}</span>
            <div className="card-bottom-action">
              <span>Proceed</span>
              <ArrowRight size={13} aria-hidden="true" />
            </div>
          </button>
        ))}
      </div>
    </div>
  );
}
