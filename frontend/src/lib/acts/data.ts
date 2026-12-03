/** Static reference content for the Acts page (no backend endpoint exists for acts yet). */

export const JUMP_ACTS = [
  'IPC',
  'CrPC',
  'CPC',
  'Motor Vehicles Act',
  'NI Act',
  'Hindu Marriage Act',
  'Constitution of India',
  'Income Tax Act',
  'Limitation Act',
  'Companies Act',
  'Transfer of Property Act',
  'Indian Evidence Act',
  'Specific Relief Act',
  'CPA',
] as const;

export interface CriminalCode {
  code: string;
  title: string;
  description: string;
}

export const NEW_CRIMINAL_CODES: readonly CriminalCode[] = [
  {
    code: 'BNS',
    title: 'Bharatiya Nyaya Sanhita, 2023 (BNS)',
    description:
      '358 sections in 20 chapters, each with the IPC section it replaced and the judgments decided under it.',
  },
  {
    code: 'BNSS',
    title: 'Bharatiya Nagarik Suraksha Sanhita, 2023 (BNSS)',
    description:
      '531 sections in 39 chapters, each with the CrPC section it replaced and the judgments decided under it.',
  },
  {
    code: 'BSA',
    title: 'Bharatiya Sakshya Adhiniyam, 2023 (BSA)',
    description:
      '170 sections in 12 chapters, each with the Evidence Act section it replaced and the judgments decided under it.',
  },
];

export interface IpcSection {
  sec: string;
  bnsEq: string;
  title: string;
  desc: string;
}

/** Number of sections shown before "Show all". */
export const PREVIEW_SECTION_COUNT = 8;

export const IPC_SECTIONS: readonly IpcSection[] = [
  {
    sec: 'Section 302',
    bnsEq: 'BNS 103',
    title: 'Punishment for murder',
    desc: 'Death or imprisonment for life, and shall also be liable to fine.',
  },
  {
    sec: 'Section 34',
    bnsEq: 'BNS 3(5)',
    title: 'Acts done by several persons in furtherance of common intention',
    desc: 'Each of such persons is liable for that act in the same manner as if it were done by him alone.',
  },
  {
    sec: 'Section 323',
    bnsEq: 'BNS 115',
    title: 'Punishment for voluntarily causing hurt',
    desc: 'Imprisonment of either description for a term which may extend to one year, or with fine.',
  },
  {
    sec: 'Section 307',
    bnsEq: 'BNS 109',
    title: 'Attempt to murder',
    desc: 'Imprisonment of either description for a term which may extend to ten years, and fine.',
  },
  {
    sec: 'Section 324',
    bnsEq: 'BNS 118',
    title: 'Voluntarily causing hurt by dangerous weapons or means',
    desc: 'Instruments for shooting, stabbing or cutting, or any instrument which used as a weapon of offence is likely to cause death.',
  },
  {
    sec: 'Section 147',
    bnsEq: 'BNS 191(2)',
    title: 'Punishment for rioting',
    desc: 'Imprisonment of either description for a term which may extend to two years, or with fine.',
  },
  {
    sec: 'Section 149',
    bnsEq: 'BNS 190',
    title: 'Unlawful assembly — common object',
    desc: 'Every person who, at the time of committing that offence, is a member of the same assembly, is guilty of that offence.',
  },
  {
    sec: 'Section 148',
    bnsEq: 'BNS 191(3)',
    title: 'Rioting, armed with deadly weapon',
    desc: 'Guilty of rioting, being armed with a deadly weapon or with anything which used as a weapon of offence is likely to cause death.',
  },
  {
    sec: 'Section 420',
    bnsEq: 'BNS 318(4)',
    title: 'Cheating and dishonestly inducing delivery of property',
    desc: 'Imprisonment for a term which may extend to seven years, and shall also be liable to fine.',
  },
  {
    sec: 'Section 406',
    bnsEq: 'BNS 316',
    title: 'Punishment for criminal breach of trust',
    desc: 'Imprisonment of either description for a term which may extend to three years, or with fine.',
  },
  {
    sec: 'Section 506',
    bnsEq: 'BNS 351',
    title: 'Punishment for criminal intimidation',
    desc: 'Imprisonment of either description for a term which may extend to two years, or with fine.',
  },
  {
    sec: 'Section 376',
    bnsEq: 'BNS 64',
    title: 'Punishment for rape',
    desc: 'Rigorous imprisonment for a term which shall not be less than ten years, but which may extend to imprisonment for life.',
  },
];
