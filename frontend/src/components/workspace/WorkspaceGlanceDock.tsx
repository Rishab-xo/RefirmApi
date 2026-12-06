'use client';

import { ArrowRight, BarChart2, FileText, Folder } from 'lucide-react';
import Link from 'next/link';
import { useWorkspaceShell } from '@/components/layout/WorkspaceShellContext';
import { PrecedentScaleIcon } from '@/components/ui/RefirmIcons';
import { UnlockProCard } from '@/components/ui/UnlockProCard';
import { cn } from '@/lib/cn';
import { formatDateShort, workspaceHref } from '@/lib/workspaces/view';

/**
 * Full-width frosted-glass summary dock spanning beneath BOTH the Center Content
 * and Right REFIRM Assistant Panel on Workspace Home.
 */
export function WorkspaceGlanceDock({ className }: { className?: string }) {
  const { glanceMetrics, activeWorkspaceId, setUpgradeOpen } = useWorkspaceShell();

  const mattersSubtext =
    glanceMetrics.recentMattersThisMonth > 0
      ? `${glanceMetrics.recentMattersThisMonth} active this month`
      : glanceMetrics.mattersCount > 0
        ? 'Active in workspace'
        : 'No matters yet';

  const documentsSubtext =
    glanceMetrics.documentsCount > 0 ? 'Across active matters' : 'No documents yet';

  const hearingsSubtext = glanceMetrics.nextHearingDate
    ? `Next: ${formatDateShort(glanceMetrics.nextHearingDate)}`
    : 'No upcoming hearings';

  return (
    <section
      aria-label="Your Workspace at a Glance"
      className={cn(
        'w-full rounded-2xl border border-white/85 bg-white/65 px-5 pt-4 pb-5 shadow-[0_10px_30px_rgba(180,80,35,0.06)] backdrop-blur-xl',
        className,
      )}
    >
      <div className="mb-3.5 flex items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <BarChart2 size={15} className="text-[#3A3A3A]/75" aria-hidden="true" />
          <h2 className="font-display text-sm font-semibold tracking-[-0.01em] text-[#111110]">
            Your Workspace at a Glance
          </h2>
        </div>

        <Link
          href={workspaceHref(activeWorkspaceId, 'matter')}
          className="inline-flex items-center gap-1 text-xs font-medium text-[#3A3A3A] transition-colors hover:text-[#A83814]"
        >
          <span>View Details</span>
          <ArrowRight size={13} aria-hidden="true" />
        </Link>
      </div>

      <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-2 lg:grid-cols-[1fr_1fr_1fr_1.45fr]">
        {/* 1. Matters Tile */}
        <Link
          href={workspaceHref(activeWorkspaceId, 'matter')}
          className="group flex items-center gap-3.5 rounded-2xl border border-white/70 bg-white/48 px-4 py-4 backdrop-blur-md transition-all hover:-translate-y-0.5 hover:border-[#A83814]/25 hover:bg-white/75"
        >
          <span className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-[#FBE4D6]/85 text-[#A83814]">
            <Folder size={20} strokeWidth={1.75} aria-hidden="true" />
          </span>
          <div className="min-w-0">
            <div className="font-display text-2xl leading-none font-semibold text-[#111110]">
              {glanceMetrics.loading ? '—' : glanceMetrics.mattersCount}
            </div>
            <div className="mt-1 text-xs font-medium text-[#3A3A3A]">Matters</div>
            <div className="mt-0.5 truncate text-[11px] font-medium text-[#2F5C3F]">
              {mattersSubtext}
            </div>
          </div>
        </Link>

        {/* 2. Documents Tile */}
        <Link
          href={workspaceHref(activeWorkspaceId, 'documents')}
          className="group flex items-center gap-3.5 rounded-2xl border border-white/70 bg-white/48 px-4 py-4 backdrop-blur-md transition-all hover:-translate-y-0.5 hover:border-[#A83814]/25 hover:bg-white/75"
        >
          <span className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-[#FBE4D6]/85 text-[#A83814]">
            <FileText size={20} strokeWidth={1.75} aria-hidden="true" />
          </span>
          <div className="min-w-0">
            <div className="font-display text-2xl leading-none font-semibold text-[#111110]">
              {glanceMetrics.loading ? '—' : glanceMetrics.documentsCount}
            </div>
            <div className="mt-1 text-xs font-medium text-[#3A3A3A]">Documents</div>
            <div className="mt-0.5 truncate text-[11px] font-medium text-[#3A3A3A]/75">
              {documentsSubtext}
            </div>
          </div>
        </Link>

        {/* 3. Upcoming Hearings Tile */}
        <Link
          href={workspaceHref(activeWorkspaceId, 'case-tracking')}
          className="group flex items-center gap-3.5 rounded-2xl border border-white/70 bg-white/48 px-4 py-4 backdrop-blur-md transition-all hover:-translate-y-0.5 hover:border-[#A83814]/25 hover:bg-white/75"
        >
          <span className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-[#FBE4D6]/85 text-[#A83814]">
            <PrecedentScaleIcon size={20} strokeWidth={1.75} aria-hidden="true" />
          </span>
          <div className="min-w-0">
            <div className="font-display text-2xl leading-none font-semibold text-[#111110]">
              {glanceMetrics.loading ? '—' : glanceMetrics.upcomingHearingsCount}
            </div>
            <div className="mt-1 text-xs font-medium text-[#3A3A3A]">Upcoming Hearings</div>
            <div className="mt-0.5 truncate text-[11px] text-[#3A3A3A]/75">{hearingsSubtext}</div>
          </div>
        </Link>

        {/* 4. Unlock Pro Features Card — richer layered gradient with curved silky ribbon */}
        <UnlockProCard onUpgrade={() => setUpgradeOpen(true)} />
      </div>
    </section>
  );
}
