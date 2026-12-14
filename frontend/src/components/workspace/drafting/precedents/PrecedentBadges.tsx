import { Badge } from '@/components/ui/Badge';
import { isCounselSupplied } from '@/lib/drafting/precedentWeave';
import type { PrecedentPostureTag, PrecedentSourceType } from '@/lib/drafting/types';

/** Verified vs counsel-supplied. A counsel-typed authority is never labelled as verified. */
export function PrecedentSourceBadge({ sourceType }: { sourceType: PrecedentSourceType | null }) {
  if (isCounselSupplied(sourceType)) {
    return (
      <Badge variant="warning" title="Added by counsel — not verified against the SC index">
        Counsel-supplied
      </Badge>
    );
  }
  if (sourceType === 'SC_VERIFIED') {
    return (
      <Badge variant="success" title="Verified Supreme Court authority">
        SC verified
      </Badge>
    );
  }
  if (sourceType === 'SAVED_UNRESOLVED') {
    return (
      <Badge variant="neutral" title="Saved earlier but no longer found in the verified index">
        Not verified
      </Badge>
    );
  }
  return null;
}

const POSTURE_LABELS: Record<string, string> = {
  SUPPORTS_CLIENT: 'Supports client',
  DISTINGUISH: 'Distinguish',
};

export function PrecedentPostureBadge({ postureTag }: { postureTag: PrecedentPostureTag | null }) {
  if (!postureTag) return null;
  return (
    <Badge variant={postureTag === 'DISTINGUISH' ? 'neutral' : 'accent'}>
      {POSTURE_LABELS[postureTag] ?? postureTag}
    </Badge>
  );
}
