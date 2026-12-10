'use client';

import { Check, ChevronDown, FileSpreadsheet, Loader2, Search, ShieldCheck, X } from 'lucide-react';
import { useEffect, useId, useMemo, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { Button } from '@/components/ui/Button';
import { Field, Input } from '@/components/ui/Field';
import {
  AdvocacyIcon,
  MatterDossierIcon,
  PrecedentScaleIcon,
  StatutePillarIcon,
} from '@/components/ui/RefirmIcons';
import { cn } from '@/lib/cn';
import type { WorkspaceSummaryItem } from '@/lib/workspaces/types';

export type CourtPortalId =
  | 'SUPREME_COURT'
  | 'HIGH_COURT'
  | 'DISTRICT_COURT'
  | 'NCLT'
  | 'CONSUMER'
  | 'GSTAT'
  | 'OTHER_TRIBUNALS';

export type CaseSearchMode = 'cnr' | 'case-number';

export interface CourtLookupPayload {
  workspaceId: string;
  courtPortal: CourtPortalId;
  tribunalName: string | null;
  searchMode: CaseSearchMode;
  cnrNumber: string | null;
  bench: string | null;
  caseType: string | null;
  caseNumber: string | null;
  caseYear: string | null;
}

export interface FetchedCourtCaseData {
  caseTitle?: string | null;
  courtName?: string | null;
  caseType?: string | null;
  nextHearingDate?: string | null;
  stage?: string | null;
  cnrNumber?: string | null;
}

export interface SaveTrackedCasePayload extends CourtLookupPayload {
  caseTitle: string | null;
  courtName: string | null;
  nextHearingDate: string | null;
  stage: string | null;
}

interface CourtPortalSpec {
  id: CourtPortalId;
  label: string;
  subtitle: string;
  supportsCnr: boolean;
  defaultSearchMode: CaseSearchMode;
  benches: readonly string[];
  caseTypes: readonly string[];
  caseTypeHint: string;
  icon: ReactNode;
}

const OTHER_TRIBUNAL_LIST = [
  'NCLAT',
  'DRT',
  'CAT',
  'CESTAT',
  'TDSAT',
  'SAT',
  'UP Revenue',
  'RERA',
] as const;

const COURT_PORTALS: readonly CourtPortalSpec[] = [
  {
    id: 'SUPREME_COURT',
    label: 'Supreme Court',
    subtitle: 'SCI Case Status',
    supportsCnr: false,
    defaultSearchMode: 'case-number',
    benches: ['Supreme Court of India (New Delhi)'],
    caseTypes: [
      'Special Leave Petition (Civil)',
      'Special Leave Petition (Criminal)',
      'Writ Petition (Civil)',
      'Writ Petition (Criminal)',
      'Civil Appeal',
      'Criminal Appeal',
      'Transfer Petition (Civil)',
      'Review Petition',
    ],
    caseTypeHint: 'e.g. Special Leave Petition (Civil) or Writ Petition (Civil).',
    icon: <PrecedentScaleIcon size={16} aria-hidden="true" />,
  },
  {
    id: 'HIGH_COURT',
    label: 'High Court',
    subtitle: 'eCourts HC',
    supportsCnr: true,
    defaultSearchMode: 'cnr',
    benches: [
      'Bombay High Court',
      'Delhi High Court',
      'Karnataka High Court',
      'Madras High Court',
      'Calcutta High Court',
      'Gujarat High Court',
      'Allahabad High Court',
      'Punjab & Haryana High Court',
      'Rajasthan High Court',
      'Kerala High Court',
      'Telangana High Court',
      'Madhya Pradesh High Court',
    ],
    caseTypes: [
      'Writ Petition (Civil)',
      'Writ Petition (Criminal)',
      'Civil Appeal',
      'Criminal Appeal',
      'Commercial Appeal',
      'Arbitration Petition',
      'Bail Application',
      'Company Appeal',
    ],
    caseTypeHint: 'e.g. Writ Petition (Civil) or Commercial Appeal.',
    icon: <StatutePillarIcon size={16} aria-hidden="true" />,
  },
  {
    id: 'DISTRICT_COURT',
    label: 'District Court',
    subtitle: 'eCourts DC',
    supportsCnr: true,
    defaultSearchMode: 'cnr',
    benches: [
      'Delhi District Courts',
      'Mumbai City Civil & Sessions',
      'Bengaluru City Civil Court',
      'Pune District & Sessions Court',
      'Chennai District Courts',
      'Gurugram District Court',
      'Gautam Budh Nagar (Noida)',
      'Jaipur District Court',
      'Ahmedabad City Civil Court',
    ],
    caseTypes: [
      'Civil Suit (CS)',
      'Commercial Suit',
      'Criminal Case (CC)',
      'NI Act Sec. 138 Complaint',
      'Execution Petition',
      'Arbitration Application',
      'Civil Appeal / Revision',
    ],
    caseTypeHint: 'e.g. Commercial Suit or NI Act Sec. 138 Complaint.',
    icon: <MatterDossierIcon size={16} aria-hidden="true" />,
  },
  {
    id: 'NCLT',
    label: 'NCLT',
    subtitle: 'nclt.gov.in',
    supportsCnr: false,
    defaultSearchMode: 'case-number',
    benches: [
      'Principal Bench (New Delhi)',
      'Mumbai Bench',
      'Bengaluru Bench',
      'Chennai Bench',
      'Kolkata Bench',
      'Ahmedabad Bench',
      'Hyderabad Bench',
      'Chandigarh Bench',
      'Allahabad Bench',
      'Jaipur Bench',
      'Kochi Bench',
    ],
    caseTypes: [
      'Company Petition IB (IBC)',
      'Company Petition (Companies Act)',
      'Interlocutory Application (IA)',
      'Miscellaneous Application (MA)',
      'Company Appeal',
      'Transfer Petition',
    ],
    caseTypeHint: 'e.g. Company Petition IB (IBC) for insolvency matters.',
    icon: <AdvocacyIcon size={16} aria-hidden="true" />,
  },
  {
    id: 'CONSUMER',
    label: 'Consumer',
    subtitle: 'e-Jagriti',
    supportsCnr: true,
    defaultSearchMode: 'case-number',
    benches: [
      'NCDRC (National Commission)',
      'Delhi SCDRC',
      'Maharashtra SCDRC',
      'Karnataka SCDRC',
      'Tamil Nadu SCDRC',
      'District Consumer Commission (Central)',
    ],
    caseTypes: [
      'Consumer Complaint (CC)',
      'First Appeal (FA)',
      'Revision Petition (RP)',
      'Execution Application (EA)',
    ],
    caseTypeHint: 'e.g. Consumer Complaint (CC) or First Appeal (FA).',
    icon: <ShieldCheck size={16} aria-hidden="true" />,
  },
  {
    id: 'GSTAT',
    label: 'GSTAT',
    subtitle: 'gstat.gov.in',
    supportsCnr: false,
    defaultSearchMode: 'case-number',
    benches: [
      'Principal Bench (New Delhi)',
      'Mumbai Bench',
      'Bengaluru Bench',
      'Chennai Bench',
      'Kolkata Bench',
      'Ahmedabad Bench',
    ],
    caseTypes: ['GST Appeal', 'Rectification Application', 'Miscellaneous Application'],
    caseTypeHint: 'e.g. GST Appeal under CGST / SGST.',
    icon: <FileSpreadsheet size={16} aria-hidden="true" />,
  },
  {
    id: 'OTHER_TRIBUNALS',
    label: 'Other Tribunals',
    subtitle: 'NCLAT · DRT · CAT · CESTAT · TDSAT · SAT · UP Revenue · RERA',
    supportsCnr: false,
    defaultSearchMode: 'case-number',
    benches: [
      'Principal Bench (New Delhi)',
      'Mumbai Bench',
      'Chennai Bench',
      'Kolkata Bench',
      'Bengaluru Bench',
      'State Regulatory Authority',
    ],
    caseTypes: [
      'Original Application (OA)',
      'Appeal / Statutory Appeal',
      'Securitization Application (SA)',
      'Review / Misc. Application',
    ],
    caseTypeHint: 'Select tribunal above and pick bench & case type.',
    icon: <AdvocacyIcon size={16} aria-hidden="true" />,
  },
];

const YEAR_OPTIONS: readonly string[] = Array.from({ length: 28 }, (_, i) => String(2026 - i));
const OFFICIAL_CNR_RE = /^[A-Z]{4}\d{12}$/;

function normalizeCnrInput(value: string): string {
  return value
    .toUpperCase()
    .replace(/[^A-Z0-9]/g, '')
    .slice(0, 16);
}

interface FrostedSelectOption {
  value: string;
  label: string;
}

/** Custom Refirm frosted dropdown (never uses native browser <select>). */
function FrostedSelect({
  label,
  value,
  placeholder,
  options,
  disabled,
  required,
  onChange,
}: {
  label: string;
  value: string;
  placeholder: string;
  options: readonly FrostedSelectOption[];
  disabled?: boolean;
  required?: boolean;
  onChange: (value: string) => void;
}) {
  const [open, setOpen] = useState(false);
  const wrapRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const onPointerDown = (event: PointerEvent) => {
      if (wrapRef.current && !wrapRef.current.contains(event.target as Node)) {
        setOpen(false);
      }
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.stopPropagation();
        setOpen(false);
      }
    };
    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [open]);

  const selectedOption = options.find((opt) => opt.value === value);

  return (
    <div className="flex flex-col gap-1.5">
      <span className="text-xs font-semibold text-[#111110]">
        {label}
        {required && <span className="ml-0.5 text-[#963417]">*</span>}
      </span>
      <div ref={wrapRef} className="relative">
        <button
          type="button"
          disabled={disabled}
          aria-haspopup="listbox"
          aria-expanded={open}
          onClick={() => setOpen((prev) => !prev)}
          className={cn(
            'flex h-10 w-full cursor-pointer items-center justify-between rounded-xl border border-[#111110]/12 bg-white/80 px-3.5 text-left text-sm transition-colors focus:border-[#963417]/40 focus:outline-none',
            disabled ? 'cursor-not-allowed opacity-55' : 'hover:bg-white',
          )}
        >
          <span
            className={cn(
              'truncate pr-6',
              selectedOption ? 'font-medium text-[#111110]' : 'text-[#3A3A3A]/55',
            )}
          >
            {selectedOption ? selectedOption.label : placeholder}
          </span>
          <ChevronDown
            size={15}
            className={cn(
              'shrink-0 text-[#3A3A3A]/65 transition-transform duration-150',
              open && 'rotate-180',
            )}
            aria-hidden="true"
          />
        </button>

        {open && !disabled && (
          <div
            role="listbox"
            aria-label={label}
            className="absolute top-full right-0 left-0 z-40 mt-1.5 max-h-[210px] overflow-y-auto rounded-2xl border border-white/95 bg-[#FCF8F5]/98 p-1.5 shadow-[0_16px_40px_rgba(150,52,23,0.14)] backdrop-blur-xl"
          >
            {options.length === 0 ? (
              <div className="px-3 py-2 text-xs text-[#3A3A3A]/65">No options available</div>
            ) : (
              options.map((opt) => {
                const isSelected = opt.value === value;
                return (
                  <button
                    key={opt.value}
                    type="button"
                    role="option"
                    aria-selected={isSelected}
                    onClick={() => {
                      onChange(opt.value);
                      setOpen(false);
                    }}
                    className={cn(
                      'flex w-full cursor-pointer items-center justify-between gap-2 rounded-xl px-3 py-2 text-left text-xs transition-colors sm:text-[13px]',
                      isSelected
                        ? 'bg-[#FBE4D6]/85 font-semibold text-[#963417]'
                        : 'font-medium text-[#111110] hover:bg-white',
                    )}
                  >
                    <span className="truncate">{opt.label}</span>
                    {isSelected && (
                      <Check size={13} className="shrink-0 text-[#963417]" aria-hidden="true" />
                    )}
                  </button>
                );
              })
            )}
          </div>
        )}
      </div>
    </div>
  );
}

