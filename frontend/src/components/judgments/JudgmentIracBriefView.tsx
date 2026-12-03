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
      <div className="irac-content-view">
        <div className="irac-block">
          <span className="irac-label">IRAC brief not available</span>
          <p>
            A structured brief has not been generated for this judgment yet. You can read the full
            text or explore its related authorities.
          </p>
        </div>
      </div>
    );
  }

  return (
    <div className="irac-content-view">
      {facts && (
        <div className="irac-block">
          <span className="irac-label">Facts:</span>
          <p>{facts}</p>
        </div>
      )}

      {issuesFramed.length > 0 && (
        <div className="irac-block">
          <span className="irac-label">Issues Framed:</span>
          <ul>
            {issuesFramed.map((issue, i) => (
              <li key={i}>{issue}</li>
            ))}
          </ul>
        </div>
      )}

      {provisionsCited.length > 0 && (
        <div className="irac-block">
          <span className="irac-label">Statutes &amp; Provisions Cited:</span>
          <div className="prov-tags">
            {provisionsCited.map((provision, i) => (
              <span key={i} className="prov-pill">
                {provision}
              </span>
            ))}
          </div>
        </div>
      )}

      {ratioDecidendi && (
        <div className="irac-block ratio-box">
          <span className="irac-label" style={{ color: '#047857' }}>
            Ratio Decidendi:
          </span>
          <p>
            <strong>{ratioDecidendi}</strong>
          </p>
        </div>
      )}

      {finalOrderHeld && (
        <div className="irac-block">
          <span className="irac-label">Final Order Held:</span>
          <p>{finalOrderHeld}</p>
        </div>
      )}
    </div>
  );
}
