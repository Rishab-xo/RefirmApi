import { CaseSummaryFloatCard } from './CaseSummaryFloatCard';
import { CaseTrackingFloatCard } from './CaseTrackingFloatCard';
import { DraftDocumentFloatCard } from './DraftDocumentFloatCard';
import { PdfToolsFloatCard } from './PdfToolsFloatCard';
import { WorkspaceChipFloatCard } from './WorkspaceChipFloatCard';

/**
 * Layer 3 — Floating 3D glass UI cards (`z-20`) symmetrically balanced around
 * the 50% optical axis inside a centered max-w-[1440px] perspective stage.
 * - >= 1280px (xl): full spatial 5-card 3D layout with equal left/right gaps from the chip
 * - 1024px–1279px (lg): proportional 82% scale near outer margins
 * - 768px–1023px (md): compact 66% scale keeping centered chip unobstructed
 * - < 768px (mobile): clean non-overlapping 2-pill top strip
 */
export function HeroFloatingLayer() {
  return (
    <div className="pointer-events-none relative z-20 mx-auto h-full w-full max-w-[1440px]">
      {/* Tablet / Laptop / Desktop spatial 3D stage (>= 768px) */}
      <div className="relative hidden h-full w-full [perspective:1200px] md:block">
        {/* Card 1: Case Summary (Top-Left) */}
        <div className="pointer-events-auto absolute top-[26%] left-3 origin-left scale-[0.65] lg:top-[25%] lg:left-6 lg:scale-[0.82] xl:left-16 xl:scale-100">
          <CaseSummaryFloatCard className="[transform:rotateZ(7deg)_rotateY(8deg)_rotateX(4deg)]" />
        </div>

        {/* Card 2: Case Tracking (Bottom-Left) */}
        <div className="pointer-events-auto absolute top-[59%] left-3 origin-left scale-[0.68] lg:top-[58%] lg:left-6 lg:scale-[0.84] xl:left-20 xl:scale-100">
          <CaseTrackingFloatCard className="[transform:rotateZ(-6deg)_rotateY(8deg)]" />
        </div>

        {/* Card 3: Legal Workspace nested pill (Top-Right) */}
        <div className="pointer-events-auto absolute top-[20%] right-6 origin-right scale-[0.72] lg:top-[20%] lg:right-12 lg:scale-[0.86] xl:right-32 xl:scale-100">
          <WorkspaceChipFloatCard className="[transform:rotateZ(8deg)_rotateY(-8deg)]" />
        </div>

        {/* Card 4: Wide 2:1 Draft Document (Middle-Right) */}
        <div className="pointer-events-auto absolute top-[39%] right-3 origin-right scale-[0.65] lg:top-[38%] lg:right-6 lg:scale-[0.82] xl:right-16 xl:scale-100">
          <DraftDocumentFloatCard className="[transform:rotateZ(8deg)_rotateY(-8deg)]" />
        </div>

        {/* Card 5: PDF Tools (Bottom-Right) */}
        <div className="pointer-events-auto absolute top-[73%] right-5 origin-right scale-[0.70] lg:top-[72%] lg:right-10 lg:scale-[0.86] xl:right-24 xl:scale-100">
          <PdfToolsFloatCard className="[transform:rotateZ(10deg)_rotateY(-6deg)]" />
        </div>
      </div>

      {/* Mobile (< 768px): lightweight top strip below main heading keeping centered hand & chip unobstructed */}
      <div className="scrollbar-none pointer-events-auto flex items-center justify-start gap-2.5 overflow-x-auto px-4 pt-[122px] sm:justify-center md:hidden">
        <WorkspaceChipFloatCard className="shrink-0" />
        <CaseTrackingFloatCard className="w-[260px] shrink-0" />
      </div>
    </div>
  );
}
