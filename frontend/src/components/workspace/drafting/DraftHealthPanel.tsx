'use client';

import { ChevronDown, ChevronRight, RefreshCw } from 'lucide-react';
import { useId, useState, type ReactNode } from 'react';
import { Badge, type BadgeVariant } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Select } from '@/components/ui/Field';
import { SafeMarkdown } from '@/components/ui/SafeMarkdown';
import { StateView } from '@/components/ui/StateView';
import { cn } from '@/lib/cn';
import {
  COURT_FORMAT_PROFILES,
  type CourtFormatProfile,
  type DraftHealthReport,
  type DraftHealthSeverity,
  type DraftHealthStatus,
  type DraftVerificationReport,
} from '@/lib/drafting/types';
import { toAffectedItemChips, type AffectedItemParticular } from './healthAffectedItems';

/** Chips shown under a health check before the "Show all" toggle. */
const VISIBLE_AFFECTED_ITEMS = 6;

export const HEALTH_STATUS_META: Record<
  DraftHealthStatus,
  { label: string; variant: BadgeVariant }
> = {
  BLOCKED: { label: 'Blocked', variant: 'danger' },
  NEEDS_ATTENTION: { label: 'Needs attention', variant: 'warning' },
  READY: { label: 'Ready', variant: 'success' },
};

const SEVERITY_META: Record<DraftHealthSeverity, { label: string; variant: BadgeVariant }> = {
  HIGH: { label: 'High', variant: 'danger' },
  MEDIUM: { label: 'Medium', variant: 'warning' },
  WARNING: { label: 'Warning', variant: 'warning' },
  INFO: { label: 'Info', variant: 'neutral' },
};

export const COURT_FORMAT_LABELS: Record<CourtFormatProfile, string> = {
  SC_A4: 'Supreme Court (A4)',
  HC_A4: 'High Court (A4)',
  HC_LEGAL: 'High Court (Legal)',
  DISTRICT_STANDARD: 'District Court (standard)',
  LEGAL_NOTICE: 'Legal notice',
};

/**
 * Compact badge for the toolbar: status colour + numeric score. The status words show only when
 * the editor's top bar (container `topbar`) is wide enough; the colour and score always show.
 */
export function DraftHealthBadge({ report }: { report: DraftHealthReport | null }) {
  if (!report) return null;
  const meta = HEALTH_STATUS_META[report.overallStatus] ?? HEALTH_STATUS_META.NEEDS_ATTENTION;
  return (
    <Badge
      variant={meta.variant}
      className="shrink-0 whitespace-nowrap"
      title={`Draft health: ${meta.label} (${report.score}/100)`}
    >
      <span className="hidden @3xl/topbar:inline">{meta.label} · </span>
      {report.score}
    </Badge>
  );
}

function Collapsible({
  title,
  defaultOpen = false,
  count,
  children,
}: {
  title: string;
  defaultOpen?: boolean;
  count?: number;
  children: ReactNode;
}) {
  const [open, setOpen] = useState(defaultOpen);
  const bodyId = useId();
  return (
    <section className="rounded-md border border-gray-200 bg-white">
      <button
        type="button"
        aria-expanded={open}
        aria-controls={bodyId}
        onClick={() => setOpen((value) => !value)}
        className="flex w-full items-center justify-between gap-2 px-3 py-2 text-left text-xs font-semibold text-gray-900"
      >
        <span className="inline-flex items-center gap-1.5">
          {open ? (
            <ChevronDown size={13} aria-hidden="true" />
          ) : (
            <ChevronRight size={13} aria-hidden="true" />
          )}
          {title}
        </span>
        {count !== undefined && <Badge variant="neutral">{count}</Badge>}
      </button>
      {open && (
        <div id={bodyId} className="border-t border-gray-200 px-3 py-2 text-xs text-gray-700">
          {children}
        </div>
      )}
    </section>
  );
}

function AlertList({ items }: { items: string[] }) {
  return (
    <ul className="flex list-disc flex-col gap-1 pl-4">
      {items.map((item, index) => (
        <li key={`${index}-${item}`}>{item}</li>
      ))}
    </ul>
  );
}

function AffectedItemChips({
  items,
  particulars,
  onFocusParticular,
}: {
  items: readonly string[];
  particulars: readonly AffectedItemParticular[];
  onFocusParticular?: (key: string) => void;
}) {
  const [showAll, setShowAll] = useState(false);
  const chips = toAffectedItemChips(items, particulars);
  if (chips.length === 0) return null;
  const visible = showAll ? chips : chips.slice(0, VISIBLE_AFFECTED_ITEMS);
  const chipClass =
    'inline-flex max-w-full items-center truncate rounded-full border border-gray-200 bg-gray-50 px-2 py-0.5 text-xs font-medium text-gray-700';
  return (
    <div className="mt-1.5 flex flex-wrap items-center gap-1">
      {visible.map((chip) => {
        const particularKey = chip.particularKey;
        return particularKey && onFocusParticular ? (
          <button
            key={chip.label}
            type="button"
            title={`Open ${chip.label} in Fields`}
            onClick={() => onFocusParticular(particularKey)}
            className={cn(chipClass, 'hover:border-gray-300 hover:bg-white hover:text-gray-900')}
          >
            {chip.label}
          </button>
        ) : (
          <span key={chip.label} className={chipClass}>
            {chip.label}
          </span>
        );
      })}
      {chips.length > VISIBLE_AFFECTED_ITEMS && (
        <button
          type="button"
          aria-expanded={showAll}
          onClick={() => setShowAll((value) => !value)}
          className="px-1 text-xs font-medium text-gray-600 hover:text-gray-900 hover:underline"
        >
          {showAll ? 'Show less' : `Show all ${chips.length}`}
        </button>
      )}
    </div>
  );
}

