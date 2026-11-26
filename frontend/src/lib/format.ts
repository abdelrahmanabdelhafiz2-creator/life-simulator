/**
 * Money is stored as plain decimals; the currency is a separate label (an ISO 4217 code) chosen by the person: the
 * account's currency (Settings) for the planning pages, and the currency named in a conversation for its decision inputs.
 * No amount is ever converted. Without a currency an amount is shown as a plain number, never as US dollars by default.
 */
let displayCurrency: string | null = null;

/** Normalises a code to an ISO 4217 code the browser can format, or null. */
export function normalizeCurrency(code: string | null | undefined): string | null {
  if (!code) return null;
  const c = code.trim().toUpperCase();
  if (!/^[A-Z]{3}$/.test(c)) return null;
  try {
    new Intl.NumberFormat('en-US', { style: 'currency', currency: c });
    return c;
  } catch {
    return null;
  }
}

/** The account-wide currency used when a call does not name one. Set by the workspace from the preferences. */
export function setDisplayCurrency(code: string | null | undefined) {
  displayCurrency = normalizeCurrency(code);
}

export function getDisplayCurrency(): string | null {
  return displayCurrency;
}

const formatters = new Map<string, Intl.NumberFormat>();
function formatter(currency: string | null, cents: boolean): Intl.NumberFormat {
  const key = `${currency ?? '-'}|${cents ? 2 : 0}`;
  let f = formatters.get(key);
  if (!f) {
    const digits = cents ? { minimumFractionDigits: 2, maximumFractionDigits: 2 } : { maximumFractionDigits: 0 };
    f = currency
      ? new Intl.NumberFormat('en-US', { style: 'currency', currency, currencyDisplay: currency === 'USD' ? 'symbol' : 'code', ...digits })
      : new Intl.NumberFormat('en-US', digits);
    formatters.set(key, f);
  }
  return f;
}

/**
 * Formats an amount. `currency`: an ISO code to use for this amount; `null` means explicitly no currency; leaving it out
 * uses the account's currency.
 */
export function money(value: number, opts: { cents?: boolean; signed?: boolean; currency?: string | null } = {}) {
  const v = Number.isFinite(value) ? value : 0;
  const currency = opts.currency === undefined ? displayCurrency : normalizeCurrency(opts.currency);
  const out = formatter(currency, Boolean(opts.cents)).format(Math.abs(v)).replace(/\u00a0/g, ' ');
  if (v < 0) return `−${out}`;
  if (opts.signed && v > 0) return `+${out}`;
  return out;
}

/** The short label shown next to a money input: "$", "EGP", or nothing when no currency is set. */
export function currencyPrefix(code: string | null | undefined = displayCurrency): string | undefined {
  const c = normalizeCurrency(code);
  if (!c) return undefined;
  return c === 'USD' ? '$' : c;
}

/** Currencies offered in the pickers. Any other valid ISO code already stored is still shown and kept. */
export const COMMON_CURRENCIES = ['USD', 'EUR', 'GBP', 'EGP', 'SAR', 'AED', 'KWD', 'QAR', 'JOD', 'MAD', 'TRY', 'INR', 'PKR', 'NGN', 'CAD', 'AUD', 'JPY', 'CNY', 'CHF'];

export function hours(value: number, opts: { signed?: boolean; unit?: 'short' | 'long' } = {}) {
  const v = Number.isFinite(value) ? value : 0;
  const rounded = Math.round(Math.abs(v) * 10) / 10;
  const txt = Number.isInteger(rounded) ? String(rounded) : rounded.toFixed(1);
  const unit = opts.unit === 'long' ? (rounded === 1 ? ' hour' : ' hours') : ' h';
  const sign = v < 0 ? '−' : opts.signed && v > 0 ? '+' : '';
  return `${sign}${txt}${unit}`;
}

export function percent(value: number) {
  return `${Math.round(Number.isFinite(value) ? value : 0)}%`;
}

export function parseISODate(value: string) {
  const [y, m, d] = value.split('-').map(Number);
  return new Date(y, (m || 1) - 1, d || 1);
}

