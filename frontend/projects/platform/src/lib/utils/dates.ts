/** Business dates are Asia/Kolkata calendar days (the backend's BusinessClock). */
const ymd = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata', year: 'numeric', month: '2-digit', day: '2-digit' });
const display = new Intl.DateTimeFormat('en-IN', { timeZone: 'Asia/Kolkata', day: '2-digit', month: 'short', year: 'numeric' });
const displayTime = new Intl.DateTimeFormat('en-IN', {
  timeZone: 'Asia/Kolkata', day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit',
});

export function todayInKolkata(): string {
  return ymd.format(new Date());
}

/** "2026-11-30" -> "30 Nov 2026"; backend timestamps are UTC without zone, so a 'Z' is added before parsing. */
export function formatDate(value: string | null | undefined): string {
  if (!value) {
    return '';
  }
  return display.format(new Date(value.length === 10 ? value + 'T00:00:00+05:30' : utc(value)));
}

export function formatDateTime(value: string | null | undefined): string {
  return value ? displayTime.format(new Date(utc(value))) : '';
}

function utc(value: string): string {
  return /[zZ]|[+-]\d\d:\d\d$/.test(value) ? value : value + 'Z';
}
