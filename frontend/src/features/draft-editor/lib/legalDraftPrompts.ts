export type DraftAiCommandId =
  | 'strengthen'
  | 'make-plain'
  | 'add-detail'
  | 'add-precedent'
  | 'draft'
  | 'summarize'
  | 'review'
  | 'custom';

export type RepresentingRole = 'neutral' | 'petitioner' | 'respondent' | 'sender' | 'recipient';

export type DraftTone = 'formal-court' | 'firm-notice' | 'conciliatory' | 'plain-english';

export type DraftAiMode = 'rewrite' | 'insert' | 'analyze';

export interface CaseBundlePromptExcerpt {
  title: string;
  excerpt: string;
}

export interface BuildLegalDraftPromptInput {
  command: DraftAiCommandId;
  selectedText?: string;
  paragraphText?: string;
  documentContext?: string;
  customInstruction?: string;
  interactionKind?: 'qa';
  representingRole?: RepresentingRole;
  tone?: DraftTone;
  matterVariables?: Record<string, string>;
  caseBundle?: CaseBundlePromptExcerpt[];
}

export interface BuiltLegalDraftPrompt {
  mode: DraftAiMode;
  systemPrompt: string;
  userPrompt: string;
}

const ROLE_INSTRUCTIONS: Record<RepresentingRole, string> = {
  neutral: 'Maintain balanced, objective legal drafting neutral to both sides.',
  petitioner:
    'Advocate persuasively on behalf of the Petitioner / Plaintiff / Applicant, emphasizing maintainability, equities, and relief sought.',
  respondent:
    'Draft from the standpoint of the Respondent / Defendant, emphasizing preliminary objections, locus, limitation, denial of liability, and dismissal.',
  sender:
    'Adopt the stance of the Notice Sender / Claimant, reserving all civil and criminal remedies strictly without prejudice.',
  recipient:
    'Adopt the standpoint of the Notice Recipient, refuting unfounded allegations while preserving counter-claims and statutory defenses.',
};

const TONE_INSTRUCTIONS: Record<DraftTone, string> = {
  'formal-court':
    'Use formal Indian court-pleading diction (precise, respectful, Third-Person / "That the Petitioner submits...").',
  'firm-notice':
    'Use assertive, unambiguous statutory notice phrasing with clear demand and consequence framing.',
  conciliatory:
    'Use measured, settlement-oriented commercial phrasing without conceding core legal rights.',
  'plain-english':
    'Use crisp, modern plain English while preserving exact legal effect and statutory obligations.',
};

const COMMAND_INSTRUCTIONS: Record<DraftAiCommandId, { mode: DraftAiMode; rule: string }> = {
  strengthen: {
    mode: 'rewrite',
    rule: [
      'Sharpen legal precision, statutory framing, and persuasive force in formal Indian legal style.',
      'Do NOT invent new facts, dates, monetary amounts, party names, or case citations.',
      'Return ONLY the rewritten text—no preamble, quotes, or markdown code fences.',
    ].join(' '),
  },
  'make-plain': {
    mode: 'rewrite',
    rule: [
      'Rewrite dense legalese into clear, concise, plain English while preserving every legal right, duty, and timeline.',
      'Do NOT fabricate facts or drop operative conditions.',
      'Return ONLY the rewritten text—no preamble or markdown fences.',
    ].join(' '),
  },
  'add-detail': {
    mode: 'rewrite',
    rule: [
      'Expand the passage with structured legal grounds, material particulars, and sub-clauses.',
      'Whenever specific factual details (dates, amounts, document numbers, addresses) are missing, use explicit [bracketed placeholders]—never invent facts.',
      'Return ONLY the expanded text—no preamble or markdown fences.',
    ].join(' '),
  },
  'add-precedent': {
    mode: 'rewrite',
    rule: [
      'Strengthen the legal proposition by weaving in established Indian Supreme Court or High Court principles and well-known landmark precedents supporting the point.',
      'Tag EVERY case citation inline with `[VERIFY CITATION]` right beside it so the lawyer verifies it before filing.',
      'Do NOT invent obscure citations. Return ONLY the revised legal text—no preamble or markdown fences.',
    ].join(' '),
  },
  draft: {
    mode: 'insert',
    rule: [
      'Draft the requested Indian legal clause, pleading paragraph, or notice section cleanly and completely.',
      'Use `[bracketed placeholders]` for any missing matter particulars.',
      'Return ONLY the drafted legal prose—no preamble, commentary, or markdown fences.',
    ].join(' '),
  },
  summarize: {
    mode: 'analyze',
    rule: [
      'Produce a concise, structured legal brief with clear bulleted sections:',
      '1. Key Facts',
      '2. Core Legal Issues & Statutory Provisions',
      '3. Relief / Demand Sought',
      '4. Critical Deadlines / Limitation / Compliance Risks',
      'Highlight any missing details rather than guessing.',
    ].join('\n'),
  },
  review: {
    mode: 'analyze',
    rule: [
      'Audit the draft critically from an Indian litigation & contract-review lens:',
      '- Identify legal ambiguities, missing statutory essentials (e.g., BNS / BNSS / BSA 2023, CPC, Contract Act, NI Act s.138 where applicable), one-sided risks, and jurisdictional/limitation gaps.',
      '- Provide concrete, actionable redline recommendations for each issue.',
    ].join('\n'),
  },
  custom: {
    mode: 'rewrite',
    rule: [
      'Execute the lawyer’s custom instruction faithfully within Indian legal drafting norms.',
      'Do NOT fabricate facts or case citations.',
    ].join(' '),
  },
};

