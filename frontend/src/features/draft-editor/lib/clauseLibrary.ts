import type { JSONContent } from '@tiptap/core';

export type LegalClauseCategory = 'Contracts' | 'Dispute Resolution' | 'Litigation' | 'Notices';

export interface LegalClause {
  id: string;
  title: string;
  category: LegalClauseCategory;
  summary: string;
  paragraphs: string[];
}

export const LEGAL_CLAUSE_CATEGORIES: readonly LegalClauseCategory[] = [
  'Contracts',
  'Dispute Resolution',
  'Litigation',
  'Notices',
] as const;

export const LEGAL_CLAUSES: readonly LegalClause[] = [
  {
    id: 'arbitration-act-1996',
    title: 'Arbitration Clause (1996 Act)',
    category: 'Dispute Resolution',
    summary: 'Sole arbitrator reference under the Arbitration and Conciliation Act, 1996.',
    paragraphs: [
      'Any dispute, controversy, or claim arising out of or in connection with this Agreement, including any question regarding its existence, validity, or termination, shall be referred to and finally resolved by arbitration in accordance with the Arbitration and Conciliation Act, 1996, as amended from time to time.',
      'The arbitral tribunal shall consist of a sole arbitrator mutually appointed by the Parties within thirty (30) days of a written notice invoking arbitration. The seat and venue of arbitration shall be Bengaluru, India, and the language of the arbitral proceedings shall be English.',
    ],
  },
  {
    id: 'governing-law-jurisdiction',
    title: 'Governing Law & Exclusive Jurisdiction',
    category: 'Dispute Resolution',
    summary: 'Subject to Indian law with exclusive civil court jurisdiction.',
    paragraphs: [
      'This Agreement shall be governed by, construed, and enforced in accordance with the laws of India, without regard to conflict-of-law principles.',
      'Subject to the dispute resolution mechanism set out hereinabove, the competent courts at Bengaluru, Karnataka shall have exclusive jurisdiction over all matters arising out of or relating to this Agreement.',
    ],
  },
  {
    id: 'confidentiality-nda',
    title: 'Confidentiality & Non-Disclosure',
    category: 'Contracts',
    summary: 'Protects proprietary, financial, and client information during and after term.',
    paragraphs: [
      'Each Party undertakes to keep strictly confidential all non-public commercial, technical, financial, and legal information disclosed by the other Party ("Confidential Information") and shall not disclose such Confidential Information to any third party without prior written consent.',
      'The obligations of confidentiality shall survive the expiry or earlier termination of this Agreement for a period of three (3) years, except where disclosure is mandated by applicable law or a competent court order.',
    ],
  },
  {
    id: 'force-majeure',
    title: 'Force Majeure',
    category: 'Contracts',
    summary: 'Suspends contractual performance during unforeseeable events beyond control.',
    paragraphs: [
      'Neither Party shall be liable for any failure or delay in performing its obligations under this Agreement to the extent such failure or delay is caused by an event beyond its reasonable control, including acts of God, natural disasters, epidemics, war, civil commotion, statutory lockdowns, or governmental orders ("Force Majeure Event").',
      'The affected Party shall notify the other Party in writing within seven (7) days of the occurrence of the Force Majeure Event and take commercially reasonable steps to mitigate its impact.',
    ],
  },
  {
    id: 'indemnification',
    title: 'Indemnification',
    category: 'Contracts',
    summary:
      'Mutual indemnity for breach, negligence, or third-party intellectual property claims.',
    paragraphs: [
      'Each Party ("Indemnifying Party") agrees to indemnify, defend, and hold harmless the other Party and its officers, directors, and affiliates from and against any direct losses, damages, liabilities, and reasonable legal costs arising out of: (a) material breach of its representations or obligations under this Agreement; or (b) gross negligence or wilful misconduct.',
    ],
  },
  {
    id: 'termination-cause-convenience',
    title: 'Termination for Cause & Convenience',
    category: 'Contracts',
    summary: 'Allows 30-day cure for material breach or 60-day convenience notice.',
    paragraphs: [
      'Either Party may terminate this Agreement for cause immediately upon written notice if the other Party commits a material breach and fails to cure such breach within thirty (30) days of receiving written notice specifying the breach.',
      'Additionally, either Party may terminate this Agreement without cause by providing sixty (60) days prior written notice to the other Party, without prejudice to accrued payment obligations.',
    ],
  },
  {
    id: 'ni-act-sec138-demand',
    title: 'Section 138 NI Act — 15-Day Statutory Demand',
    category: 'Notices',
    summary: 'Statutory cheque-dishonour demand notice under proviso (b) to Section 138.',
    paragraphs: [
      'Under instructions from and on behalf of my Client, you are hereby called upon in terms of proviso (b) to Section 138 of the Negotiable Instruments Act, 1881, to pay the dishonoured cheque amount of Rs. [Amount]/- within fifteen (15) days from the date of receipt of this Legal Notice.',
      'Take further notice that if you fail to make the aforesaid payment within the statutory period of fifteen (15) days, my Client shall be constrained to initiate criminal prosecution under Section 138 read with Section 142 of the Negotiable Instruments Act, 1881 before the competent Magistrate at your sole risk, cost, and consequences.',
    ],
  },
  {
    id: 'verification-affidavit',
    title: 'Verification & Affidavit Block',
    category: 'Litigation',
    summary: 'Standard Order VI Rule 15 CPC verification clause for Indian court pleadings.',
    paragraphs: [
      'VERIFICATION: I, [Deponent Name], the Petitioner / Plaintiff abovenamed, do hereby verify and declare that the contents of paragraphs 1 to [__] are true and correct to my personal knowledge and belief, and the contents of paragraphs [__] to [__] are based upon legal advice received and believed to be true. No part of this pleading is false and nothing material has been concealed therefrom.',
      'Verified at [City] on this [__] day of [Month], 2026.',
    ],
  },
];

/** Converts a LegalClause into structured Tiptap JSON nodes (H3 title + paragraphs). */
export function clauseToTiptapNodes(clause: LegalClause): JSONContent[] {
  return [
    {
      type: 'heading',
      attrs: { level: 3 },
      content: [{ type: 'text', text: clause.title }],
    },
    ...clause.paragraphs.map((paragraph) => ({
      type: 'paragraph',
      content: [{ type: 'text', text: paragraph }],
    })),
  ];
}
