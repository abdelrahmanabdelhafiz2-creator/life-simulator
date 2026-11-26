/*
 * Built-in, rule-based request parser for the Life Simulator assistant.
 * No AI provider is connected. This parser only extracts intent and structured drafts from
 * text; it never performs calculations. All numbers shown to the user come from calc.ts or
 * the backend.
 */
import { getDisplayCurrency, toISODate } from './format';
import type { BudgetEntryInput, GoalInput, Priority, ScenarioValues, ScheduleEventInput } from './types';

export type Intent =
  | 'create-goal'
  | 'create-event'
  | 'create-income'
  | 'create-expense'
  | 'what-if'
  | 'capacity'
  | 'organize-week'
  | 'organize-goals'
  | 'budget-status'
  | 'conflicts'
  | 'unknown';

export type Draft =
  | { kind: 'goal'; values: Partial<GoalInput> }
  | { kind: 'event'; values: Partial<ScheduleEventInput>; days: number[] }
  | { kind: 'income' | 'expense'; values: Partial<BudgetEntryInput> }
  | { kind: 'scenario'; name: string; values: ScenarioValues };

export interface ParseResult {
  intent: Intent;
  draft?: Draft;
  notes: string[];
  missing: string[];
  /** extra numeric hint, e.g. hours asked about in a capacity question */
  hours?: number;
}

export interface ParseContext {
  baseline: { AVAILABLE_WEEKLY_HOURS: number; REQUIRED_GOAL_HOURS: number; MONTHLY_INCOME: number; MONTHLY_EXPENSES: number };
  today?: Date;
}

const NUMBER_WORDS: Record<string, number> = {
  a: 1, an: 1, one: 1, two: 2, three: 3, four: 4, five: 5, six: 6, seven: 7, eight: 8, nine: 9, ten: 10,
  eleven: 11, twelve: 12, fifteen: 15, eighteen: 18, twenty: 20, thirty: 30, forty: 40, fifty: 50, sixty: 60, hundred: 100,
};
const NUM = `(\\d+(?:[.,]\\d+)?|${Object.keys(NUMBER_WORDS).join('|')})`;
const toNum = (s: string) => (s in NUMBER_WORDS ? NUMBER_WORDS[s] : Number(s.replace(',', '.')));

const DAYS: [RegExp, number][] = [
  [/\bsun(day)?s?\b/, 0], [/\bmon(day)?s?\b/, 1], [/\btue(s|sday)?s?\b/, 2], [/\bwed(nesday)?s?\b/, 3],
  [/\bthu(r|rs|rsday)?s?\b/, 4], [/\bfri(day)?s?\b/, 5], [/\bsat(urday)?s?\b/, 6],
];
const MONTHS = ['january', 'february', 'march', 'april', 'may', 'june', 'july', 'august', 'september', 'october', 'november', 'december'];
const CURRENCIES = /\b(egp|usd|eur|gbp|sar|aed|le|pounds?|dollars?|euros?)\b|[$€£]/i;

/** The ISO code of a currency word or symbol the person wrote, or null when it is ambiguous ("pounds"). */
function currencyCodeOf(word: string): string | null {
  const w = word.trim().toLowerCase();
  if (w === '$' || w === 'usd' || /^dollars?$/.test(w)) return 'USD';
  if (w === '€' || w === 'eur' || /^euros?$/.test(w)) return 'EUR';
  if (w === '£' || w === 'gbp') return 'GBP';
  if (w === 'egp' || w === 'le') return 'EGP';
  if (w === 'sar') return 'SAR';
  if (w === 'aed') return 'AED';
  return null;
}

function extractAmount(text: string): { value: number; currency?: string } | undefined {
  const m =
    text.match(/(?:[$€£]\s?)(\d[\d,]*(?:\.\d+)?)(\s?k\b)?/i) ??
    text.match(/(\d[\d,]*(?:\.\d+)?)(\s?k\b)?\s*(egp|usd|eur|gbp|sar|aed|le|pounds?|dollars?|euros?)\b/i) ??
    text.match(/\b(?:save|saving|spend|spending|earn|earning|cost|costs|pay|paid|budget(?: of)?|by|of)\s+(\d[\d,]*(?:\.\d+)?)(\s?k\b)?/i);
  if (!m) return undefined;
  let value = Number(m[1].replace(/,/g, ''));
  if (m[2] && /k/i.test(m[2])) value *= 1000;
  const cur = text.match(CURRENCIES)?.[0];
  return Number.isFinite(value) ? { value, currency: cur } : undefined;
}

