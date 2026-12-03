import { SignIn } from '@clerk/nextjs';
import type { Metadata } from 'next';
import '@/styles/Feedback.css';

export const metadata: Metadata = {
  title: 'Sign in',
  robots: { index: false, follow: false },
};

export default function SignInPage() {
  return (
    <div className="auth-page">
      <SignIn />
    </div>
  );
}
