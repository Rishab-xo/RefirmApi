'use client';

import { UserButton } from '@clerk/nextjs';
import { ArrowUpRight, ChevronDown, HelpCircle, Lock } from 'lucide-react';
import Link from 'next/link';

interface WorkspaceHeaderProps {
  isTemporary: boolean;
  /** Present when the current temporary chat can be saved as a matter. */
  onSaveTemporary?: () => void;
}

export function WorkspaceHeader({ isTemporary, onSaveTemporary }: WorkspaceHeaderProps) {
  return (
    <header className="lawgic-top-header">
      <div className="header-left">
        <Link
          href="/workspaces?tab=home"
          className="lawgic-logo"
          aria-label="Refirm workspace home"
        >
          <svg
            className="logo-swirl-icon"
            viewBox="0 0 24 24"
            fill="none"
            stroke="#6366f1"
            strokeWidth="2.2"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            <path d="M12 2a10 10 0 1 0 10 10A10 10 0 0 0 12 2Zm0 0v20M2 12h20" opacity="0.2" />
            <path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2Z" />
            <path d="M12 7a5 5 0 1 1-5 5" />
          </svg>
          <span className="logo-text">Refirm</span>
        </Link>
      </div>

      {isTemporary && (
        <div className="temporary-session-badge" role="status">
          <Lock size={12} aria-hidden="true" />
          <span>Temporary Session · Not saved to history</span>
          {onSaveTemporary && (
            <button
              type="button"
              className="btn-promote-temp"
              onClick={onSaveTemporary}
              title="Save this consultation as a permanent Matter"
            >
              Save as Matter
            </button>
          )}
        </div>
      )}

      <div className="header-right">
        <button type="button" className="btn-credits-dropdown" disabled title="Coming soon">
          <span className="credits-number">Credits</span>
          <span className="coming-soon-tag">Soon</span>
          <ChevronDown size={14} aria-hidden="true" />
        </button>

        <button type="button" className="btn-upgrade-pro" disabled title="Coming soon">
          <ArrowUpRight size={14} className="upgrade-icon" aria-hidden="true" />
          <span>Upgrade to Pro</span>
          <span className="coming-soon-tag">Soon</span>
        </button>

        <button
          type="button"
          className="btn-header-icon"
          disabled
          title="Help centre coming soon"
          aria-label="Help centre (coming soon)"
        >
          <HelpCircle size={18} aria-hidden="true" />
        </button>

        <div className="user-avatar-wrap">
          <UserButton />
        </div>
      </div>
    </header>
  );
}