function extractTargetDate(text: string, today: Date): string | undefined {
  const within = text.match(new RegExp(`\\b(?:within|in|over|for the next|next)\\s+${NUM}\\s+(day|week|month|year)s?\\b`));
  if (within) {
    const n = toNum(within[1]);
    const d = new Date(today);
    if (within[2] === 'day') d.setDate(d.getDate() + n);
    if (within[2] === 'week') d.setDate(d.getDate() + n * 7);
    if (within[2] === 'month') d.setMonth(d.getMonth() + n);
    if (within[2] === 'year') d.setFullYear(d.getFullYear() + n);
    return toISODate(d);
  }
  const by = text.match(new RegExp(`\\b(?:by|before|until|in)\\s+(?:the end of\\s+)?(${MONTHS.join('|')})(?:\\s+(\\d{4}))?`));
  if (by) {
    const month = MONTHS.indexOf(by[1]);
    let year = by[2] ? Number(by[2]) : today.getFullYear();
    if (!by[2] && month < today.getMonth()) year += 1;
    return toISODate(new Date(year, month + 1, 0));
  }
  const iso = text.match(/\b(\d{4}-\d{2}-\d{2})\b/);
  if (iso) return iso[1];
  if (/\bend of (the )?year\b/.test(text)) return toISODate(new Date(today.getFullYear(), 11, 31));
  return undefined;
}

function extractHours(text: string): number | undefined {
  const m = text.match(new RegExp(`${NUM}\\s*(?:hours?|hrs?|h)\\b`));
  return m ? toNum(m[1]) : undefined;
}

function extractTime(text: string): string | undefined {
  const m = text.match(/\b(?:at|from|starting)\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b/);
  if (!m) return undefined;
  let h = Number(m[1]);
  if (m[3] === 'pm' && h < 12) h += 12;
  if (m[3] === 'am' && h === 12) h = 0;
  if (h > 23) return undefined;
  return `${String(h).padStart(2, '0')}:${m[2] ?? '00'}`;
}

function extractDays(text: string): number[] {
  if (/\b(every ?day|daily)\b/.test(text)) return [0, 1, 2, 3, 4, 5, 6];
  if (/\bweekdays\b/.test(text)) return [1, 2, 3, 4, 5];
  if (/\bweekends?\b/.test(text)) return [0, 6];
  return DAYS.filter(([re]) => re.test(text)).map(([, d]) => d);
}

function guessCategory(text: string): string {
  if (/\b(univ|university|college|class|lecture|course|study|exam|degree|school)\b/.test(text)) return 'Education';
  if (/\b(work|job|shift|office|career|client|project|portfolio)\b/.test(text)) return 'Work';
  if (/\b(gym|run|workout|fitness|health|doctor|sport)\b/.test(text)) return 'Health';
  if (/\b(family|friend|kids|parent)\b/.test(text)) return 'Personal';
  if (/\b(save|saving|money|fund|laptop|car|debt|invest)\b/.test(text)) return 'Financial';
  return 'Personal';
}

function guessPriority(text: string): Priority | undefined {
  if (/\b(urgent|important|high priority|top priority|must)\b/.test(text)) return 'HIGH';
  if (/\b(low priority|someday|eventually|nice to have)\b/.test(text)) return 'LOW';
  return undefined;
}

