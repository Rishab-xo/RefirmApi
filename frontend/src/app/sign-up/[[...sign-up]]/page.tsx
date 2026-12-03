import { SignUp } from '@clerk/nextjs';
import type { Metadata } from 'next';
import '@/styles/Feedback.css';

export const metadata: Metadata = {
  title: 'Create account',
  robots: { index: false, follow: false },
};

export default function SignUpPage() {
  return (
    <div className="auth-page">
      <SignUp />
    </div>
  );
}
