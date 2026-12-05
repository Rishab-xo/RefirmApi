'use client';

import { Show, SignInButton, UserButton } from '@clerk/nextjs';
import { ChevronDown, Menu, X } from 'lucide-react';
import Link from 'next/link';
import { usePathname } from 'next/navigation';
import { useEffect, useId, useRef, useState } from 'react';
import { Button, buttonClassName } from '@/components/ui/Button';
import { RefirmLogo } from '@/components/ui/RefirmLogo';
import { cn } from '@/lib/cn';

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
      className="relative"
      onMouseEnter={() => setOpen(true)}
      onMouseLeave={() => setOpen(false)}
    >
      <button
        type="button"
        className="flex cursor-pointer items-center gap-1 rounded-full px-3 py-1.5 text-base font-medium whitespace-nowrap text-[#3A3A3A] transition-colors hover:bg-[#E7E7E4]/70 hover:text-[#111110]"
        aria-expanded={open}
        aria-controls={menuId}
        onClick={() => setOpen((value) => !value)}
      >
        <span>Features</span>
        <ChevronDown size={14} aria-hidden="true" />
      </button>
      {open && (
        <ul
          id={menuId}
          className="absolute top-full left-0 z-100 mt-1.5 flex w-[280px] list-none flex-col gap-1 rounded-lg border border-[#E7E7E4] bg-white p-2 shadow-lg"
        >
          {FEATURES.map((feature) => (
            <li key={feature.href}>
              <Link
                href={feature.href}
                className="block rounded-md px-3 py-2.5 transition-colors hover:bg-[#F3F2EF]"
                onClick={() => setOpen(false)}
              >
                <span className="mb-0.5 block text-base font-semibold text-[#111110]">
                  {feature.title}
                </span>
                <span className="block text-xs leading-snug text-[#3A3A3A]/80">
                  {feature.description}
                </span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

/**
 * Shell A — Marketing Topbar rendered exclusively on landing and auth pages
 * (/, /sign-in, /sign-up).
 */
export function Navbar() {
  const pathname = usePathname();
  const [mobileOpen, setMobileOpen] = useState(false);
  const [prevPathname, setPrevPathname] = useState(pathname);
  const [scrolled, setScrolled] = useState(false);
  const mobileMenuId = useId();
  const hamburgerRef = useRef<HTMLButtonElement>(null);
  const isLanding = pathname === '/';

  if (pathname !== prevPathname) {
    setPrevPathname(pathname);
    setMobileOpen(false);
  }

  useEffect(() => {
    if (!isLanding) return;
    const onScroll = () => {
      const threshold = window.innerWidth >= 768 ? window.innerHeight * 0.45 : 24;
      setScrolled(window.scrollY > threshold);
    };
    onScroll();
    window.addEventListener('scroll', onScroll, { passive: true });
    window.addEventListener('resize', onScroll, { passive: true });
    return () => {
      window.removeEventListener('scroll', onScroll);
      window.removeEventListener('resize', onScroll);
    };
  }, [isLanding]);

  useEffect(() => {
    if (!mobileOpen) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setMobileOpen(false);
        hamburgerRef.current?.focus();
      }
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, [mobileOpen]);

  const isActive = (href: string) => pathname === href || pathname.startsWith(`${href}/`);
  const closeMobile = () => setMobileOpen(false);

  const navLinkClass = (active: boolean) =>
    cn(
      'rounded-full px-3 py-1.5 text-base font-medium whitespace-nowrap text-[#3A3A3A] transition-colors hover:bg-[#E7E7E4]/70 hover:text-[#111110]',
      active && 'bg-[#E7E7E4] font-semibold text-[#111110]',
    );

  const mobileLinkClass = (active: boolean) =>
    cn(
      'flex min-h-11 items-center rounded-md px-3 py-2 text-md font-medium text-[#3A3A3A] transition-colors hover:bg-[#F3F2EF] hover:text-[#111110]',
      active && 'bg-[#F3F2EF] font-semibold text-[#111110]',
    );

  return (
    <header
      className={cn(
        'inset-x-0 z-50 flex h-16 items-center border-b transition-colors duration-300',
        isLanding
          ? scrolled || mobileOpen
            ? 'fixed top-0 border-[#E7E7E4] bg-[#F3F2EF]/88 backdrop-blur-md'
            : 'fixed top-0 border-transparent bg-transparent'
          : 'relative border-[#E7E7E4] bg-[#F3F2EF]/90 backdrop-blur-md',
      )}
    >
      <nav
        className="mx-auto flex w-full max-w-[1320px] items-center justify-between px-4 sm:px-6"
        aria-label="Main"
      >
        <div className="flex items-center">
          <RefirmLogo href="/" ariaLabel="REFIRM home" onClick={closeMobile} />
        </div>

        <div className="hidden items-center gap-4 lg:flex">
          <FeaturesMenu />
          <Link
            href="/judgments"
            className={navLinkClass(isActive('/judgments'))}
            aria-current={isActive('/judgments') ? 'page' : undefined}
          >
            Judgments
          </Link>
          <Link
            href="/acts"
            className={navLinkClass(isActive('/acts'))}
            aria-current={isActive('/acts') ? 'page' : undefined}
          >
            Acts
          </Link>
          <Link href="/workspaces?tab=free-arguments" className={navLinkClass(false)}>
            Arguments
          </Link>
          <Link
            href="/intake"
            className={navLinkClass(isActive('/intake'))}
            aria-current={isActive('/intake') ? 'page' : undefined}
          >
            Intake
          </Link>
        </div>

        <div className="hidden items-center gap-3 lg:flex">
          <Link href="/workspaces" className={buttonClassName({ variant: 'primary', size: 'sm' })}>
            Open Workspace
          </Link>
          <Show when="signed-in">
            <UserButton />
          </Show>
          <Show when="signed-out">
            <SignInButton mode="modal">
              <Button variant="secondary" size="sm">
                Sign In
              </Button>
            </SignInButton>
          </Show>
        </div>

        <div className="flex items-center gap-2.5 lg:hidden">
          <Show when="signed-in">
            <UserButton />
          </Show>
          <button
            ref={hamburgerRef}
            type="button"
            className="inline-flex h-10 w-10 items-center justify-center rounded-md border border-[#E7E7E4] bg-white text-[#111110] transition-colors hover:bg-[#F3F2EF]"
            aria-expanded={mobileOpen}
            aria-controls={mobileMenuId}
            aria-label={mobileOpen ? 'Close navigation menu' : 'Open navigation menu'}
            onClick={() => setMobileOpen((value) => !value)}
          >
            {mobileOpen ? (
              <X size={20} aria-hidden="true" />
            ) : (
              <Menu size={20} aria-hidden="true" />
            )}
          </button>
        </div>
      </nav>

      {mobileOpen && (
        <div
          id={mobileMenuId}
          className="fixed top-16 right-0 left-0 z-[999] flex max-h-[calc(100dvh-64px)] flex-col gap-4 overflow-y-auto border-b border-[#E7E7E4] bg-white px-4 pt-4 pb-6 shadow-lg sm:px-6 lg:hidden"
        >
          <div className="flex flex-col gap-1">
            <Link
              href="/judgments"
              className={mobileLinkClass(isActive('/judgments'))}
              aria-current={isActive('/judgments') ? 'page' : undefined}
              onClick={closeMobile}
            >
              Judgments
            </Link>
            <Link
              href="/acts"
              className={mobileLinkClass(isActive('/acts'))}
              aria-current={isActive('/acts') ? 'page' : undefined}
              onClick={closeMobile}
            >
              Acts
            </Link>
            <Link
              href="/workspaces?tab=free-arguments"
              className={mobileLinkClass(false)}
              onClick={closeMobile}
            >
              Arguments
            </Link>
            <Link
              href="/intake"
              className={mobileLinkClass(isActive('/intake'))}
              aria-current={isActive('/intake') ? 'page' : undefined}
              onClick={closeMobile}
            >
              Intake
            </Link>
          </div>

          <div className="border-t border-[#E7E7E4] px-3 pt-2 text-xs font-bold tracking-wider text-[#3A3A3A]/70 uppercase">
            Features
          </div>
          <div className="flex flex-col gap-1">
            {FEATURES.map((feature) => (
              <Link
                key={feature.href}
                href={feature.href}
                className="block rounded-md px-3 py-2.5 transition-colors hover:bg-[#F3F2EF]"
                onClick={closeMobile}
              >
                <span className="mb-0.5 block text-base font-semibold text-[#111110]">
                  {feature.title}
                </span>
                <span className="block text-xs leading-snug text-[#3A3A3A]/75">
                  {feature.description}
                </span>
              </Link>
            ))}
          </div>

          <div className="flex flex-col gap-2.5 border-t border-[#E7E7E4] pt-3">
            <Link
              href="/workspaces"
              className={buttonClassName({ variant: 'primary', size: 'md', className: 'w-full' })}
              onClick={closeMobile}
            >
              Open Workspace
            </Link>
            <Show when="signed-out">
              <SignInButton mode="modal">
                <Button variant="secondary" size="md" className="w-full" onClick={closeMobile}>
                  Sign In
                </Button>
              </SignInButton>
            </Show>
          </div>
        </div>
      )}
    </header>
  );
}
