'use client';

import { Show, SignInButton, UserButton } from '@clerk/nextjs';
import { ChevronDown } from 'lucide-react';
import Link from 'next/link';
import { usePathname } from 'next/navigation';
import { useEffect, useId, useRef, useState } from 'react';
import '@/styles/Navbar.css';

const FEATURES = [
  {
    href: '/workspaces?tab=drafting',
    title: 'Drafting Studio',
    description: 'Court-ready statutory pleadings & OKF templates',
  },
  {
    href: '/workspaces?tab=review',
    title: 'Document Review',
    description: 'Clause risk assessment & 10-dimension audit',
  },
  {
    href: '/workspaces?tab=free-arguments',
    title: 'Arguments Studio',
    description: 'Oral hearing pitches & statutory argument sheets',
  },
] as const;

function FeaturesMenu() {
  const [open, setOpen] = useState(false);
  const wrapRef = useRef<HTMLDivElement>(null);
  const menuId = useId();

  useEffect(() => {
    if (!open) return;

    const onPointerDown = (event: PointerEvent) => {
      if (!wrapRef.current?.contains(event.target as Node)) setOpen(false);
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setOpen(false);
    };

    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [open]);

  return (
    <div
      ref={wrapRef}
      className="nav-dropdown-wrap"
      onMouseEnter={() => setOpen(true)}
      onMouseLeave={() => setOpen(false)}
    >
      <button
        type="button"
        className="nav-dropdown-btn"
        aria-expanded={open}
        aria-controls={menuId}
        onClick={() => setOpen((value) => !value)}
      >
        <span>Features</span>
        <ChevronDown size={13} aria-hidden="true" />
      </button>
      {open && (
        <ul id={menuId} className="nav-dropdown-menu">
          {FEATURES.map((feature) => (
            <li key={feature.href}>
              <Link href={feature.href} className="dropdown-item" onClick={() => setOpen(false)}>
                <span className="dropdown-item-title">{feature.title}</span>
                <span className="dropdown-item-desc">{feature.description}</span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

export function Navbar() {
  // The navbar is hidden on /workspace* routes (see AppShell), so active states only concern public pages.
  const pathname = usePathname();
  const navClass = (active: boolean) => (active ? 'active' : undefined);
  const isActive = (href: string) => pathname === href || pathname.startsWith(`${href}/`);

  return (
    <header className="navbar">
      <nav className="navbar-container" aria-label="Main">
        <div className="navbar-logo">
          <Link href="/" aria-label="Refirm home">
            <span className="brand-text">Refirm</span>
          </Link>
        </div>

        <div className="navbar-links">
          <FeaturesMenu />
          <Link
            href="/judgments"
            className={navClass(isActive('/judgments'))}
            aria-current={isActive('/judgments') ? 'page' : undefined}
          >
            Judgments
          </Link>
          <Link
            href="/acts"
            className={navClass(isActive('/acts'))}
            aria-current={isActive('/acts') ? 'page' : undefined}
          >
            Acts
          </Link>
          <Link href="/workspaces?tab=free-arguments">Arguments</Link>
          <Link
            href="/intake"
            className={navClass(isActive('/intake'))}
            aria-current={isActive('/intake') ? 'page' : undefined}
          >
            Intake
          </Link>
        </div>

        <div className="navbar-action">
          <Link href="/workspaces" className="btn-open-workspace">
            Open Workspace
          </Link>
          <Show when="signed-in">
            <UserButton />
          </Show>
          <Show when="signed-out">
            <SignInButton mode="modal">
              <button type="button" className="btn-signin-minimal">
                Sign in
              </button>
            </SignInButton>
          </Show>
        </div>
      </nav>
    </header>
  );
}
