import { CaseSummaryFloatCard } from './CaseSummaryFloatCard';
import { CaseTrackingFloatCard } from './CaseTrackingFloatCard';
import { DraftDocumentFloatCard } from './DraftDocumentFloatCard';
import { PdfToolsFloatCard } from './PdfToolsFloatCard';
import { WorkspaceChipFloatCard } from './WorkspaceChipFloatCard';

/**
 * Layer 3 — Floating 3D glass UI cards (`z-20`) symmetrically balanced around
 * the 50% optical axis inside a centered max-w-[1440px] perspective stage.
 * Cards scale smoothly via `--hero-card-scale` against both viewport width and
 * height (`>= 768px`) so laptop, tablet, and desktop views stay proportionally identical.
 */
export function HeroFloatingLayer() {
  return (
    <div className="pointer-events-none relative z-20 mx-auto hidden h-full w-full max-w-[1440px] md:block">
      <div className="relative h-full w-full [perspective:1200px]">
        {/* Card 1: Case Summary (Top-Left) */}
        <div className="hero-card-slot pointer-events-auto absolute top-[22%] left-[clamp(12px,4.2vw,64px)] origin-top-left">
          <CaseSummaryFloatCard className="[transform:rotateZ(7deg)_rotateY(8deg)_rotateX(4deg)]" />
        </div>

        {/* Card 2: Case Tracking (Bottom-Left) */}
        <div className="hero-card-slot pointer-events-auto absolute top-[57%] left-[clamp(16px,5vw,80px)] origin-top-left">
          <CaseTrackingFloatCard className="[transform:rotateZ(-6deg)_rotateY(8deg)]" />
        </div>

        {/* Card 3: Legal Workspace nested pill (Top-Right) */}
        <div className="hero-card-slot pointer-events-auto absolute top-[16%] right-[clamp(24px,8vw,128px)] origin-top-right">
          <WorkspaceChipFloatCard className="[transform:rotateZ(8deg)_rotateY(-8deg)]" />
        </div>

        {/* Card 4: Wide 2:1 Draft Document (Middle-Right) */}
        <div className="hero-card-slot pointer-events-auto absolute top-[32%] right-[clamp(12px,4.2vw,64px)] origin-top-right">
          <DraftDocumentFloatCard className="[transform:rotateZ(8deg)_rotateY(-8deg)]" />
        </div>

        {/* Card 5: PDF Tools (Bottom-Right) */}
        <div className="hero-card-slot pointer-events-auto absolute top-[72%] right-[clamp(20px,6vw,96px)] origin-top-right">
          <PdfToolsFloatCard className="[transform:rotateZ(10deg)_rotateY(-6deg)]" />
        </div>
      </div>
    </div>
  );
}
