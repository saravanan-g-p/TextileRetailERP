import { describe, expect, it } from 'vitest';
import { formatDateTime, todayInKolkata } from './dates';

describe('dates', () => {
  it('gives the business date in India as yyyy-mm-dd', () => {
    expect(todayInKolkata()).toMatch(/^\d{4}-\d{2}-\d{2}$/);
  });

  it('treats server timestamps without a zone as UTC', () => {
    // 18:30 UTC is midnight in India (UTC+5:30).
    expect(formatDateTime('2026-11-30T18:30:00')).toContain('12:00');
    expect(formatDateTime(null)).toBe('');
  });
});