export interface DraftHealthPanelProps {
  report: DraftHealthReport | null;
  loading: boolean;
  error: string | null;
  onRetry: () => void;
  verificationReport: DraftVerificationReport | null;
  courtFormatProfile: CourtFormatProfile;
  formatBusy: boolean;
  formatDisabled: boolean;
  onCourtFormatChange: (profile: CourtFormatProfile) => void;
  /** Template particulars, used to label affected-item chips (default none). */
  particulars?: readonly AffectedItemParticular[];
  /** Opens the Fields tab focused on a particular when its chip is clicked. */
  onFocusParticular?: (key: string) => void;
}

const NO_PARTICULARS: readonly AffectedItemParticular[] = [];

/** Sidebar panel: court format, server health checks, verification alerts and strategy plan. */
export function DraftHealthPanel({
  report,
  loading,
  error,
  onRetry,
  verificationReport,
  courtFormatProfile,
  formatBusy,
  formatDisabled,
  onCourtFormatChange,
  particulars = NO_PARTICULARS,
  onFocusParticular,
}: DraftHealthPanelProps) {
  const formatId = useId();
  const statusMeta = report ? HEALTH_STATUS_META[report.overallStatus] : null;
  const strategyPlan = verificationReport?.strategyPlan?.trim() ?? '';
  const alertGroups = [
    {
      title: 'Negative treatment alerts',
      items: verificationReport?.negativeTreatmentAlerts ?? [],
    },
    { title: 'Incomplete sections', items: verificationReport?.incompleteSections ?? [] },
    {
      title: 'Unverified authorities flagged',
      items: verificationReport?.unverifiedAuthoritiesFlagged ?? [],
    },
  ].filter((group) => group.items.length > 0);

  return (
    <div className="flex flex-1 flex-col gap-3 overflow-y-auto p-4">
      <div className="flex flex-col gap-1.5">
        <label htmlFor={formatId} className="text-xs font-semibold text-gray-700">
          Court format
        </label>
        <Select
          id={formatId}
          className="h-9 text-sm"
          value={courtFormatProfile}
          disabled={formatBusy || formatDisabled}
          onChange={(event) => onCourtFormatChange(event.target.value as CourtFormatProfile)}
        >
          {COURT_FORMAT_PROFILES.map((profile) => (
            <option key={profile} value={profile}>
              {COURT_FORMAT_LABELS[profile]}
            </option>
          ))}
        </Select>
        <p className="text-xs text-gray-500">
          {formatBusy ? 'Saving format…' : 'Used for the server PDF / Word export.'}
        </p>
      </div>

      <div className="flex items-center justify-between gap-2">
        <span className="text-xs font-semibold text-gray-900">Draft health</span>
        <Button
          variant="ghost"
          size="sm"
          iconOnly
          aria-label="Refresh draft health"
          title="Refresh draft health"
          disabled={loading}
          onClick={onRetry}
        >
          <RefreshCw size={13} aria-hidden="true" className={cn(loading && 'animate-spin')} />
        </Button>
      </div>

      {error ? (
        <StateView kind="error" compact title="Health check unavailable" text={error} />
      ) : !report ? (
        <StateView kind="loading" compact title="Checking draft health…" />
      ) : (
        <>
          <div className="flex items-center gap-2" role="status">
            {statusMeta && <Badge variant={statusMeta.variant}>{statusMeta.label}</Badge>}
            <span className="text-sm font-semibold text-gray-900">{report.score}/100</span>
          </div>
          {report.checks.length === 0 ? (
            <p className="text-xs text-gray-500">No issues found.</p>
          ) : (
            <ul className="flex flex-col gap-2">
              {report.checks.map((check, index) => {
                const severity = SEVERITY_META[check.severity] ?? SEVERITY_META.INFO;
                return (
                  <li
                    key={`${check.code}-${index}`}
                    className="rounded-md border border-gray-200 bg-white p-2.5 text-xs"
                  >
                    <div className="mb-1 flex items-center gap-1.5">
                      <Badge variant={severity.variant}>{severity.label}</Badge>
                      <span className="font-semibold text-gray-900">{check.message}</span>
                    </div>
                    {check.remediation && (
                      <p className="text-gray-600">
                        <span className="font-medium text-gray-800">Fix: </span>
                        {check.remediation}
                      </p>
                    )}
                    <AffectedItemChips
                      items={check.affectedItems}
                      particulars={particulars}
                      onFocusParticular={onFocusParticular}
                    />
                  </li>
                );
              })}
            </ul>
          )}
        </>
      )}

      {alertGroups.map((group) => (
        <Collapsible key={group.title} title={group.title} count={group.items.length}>
          <AlertList items={group.items} />
        </Collapsible>
      ))}

      {strategyPlan && (
        <Collapsible title="Strategy & Opposition Plan">
          <div className="prose-sm max-w-none">
            <SafeMarkdown>{strategyPlan}</SafeMarkdown>
          </div>
        </Collapsible>
      )}
    </div>
  );
}