function cleanTitle(raw: string) {
  const t = raw
    .replace(/^(i\s+(want|need|would like|plan|hope)\s+to\s+|help me\s+|i'd like to\s+|my goal is to\s+|add a goal to\s+|goal:\s*)/i, '')
    .replace(/\s+(within|in|by|before|over)\s+.*$/i, '')
    .replace(/[.!?]+$/, '')
    .trim();
  return t ? t[0].toUpperCase() + t.slice(1) : '';
}

function money(n: number) {
  return Math.round(n * 100) / 100;
}

export function parseRequest(input: string, ctx: ParseContext): ParseResult {
  const raw = input.trim();
  const text = raw.toLowerCase();
  const today = ctx.today ?? new Date();
  const notes: string[] = [];
  const missing: string[] = [];
  const amount = extractAmount(raw);
  if (amount?.currency) {
    // Amounts are stored as plain numbers and labelled with the account currency; nothing is converted. Say so when the
    // currency the person wrote is not the one their amounts are labelled with.
    const named = currencyCodeOf(amount.currency);
    const shown = getDisplayCurrency();
    if (named !== shown) {
      const label = named ?? amount.currency;
      notes.push(
        shown
          ? `You wrote the amount in ${label}, but your amounts are labelled ${shown}. Nothing is converted; change the currency in Settings → Preferences if ${label} is right.`
          : `Currency "${label}" noted. Amounts are stored as plain numbers without a currency; choose ${named ?? 'your currency'} in Settings → Preferences to label them.`,
      );
    }
  }

  if (/\bunnecessary (expenses|spending)\b|\bwhere (does|is) my money\b/.test(text)) return { intent: 'budget-status', notes, missing };

  // --- What-if questions (checked first: they mention money/time but must not create records)
  if (/\bwhat (if|happens if|would happen)\b|\bsimulate\b|\bscenario\b|\bpostpone\b/.test(text) || /\b(reduce|cut|lower|increase|raise|change)\b.*\b(expense|spending|income|salary|savings target|hours|time)/.test(text) || /\ballocate more time\b/.test(text)) {
    const values: ScenarioValues = {};
    const pct = text.match(/(\d+(?:\.\d+)?)\s?%/);
    const delta = amount?.value;
    const hoursDelta = extractHours(text);
    const down = /\b(reduce|cut|lower|decrease|drop|less)\b/.test(text);
    const up = /\b(increase|raise|more|add|extra|another|allocate)\b/.test(text);
    let name = 'New scenario';
    if (/expense|spending|costs?/.test(text)) {
      const base = ctx.baseline.MONTHLY_EXPENSES;
      const change = pct ? (base * Number(pct[1])) / 100 : delta;
      if (change !== undefined) values.MONTHLY_EXPENSES = money(Math.max(0, base + (up && !down ? change : -change)));
      else missing.push('How much to change monthly expenses');
      name = down ? 'Reduce monthly expenses' : 'Change monthly expenses';
    } else if (/income|salary|earn/.test(text)) {
      const base = ctx.baseline.MONTHLY_INCOME;
      const change = pct ? (base * Number(pct[1])) / 100 : delta;
      if (change !== undefined) values.MONTHLY_INCOME = money(Math.max(0, base + (down ? -change : change)));
      else missing.push('How much to change monthly income');
      name = down ? 'Lower income' : 'Higher income';
    } else if (/commitment|class|job|shift|activity/.test(text)) {
      const base = ctx.baseline.AVAILABLE_WEEKLY_HOURS;
      if (hoursDelta !== undefined) values.AVAILABLE_WEEKLY_HOURS = Math.max(0, base + (down ? hoursDelta : -hoursDelta));
      else missing.push('How many hours per week the commitment takes');
      name = down ? 'Drop a weekly commitment' : 'Add a weekly commitment';
    } else if (/postpone|delay|push back/.test(text)) {
      notes.push('Postponing a goal lowers the weekly hours it needs now. Adjust "Required goal hours" to model it.');
      if (hoursDelta !== undefined) values.REQUIRED_GOAL_HOURS = Math.max(0, ctx.baseline.REQUIRED_GOAL_HOURS - hoursDelta);
      else missing.push('Weekly hours freed by postponing');
      name = 'Postpone a goal';
    } else if (/time|hours/.test(text)) {
      const base = ctx.baseline.REQUIRED_GOAL_HOURS;
      if (hoursDelta !== undefined) values.REQUIRED_GOAL_HOURS = Math.max(0, base + (down ? -hoursDelta : hoursDelta));
      else missing.push('How many hours per week');
      name = up ? 'More time for goals' : 'Less time for goals';
    } else if (/savings target/.test(text)) {
      notes.push('Savings target changes can be explored in What If?, but saved scenarios only store the four backend fields.');
      name = 'Change savings target';
    }
    return { intent: 'what-if', draft: { kind: 'scenario', name, values }, notes, missing };
  }

  // --- Questions answered with deterministic calculations
  if (/\b(can i|could i|do i have|is there)\b.*\b(fit|time|room|space)\b|\bfree time\b|\bhow (much|many) (free )?(time|hours)\b/.test(text)) {
    return { intent: 'capacity', notes, missing, hours: extractHours(text) };
  }
  if (/\b(organi[sz]e|plan|arrange)\b.*\bweek\b/.test(text)) return { intent: 'organize-week', notes, missing };
  if (/\b(organi[sz]e|prioriti[sz]e|plan|review)\b.*\bgoals?\b/.test(text)) return { intent: 'organize-goals', notes, missing };
  if (/\bconflicts?\b|\bproblems?\b|\bwhat('s| is) wrong\b/.test(text)) return { intent: 'conflicts', notes, missing };
  if (/\b(how much can i save|on budget|my budget|my balance|am i saving|unnecessary expenses)\b/.test(text)) return { intent: 'budget-status', notes, missing };

  // --- Budget entries
  const isIncome = /\b(earn|income|salary|paid|get paid|make)\b/.test(text) && amount;
  const isExpense = /\b(spend|expense|pay for|costs?|bill|rent|subscription)\b/.test(text) && amount;
  if ((isIncome || isExpense) && !/\bsave\b/.test(text)) {
    const kind = isIncome && !isExpense ? 'income' : 'expense';
    const frequency = /\b(week|weekly|per week|a week)\b/.test(text) ? 'WEEKLY' : 'MONTHLY';
    if (!/\b(week|weekly|month|monthly)\b/.test(text)) notes.push('No frequency mentioned, so Monthly was assumed.');
    const on = text.match(/\b(?:on|for)\s+([a-z][a-z &-]{2,30})$/);
    const title = on ? on[1].replace(/\s+(every|per|a)\s+.*$/, '').trim() : kind === 'income' ? 'Income' : 'Expense';
    return {
      intent: kind === 'income' ? 'create-income' : 'create-expense',
      draft: {
        kind,
        values: { title: title[0].toUpperCase() + title.slice(1), amount: amount!.value, frequency, category: on ? title[0].toUpperCase() + title.slice(1) : 'Other' },
      },
      notes,
      missing,
    };
  }

  // --- Schedule commitments
  const days = extractDays(text);
  if (days.length && /\b(commitments?|class(es)?|lectures?|work|shift|meeting|gym|training|practice|session|appointment|every|on)\b/.test(text)) {
    const time = extractTime(text);
    const hrs = extractHours(text);
    const title = /\buniversity|college|class|lecture/.test(text)
      ? 'University classes'
      : /\bwork|shift|job/.test(text)
        ? 'Work'
        : /\bgym|training|workout/.test(text)
          ? 'Gym'
          : 'Commitment';
    if (!time) missing.push('Start time');
    if (!hrs) missing.push('Duration');
    return {
      intent: 'create-event',
      draft: {
        kind: 'event',
        days,
        values: {
          title,
          startTime: time ?? '09:00',
          durationMinutes: hrs ? Math.round(hrs * 60) : 120,
          recurrence: /\bonce\b|\bone[- ]time\b/.test(text) ? 'ONCE' : /\bevery (other|two) weeks?\b|biweekly/.test(text) ? 'BIWEEKLY' : 'WEEKLY',
          eventType: /\bflexible\b|\bif possible\b/.test(text) ? 'FLEXIBLE' : 'FIXED',
          category: guessCategory(text),
        },
      },
      notes,
      missing,
    };
  }

  // --- Goals
  if (/\b(want|need|plan|hope|goal|save|learn|finish|complete|achieve|become|build|get)\b/.test(text)) {
    const targetDate = extractTargetDate(text, today);
    const hrs = extractHours(text);
    const saving = /\bsave|saving|fund\b/.test(text);
    let title = cleanTitle(raw);
    if (saving && amount) title = title.replace(/save\s+[^\s]+(\s?k)?(\s?(egp|usd|eur|gbp|sar|aed|le|pounds?|dollars?|euros?))?/i, 'Save').trim();
    if (saving && /^save$/i.test(title)) title = `Save ${amount ? amount.value.toLocaleString('en-US') : 'money'}`;
    if (!targetDate) missing.push('Target date');
    if (hrs === undefined) missing.push('Weekly hours (defaulted to 1)');
    const values: Partial<GoalInput> = {
      title: title || 'New goal',
      description: raw,
      category: guessCategory(text),
      priority: guessPriority(text) ?? 'MEDIUM',
      targetDate,
      requiredWeeklyHours: hrs ?? 1,
      estimatedBudget: amount?.value ?? 0,
      status: 'PLANNING',
      progressPercent: 0,
    };
    if (saving && amount && targetDate) {
      const months = Math.max(1, Math.round((new Date(targetDate).getTime() - today.getTime()) / (30.44 * 86_400_000)));
      notes.push(`Saving ${amount.value.toLocaleString('en-US')} over ~${months} month${months === 1 ? '' : 's'} means setting aside about ${Math.ceil(amount.value / months).toLocaleString('en-US')} per month.`);
    }
    return { intent: 'create-goal', draft: { kind: 'goal', values }, notes, missing };
  }

  return { intent: 'unknown', notes, missing };
}

export const EXAMPLE_PROMPTS = [
  'Help me organize my week',
  'I want to save 20,000 EGP within ten months',
  'I have university commitments on Sunday and Tuesday at 9am for 3 hours',
  'Can I fit another 4 hour commitment into my schedule?',
  'What if I reduce my monthly expenses by 15%?',
  'I need to organize my goals for the next three months',
];
