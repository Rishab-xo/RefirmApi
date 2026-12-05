import { workspaceHref } from '@/lib/workspaces/view';

export interface RioNavItem {
  id: string;
  label: string;
  description: string;
  href: (workspaceId: string | null) => string;
  keywords: readonly string[];
}

export interface RioHelpTopic {
  id: string;
  question: string;
  answer: string;
  actionLabel?: string;
  actionHref?: (workspaceId: string | null) => string;
  keywords: readonly string[];
}

export const RIO_NAV_ITEMS: readonly RioNavItem[] = [
  {
    id: 'matters',
    label: 'Matters',
    description: 'View all saved case matters, facts, and linked files.',
    href: (id) => workspaceHref(id, 'matter'),
    keywords: ['matter', 'matters', 'case project', 'hub'],
  },
  {
    id: 'case-tracking',
    label: 'Case Tracking',
    description: 'Track CNR court cases, next hearing dates, and orders.',
    href: (id) => workspaceHref(id, 'case-tracking'),
    keywords: ['case tracking', 'tracking', 'hearing', 'hearings', 'cnr', 'court date'],
  },
  {
    id: 'documents',
    label: 'Documents',
    description: 'Upload PDFs and review extracted insights and clauses.',
    href: (id) => workspaceHref(id, 'documents'),
    keywords: ['document', 'documents', 'pdf', 'upload', 'review doc'],
  },
  {
    id: 'templates',
    label: 'Templates',
    description: 'Draft from verified templates and your custom particulars.',
    href: (id) => workspaceHref(id, 'drafting'),
    keywords: ['template', 'templates', 'drafting', 'draft', 'pleading'],
  },
  {
    id: 'intake',
    label: 'Intake',
    description: 'Run a two-pass statutory assessment from client facts.',
    href: () => '/intake',
    keywords: ['intake', 'triage', 'client dispute', 'assessment'],
  },
  {
    id: 'arguments',
    label: 'Arguments',
    description: 'Build hearing pitch sheets and test counter-arguments.',
    href: (id) => workspaceHref(id, 'free-arguments'),
    keywords: ['argument', 'arguments', 'hearing prep', 'studio'],
  },
  {
    id: 'judgments',
    label: 'Judgments',
    description: 'Search 35,000+ verified Supreme Court precedents.',
    href: () => '/judgments',
    keywords: ['judgment', 'judgments', 'precedent', 'precedents', 'scc', 'case law'],
  },
  {
    id: 'acts',
    label: 'Acts',
    description: 'Browse Indian Bare Acts and IPC/CrPC/IEA to BNS/BNSS/BSA.',
    href: () => '/acts',
    keywords: ['act', 'acts', 'bns', 'bnss', 'bsa', 'ipc', 'crpc', 'statute', 'law'],
  },
];

export const RIO_HELP_TOPICS: readonly RioHelpTopic[] = [
  {
    id: 'track-cnr',
    question: 'How do I track a CNR court case?',
    answer:
      'Open **Case Tracking**, choose a Matter, and add the 16-character CNR number or case details. REFIRM keeps upcoming hearing dates, court forum info, and status updates synced to that matter.',
    actionLabel: 'Open Case Tracking',
    actionHref: (id) => workspaceHref(id, 'case-tracking'),
    keywords: ['track', 'cnr', 'hearing date', 'ecourts'],
  },
  {
    id: 'arguments-studio',
    question: 'How does Courtroom Arguments Studio work?',
    answer:
      '**Arguments Studio** structures your factual propositions, links supporting statutes & precedents, and surfaces anticipated counter-arguments for your Petitioner or Respondent perspective before you step into court.',
    actionLabel: 'Open Arguments Studio',
    actionHref: (id) => workspaceHref(id, 'free-arguments'),
    keywords: ['arguments studio', 'courtroom arguments', 'counter argument'],
  },
  {
    id: 'credits-pro',
    question: 'Explain credits & Pro plan',
    answer:
      'Your workspace currently runs with **trial preview access** so you can research, draft, and review matters freely. **REFIRM Pro** will introduce expanded team chambers, priority research quotas, and automated court tracking.',
    keywords: ['credit', 'credits', 'pro plan', 'upgrade', 'billing', 'pricing'],
  },
  {
    id: 'report-support',
    question: 'Report an issue / Contact support',
    answer:
      'To report an issue or share feedback, email **support@refirm.in** with the route/tab name and a brief description (avoid pasting confidential client PDFs). We typically respond within one business day.',
    keywords: ['report', 'issue', 'bug', 'support', 'contact', 'help desk'],
  },
];

export type RioLocalMatch =
  | {
      kind: 'new-matter';
      title: string;
      description: string;
      actionLabel: string;
    }
  | {
      kind: 'nav';
      title: string;
      description: string;
      href: string;
      actionLabel: string;
    }
  | {
      kind: 'help';
      answer: string;
      actionLabel?: string;
      actionHref?: string;
    };

const NAV_VERB_RE = /\b(open|go to|take me to|jump to|navigate|show|visit|start|create|new)\b/i;

/**
 * Matches clear client-side navigation intents and built-in help questions so Rio
 * answers instantaneously without touching the backend for navigation or FAQ help.
 */
export function matchRioLocalIntent(
  rawText: string,
  activeWorkspaceId: string | null,
): RioLocalMatch | null {
  const normalized = rawText.trim().toLowerCase();
  if (!normalized) return null;

  // Create matter intent
  if (/\b(create|new|open a)\s+(new\s+)?matter\b/i.test(normalized)) {
    return {
      kind: 'new-matter',
      title: 'Create a New Matter',
      description: 'Start a structured Case Project with party perspective and client details.',
      actionLabel: 'New Matter',
    };
  }

  // Exact match on built-in quick help prompts or short help phrases
  for (const topic of RIO_HELP_TOPICS) {
    if (
      normalized === topic.question.toLowerCase() ||
      topic.keywords.some((kw) => normalized.includes(kw))
    ) {
      return {
        kind: 'help',
        answer: topic.answer,
        actionLabel: topic.actionLabel,
        actionHref: topic.actionHref?.(activeWorkspaceId),
      };
    }
  }

  // Direct navigation intent (explicit nav verb OR short 1-3 word section command)
  const wordCount = normalized.split(/\s+/).length;
  const hasNavVerb = NAV_VERB_RE.test(normalized);
  if (hasNavVerb || wordCount <= 3) {
    if (/^(home|workspace home|go home)$/.test(normalized)) {
      return {
        kind: 'nav',
        title: 'Workspace Home',
        description: 'Return to your central composer, Quick Actions, and Workspace at a Glance.',
        href: '/workspaces?tab=home',
        actionLabel: 'Open Home',
      };
    }

    for (const item of RIO_NAV_ITEMS) {
      if (item.keywords.some((kw) => new RegExp(`\\b${kw}\\b`, 'i').test(normalized))) {
        return {
          kind: 'nav',
          title: item.label,
          description: item.description,
          href: item.href(activeWorkspaceId),
          actionLabel: `Open ${item.label}`,
        };
      }
    }
  }

  return null;
}