export function toISODate(date: Date) {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

export function todayISO() {
  return toISODate(new Date());
}

export function dateLabel(value: string | undefined, style: 'short' | 'long' | 'month' = 'short') {
  if (!value) return 'No date';
  const d = parseISODate(value);
  if (style === 'month') return d.toLocaleDateString('en-US', { month: 'short', year: 'numeric' });
  if (style === 'long') return d.toLocaleDateString('en-US', { weekday: 'long', month: 'long', day: 'numeric', year: 'numeric' });
  return d.toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric' });
}

export function daysUntil(value: string, from = new Date()) {
  const start = new Date(from.getFullYear(), from.getMonth(), from.getDate());
  return Math.round((parseISODate(value).getTime() - start.getTime()) / 86_400_000);
}

export function relativeDays(value: string) {
  const n = daysUntil(value);
  if (n === 0) return 'today';
  if (n === 1) return 'tomorrow';
  if (n === -1) return 'yesterday';
  if (n < 0) return `${Math.abs(n)} days overdue`;
  if (n < 45) return `in ${n} days`;
  const months = Math.round(n / 30.4);
  return `in ${months} month${months === 1 ? '' : 's'}`;
}

export const DAY_NAMES = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];
export const DAY_SHORT = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];

export function timeToMinutes(value: string) {
  const [h, m] = value.split(':').map(Number);
  return (h || 0) * 60 + (m || 0);
}

export function minutesToTime(total: number) {
  const t = ((total % 1440) + 1440) % 1440;
  return `${String(Math.floor(t / 60)).padStart(2, '0')}:${String(t % 60).padStart(2, '0')}`;
}

export function timeLabel(value: string) {
  const mins = timeToMinutes(value);
  const h = Math.floor(mins / 60) % 24;
  const m = mins % 60;
  const suffix = h >= 12 ? 'PM' : 'AM';
  const h12 = h % 12 === 0 ? 12 : h % 12;
  return m === 0 ? `${h12} ${suffix}` : `${h12}:${String(m).padStart(2, '0')} ${suffix}`;
}

export function timeRange(start: string, durationMinutes: number) {
  const end = timeToMinutes(start) + durationMinutes;
  const endLabel = timeLabel(minutesToTime(end));
  return `${timeLabel(start)} – ${endLabel}${end >= 1440 ? ' (+1 day)' : ''}`;
}

export function durationLabel(minutes: number) {
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  if (h && m) return `${h} h ${m} min`;
  if (h) return `${h} h`;
  return `${m} min`;
}

export const LABELS = {
  priority: { HIGH: 'High', MEDIUM: 'Medium', LOW: 'Low' } as Record<string, string>,
  status: { PLANNING: 'Planning', IN_PROGRESS: 'In progress', ON_HOLD: 'On hold', COMPLETED: 'Completed' } as Record<string, string>,
  recurrence: { WEEKLY: 'Weekly', BIWEEKLY: 'Every 2 weeks', MONTHLY: 'Monthly', ONCE: 'One time' } as Record<string, string>,
  eventType: { FIXED: 'Fixed', FLEXIBLE: 'Flexible' } as Record<string, string>,
  frequency: { MONTHLY: 'Monthly', WEEKLY: 'Weekly' } as Record<string, string>,
  severity: { HIGH: 'High', MEDIUM: 'Medium', LOW: 'Low' } as Record<string, string>,
};

export function greeting(date = new Date()) {
  const h = date.getHours();
  if (h < 5) return 'Good evening';
  if (h < 12) return 'Good morning';
  if (h < 18) return 'Good afternoon';
  return 'Good evening';
}

export function initials(name: string) {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (!parts.length) return 'LS';
  return (parts[0][0] + (parts.length > 1 ? parts[parts.length - 1][0] : '')).toUpperCase();
}

export function round2(n: number) {
  return Math.round(n * 100) / 100;
}

export function clamp(n: number, min: number, max: number) {
  return Math.min(max, Math.max(min, n));
}
