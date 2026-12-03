import { describe, expect, it } from 'vitest';
import { parseBriefAssumptions } from './parseBrief';

describe('parseBriefAssumptions', () => {
  it('extracts a numbered assumptions section between other sections', () => {
    const brief =
      '## I. FACTS\nTenant vacated.\n\n## IV. ASSUMPTIONS MADE\nDeposit assumed to be ₹65,000.\n\n## V. NEXT STEPS\nSend notice.';
    const parsed = parseBriefAssumptions(brief);
    expect(parsed.assumptions).toBe('Deposit assumed to be ₹65,000.');
    expect(parsed.body).toContain('## I. FACTS');
    expect(parsed.body).toContain('## V. NEXT STEPS');
    expect(parsed.body).not.toMatch(/ASSUMPTIONS/i);
  });

  it('handles a trailing, title-case level-3 heading', () => {
    const parsed = parseBriefAssumptions('## Facts\nA.\n\n### Key Assumptions:\nForum is Delhi.');
    expect(parsed.assumptions).toBe('Forum is Delhi.');
    expect(parsed.body).toBe('## Facts\nA.');
  });

  it('returns the brief unchanged when there is no assumptions section', () => {
    const brief = '## Facts\nNothing assumed.';
    expect(parseBriefAssumptions(brief)).toEqual({ assumptions: null, body: brief });
  });

  it('handles empty input', () => {
    expect(parseBriefAssumptions(null)).toEqual({ assumptions: null, body: '' });
  });
});
