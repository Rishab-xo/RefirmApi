import type { SVGProps } from 'react';

export interface RefirmIconProps extends SVGProps<SVGSVGElement> {
  size?: number;
  strokeWidth?: number;
}

/**
 * Architectural stepped legal dossier icon for Matters and Case Bundles.
 * Crisp 1.65px stroke with subtle geometric folder fold — replaces stock Briefcase/Scale icons.
 */
export function MatterDossierIcon({
  size = 16,
  strokeWidth = 1.65,
  className,
  ...props
}: RefirmIconProps) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
      {...props}
    >
      <path d="M3.5 6.5A2 2 0 0 1 5.5 4.5H9.6L11.4 6.5H18.5A2 2 0 0 1 20.5 8.5V17.5A2 2 0 0 1 18.5 19.5H5.5A2 2 0 0 1 3.5 17.5V6.5Z" />
      <path d="M3.5 9.75H20.5" strokeOpacity="0.45" />
      <path d="M8 13.75H16" />
      <path d="M8 16.5H12.5" strokeOpacity="0.6" />
    </svg>
  );
}

/**
 * Architectural balance scale with tapered crossbeam, geometric triangles, and stepped plinth.
 */
export function PrecedentScaleIcon({
  size = 16,
  strokeWidth = 1.65,
  className,
  ...props
}: RefirmIconProps) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
      {...props}
    >
      <path d="M12 3.5V19.5" />
      <path d="M8 20.5H16" />
      <path d="M5 7H19" />
      <path d="M5 7L2.75 13.25C2.75 14.5 4.25 15.25 5 15.25C5.75 15.25 7.25 14.5 7.25 13.25L5 7Z" />
      <path d="M19 7L16.75 13.25C16.75 14.5 18.25 15.25 19 15.25C19.75 15.25 21.25 14.5 21.25 13.25L19 7Z" />
    </svg>
  );
}

/**
 * Architectural advocacy / argument folio icon with structured brief bars and seal notch.
 */
export function AdvocacyIcon({
  size = 16,
  strokeWidth = 1.65,
  className,
  ...props
}: RefirmIconProps) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
      {...props}
    >
      <rect x="4.5" y="3.5" width="15" height="17" rx="2" />
      <path d="M8.5 3.5V20.5" strokeOpacity="0.45" />
      <path d="M11.5 8.25H16.5" />
      <path d="M11.5 11.75H16.5" />
      <path d="M11.5 15.25H14.5" />
    </svg>
  );
}

/**
 * Clean architectural court / statute colonnade icon.
 */
export function StatutePillarIcon({
  size = 16,
  strokeWidth = 1.65,
  className,
  ...props
}: RefirmIconProps) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
      {...props}
    >
      <path d="M3.5 8.5L12 3.75L20.5 8.5H3.5Z" />
      <path d="M6.5 11V17" />
      <path d="M12 11V17" />
      <path d="M17.5 11V17" />
      <path d="M4 20H20" />
    </svg>
  );
}