export function inferModeForCommand(
  command: DraftAiCommandId,
  hasSelection: boolean,
  interactionKind?: 'qa',
): DraftAiMode {
  if (command === 'summarize' || command === 'review') return 'analyze';
  if (command === 'draft') return 'insert';
  if (command === 'custom') {
    if (interactionKind === 'qa') return 'analyze';
    return hasSelection ? 'rewrite' : 'insert';
  }
  return 'rewrite';
}

const MAX_CASE_BUNDLE_CHARS = 12_000;

function escapePromptDelimiters(raw: string): string {
  return raw.replace(/"""/g, "'''");
}

function formatMatterGroundingSection(
  matterVariables?: Record<string, string>,
  caseBundle?: CaseBundlePromptExcerpt[],
): string {
  const parts: string[] = [];

  if (matterVariables) {
    const entries = Object.entries(matterVariables)
      .map(([k, v]) => [k.trim(), v.trim()] as const)
      .filter(([k, v]) => Boolean(k && v));
    if (entries.length > 0) {
      parts.push(`Matter Particulars:\n${entries.map(([k, v]) => `- ${k}: ${v}`).join('\n')}`);
    }
  }

  if (caseBundle && caseBundle.length > 0) {
    let remaining = MAX_CASE_BUNDLE_CHARS;
    const bundleLines: string[] = [];
    for (const item of caseBundle) {
      if (remaining <= 80) break;
      const cleanTitle = escapePromptDelimiters(item.title.trim() || 'Case Document');
      const cleanExcerpt = escapePromptDelimiters(item.excerpt.trim().slice(0, remaining));
      if (!cleanExcerpt) continue;
      bundleLines.push(`[Source: ${cleanTitle}]\n${cleanExcerpt}`);
      remaining -= cleanExcerpt.length;
    }
    if (bundleLines.length > 0) {
      parts.push(`Case Bundle Extracts:\n${bundleLines.join('\n\n')}`);
    }
  }

  return parts.join('\n\n');
}

export function buildLegalDraftPrompt(input: BuildLegalDraftPromptInput): BuiltLegalDraftPrompt {
  const role = input.representingRole ?? 'neutral';
  const tone = input.tone ?? 'formal-court';
  const spec = COMMAND_INSTRUCTIONS[input.command];
  const hasSelection = Boolean(input.selectedText?.trim());
  const mode =
    input.command === 'custom'
      ? inferModeForCommand('custom', hasSelection, input.interactionKind)
      : spec.mode;

  const groundingText = formatMatterGroundingSection(input.matterVariables, input.caseBundle);

  const systemParts = [
    'You are Refirm AI, a senior Indian legal drafting & litigation assistant.',
    ROLE_INSTRUCTIONS[role],
    TONE_INSTRUCTIONS[tone],
    spec.rule,
  ];

  if (groundingText) {
    systemParts.push(
      'GROUNDING RULE: Strictly ground all facts, dates, party names, case numbers, and monetary amounts in the provided Matter Particulars and Case Bundle Extracts. Never invent absent facts; use [bracketed placeholders] when a fact is missing.',
    );
  }

  if (input.command === 'custom') {
    systemParts.push(
      mode === 'analyze'
        ? 'Answer the lawyer’s question concisely based strictly on the provided draft and Case Bundle.'
        : mode === 'rewrite'
          ? 'Return ONLY the revised passage replacing the target text—no preamble or markdown fences.'
          : 'Return ONLY the drafted legal text ready for insertion—no preamble or markdown fences.',
    );
  }

  const targetText = escapePromptDelimiters(
    input.selectedText?.trim() || input.paragraphText?.trim() || '',
  );
  const contextSnippet = escapePromptDelimiters(
    input.documentContext?.trim().slice(0, 12_000) || '',
  );

  const userLines: string[] = [];
  if (groundingText) {
    userLines.push(groundingText);
  }
  if (input.customInstruction?.trim()) {
    userLines.push(`Instruction: ${escapePromptDelimiters(input.customInstruction.trim())}`);
  }
  if (targetText && mode !== 'analyze') {
    userLines.push(`Target Text:\n"""\n${targetText}\n"""`);
  }
  if (mode === 'analyze') {
    const analysisSource = contextSnippet || targetText;
    userLines.push(`Document / Passage to Analyze:\n"""\n${analysisSource}\n"""`);
  } else if (contextSnippet) {
    userLines.push(
      `Surrounding Document Context (for continuity only):\n"""\n${contextSnippet}\n"""`,
    );
  }

  if (userLines.length === 0) {
    userLines.push('Draft a concise formal Indian legal clause appropriate for this document.');
  }

  return {
    mode,
    systemPrompt: systemParts.join('\n\n'),
    userPrompt: userLines.join('\n\n'),
  };
}
