export interface ParsedBrief {
  /** Text of the "Assumptions Made" section, or null when the brief has none. */
  assumptions: string | null;
  /** The brief Markdown with the assumptions section removed. */
  body: string;
}

/**
 * Matches the assumptions heading in any of the formats the pipeline produces:
 * "## ASSUMPTIONS MADE", "## IV. Assumptions Made", "### 6: KEY ASSUMPTIONS -", …
 */
const HEADER_SOURCE =
  '#{2,3}\\s*(?:(?:[IVXLCDM]+|\\d+)[.:]?\\s*)?(?:KEY\\s+)?ASSUMPTIONS(?:\\s+MADE)?(?:\\s*[:\\-])?';

const SECTION_RE = new RegExp(
  `(?:^|\\n)(${HEADER_SOURCE}[\\s\\S]*?)(?=(?:\\n#{2,3}\\s+[^\\n]+)|\\s*$)`,
  'i',
);
const HEADER_LINE_RE = new RegExp(`^${HEADER_SOURCE}\\s*`, 'i');

/** Splits the "Assumptions Made" section out of a brief so it can be shown as a warning. */
export function parseBriefAssumptions(markdown: string | null | undefined): ParsedBrief {
  if (!markdown) return { assumptions: null, body: '' };

  const match = SECTION_RE.exec(markdown);
  const section = match?.[1];
  if (!match || !section) return { assumptions: null, body: markdown };

  const rawSection = section.trim();
  const assumptions = rawSection.replace(HEADER_LINE_RE, '').trim() || rawSection;
  return { assumptions, body: markdown.replace(match[0], '').trim() };
}
