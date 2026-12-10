import type { Metadata } from 'next';
import { notFound } from 'next/navigation';
import { CaseDetailsView } from '@/components/workspace/CaseDetailsView';
import { requireUser } from '@/lib/requireUser';

export const metadata: Metadata = {
  title: 'Case Details',
  robots: { index: false, follow: false },
};

const CASE_ID_RE = /^[^\u0000-\u001f\u007f]{1,200}$/;

function firstValue(value: string | string[] | undefined): string | undefined {
  return Array.isArray(value) ? value[0] : value;
}

export default async function CaseDetailsPage({
  params,
  searchParams,
}: PageProps<'/case-tracking/[cnr]'>) {
  await requireUser();

  const { cnr: rawCnr } = await params;
  const query = await searchParams;

  let caseIdentifier: string;
  try {
    caseIdentifier = decodeURIComponent(rawCnr);
  } catch {
    notFound();
  }
  if (!CASE_ID_RE.test(caseIdentifier)) notFound();

  const workspaceIdHint = firstValue(query.workspaceId)?.slice(0, 100) ?? null;

  return (
    <CaseDetailsView
      key={`${caseIdentifier}|${workspaceIdHint ?? ''}`}
      caseIdentifier={caseIdentifier}
      workspaceIdHint={workspaceIdHint}
    />
  );
}
