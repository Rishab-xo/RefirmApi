/**
 * Types mirroring the Spring Boot DTOs in
 * `com.app.refirm.inspector.dto.JudgmentLibraryDTOs` and `InspectorDTOs`.
 * Keep these in sync with the backend records.
 */

export type GoodLawStatus = 'GOOD_LAW' | 'POTENTIALLY_OVERRULED' | (string & {});

export type TreatmentType =
  'CITED' | 'SIMILAR' | 'OVERRULED' | 'PER_INCURIAM' | 'DISTINGUISHED' | (string & {});

export interface TopicSummaryItem {
  topicSlug: string;
  title: string;
  subtitle: string | null;
  primaryDomain: string | null;
  totalJudgments: number;
  supremeCourtJudgments: number;
}

export interface IssuePillCount {
  issueSlug: string;
  label: string;
  count: number;
}

export interface JudgmentAuthorityCard {
  authorityId: string;
  caseTitle: string;
  courtName: string | null;
  judgmentDate: string | null;
  primaryCitation: string | null;
  equivalentCitations: string[];
  sourceType: string | null;
  sourceDocumentId: string | null;
  snippetInDraft: string | null;
  paragraphNumberInDraft: number | null;
  summary: string | null;
  keyPropositions: string[];
  savedToMatter: boolean;
  citedByCount: number;
  actSectionTuples: string[];
  decisionYear: number;
  goodLawStatus: GoodLawStatus;
  overruledByAuthorityId: string | null;
}

export interface TopicDetailResponse {
  topicSlug: string;
  title: string;
  subtitle: string | null;
  primaryDomain: string | null;
  statutoryBannerTitle: string | null;
  statutoryBannerNote: string | null;
  issuePills: IssuePillCount[];
  judgments: JudgmentAuthorityCard[];
}

export interface JudgmentSearchResponse {
  query: string | null;
  totalResults: number;
  results: JudgmentAuthorityCard[];
}

export interface IracBrief {
  facts: string;
  issuesFramed: string[];
  provisionsCited: string[];
  ratioDecidendi: string;
  finalOrderHeld: string;
}

export interface DrawerPage {
  pageNumber: number;
  pageMarkdown: string;
  highlightedRatioPassages: string[];
}

export interface InAppJudgmentDrawerResponse {
  authorityId: string;
  caseTitle: string | null;
  primaryCitation: string | null;
  equivalentCitations: string[];
  iracBrief: IracBrief | null;
  fullTextPages: DrawerPage[];
}

export interface RelatedJudgmentItem {
  authorityId: string;
  caseTitle: string;
  decisionYear: number | null;
  courtCode: string | null;
  primaryCitation: string | null;
  benchCount: number | null;
  isConstitutionBench: boolean;
  citedByCount: number;
  goodLawStatus: GoodLawStatus | null;
  overruledByAuthorityId: string | null;
  treatmentType: TreatmentType | null;
  treatmentSnippet: string | null;
  substantiveReason: string | null;
  paraRef: string | null;
  anchorQuote: string | null;
  twoLineRatio: string | null;
  sharedTuples: string[];
  similarityScore: number | null;
}

export interface RelatedJudgmentsResponse {
  authorityId: string;
  citedByCount: number;
  reliesOnCount: number;
  negativeTreatmentCount: number;
  reliesOnNegativeCount: number;
  citedBy: RelatedJudgmentItem[];
  reliesOn: RelatedJudgmentItem[];
  similarCases: RelatedJudgmentItem[];
}

export type CitationDirection = 'CITED_BY' | 'RELIES_ON';
export type CitationTreatmentFilter = 'ALL' | 'NEGATIVE';

export interface RelatedCitationPageResponse {
  authorityId: string;
  direction: CitationDirection;
  treatment: CitationTreatmentFilter;
  totalCount: number;
  offset: number;
  limit: number;
  hasMore: boolean;
  items: RelatedJudgmentItem[];
}

/** A location inside a judgment to scroll to and highlight. */
export interface JudgmentAnchor {
  anchorQuote?: string | null;
  paraRef?: string | null;
}
