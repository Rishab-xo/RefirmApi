import type { Metadata } from 'next';
import { IntakeOrchestrator } from '@/components/intake/IntakeOrchestrator';
import '@/styles/JudgmentsPage.css';

export const metadata: Metadata = {
  title: 'AI Case Intake',
  description:
    'Describe a legal dispute in plain language and get a statute-grounded pre-litigation assessment.',
};

export default function IntakePage() {
  return (
    <div className="container" style={{ padding: '40px 0' }}>
      <IntakeOrchestrator />
    </div>
  );
}
