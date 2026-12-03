import type { Metadata } from 'next';
import { ActsBrowser } from '@/components/acts/ActsBrowser';

export const metadata: Metadata = {
  title: 'Indian Acts & Sections',
  description:
    'Browse Indian Penal Code sections with their Bharatiya Nyaya Sanhita (BNS) equivalents and the new criminal codes.',
};

export default function ActsPage() {
  return <ActsBrowser />;
}