interface TrackCaseModalProps {
  open: boolean;
  matters: readonly WorkspaceSummaryItem[];
  initialWorkspaceId: string;
  existingCnrsByMatter: Record<string, string[]>;
  onClose: () => void;
  onSave: (payload: SaveTrackedCasePayload) => void;
  onFetchCaseDetails?: (lookup: CourtLookupPayload) => Promise<FetchedCourtCaseData | null>;
}

/**
 * Frosted viewport-centered portal modal supporting Indian Courts & Tribunals
 * (Supreme Court, High Court, District Court, NCLT, Consumer e-Jagriti, GSTAT, Other Tribunals).
 */
export function TrackCaseModal({
  open,
  matters,
  initialWorkspaceId,
  existingCnrsByMatter,
  onClose,
  onSave,
  onFetchCaseDetails,
}: TrackCaseModalProps) {
  const titleId = useId();
  const cnrInputId = useId();
  const caseNumberInputId = useId();
  const caseTitleInputId = useId();
  const nextDateInputId = useId();
  const stageInputId = useId();

  const [matterId, setMatterId] = useState(initialWorkspaceId);
  const [courtId, setCourtId] = useState<CourtPortalId>('HIGH_COURT');
  const [tribunalName, setTribunalName] = useState<string>('NCLAT');
  const [searchMode, setSearchMode] = useState<CaseSearchMode>('cnr');

  // Search identifiers
  const [cnrInput, setCnrInput] = useState('');
  const [bench, setBench] = useState('');
  const [caseType, setCaseType] = useState('');
  const [caseNumber, setCaseNumber] = useState('');
  const [caseYear, setCaseYear] = useState('2026');

  // Optional / Fetched preview details (never pre-filled with fake bail status)
  const [manualOpen, setManualOpen] = useState(false);
  const [caseTitleInput, setCaseTitleInput] = useState('');
  const [nextDateInput, setNextDateInput] = useState('');
  const [stageInput, setStageInput] = useState('');
  const [fetchedPreview, setFetchedPreview] = useState<FetchedCourtCaseData | null>(null);
  const [isFetching, setIsFetching] = useState(false);
  const [fetchHint, setFetchHint] = useState<string | null>(null);
  const [formError, setFormError] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose();
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, [onClose, open]);

  const courtSpec = useMemo(
    () => COURT_PORTALS.find((c) => c.id === courtId) ?? COURT_PORTALS[0]!,
    [courtId],
  );

  const handleSelectCourt = (nextCourt: CourtPortalSpec) => {
    setCourtId(nextCourt.id);
    setSearchMode(nextCourt.defaultSearchMode);
    setBench(nextCourt.id === 'SUPREME_COURT' ? (nextCourt.benches[0] ?? '') : '');
    setCaseType('');
    setFormError(null);
    setFetchHint(null);
    setFetchedPreview(null);
  };

  const matterOptions = useMemo<FrostedSelectOption[]>(
    () =>
      matters.map((ws) => ({
        value: ws.workspaceId,
        label: ws.title || 'Untitled Matter',
      })),
    [matters],
  );

  const benchOptions = useMemo<FrostedSelectOption[]>(
    () => courtSpec.benches.map((b) => ({ value: b, label: b })),
    [courtSpec.benches],
  );

  const caseTypeOptions = useMemo<FrostedSelectOption[]>(
    () => courtSpec.caseTypes.map((ct) => ({ value: ct, label: ct })),
    [courtSpec.caseTypes],
  );

  const tribunalOptions = useMemo<FrostedSelectOption[]>(
    () => OTHER_TRIBUNAL_LIST.map((t) => ({ value: t, label: t })),
    [],
  );

  const yearOptions = useMemo<FrostedSelectOption[]>(
    () => YEAR_OPTIONS.map((y) => ({ value: y, label: y })),
    [],
  );

  const cnrIsValid = OFFICIAL_CNR_RE.test(cnrInput);
  const hasCaseNumberFields = Boolean(bench && caseType && caseNumber.trim() && caseYear);
  const canFetch = searchMode === 'cnr' ? cnrIsValid : hasCaseNumberFields;
  const canSubmit = canFetch || caseTitleInput.trim().length > 0;

  const resolvedCourtDisplay =
    fetchedPreview?.courtName ||
    (courtId === 'OTHER_TRIBUNALS'
      ? bench
        ? `${tribunalName} · ${bench}`
        : tribunalName
      : bench || `${courtSpec.label} (${courtSpec.subtitle})`);

  const handleFetchClick = async () => {
    if (!canFetch || isFetching) {
      setFormError(
        searchMode === 'cnr'
          ? 'Enter a valid 16-character CNR first (e.g. MHBM010012342026).'
          : 'Select Bench, Case Type, Case Number, and Year to fetch details.',
      );
      return;
    }

    setFormError(null);
    setFetchHint(null);
    setIsFetching(true);

    const payload: CourtLookupPayload = {
      workspaceId: matterId,
      courtPortal: courtId,
      tribunalName: courtId === 'OTHER_TRIBUNALS' ? tribunalName : null,
      searchMode,
      cnrNumber: searchMode === 'cnr' ? cnrInput : null,
      bench: bench || null,
      caseType: caseType || null,
      caseNumber: caseNumber.trim() || null,
      caseYear: caseYear || null,
    };

    try {
      if (onFetchCaseDetails) {
        const result = await onFetchCaseDetails(payload);
        if (result) {
          setFetchedPreview(result);
          if (result.caseTitle) setCaseTitleInput(result.caseTitle);
          if (result.nextHearingDate) setNextDateInput(result.nextHearingDate);
          if (result.stage) setStageInput(result.stage);
        } else {
          setFetchHint('No remote record returned yet. You can enter case details manually below.');
          setManualOpen(true);
        }
      } else {
        await new Promise((resolve) => setTimeout(resolve, 350));
        setFetchHint(
          'Portal lookup connects once backend eCourts integration is active. You can still save the identifier or add details manually.',
        );
      }
    } finally {
      setIsFetching(false);
    }
  };

  const handleSubmit = (event: FormEvent) => {
    event.preventDefault();
    if (!matterId) {
      setFormError('Please select a matter.');
      return;
    }

    const normalizedCnr = searchMode === 'cnr' ? normalizeCnrInput(cnrInput) : null;
    if (searchMode === 'cnr' && !canSubmit) {
      setFormError(
        'Enter a valid 16-character CNR (4 letters + 12 digits, e.g. MHBM010012342026).',
      );
      return;
    }
    if (searchMode === 'case-number' && !hasCaseNumberFields && !caseTitleInput.trim()) {
      setFormError('Add Bench, Case Type, Case Number, and Year (or enter a manual case title).');
      return;
    }

    if (normalizedCnr) {
      const existing = existingCnrsByMatter[matterId] ?? [];
      if (existing.some((c) => c.toUpperCase() === normalizedCnr)) {
        setFormError('This CNR number is already linked to the selected matter.');
        return;
      }
    }

    onSave({
      workspaceId: matterId,
      courtPortal: courtId,
      tribunalName: courtId === 'OTHER_TRIBUNALS' ? tribunalName : null,
      searchMode,
      cnrNumber: fetchedPreview?.cnrNumber ?? (normalizedCnr || null),
      bench: bench || null,
      caseType: fetchedPreview?.caseType ?? (caseType || null),
      caseNumber: caseNumber.trim() || null,
      caseYear: caseYear || null,
      caseTitle:
        caseTitleInput.trim() ||
        fetchedPreview?.caseTitle ||
        (caseNumber.trim() && caseType ? `${caseType} ${caseNumber.trim()}/${caseYear}` : null),
      courtName: resolvedCourtDisplay,
      nextHearingDate: nextDateInput.trim() || fetchedPreview?.nextHearingDate || null,
      stage: stageInput.trim() || fetchedPreview?.stage || null,
    });
  };

  if (!open || typeof document === 'undefined') return null;

  const hasPreviewContent = Boolean(
    fetchedPreview || caseTitleInput.trim() || cnrIsValid || hasCaseNumberFields,
  );

  return createPortal(
    <div
      className="fixed inset-0 z-[100] flex items-center justify-center p-4"
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
    >
      {/* Dimmed Frosted Backdrop */}
      <div
        className="fixed inset-0 bg-[#111110]/30 backdrop-blur-sm"
        onClick={onClose}
        aria-hidden="true"
      />

      {/* Centered Refirm Frosted Modal */}
      <div className="relative z-10 flex max-h-[90svh] w-full max-w-[820px] flex-col overflow-hidden rounded-3xl border border-white/90 bg-[#FCF8F5]/95 shadow-[0_24px_64px_rgba(17,17,16,0.18)] backdrop-blur-2xl">
        {/* Top Modal Header */}
        <div className="flex items-center justify-between gap-3 border-b border-[#111110]/8 px-6 py-4">
          <div>
            <h2
              id={titleId}
              className="font-display text-lg font-semibold tracking-tight text-[#111110]"
            >
              Add Case to Tracker
            </h2>
            <p className="mt-0.5 text-xs text-[#3A3A3A]/70">
              Select a court portal and look up by 16-character CNR or case number.
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close modal"
            className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-full text-[#3A3A3A]/65 transition-colors hover:bg-[#111110]/8 hover:text-[#111110]"
          >
            <X size={16} aria-hidden="true" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="flex min-h-0 flex-1 flex-col">
          <div className="min-h-0 flex-1 space-y-5 overflow-y-auto px-6 py-5">
            {/* Matter Target Dropdown */}
            <div className="max-w-[420px]">
              <FrostedSelect
                label="Link to Matter"
                value={matterId}
                placeholder="Select a matter"
                options={matterOptions}
                required
                onChange={(val) => {
                  setMatterId(val);
                  setFormError(null);
                }}
              />
            </div>

            {/* Court Portal Selection */}
            <div className="space-y-2.5">
              <div className="text-[11px] font-semibold tracking-[0.08em] text-[#3A3A3A]/65 uppercase">
                Select Court
              </div>
              <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2 lg:grid-cols-3">
                {COURT_PORTALS.slice(0, 6).map((portal) => {
                  const selected = portal.id === courtId;
                  return (
                    <button
                      key={portal.id}
                      type="button"
                      onClick={() => handleSelectCourt(portal)}
                      className={cn(
                        'relative flex cursor-pointer items-center gap-3 rounded-2xl border p-3 text-left transition-all',
                        selected
                          ? 'border-[#D94E24]/55 bg-[#FBE4D6]/55 shadow-xs'
                          : 'border-white/90 bg-white/70 hover:border-[#963417]/25 hover:bg-white',
                      )}
                    >
                      <span
                        className={cn(
                          'inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-xl transition-colors',
                          selected
                            ? 'bg-[#FDE6D8] text-[#963417]'
                            : 'bg-[#F3F2EF] text-[#3A3A3A]/70',
                        )}
                      >
                        {portal.icon}
                      </span>
                      <div className="min-w-0 flex-1">
                        <div className="truncate text-xs font-semibold text-[#111110]">
                          {portal.label}
                        </div>
                        <div
                          className={cn(
                            'truncate text-[11px]',
                            selected ? 'font-medium text-[#963417]' : 'text-[#3A3A3A]/65',
                          )}
                        >
                          {portal.subtitle}
                        </div>
                      </div>
                      {selected && (
                        <span className="inline-flex h-4 w-4 shrink-0 items-center justify-center rounded-full bg-[#D94E24] text-white">
                          <Check size={10} strokeWidth={3} aria-hidden="true" />
                        </span>
                      )}
                    </button>
                  );
                })}
              </div>

              {/* Full-width Other Tribunals Row Card */}
              {(() => {
                const otherSpec = COURT_PORTALS[6]!;
                const selected = courtId === 'OTHER_TRIBUNALS';
                return (
                  <button
                    type="button"
                    onClick={() => handleSelectCourt(otherSpec)}
                    className={cn(
                      'flex w-full cursor-pointer items-center justify-between gap-3 rounded-2xl border p-3 text-left transition-all',
                      selected
                        ? 'border-[#D94E24]/55 bg-[#FBE4D6]/55 shadow-xs'
                        : 'border-white/90 bg-white/70 hover:border-[#963417]/25 hover:bg-white',
                    )}
                  >
                    <div className="flex min-w-0 items-center gap-3">
                      <span
                        className={cn(
                          'inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-xl',
                          selected
                            ? 'bg-[#FDE6D8] text-[#963417]'
                            : 'bg-[#F3F2EF] text-[#3A3A3A]/70',
                        )}
                      >
                        {otherSpec.icon}
                      </span>
                      <div className="min-w-0">
                        <div className="text-xs font-semibold text-[#111110]">
                          {otherSpec.label}
                        </div>
                        <div
                          className={cn(
                            'truncate text-[11px]',
                            selected ? 'font-medium text-[#963417]' : 'text-[#3A3A3A]/65',
                          )}
                        >
                          {otherSpec.subtitle}
                        </div>
                      </div>
                    </div>
                    {selected && (
                      <span className="inline-flex h-4 w-4 shrink-0 items-center justify-center rounded-full bg-[#D94E24] text-white">
                        <Check size={10} strokeWidth={3} aria-hidden="true" />
                      </span>
                    )}
                  </button>
                );
              })()}
            </div>

            {/* Split Lookup Form + Live Preview Panel */}
            <div className="grid grid-cols-1 gap-5 border-t border-[#111110]/8 pt-5 md:grid-cols-[1.08fr_0.92fr]">
              {/* Left: Search Identifier Fields */}
              <div className="space-y-4">
                <div className="space-y-2">
                  <div className="text-[11px] font-semibold tracking-[0.08em] text-[#3A3A3A]/65 uppercase">
                    Search By
                  </div>
                  {courtSpec.supportsCnr ? (
                    <div className="inline-flex w-full rounded-full border border-[#111110]/10 bg-white/70 p-1">
                      <button
                        type="button"
                        onClick={() => {
                          setSearchMode('cnr');
                          setFormError(null);
                        }}
                        className={cn(
                          'flex-1 cursor-pointer rounded-full py-1.5 text-xs font-semibold transition-colors',
                          searchMode === 'cnr'
                            ? 'bg-[#111110] text-white shadow-xs'
                            : 'text-[#3A3A3A]/75 hover:text-[#111110]',
                        )}
                      >
                        CNR Number
                      </button>
                      <button
                        type="button"
                        onClick={() => {
                          setSearchMode('case-number');
                          setFormError(null);
                        }}
                        className={cn(
                          'flex-1 cursor-pointer rounded-full py-1.5 text-xs font-semibold transition-colors',
                          searchMode === 'case-number'
                            ? 'bg-[#111110] text-white shadow-xs'
                            : 'text-[#3A3A3A]/75 hover:text-[#111110]',
                        )}
                      >
                        Case Number
                      </button>
                    </div>
                  ) : (
                    <div className="inline-flex rounded-full bg-[#111110] px-4 py-1.5 text-xs font-semibold text-white">
                      Case Number
                    </div>
                  )}
                </div>

                {searchMode === 'cnr' && courtSpec.supportsCnr ? (
                  <div className="space-y-1.5">
                    <div className="flex items-center justify-between gap-2">
                      <label htmlFor={cnrInputId} className="text-xs font-semibold text-[#111110]">
                        eCourts 16-character CNR Number <span className="text-[#963417]">*</span>
                      </label>
                      <span
                        className={cn(
                          'font-mono text-[11px] font-medium',
                          cnrIsValid ? 'text-[#963417]' : 'text-[#3A3A3A]/60',
                        )}
                      >
                        {cnrInput.length} / 16
                      </span>
                    </div>
                    <Input
                      id={cnrInputId}
                      value={cnrInput}
                      onChange={(event) => {
                        setCnrInput(normalizeCnrInput(event.target.value));
                        setFormError(null);
                      }}
                      placeholder="MHBM010012342026"
                      maxLength={16}
                      autoComplete="off"
                      className="rounded-xl border-[#111110]/12 bg-white/85 font-mono uppercase focus:bg-white"
                    />
                    <p className="text-[11px] leading-relaxed text-[#3A3A3A]/70">
                      Details like court name, hearing dates, and orders sync automatically once
                      connected to eCourts.
                    </p>
                  </div>
                ) : (
                  <div className="space-y-3.5">
                    {courtId === 'OTHER_TRIBUNALS' && (
                      <FrostedSelect
                        label="Tribunal"
                        value={tribunalName}
                        placeholder="Select Tribunal"
                        options={tribunalOptions}
                        required
                        onChange={(val) => {
                          setTribunalName(val);
                          setFormError(null);
                        }}
                      />
                    )}

                    <FrostedSelect
                      label="Bench"
                      value={bench}
                      placeholder="Select Bench"
                      options={benchOptions}
                      required
                      onChange={(val) => {
                        setBench(val);
                        setFormError(null);
                      }}
                    />

                    <div className="space-y-1">
                      <FrostedSelect
                        label="Case Type"
                        value={caseType}
                        placeholder={bench ? 'Select Case Type' : 'Select a bench first'}
                        options={caseTypeOptions}
                        disabled={!bench}
                        required
                        onChange={(val) => {
                          setCaseType(val);
                          setFormError(null);
                        }}
                      />
                      <p className="text-[11px] text-[#3A3A3A]/65">{courtSpec.caseTypeHint}</p>
                    </div>

                    <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.2fr_0.8fr]">
                      <div className="flex flex-col gap-1.5">
                        <label
                          htmlFor={caseNumberInputId}
                          className="text-xs font-semibold text-[#111110]"
                        >
                          Case Number <span className="text-[#963417]">*</span>
                        </label>
                        <Input
                          id={caseNumberInputId}
                          value={caseNumber}
                          onChange={(event) => {
                            setCaseNumber(event.target.value);
                            setFormError(null);
                          }}
                          placeholder="e.g. 227"
                          maxLength={40}
                          className="rounded-xl border-[#111110]/12 bg-white/85 focus:bg-white"
                        />
                      </div>

                      <FrostedSelect
                        label="Year"
                        value={caseYear}
                        placeholder="Year"
                        options={yearOptions}
                        required
                        onChange={(val) => {
                          setCaseYear(val);
                          setFormError(null);
                        }}
                      />
                    </div>
                  </div>
                )}

                {formError && (
                  <p className="text-xs font-medium text-[#B42318]" role="alert">
                    {formError}
                  </p>
                )}
                {fetchHint && (
                  <p className="rounded-xl border border-[#963417]/15 bg-[#FBE4D6]/45 px-3 py-2 text-[11.5px] text-[#6E3219]">
                    {fetchHint}
                  </p>
                )}

                <button
                  type="button"
                  onClick={() => void handleFetchClick()}
                  disabled={isFetching}
                  className={cn(
                    'flex h-10 w-full cursor-pointer items-center justify-center gap-2 rounded-full text-xs font-semibold transition-all',
                    canFetch
                      ? 'bg-[#111110] text-white shadow-xs hover:bg-[#232323]'
                      : 'border border-[#111110]/10 bg-white/75 text-[#3A3A3A]/75 hover:bg-white',
                  )}
                >
                  {isFetching ? (
                    <Loader2 size={14} className="animate-spin" aria-hidden="true" />
                  ) : (
                    <Search size={14} aria-hidden="true" />
                  )}
                  <span>{isFetching ? 'Fetching Case Details…' : 'Fetch Case Details'}</span>
                </button>

                {/* Collapsed-by-default Manual Details Accordion */}
                <div className="rounded-2xl border border-[#111110]/8 bg-white/60 px-3.5 py-2.5">
                  <button
                    type="button"
                    aria-expanded={manualOpen}
                    onClick={() => setManualOpen((prev) => !prev)}
                    className="flex w-full cursor-pointer items-center justify-between gap-2 text-left text-xs font-semibold text-[#3A3A3A] hover:text-[#111110]"
                  >
                    <span>Add manual details (optional — if not auto-synced)</span>
                    <ChevronDown
                      size={14}
                      className={cn(
                        'shrink-0 text-[#3A3A3A]/60 transition-transform duration-150',
                        manualOpen && 'rotate-180',
                      )}
                      aria-hidden="true"
                    />
                  </button>

                  {manualOpen && (
                    <div className="mt-3 space-y-3 border-t border-[#111110]/6 pt-3">
                      <Field label="Case Title" htmlFor={caseTitleInputId}>
                        <Input
                          id={caseTitleInputId}
                          value={caseTitleInput}
                          onChange={(event) => {
                            setCaseTitleInput(event.target.value);
                            setFormError(null);
                          }}
                          placeholder="e.g. Sharma v. Union of India"
                          maxLength={140}
                        />
                      </Field>

                      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                        <Field label="Next Hearing Date" htmlFor={nextDateInputId}>
                          <Input
                            id={nextDateInputId}
                            type="date"
                            value={nextDateInput}
                            onChange={(event) => setNextDateInput(event.target.value)}
                          />
                        </Field>

                        <Field label="Stage / Status" htmlFor={stageInputId}>
                          <Input
                            id={stageInputId}
                            value={stageInput}
                            onChange={(event) => setStageInput(event.target.value)}
                            placeholder="Auto-detect from eCourts"
                            maxLength={60}
                          />
                        </Field>
                      </div>
                    </div>
                  )}
                </div>
              </div>

              {/* Right: Case Preview Panel */}
              <div className="flex flex-col justify-between rounded-2xl border border-white/95 bg-white/65 p-5 shadow-[0_8px_24px_rgba(150,52,23,0.04)]">
                {!hasPreviewContent ? (
                  <div className="my-auto flex flex-col items-center py-6 text-center">
                    <span className="mb-3 inline-flex h-12 w-12 items-center justify-center rounded-2xl bg-[#FDE6D8] text-[#963417]">
                      <PrecedentScaleIcon size={22} aria-hidden="true" />
                    </span>
                    <h3 className="font-display text-base font-semibold text-[#111110]">
                      No case data yet
                    </h3>
                    <p className="mt-1.5 max-w-[30ch] text-xs leading-relaxed text-[#3A3A3A]/70">
                      Select a court, enter the identifier, and click Fetch Case Details to pull
                      case records from the portal. Auto-filled details can be edited before saving.
                    </p>
                  </div>
                ) : (
                  <div className="space-y-4">
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-[11px] font-semibold tracking-[0.08em] text-[#963417] uppercase">
                        Case Preview
                      </span>
                      <span className="rounded-full bg-[#FBE4D6]/85 px-2.5 py-0.5 text-[11px] font-semibold text-[#963417]">
                        {courtSpec.label}
                      </span>
                    </div>

                    <div className="space-y-1">
                      <div className="text-sm font-semibold text-[#111110]">
                        {caseTitleInput.trim() ||
                          fetchedPreview?.caseTitle ||
                          (caseNumber.trim() && caseType
                            ? `${caseType} ${caseNumber.trim()}/${caseYear}`
                            : selectedModalLabel(matters, matterId))}
                      </div>
                      <div className="text-xs text-[#3A3A3A]/75">{resolvedCourtDisplay}</div>
                    </div>

                    <div className="space-y-2 rounded-xl border border-[#111110]/6 bg-[#FAF8F5]/85 p-3 text-xs">
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-[#3A3A3A]/65">Identifier</span>
                        <span className="font-mono font-semibold text-[#111110]">
                          {searchMode === 'cnr' && cnrInput
                            ? cnrInput
                            : caseNumber.trim()
                              ? `${caseType || courtSpec.label} · ${caseNumber.trim()}/${caseYear}`
                              : 'Pending'}
                        </span>
                      </div>
                      {caseType && (
                        <div className="flex items-center justify-between gap-2">
                          <span className="text-[#3A3A3A]/65">Case Type</span>
                          <span className="truncate font-medium text-[#111110]">{caseType}</span>
                        </div>
                      )}
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-[#3A3A3A]/65">Hearing Date</span>
                        <span className="font-medium text-[#111110]">
                          {nextDateInput || fetchedPreview?.nextHearingDate || 'Sync pending'}
                        </span>
                      </div>
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-[#3A3A3A]/65">Stage</span>
                        <span className="font-medium text-[#111110]">
                          {stageInput.trim() || fetchedPreview?.stage || 'Auto-detect'}
                        </span>
                      </div>
                    </div>
                  </div>
                )}
              </div>
            </div>
          </div>

          {/* Sticky Modal Footer */}
          <div className="flex items-center justify-end gap-2.5 border-t border-[#111110]/8 bg-[#FAF6F2]/75 px-6 py-3.5">
            <Button variant="secondary" type="button" onClick={onClose}>
              Cancel
            </Button>
            <Button variant="primary" type="submit" disabled={!canSubmit}>
              Link Case to Tracker
            </Button>
          </div>
        </form>
      </div>
    </div>,
    document.body,
  );
}

function selectedModalLabel(matters: readonly WorkspaceSummaryItem[], matterId: string): string {
  return matters.find((m) => m.workspaceId === matterId)?.title || 'Selected Matter';
}
