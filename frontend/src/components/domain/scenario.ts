import { exactDiff, type Baseline } from '@/lib/calc';
import { hours, money } from '@/lib/format';
import type { Scenario, ScenarioField, ScenarioValues } from '@/lib/types';

export const FIELD_META: Record<ScenarioField, { label: string; short: string; unit: 'hours' | 'money'; description: string; max: (b: Baseline) => number; step: number }> = {
  AVAILABLE_WEEKLY_HOURS: {
    label: 'Available weekly hours',
    short: 'Available time',
    unit: 'hours',
    description: 'Hours per week left for goals after commitments. Lower it to model a new commitment, raise it to model dropping one.',
    max: (b) => Math.min(168, Math.max(80, Math.ceil(b.AVAILABLE_WEEKLY_HOURS * 2))),
    step: 0.5,
  },
  REQUIRED_GOAL_HOURS: {
    label: 'Required goal hours',
    short: 'Goal time',
    unit: 'hours',
    description: 'Weekly hours your active goals need. Lower it to model postponing a goal, raise it to give a goal more time.',
    max: (b) => Math.max(60, Math.ceil(b.REQUIRED_GOAL_HOURS * 2)),
    step: 0.5,
  },
  MONTHLY_INCOME: {
    label: 'Monthly income',
    short: 'Income',
    unit: 'money',
    description: 'Total monthly income, with weekly entries converted using 52 ÷ 12.',
    max: (b) => Math.max(1000, Math.ceil((b.MONTHLY_INCOME * 2) / 100) * 100),
    step: 10,
  },
  MONTHLY_EXPENSES: {
    label: 'Monthly expenses',
    short: 'Expenses',
    unit: 'money',
    description: 'Total monthly expenses, with weekly entries converted using 52 ÷ 12.',
    max: (b) => Math.max(1000, Math.ceil((b.MONTHLY_EXPENSES * 2) / 100) * 100),
    step: 10,
  },
  SAVINGS_TARGET: {
    label: 'Monthly savings target',
    short: 'Savings target',
    unit: 'money',
    description: 'Target monthly savings compared against your remaining monthly balance.',
    max: (b) => Math.max(1000, Math.ceil((b.SAVINGS_TARGET * 3) / 100) * 100),
    step: 10,
  },
};

export function formatField(field: ScenarioField, value: number) {
  return FIELD_META[field].unit === 'money' ? money(value) : hours(value);
}

export function scenarioChanges(values: ScenarioValues, baseline: Baseline) {
  return (Object.keys(values) as ScenarioField[])
    .filter((f) => values[f] !== undefined && Math.abs((values[f] as number) - baseline[f]) > 0.004)
    .map((f) => ({ field: f, from: baseline[f], to: values[f] as number }));
}

/**
 * One-line summary of a saved scenario for lists (not a scenario result). Exact to two decimals; the full
 * comparison, conflicts and warnings always come from ws.evaluate.
 */
export function scenarioDeltas(values: ScenarioValues, baseline: Baseline) {
  const v = (f: ScenarioField) => values[f] ?? baseline[f];
  const baseBalance = exactDiff(baseline.MONTHLY_INCOME, baseline.MONTHLY_EXPENSES);
  const scnBalance = exactDiff(v('MONTHLY_INCOME'), v('MONTHLY_EXPENSES'));
  const baseTime = exactDiff(baseline.AVAILABLE_WEEKLY_HOURS, baseline.REQUIRED_GOAL_HOURS);
  const scnTime = exactDiff(v('AVAILABLE_WEEKLY_HOURS'), v('REQUIRED_GOAL_HOURS'));
  return { balance: exactDiff(scnBalance, baseBalance), time: exactDiff(scnTime, baseTime), scnBalance, scnTime };
}

export function scenarioLabel(s: Scenario, baseline: Baseline) {
  const changes = scenarioChanges(s.modifications, baseline);
  if (!changes.length) return 'Matches your current plan';
  return changes.map((c) => `${FIELD_META[c.field].short} ${formatField(c.field, c.from)} → ${formatField(c.field, c.to)}`).join(' · ');
}
