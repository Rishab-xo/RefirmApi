import { Badge } from '@/components/ui/Badge';
import type { IracBrief } from '@/lib/judgments/types';

/** Structured IRAC brief (Issues, Rules, Application, Conclusion) for a judgment. */
export function JudgmentIracBriefView({ iracBrief }: { iracBrief: IracBrief | null | undefined }) {
  const facts = iracBrief?.facts?.trim() ?? '';
  const issuesFramed = iracBrief?.issuesFramed ?? [];
  const provisionsCited = iracBrief?.provisionsCited ?? [];
  const ratioDecidendi = iracBrief?.ratioDecidendi?.trim() ?? '';
  const finalOrderHeld = iracBrief?.finalOrderHeld?.trim() ?? '';

  const hasContent =
    facts !== '' ||
    issuesFramed.length > 0 ||
    provisionsCited.length > 0 ||
    ratioDecidendi !== '' ||
    finalOrderHeld !== '';

  if (!hasContent) {
    return (
      <div className="rounded-md border border-gray-200 bg-gray-50 p-4">
        <div className="mb-1 text-sm font-semibold text-gray-900">IRAC brief not available</div>
        <p className="text-sm leading-normal text-gray-500">
          A structured brief has not been generated for this judgment yet. You can read the full
          text or explore its related authorities.
        </p>
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-4 text-base leading-normal text-gray-700">
      {facts && (
        <div className="flex flex-col gap-1">
          <span className="text-xs font-semibold tracking-wider text-gray-500 uppercase">
            Facts
          </span>
          <p>{facts}</p>
        </div>
      )}

      {issuesFramed.length > 0 && (
        <div className="flex flex-col gap-1.5">
          <span className="text-xs font-semibold tracking-wider text-gray-500 uppercase">
            Issues Framed
          </span>
          <ul className="flex list-disc flex-col gap-1 pl-5">
            {issuesFramed.map((issue, i) => (
              <li key={i}>{issue}</li>
            ))}
          </ul>
        </div>
      )}

      {provisionsCited.length > 0 && (
        <div className="flex flex-col gap-2">
          <span className="text-xs font-semibold tracking-wider text-gray-500 uppercase">
            Statutes &amp; Provisions Cited
          </span>
          <div className="flex flex-wrap gap-1.5">
            {provisionsCited.map((provision, i) => (
              <Badge key={i} variant="neutral">
                {provision}
              </Badge>
            ))}
          </div>
        </div>
      )}

      {ratioDecidendi && (
        <div className="rounded-md border border-success-700/20 bg-success-50 p-4">
          <span className="mb-1 block text-xs font-semibold tracking-wider text-success-700 uppercase">
            Ratio Decidendi
          </span>
          <p className="font-semibold text-gray-900">{ratioDecidendi}</p>
        </div>
      )}

      {finalOrderHeld && (
        <div className="flex flex-col gap-1">
          <span className="text-xs font-semibold tracking-wider text-gray-500 uppercase">
            Final Order Held
          </span>
          <p>{finalOrderHeld}</p>
        </div>
      )}
    </div>
  );
}
