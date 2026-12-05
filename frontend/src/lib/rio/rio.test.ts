import { describe, expect, it } from 'vitest';
import { matchRioLocalIntent, RIO_HELP_TOPICS } from './assistant';

describe('matchRioLocalIntent', () => {
  it('matches navigation intents for sections', () => {
    const actsMatch = matchRioLocalIntent('open acts', null);
    expect(actsMatch).toEqual({
      kind: 'nav',
      title: 'Acts',
      description: 'Browse Indian Bare Acts and IPC/CrPC/IEA to BNS/BNSS/BSA.',
      href: '/acts',
      actionLabel: 'Open Acts',
    });

    const judgmentsMatch = matchRioLocalIntent('go to judgments', 'ws-123');
    expect(judgmentsMatch).toMatchObject({
      kind: 'nav',
      title: 'Judgments',
      href: '/judgments',
      actionLabel: 'Open Judgments',
    });

    const argumentsMatch = matchRioLocalIntent('arguments', 'ws-123');
    expect(argumentsMatch).toMatchObject({
      kind: 'nav',
      title: 'Arguments',
      href: '/workspaces/ws-123?tab=free-arguments',
    });
  });

  it('matches create matter intent', () => {
    const res = matchRioLocalIntent('create matter', null);
    expect(res).toMatchObject({ kind: 'new-matter', actionLabel: 'New Matter' });
  });

  it('matches built-in help topics verbatim', () => {
    for (const topic of RIO_HELP_TOPICS) {
      const res = matchRioLocalIntent(topic.question, 'ws-abc');
      expect(res?.kind).toBe('help');
    }
  });

  it('returns null for open-ended legal research questions', () => {
    expect(
      matchRioLocalIntent(
        'Does filing a chargesheet cancel anticipatory bail under Sushila Aggarwal?',
        null,
      ),
    ).toBeNull();
  });
});
