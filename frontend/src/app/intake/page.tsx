import type { Metadata } from 'next';
import { IntakeOrchestrator } from '@/components/intake/IntakeOrchestrator';

export const metadata: Metadata = {
  title: 'AI Case Intake',
  description:
    'Describe a legal dispute in plain language and get a statute-grounded pre-litigation assessment.',
};

export default function IntakePage() {
  return (
    <div className="mx-auto max-w-[1120px] px-4 pt-10 pb-16 sm:px-6">
      <IntakeOrchestrator />
    </div>
  );
}
