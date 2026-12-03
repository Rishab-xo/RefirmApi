/**
 * Judgments Library static configuration and URL filter state.
 *
 * Filters live in the URL so results are shareable and survive refresh/back.
 * Every value read from the URL is validated against an allow-list or a strict
 * pattern before it is used or sent to the API.
 */

export interface CourtOption {
  code: string;
  name: string;
  shortName: string;
  /** Number of judgments available; only meaningful when `active`. */
  count: number;
  active: boolean;
}

export const COURTS: readonly CourtOption[] = [
  {
    code: 'SC',
    name: 'Supreme Court of India',
    shortName: 'Supreme Court',
    count: 35415,
    active: true,
  },
  {
    code: 'BOM_HC',
    name: 'High Court of Bombay',
    shortName: 'Bombay HC',
    count: 0,
    active: false,
  },
  { code: 'DEL_HC', name: 'High Court of Delhi', shortName: 'Delhi HC', count: 0, active: false },
  {
    code: 'ALL_HC',
    name: 'High Court of Allahabad',
    shortName: 'Allahabad HC',
    count: 0,
    active: false,
  },
  {
    code: 'CAL_HC',
    name: 'High Court of Calcutta',
    shortName: 'Calcutta HC',
    count: 0,
    active: false,
  },
  {
    code: 'MAD_HC',
    name: 'High Court of Madras',
    shortName: 'Madras HC',
    count: 0,
    active: false,
  },
  {
    code: 'KAR_HC',
    name: 'High Court of Karnataka',
    shortName: 'Karnataka HC',
    count: 0,
    active: false,
  },
  {
    code: 'GUJ_HC',
    name: 'High Court of Gujarat',
    shortName: 'Gujarat HC',
    count: 0,
    active: false,
  },
  {
    code: 'PH_HC',
    name: 'High Court of Punjab & Haryana',
    shortName: 'Punjab & Haryana HC',
    count: 0,
    active: false,
  },
];

export interface DomainOption {
  id: string;
  label: string;
  count: number;
}

export const DOMAINS: readonly DomainOption[] = [
  { id: 'ALL', label: 'All Domains', count: 35415 },
  { id: 'CRIMINAL', label: 'Criminal Law', count: 7686 },
  { id: 'CIVIL_PROPERTY', label: 'Civil & Property', count: 7405 },
  { id: 'CONSTITUTIONAL', label: 'Constitutional', count: 5575 },
  { id: 'EMPLOYMENT', label: 'Service & Labor', count: 4876 },
  { id: 'TAXATION', label: 'Taxation & Revenue', count: 4080 },
  { id: 'CORPORATE', label: 'Corporate & Commercial', count: 1942 },
  { id: 'ENVIRONMENTAL', label: 'Environmental', count: 850 },
  { id: 'FAMILY', label: 'Family & Matrimonial', count: 758 },
  { id: 'TENANCY', label: 'Tenancy & Rent', count: 735 },
  { id: 'BANKING', label: 'Banking & IBC', count: 729 },
  { id: 'CONSUMER', label: 'Consumer Protection', count: 548 },
  { id: 'CYBER', label: 'Cyber & IT', count: 142 },
  { id: 'IP', label: 'Intellectual Property', count: 89 },
];

export const DEFAULT_COURT = 'SC';
export const DEFAULT_DOMAIN = 'ALL';
export const ALL_ISSUES = 'all';
export const MAX_QUERY_LENGTH = 200;
export const RESULTS_LIMIT = 30;

export interface LibraryFilters {
  court: string;
  domain: string;
  topic: string;
  issue: string;
  q: string;
}

const SLUG_RE = /^[a-z0-9][a-z0-9_-]{0,99}$/i;

function pickAllowed(value: string | null, allowed: readonly string[], fallback: string): string {
  return value !== null && allowed.includes(value) ? value : fallback;
}

function pickSlug(value: string | null, fallback: string): string {
  return value !== null && SLUG_RE.test(value) ? value : fallback;
}

export function sanitizeQuery(value: string | null | undefined): string {
  return (value ?? '').replace(/\s+/g, ' ').trim().slice(0, MAX_QUERY_LENGTH);
}

export function parseLibraryFilters(params: Pick<URLSearchParams, 'get'>): LibraryFilters {
  return {
    court: pickAllowed(
      params.get('court'),
      COURTS.map((c) => c.code),
      DEFAULT_COURT,
    ),
    domain: pickAllowed(
      params.get('domain'),
      DOMAINS.map((d) => d.id),
      DEFAULT_DOMAIN,
    ),
    topic: pickSlug(params.get('topic'), ''),
    issue: pickSlug(params.get('issue'), ALL_ISSUES),
    q: sanitizeQuery(params.get('q')),
  };
}

/** Returns `?…` (or an empty string) with only non-default filters. */
export function serializeLibraryFilters(filters: LibraryFilters): string {
  const params = new URLSearchParams();
  if (filters.court !== DEFAULT_COURT) params.set('court', filters.court);
  if (filters.domain !== DEFAULT_DOMAIN) params.set('domain', filters.domain);
  if (filters.topic) params.set('topic', filters.topic);
  if (filters.issue !== ALL_ISSUES) params.set('issue', filters.issue);
  if (filters.q) params.set('q', filters.q);
  const qs = params.toString();
  return qs ? `?${qs}` : '';
}

export function findCourt(code: string): CourtOption {
  return COURTS.find((c) => c.code === code) ?? (COURTS[0] as CourtOption);
}

export function findDomain(id: string): DomainOption {
  return DOMAINS.find((d) => d.id === id) ?? (DOMAINS[0] as DomainOption);
}

/** Formats an `ACT:SECTION` tuple for display, e.g. `CrPC:439` → `CrPC § 439`. */
export function formatActSectionTuple(tuple: string): string {
  return tuple.replace(':', ' § ');
}

// ─── "Back to library" memory ─────────────────────────────────────────────
// Remembers the last library filters (per browser tab) so the reader's back
// button restores the exact search. Only validated, re-serialized filters are
// stored, so the stored value can never become an arbitrary redirect target.

const LAST_SEARCH_KEY = 'refirm:judgments:last-search';

export function rememberLibraryFilters(filters: LibraryFilters): void {
  try {
    sessionStorage.setItem(LAST_SEARCH_KEY, serializeLibraryFilters(filters));
  } catch {
    // Storage may be unavailable (private mode); the back link then falls back to the default view.
  }
}

export function getLibraryHref(): string {
  try {
    const stored = sessionStorage.getItem(LAST_SEARCH_KEY);
    if (stored) {
      return `/judgments${serializeLibraryFilters(parseLibraryFilters(new URLSearchParams(stored)))}`;
    }
  } catch {
    // Ignore unavailable storage.
  }
  return '/judgments';
}

// ─── Reader anchor in the URL ─────────────────────────────────────────────

const MAX_ANCHOR_LENGTH = 1000;

export function judgmentHref(
  authorityId: string,
  anchor?: { anchorQuote?: string | null; paraRef?: string | null } | null,
): string {
  const params = new URLSearchParams();
  if (anchor?.anchorQuote) params.set('quote', anchor.anchorQuote.slice(0, MAX_ANCHOR_LENGTH));
  if (anchor?.paraRef) params.set('para', anchor.paraRef.slice(0, 100));
  const qs = params.toString();
  return `/judgments/${encodeURIComponent(authorityId)}${qs ? `?${qs}` : ''}`;
}
