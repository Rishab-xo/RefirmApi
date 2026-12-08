import { ArrowRight, BookOpen, FileText, MessageSquare, Sparkles } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { AdvocacyIcon } from '@/components/ui/RefirmIcons';
import type { NextStepSuggestionCard } from '@/lib/workspaces/types';

function CardIcon({ type }: { type: NextStepSuggestionCard['iconType'] }) {
  switch (type) {
    case 'DRAFT':
      return <FileText size={16} className="text-accent-600" aria-hidden="true" />;
    case 'ARGS':
      return <AdvocacyIcon size={16} className="text-warning-700" aria-hidden="true" />;
    case 'BOOK_RESEARCH':
      return <BookOpen size={16} className="text-success-700" aria-hidden="true" />;
    default:
      return <MessageSquare size={16} className="text-accent-600" aria-hidden="true" />;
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
    <div className="flex flex-col gap-3 border-t border-gray-100 pt-4">
      <div className="flex items-center gap-1.5 text-xs font-semibold tracking-wider text-gray-500 uppercase">
        <Sparkles size={14} className="text-accent-600" aria-hidden="true" />
        <span>Suggested next steps</span>
      </div>

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        {cards.map((card) => (
          <button
            key={card.id}
            type="button"
            className="card card-interactive flex flex-col gap-2.5 p-4 text-left disabled:cursor-not-allowed disabled:opacity-50"
            disabled={disabled}
            onClick={() => onAction(card)}
          >
            <div className="flex w-full items-center justify-between gap-2">
              <div className="inline-flex h-8 w-8 items-center justify-center rounded-md bg-gray-100">
                <CardIcon type={card.iconType} />
              </div>
              {card.creditCostBadge && <Badge variant="accent">{card.creditCostBadge}</Badge>}
            </div>
            <span className="text-sm leading-snug font-semibold text-gray-900">{card.label}</span>
            <div className="mt-auto flex items-center gap-1 text-xs font-semibold text-accent-600">
              <span>Proceed</span>
              <ArrowRight size={12} aria-hidden="true" />
            </div>
          </button>
        ))}
      </div>
    </div>
  );
}
