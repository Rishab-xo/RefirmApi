import type { Metadata } from 'next';
import { notFound } from 'next/navigation';
import { JudgmentReader } from '@/components/judgments/JudgmentReader';

export const metadata: Metadata = {
  title: 'Judgment',
};

/**
 * Authority IDs are opaque (e.g. `puttaswamy_2017`). Reject empty, oversized or
 * control-character values; the ID is URL-encoded before it reaches the API.
 */
const AUTHORITY_ID_RE = /^[^\u0000-\u001f\u007f]{1,200}$/;

function firstValue(value: string | string[] | undefined): string | undefined {
  return Array.isArray(value) ? value[0] : value;
}

export default async function JudgmentReaderPage({
  params,
  searchParams,
}: PageProps<'/judgments/[authorityId]'>) {
  const { authorityId: rawId } = await params;
  const query = await searchParams;

  let authorityId: string;
  try {
    authorityId = decodeURIComponent(rawId);
  } catch {
    notFound();
  }
  if (!AUTHORITY_ID_RE.test(authorityId)) notFound();

  const quote = firstValue(query.quote)?.slice(0, 1000) || null;
  const para = firstValue(query.para)?.slice(0, 100) || null;
  const initialAnchor = quote || para ? { anchorQuote: quote, paraRef: para } : null;

  // Keyed so navigating to another judgment (or passage) starts from a clean state.
  return (
    <JudgmentReader
      key={`${authorityId}|${quote ?? ''}|${para ?? ''}`}
      authorityId={authorityId}
      initialAnchor={initialAnchor}
    />
  );
}
