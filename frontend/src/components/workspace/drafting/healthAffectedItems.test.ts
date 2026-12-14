import { describe, expect, it } from 'vitest';
import { humaniseAffectedItem, toAffectedItemChips } from './healthAffectedItems';

const PARTICULARS = [
  { key: 'drawer_name', label: 'Drawer Name (Opposite Party)' },
  { key: 'payee_bank_branch', label: 'Payee Bank Branch' },
];

describe('humaniseAffectedItem', () => {
  it('turns snake_case identifiers into sentence case', () => {
    expect(humaniseAffectedItem('drawer_name')).toBe('Drawer name');
    expect(humaniseAffectedItem('CHEQUE_RETURN_DATE')).toBe('Cheque return date');
  });

  it('leaves free text unchanged apart from trimming', () => {
    expect(humaniseAffectedItem('  Section 138 NI Act ')).toBe('Section 138 NI Act');
    expect(humaniseAffectedItem('Facts')).toBe('Facts');
    expect(humaniseAffectedItem('snake_case with spaces')).toBe('snake_case with spaces');
  });
});

describe('toAffectedItemChips', () => {
  it('maps particular keys to their labels and keeps the key for focusing', () => {
    expect(toAffectedItemChips(['payee_bank_branch'], PARTICULARS)).toEqual([
      { label: 'Payee Bank Branch', particularKey: 'payee_bank_branch' },
    ]);
  });

  it('removes a raw key and its label as duplicates, ignoring case', () => {
    expect(
      toAffectedItemChips(
        ['drawer_name', 'Drawer Name (Opposite Party)', 'DRAWER NAME (OPPOSITE PARTY)'],
        PARTICULARS,
      ),
    ).toEqual([{ label: 'Drawer Name (Opposite Party)', particularKey: 'drawer_name' }]);
  });

  it('matches a particular by its label too', () => {
    expect(toAffectedItemChips(['payee bank branch'], PARTICULARS)).toEqual([
      { label: 'Payee Bank Branch', particularKey: 'payee_bank_branch' },
    ]);
  });

  it('humanises unknown identifiers, keeps free text and drops blanks', () => {
    expect(toAffectedItemChips(['notice_date', '', '  ', 'Facts', 'facts'], PARTICULARS)).toEqual([
      { label: 'Notice date', particularKey: null },
      { label: 'Facts', particularKey: null },
    ]);
  });

  it('lets a later duplicate that names a particular lend its key', () => {
    const particulars = [{ key: 'nd', label: 'Notice date' }];
    expect(toAffectedItemChips(['notice_date', 'nd'], particulars)).toEqual([
      { label: 'Notice date', particularKey: 'nd' },
    ]);
  });

  it('keeps first-seen order and works with no particulars', () => {
    expect(toAffectedItemChips(['b_item', 'a_item'], [])).toEqual([
      { label: 'B item', particularKey: null },
      { label: 'A item', particularKey: null },
    ]);
  });
});
