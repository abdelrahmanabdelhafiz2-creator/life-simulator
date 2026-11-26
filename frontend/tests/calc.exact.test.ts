import { describe, expect, it } from 'vitest';
import {
  capacityOf,
  clientBudgetSummary,
  detectConflicts,
  evaluateScenarioLocal,
  exactDiff,
  fromHundredths,
  monthlyAmount,
  scenarioValueError,
  timeFigure,
  toHundredths,
  type PlanInputs,
} from '../src/lib/calc';
import { scenarioDeltas } from '../src/components/domain/scenario';
import { setDisplayCurrency } from '../src/lib/format';
import type { BudgetEntry } from '../src/lib/types';
import { event, goal } from './helpers';

const entry = (amount: number, frequency: BudgetEntry['frequency']): BudgetEntry => ({ id: 'e', title: 't', amount, frequency, category: 'c' });

describe('integer hundredths (the TypeScript counterpart of BigDecimal scale 2)', () => {
  it('rounds half up and normalises negative zero', () => {
    expect(toHundredths(0.125)).toBe(13);
    expect(toHundredths(0.375)).toBe(38);
    expect(toHundredths(-0.004)).toBe(0);
    expect(Object.is(toHundredths(-0.004), -0)).toBe(false);
    expect(toHundredths(Number.NaN)).toBe(0);
    expect(fromHundredths(0)).toBe(0);
  });

  it('subtracts without floating point drift', () => {
    expect(12.9 - 12.6).not.toBe(0.3);
    expect(exactDiff(12.9, 12.6)).toBe(0.3);
    expect(exactDiff(1000.1, 500)).toBe(500.1);
    expect(exactDiff(500.1, 500.1)).toBe(0);
    expect(exactDiff(0.1 + 0.2, 0.3)).toBe(0);
  });

  it('weekly to monthly conversion is exact near rounding boundaries', () => {
    expect(monthlyAmount(entry(2.77, 'WEEKLY'))).toBe(12);
    expect(monthlyAmount(entry(0.23, 'WEEKLY'))).toBe(1);
    expect(monthlyAmount(entry(60, 'WEEKLY'))).toBe(260);
    expect(monthlyAmount(entry(45, 'WEEKLY'))).toBe(195);
    expect(monthlyAmount(entry(800, 'MONTHLY'))).toBe(800);
    expect(monthlyAmount(entry(0.01, 'WEEKLY'))).toBe(0.04);
  });

  it('sums entries per-entry-rounded and exact', () => {
    const s = clientBudgetSummary(
      [entry(800, 'MONTHLY'), entry(60, 'WEEKLY'), entry(2.77, 'WEEKLY'), entry(0.23, 'WEEKLY')],
      [entry(45, 'WEEKLY'), entry(300, 'MONTHLY')],
    );
    expect(s.totalMonthlyIncome).toBe(1073);
    expect(s.totalMonthlyExpenses).toBe(495);
    expect(s.remainingMonthlyBalance).toBe(578);
    expect(s.source).toBe('client');
  });
});

