import type { JSONContent } from '@tiptap/core';
import type {
  CaseBundleItem,
  DraftDocumentPayload,
  DraftRecoveryRecord,
  DraftVersionSnapshot,
  MatterContextInfo,
  VersionSnapshotTrigger,
} from '../types/persistence';

export const MAX_VERSION_SNAPSHOTS = 30;

export function versionHistoryStorageKey(draftId: string): string {
  return `refirm:draft-versions:${draftId}`;
}

export function recoveryStorageKey(draftId: string): string {
  return `refirm:draft-recovery:${draftId}`;
}

export function bundleStorageKey(draftId: string): string {
  return `refirm:draft-bundle:${draftId}`;
}

function makeSnapshotId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `ver-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

export function extractPlainTextFromJson(node: JSONContent | undefined): string {
  if (!node) return '';
  if (node.type === 'hardBreak') return '\n';
  if (node.type === 'smartVariable') {
    const key = String(node.attrs?.variableKey ?? '');
    const label = String(node.attrs?.label ?? key);
    return String(node.attrs?.fallback ?? `{{${label || key}}}`);
  }
  if (node.type === 'causeTitle') {
    return [
      node.attrs?.courtName,
      node.attrs?.caseNumber,
      node.attrs?.petitionerName,
      node.attrs?.respondentName,
    ]
      .filter((v): v is string => typeof v === 'string' && v.trim().length > 0)
      .join(' ');
  }
  if (typeof node.text === 'string') return node.text;
  if (!Array.isArray(node.content)) return '';

  if (node.type === 'tableRow') {
    return node.content.map(extractPlainTextFromJson).join('\t');
  }
  const isBlockContainer =
    node.type === 'doc' ||
    node.type === 'blockquote' ||
    node.type === 'bulletList' ||
    node.type === 'orderedList' ||
    node.type === 'listItem' ||
    node.type === 'table' ||
    node.type === 'footnotes' ||
    node.type === 'footnote';
  return node.content.map(extractPlainTextFromJson).join(isBlockContainer ? '\n' : '');
}

export function countWordsFromText(text: string): number {
  const trimmed = text.trim();
  if (!trimmed) return 0;
  return trimmed.split(/\s+/).length;
}

export function loadVersionSnapshots(draftId: string): DraftVersionSnapshot[] {
  if (typeof window === 'undefined' || !draftId) return [];
  try {
    const raw = window.localStorage.getItem(versionHistoryStorageKey(draftId));
    if (!raw) return [];
    const parsed = JSON.parse(raw) as unknown;
    if (!Array.isArray(parsed)) return [];
    return parsed
      .filter(
        (item): item is DraftVersionSnapshot =>
          typeof item === 'object' &&
          item !== null &&
          typeof (item as DraftVersionSnapshot).id === 'string' &&
          typeof (item as DraftVersionSnapshot).versionNumber === 'number' &&
          typeof (item as DraftVersionSnapshot).label === 'string' &&
          typeof (item as DraftVersionSnapshot).createdAt === 'string' &&
          typeof (item as DraftVersionSnapshot).plainText === 'string' &&
          typeof (item as DraftVersionSnapshot).wordCount === 'number' &&
          (item as DraftVersionSnapshot).contentJson !== null &&
          typeof (item as DraftVersionSnapshot).contentJson === 'object',
      )
      .sort((a, b) => b.versionNumber - a.versionNumber);
  } catch {
    return [];
  }
}

export function writeVersionSnapshots(
  draftId: string,
  snapshots: DraftVersionSnapshot[],
): DraftVersionSnapshot[] {
  const sorted = [...snapshots]
    .sort((a, b) => b.versionNumber - a.versionNumber)
    .slice(0, MAX_VERSION_SNAPSHOTS);
  if (typeof window !== 'undefined' && draftId) {
    try {
      window.localStorage.setItem(versionHistoryStorageKey(draftId), JSON.stringify(sorted));
    } catch {
      // Ignore quota exceeded gracefully
    }
  }
  return sorted;
}

export interface CreateSnapshotInput {
  label: string;
  trigger: VersionSnapshotTrigger;
  contentJson: JSONContent;
  plainText: string;
  wordCount?: number;
}

export function appendVersionSnapshot(
  draftId: string,
  input: CreateSnapshotInput,
): { created: DraftVersionSnapshot; snapshots: DraftVersionSnapshot[] } {
  const existing = loadVersionSnapshots(draftId);
  const highestVersion = existing.reduce((max, s) => Math.max(max, s.versionNumber), 0);
  const created: DraftVersionSnapshot = {
    id: makeSnapshotId(),
    versionNumber: highestVersion + 1,
    label: input.label.trim() || `Checkpoint v${highestVersion + 1}`,
    trigger: input.trigger,
    createdAt: new Date().toISOString(),
    wordCount: input.wordCount ?? countWordsFromText(input.plainText),
    contentJson: input.contentJson,
    plainText: input.plainText,
  };
  const snapshots = writeVersionSnapshots(draftId, [created, ...existing]);
  return { created, snapshots };
}

export function restoreSnapshotWithBackup(
  draftId: string,
  snapshotId: string,
  currentState: { contentJson: JSONContent; plainText: string; wordCount: number },
): { restored: DraftVersionSnapshot; snapshots: DraftVersionSnapshot[] } | null {
  const existing = loadVersionSnapshots(draftId);
  const target = existing.find((s) => s.id === snapshotId);
  if (!target) return null;

  const { snapshots } = appendVersionSnapshot(draftId, {
    label: `Before restoring v${target.versionNumber}`,
    trigger: 'pre-restore',
    contentJson: currentState.contentJson,
    plainText: currentState.plainText,
    wordCount: currentState.wordCount,
  });

  return { restored: target, snapshots };
}

export function saveRecoveryRecord(draftId: string, payload: DraftDocumentPayload): void {
  if (typeof window === 'undefined' || !draftId) return;
  try {
    const record: DraftRecoveryRecord = {
      draftId,
      payload,
      savedAt: new Date().toISOString(),
    };
    window.localStorage.setItem(recoveryStorageKey(draftId), JSON.stringify(record));
  } catch {
    // Ignore storage quota errors cleanly
  }
}

export function loadRecoveryRecord(
  draftId: string,
  baselineUpdatedAt?: string | null,
): DraftRecoveryRecord | null {
  if (typeof window === 'undefined' || !draftId) return null;
  try {
    const raw = window.localStorage.getItem(recoveryStorageKey(draftId));
    if (!raw) return null;
    const parsed = JSON.parse(raw) as unknown;
    if (
      typeof parsed !== 'object' ||
      parsed === null ||
      typeof (parsed as DraftRecoveryRecord).savedAt !== 'string' ||
      (parsed as DraftRecoveryRecord).payload === null ||
      typeof (parsed as DraftRecoveryRecord).payload !== 'object' ||
      (parsed as DraftRecoveryRecord).payload.contentJson === null ||
      typeof (parsed as DraftRecoveryRecord).payload.contentJson !== 'object'
    ) {
      return null;
    }
    const record = parsed as DraftRecoveryRecord;
    if (baselineUpdatedAt) {
      const recoveredMs = Date.parse(record.savedAt);
      const baselineMs = Date.parse(baselineUpdatedAt);
      if (
        Number.isFinite(recoveredMs) &&
        Number.isFinite(baselineMs) &&
        recoveredMs <= baselineMs
      ) {
        return null;
      }
    }
    return record;
  } catch {
    return null;
  }
}

export function clearRecoveryRecord(draftId: string): void {
  if (typeof window === 'undefined' || !draftId) return;
  try {
    window.localStorage.removeItem(recoveryStorageKey(draftId));
  } catch {
    // Ignore
  }
}

export function loadCustomBundleItems(draftId: string): CaseBundleItem[] {
  if (typeof window === 'undefined' || !draftId) return [];
  try {
    const raw = window.localStorage.getItem(bundleStorageKey(draftId));
    if (!raw) return [];
    const parsed = JSON.parse(raw) as unknown;
    return Array.isArray(parsed) ? (parsed as CaseBundleItem[]) : [];
  } catch {
    return [];
  }
}

export function saveCustomBundleItems(draftId: string, items: CaseBundleItem[]): void {
  if (typeof window === 'undefined' || !draftId) return;
  try {
    window.localStorage.setItem(bundleStorageKey(draftId), JSON.stringify(items));
  } catch {
    // Ignore quota errors
  }
}

function readFactString(facts: Record<string, unknown> | null | undefined, keys: string[]): string {
  if (!facts) return '';
  for (const key of keys) {
    const raw = facts[key];
    if (typeof raw === 'string' && raw.trim()) return raw.trim();
    if (typeof raw === 'number') return String(raw);
  }
  return '';
}

/**
 * Maps active Matter metadata (`clientName`, `factLedger.extractedFacts`) into default Smart Variable values
 * without overwriting fields the lawyer has already filled.
 */
export function mapMatterToSmartVariables(
  matter: MatterContextInfo | undefined,
  currentValues: Record<string, string> = {},
): Record<string, string> {
  if (!matter) return currentValues;
  const facts = matter.extractedFacts;

  const derived: Record<string, string> = {
    client_name:
      matter.clientName?.trim() ||
      readFactString(facts, ['client_name', 'petitioner_name', 'applicant_name', 'claimant_name']),
    opposite_party: readFactString(facts, [
      'opposite_party',
      'respondent_name',
      'defendant_name',
      'accused_name',
      'opposite_party_name',
    ]),
    court_name: readFactString(facts, ['court_name', 'forum_name', 'court']),
    case_number: readFactString(facts, [
      'case_number',
      'fir_number',
      'petition_number',
      'suit_number',
    ]),
    cnr_number: readFactString(facts, ['cnr_number', 'cnr']),
    filing_date: readFactString(facts, ['filing_date', 'next_hearing_date', 'incident_date']),
    claim_amount: readFactString(facts, [
      'claim_amount',
      'dispute_amount',
      'cheque_amount',
      'amount',
    ]),
  };

  const merged: Record<string, string> = { ...currentValues };
  for (const [k, v] of Object.entries(derived)) {
    if (!merged[k]?.trim() && v) {
      merged[k] = v;
    }
  }
  return merged;
}

/**
 * Extracts readable AI grounding items from a Matter's uploaded documents (`okfManifest`).
 */
export function matterDocumentsToBundleItems(matter?: MatterContextInfo): CaseBundleItem[] {
  if (!matter?.documents || matter.documents.length === 0) return [];
  return matter.documents
    .filter((doc) => doc.ingestionStatus === 'READY' || Boolean(doc.okfManifest?.executiveGist))
    .map((doc) => {
      const m = doc.okfManifest;
      const lines: string[] = [];
      if (m?.executiveGist) lines.push(m.executiveGist);
      if (m?.keyEntities?.length)
        lines.push(`Parties/Entities: ${m.keyEntities.slice(0, 8).join(', ')}`);
      if (m?.importantDates?.length)
        lines.push(`Key Dates: ${m.importantDates.slice(0, 8).join(', ')}`);
      if (m?.monetaryAmounts?.length)
        lines.push(`Amounts: ${m.monetaryAmounts.slice(0, 6).join(', ')}`);
      const excerpt =
        lines.join('\n').trim() || `Matter document (${doc.documentType.replace(/_/g, ' ')})`;
      return {
        id: `matter-doc-${doc.documentId}`,
        title: doc.fileName,
        source: 'matter' as const,
        excerpt,
        includedInAi: doc.includedInCaseContext,
        fileName: doc.fileName,
        charCount: excerpt.length,
      };
    });
}
