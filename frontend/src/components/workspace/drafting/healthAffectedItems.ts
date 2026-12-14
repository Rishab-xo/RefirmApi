/** A particular the health chips can name and focus (a subset of `TemplateParticular`). */
export interface AffectedItemParticular {
  key: string;
  label: string;
}

/** One chip under a health check: a display label and, when it names a particular, its key. */
export interface AffectedItemChip {
  label: string;
  particularKey: string | null;
}

const IDENTIFIER_PATTERN = /^[A-Za-z0-9]+(?:_[A-Za-z0-9]+)+$/;

/** `drawer_name` → `Drawer name`. Free text (no underscores, or with spaces) is left as is. */
export function humaniseAffectedItem(item: string): string {
  const trimmed = item.trim();
  if (!IDENTIFIER_PATTERN.test(trimmed)) return trimmed;
  const words = trimmed.toLowerCase().split('_');
  const sentence = words.join(' ');
  return sentence.charAt(0).toUpperCase() + sentence.slice(1);
}

/**
 * Turns a health check's raw `affectedItems` into chips: particular keys and labels map to the
 * particular's label (and key, so the chip can focus its field), other identifiers are
 * humanised, blanks are dropped and duplicates are removed ignoring case, first one wins
 * (a later duplicate that names a particular lends the chip its key).
 */
export function toAffectedItemChips(
  items: readonly string[],
  particulars: readonly AffectedItemParticular[],
): AffectedItemChip[] {
  const byKey = new Map<string, AffectedItemParticular>();
  const byLabel = new Map<string, AffectedItemParticular>();
  for (const particular of particulars) {
    byKey.set(particular.key.trim().toLowerCase(), particular);
    byLabel.set(particular.label.trim().toLowerCase(), particular);
  }

  const chips: AffectedItemChip[] = [];
  const indexByLabel = new Map<string, number>();
  for (const raw of items) {
    const normalised = raw.trim().toLowerCase();
    if (!normalised) continue;
    const particular = byKey.get(normalised) ?? byLabel.get(normalised) ?? null;
    const chip: AffectedItemChip = particular
      ? { label: particular.label.trim(), particularKey: particular.key }
      : { label: humaniseAffectedItem(raw), particularKey: null };

    const dedupeKey = chip.label.toLowerCase();
    const existingIndex = indexByLabel.get(dedupeKey);
    const existing = existingIndex === undefined ? undefined : chips[existingIndex];
    if (existingIndex === undefined || !existing) {
      indexByLabel.set(dedupeKey, chips.length);
      chips.push(chip);
    } else if (chip.particularKey && !existing.particularKey) {
      chips[existingIndex] = { ...existing, particularKey: chip.particularKey };
    }
  }
  return chips;
}