describe('financial comparisons are exact at the boundary (no float false positives)', () => {
  const base = { goals: [], events: [], availableWeeklyHours: 40, goalRequiredHours: 0, analysisDate: '2026-11-08' };

  it('a balance equal to the savings target is not a constraint, one cent short is', () => {
    expect(detectConflicts({ ...base, monthlyIncome: 1000.1, monthlyExpenses: 500, savingsTarget: 500.1 })).toEqual([]);
    const short = detectConflicts({ ...base, monthlyIncome: 500.09, monthlyExpenses: 0, savingsTarget: 500.1 });
    expect(short.map((c) => c.type)).toEqual(['BUDGET_CONSTRAINT']);
    // Without an account currency the amounts carry no symbol; with one (the demo uses USD) they are labelled with it.
    expect(short[0].explanation).toContain('500.09');
    expect(short[0].explanation).toContain('500.10');
    expect(short[0].explanation).not.toContain('$');
    setDisplayCurrency('USD');
    try {
      const usd = detectConflicts({ ...base, monthlyIncome: 500.09, monthlyExpenses: 0, savingsTarget: 500.1 });
      expect(usd[0].explanation).toContain('$500.09');
      expect(usd[0].explanation).toContain('$500.10');
    } finally {
      setDisplayCurrency(null);
    }
  });

  it('goal budget equal to the balance is not a conflict, one cent over is', () => {
    const goals = (cost: number) => [goal('g', 'MEDIUM', 'PLANNING', 0, { estimatedBudget: cost })];
    expect(detectConflicts({ ...base, goals: goals(2599.99), monthlyIncome: 2599.99, monthlyExpenses: 0, savingsTarget: 0 })).toEqual([]);
    expect(detectConflicts({ ...base, goals: goals(2600), monthlyIncome: 2599.99, monthlyExpenses: 0, savingsTarget: 0 }).map((c) => c.type)).toEqual(['GOAL_BUDGET_EXCEEDS_AVAILABLE']);
  });

  it('goals that cost nothing never exceed a negative balance (the savings rule reports it)', () => {
    const conflicts = detectConflicts({ ...base, goals: [goal('g', 'MEDIUM', 'PLANNING', 0)], monthlyIncome: 100, monthlyExpenses: 300, savingsTarget: 0 });
    expect(conflicts.map((c) => c.type)).toEqual(['BUDGET_CONSTRAINT']);
  });

  it('keeps the approved funding rule: the whole cost against one month of balance', () => {
    const conflicts = detectConflicts({ ...base, goals: [goal('g', 'MEDIUM', 'PLANNING', 0, { estimatedBudget: 900 })], monthlyIncome: 300, monthlyExpenses: 0, savingsTarget: 0 });
    expect(conflicts.map((c) => c.type)).toEqual(['GOAL_BUDGET_EXCEEDS_AVAILABLE']);
  });
});

describe('canonical time rules', () => {
  it('ON_HOLD counts, COMPLETED does not, and available is clamped at zero', () => {
    const goals = [goal('a', 'HIGH', 'ON_HOLD', 3), goal('b', 'MEDIUM', 'IN_PROGRESS', 5), goal('c', 'HIGH', 'COMPLETED', 9)];
    const cap = capacityOf(40, [], goals);
    expect(cap.required).toBe(8);
    const over = capacityOf(10, [event('e1', 1, '08:00', 360), event('e2', 2, '08:00', 360)], []);
    expect(over.committed).toBe(12);
    expect(over.available).toBe(0);
    expect(over.balance).toBe(0);
    expect(over.overCommitted).toBe(true);
  });

  it('recurrence factors and rounding of the committed sum', () => {
    const events = [
      event('w', 1, '08:00', 60, 'WEEKLY'),
      event('b', 2, '08:00', 90, 'BIWEEKLY'),
      event('m', 3, '08:00', 240, 'MONTHLY'),
      event('o', 4, '08:00', 120, 'ONCE'),
      event('x', 5, '08:00', 600, 'WEEKLY', 'FLEXIBLE', 'CANCELLED'),
      event('c', 6, '08:00', 30, 'WEEKLY', 'FLEXIBLE', 'COMPLETED'),
    ];
    expect(capacityOf(40, events, []).committed).toBe(3.17);
    expect(capacityOf(40, [event('t', 1, '08:00', 15, 'BIWEEKLY')], []).committed).toBe(0.13);
  });

  it('time deficit starts one hundredth over', () => {
    const at = detectConflicts({ goals: [], events: [], monthlyIncome: 0, monthlyExpenses: 0, savingsTarget: 0, availableWeeklyHours: 12.6, goalRequiredHours: 12.6 });
    expect(at).toEqual([]);
    const over = detectConflicts({ goals: [], events: [], monthlyIncome: 0, monthlyExpenses: 0, savingsTarget: 0, availableWeeklyHours: 12.6, goalRequiredHours: 12.61 });
    expect(over[0].explanation).toBe('Your goals require 12.61 hours per week, but only 12.6 hours are available.');
  });

  it('fractional goal hours are not truncated', () => {
    const goals = [0.9, 0.9, 0.9].map((h, i) => goal(`g${i}`, 'LOW', 'PLANNING', h));
    const cap = capacityOf(2.5, [], goals);
    expect(cap.required).toBe(2.7);
    expect(cap.balance).toBe(-0.2);
  });
});

