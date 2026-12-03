import type { Metadata } from 'next';
import { Suspense } from 'react';
import { JudgmentsLibrary } from '@/components/judgments/JudgmentsLibrary';

export const metadata: Metadata = {
  title: 'Judgments Library',
  description:
    'Search verified Supreme Court of India judgments by case title, statutory section or keyword, with ratios and full text.',
};

export default function JudgmentsPage() {
  return (
    // The library reads its filters from the URL, which requires a Suspense boundary.
    <Suspense>
      <JudgmentsLibrary />
    </Suspense>
  );
}
