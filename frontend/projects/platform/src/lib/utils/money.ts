/**
 * Exact money arithmetic for display-side sums (two decimals, as the backend stores them). Values travel as numbers
 * in JSON; they are turned into integer paise here, so adding a column of amounts never shows 0.1 + 0.2 errors.
 * The backend stays the authority for every amount that is posted.
 */
export function toPaise(value: number | string | null | undefined): number {
  if (value === null || value === undefined || value === '') {
    return 0;
  }
  const s = typeof value === 'number' ? value.toFixed(2) : value.trim();
  const negative = s.startsWith('-');
  const [whole, frac = ''] = s.replace('-', '').split('.');
  const paise = Number(whole) * 100 + Number((frac + '00').slice(0, 2));
  return negative ? -paise : paise;
}

export function fromPaise(paise: number): number {
  return Math.round(paise) / 100;
}

export function sumMoney(values: ReadonlyArray<number | string | null | undefined>): number {
  return fromPaise(values.reduce<number>((acc, v) => acc + toPaise(v), 0));
}

export function subtractMoney(a: number | string, b: number | string): number {
  return fromPaise(toPaise(a) - toPaise(b));
}

const inr = new Intl.NumberFormat('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const qty = new Intl.NumberFormat('en-IN', { maximumFractionDigits: 3 });

/** 1234567.5 -> "12,34,567.50" (Indian lakh grouping). */
export function formatInr(value: number | string | null | undefined): string {
  if (value === null || value === undefined || value === '') {
    return '';
  }
  return inr.format(fromPaise(toPaise(value)));
}

export function formatQty(value: number | string | null | undefined): string {
  if (value === null || value === undefined || value === '') {
    return '';
  }
  return qty.format(Number(value));
}
