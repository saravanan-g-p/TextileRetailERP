import { describe, expect, it } from 'vitest';
import { formatInr, formatQty, subtractMoney, sumMoney, toPaise } from './money';

describe('money', () => {
  it('adds amounts exactly in paise', () => {
    expect(sumMoney([0.1, 0.2])).toBe(0.3);
    expect(sumMoney(['1299.00', 240.5, null, undefined, ''])).toBe(1539.5);
  });

  it('parses strings and negative values', () => {
    expect(toPaise('12.5')).toBe(1250);
    expect(toPaise('-3.05')).toBe(-305);
    expect(toPaise(19.99)).toBe(1999);
  });

  it('subtracts without float drift', () => {
    expect(subtractMoney(5000, 4999.99)).toBe(0.01);
  });

  it('formats rupees with Indian grouping', () => {
    expect(formatInr(1234567.5)).toBe('12,34,567.50');
    expect(formatInr(null)).toBe('');
  });

  it('formats quantities with up to three decimals', () => {
    expect(formatQty(2.5)).toBe('2.5');
    expect(formatQty('100.000')).toBe('100');
  });
});