describe('demo scenario evaluation', () => {
  const inputs: PlanInputs = {
    weeklyCapacityHours: 40,
    savingsTarget: 0,
    monthlyIncome: 0,
    monthlyExpenses: 0,
    goals: [goal('a', 'HIGH', 'IN_PROGRESS', 8), goal('b', 'HIGH', 'IN_PROGRESS', 7)],
    events: ['1', '2', '3', '4', '5'].map((d) => event(`e${d}`, Number(d), '08:00', 360, 'WEEKLY', 'FIXED')),
    analysisDate: '2026-11-08',
  };

  it('is deterministic and does not mutate its inputs', () => {
    const copy = JSON.stringify(inputs);
    const first = evaluateScenarioLocal(inputs, { REQUIRED_GOAL_HOURS: 5 });
    const second = evaluateScenarioLocal(inputs, { REQUIRED_GOAL_HOURS: 5 });
    expect(second).toEqual(first);
    expect(JSON.stringify(inputs)).toBe(copy);
  });

  it('reports the contradiction between required hours and High-priority hours', () => {
    const result = evaluateScenarioLocal(inputs, { REQUIRED_GOAL_HOURS: 5 });
    expect(result.issues.map((i) => i.code)).toEqual(['SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY']);
    expect(result.issues[0].message).toBe(
      'Required goal hours (5) are lower than the 15 hours needed by your 2 active High-priority goals. Edit those goals in Life Map to model this change; time results may not be meaningful.',
    );
    expect(result.issues[0].severity).toBe('WARNING');
  });

  it('rejects invalid values like the server does', () => {
    expect(() => evaluateScenarioLocal(inputs, { MONTHLY_INCOME: -1 })).toThrow('cannot be negative');
    expect(() => evaluateScenarioLocal(inputs, { AVAILABLE_WEEKLY_HOURS: 168.01 })).toThrow('168 hours');
    expect(() => evaluateScenarioLocal(inputs, { REQUIRED_GOAL_HOURS: 10000 })).toThrow('9999.99');
    expect(() => evaluateScenarioLocal(inputs, { SAVINGS_TARGET: 10_000_000_000 })).toThrow('9999999999.99');
    expect(() => evaluateScenarioLocal(inputs, { MONTHLY_EXPENSES: Number.NaN })).toThrow('number is required');
    expect(scenarioValueError({ AVAILABLE_WEEKLY_HOURS: 168 })).toBeUndefined();
    expect(scenarioValueError({})).toBeUndefined();
  });

  it('list summaries use exact arithmetic', () => {
    const d = scenarioDeltas({ MONTHLY_EXPENSES: 900 }, {
      AVAILABLE_WEEKLY_HOURS: 12.9, REQUIRED_GOAL_HOURS: 12.6, MONTHLY_INCOME: 1000.1, MONTHLY_EXPENSES: 800, SAVINGS_TARGET: 0, savingsTarget: 0,
    });
    expect(d.balance).toBe(-100);
    expect(d.time).toBe(0);
    expect(d.scnTime).toBe(0.3);
  });
});

describe('time figures are only shown when they are fresh results', () => {
  it('maps the three states to a value, an ellipsis or a dash', () => {
    expect(timeFigure({ state: 'ready' }, '12.9 h')).toBe('12.9 h');
    expect(timeFigure({ state: 'loading' }, '12.9 h')).toBe('…');
    expect(timeFigure({ state: 'error' }, '12.9 h')).toBe('—');
  });
});
