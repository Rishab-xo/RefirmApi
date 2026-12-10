export interface CaseDetails {
  title: string;
  courtName: string;
  caseNumber: string;
  cnrNumber: string;
  nextHearingDate: string | null;
  stage: string;
  hall: string;
  item: string;
  listing: 'UNVERIFIED' | 'DAILY' | 'SUPPLEMENTARY';
  source: string;
  advocate: string;
  prepared: boolean;
}
export interface TrackedCase {
  id: string;
  workspaceId: string | null;
  version: number;
  updatedAt: string;
  details: CaseDetails;
  history: {
    at: string;
    description: string;
    previousDate: string | null;
    nextDate: string | null;
    source: string;
  }[];
  deadlines: {
    id: string;
    title: string;
    due: string;
    kind: 'COURT_DIRECTION' | 'STATUTORY' | 'INTERNAL';
    done: boolean;
  }[];
}
export const listingNames = {
  UNVERIFIED: 'Date only',
  DAILY: 'Daily list',
  SUPPLEMENTARY: 'Supplementary list',
};
export const deadlineNames = {
  COURT_DIRECTION: 'Court direction',
  STATUTORY: 'Statutory',
  INTERNAL: 'Internal reminder',
};
export const emptyCase: CaseDetails = {
  title: '',
  courtName: '',
  caseNumber: '',
  cnrNumber: '',
  nextHearingDate: null,
  stage: '',
  hall: '',
  item: '',
  listing: 'UNVERIFIED',
  source: '',
  advocate: '',
  prepared: false,
};
export const dayInIndia = (date: Date) =>
  date.toLocaleDateString('en-CA', {
    timeZone: 'Asia/Kolkata',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  });
export function shiftDay(iso: string, n: number) {
  const d = new Date(iso + 'T12:00:00Z');
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
}
export function dayLabel(
  iso: string,
  options: Intl.DateTimeFormatOptions = { day: 'numeric', month: 'short' },
) {
  return new Date(iso + 'T12:00:00Z').toLocaleDateString('en-IN', { ...options, timeZone: 'UTC' });
}
