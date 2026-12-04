'use client';

import { UserButton } from '@clerk/nextjs';
import { Lock, Menu, X } from 'lucide-react';
import { BrandLogo } from '@/components/ui/BrandLogo';
import { Button } from '@/components/ui/Button';

interface WorkspaceHeaderProps {
  isTemporary: boolean;
  /** Present when the current temporary chat can be saved as a matter. */
  onSaveTemporary?: () => void;
  mobileMenuOpen?: boolean;
  onToggleMobileMenu?: () => void;
}

export function WorkspaceHeader({
  isTemporary,
  onSaveTemporary,
  mobileMenuOpen = false,
  onToggleMobileMenu,
}: WorkspaceHeaderProps) {
  return (
    <div className="z-50 flex flex-col">
      <header className="flex h-14 items-center justify-between gap-3 border-b border-gray-200 bg-white px-4 sm:px-6">
        <div className="flex items-center gap-3">
          {onToggleMobileMenu && (
            <Button
              variant="secondary"
              size="sm"
              iconOnly
              className="sm:hidden"
              onClick={onToggleMobileMenu}
              aria-expanded={mobileMenuOpen}
              aria-controls="workspace-sidebar"
              aria-label={mobileMenuOpen ? 'Close navigation menu' : 'Open navigation menu'}
            >
              {mobileMenuOpen ? (
                <X size={18} aria-hidden="true" />
              ) : (
                <Menu size={18} aria-hidden="true" />
              )}
            </Button>
          )}
          <BrandLogo
            href="/workspaces?tab=home"
            ariaLabel="Refirm workspace home"
            className="text-lg"
          />
        </div>

        <div className="flex items-center gap-4">
          <span className="hidden text-xs font-medium text-gray-400 sm:inline">
            Plans &amp; credits — coming soon
          </span>
          <div className="flex items-center">
            <UserButton />
          </div>
        </div>
      </header>

      {isTemporary && (
        <div
          className="flex flex-wrap items-center justify-between gap-2 border-b border-warning-700/20 bg-warning-50 px-4 py-1.5 text-xs font-medium text-warning-700 sm:px-6"
          role="status"
        >
          <span className="inline-flex items-center gap-1.5">
            <Lock size={12} aria-hidden="true" />
            <span>Temporary session — not saved to history</span>
          </span>
          {onSaveTemporary && (
            <button
              type="button"
              className="rounded-full bg-warning-700 px-2.5 py-0.5 text-xs font-semibold text-white transition-opacity hover:opacity-90"
              onClick={onSaveTemporary}
              title="Save this consultation as a permanent Matter"
            >
              Save as matter
            </button>
          )}
        </div>
      )}
    </div>
  );
}
