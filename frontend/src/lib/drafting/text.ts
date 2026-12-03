/** Counts plain-text occurrences (no regex, so user input can never break it). */
export function countOccurrences(haystack: string, needle: string): number {
  const target = needle.trim().toLowerCase();
  if (!target) return 0;
  return haystack.toLowerCase().split(target).length - 1;
}

/** File-name-safe version of a draft title. */
export function safeFileName(title: string, version: number, extension: string): string {
  const base = title
    .replace(/[^a-zA-Z0-9-_ ]+/g, '')
    .trim()
    .replace(/\s+/g, '_')
    .slice(0, 80);
  return `${base || 'Draft'}_v${version}.${extension}`;
}
