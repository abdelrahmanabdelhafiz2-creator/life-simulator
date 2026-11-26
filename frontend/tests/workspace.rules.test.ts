import { describe, expect, it } from 'vitest';
import { UNAVAILABLE_BUDGET, clientBudgetSummary } from '../src/lib/calc';
import { isBaselineKnown, type PlanState } from '../src/lib/plan';
import type { BudgetEntry, ScenarioEvaluation } from '../src/lib/types';
import {
  DEMO_MEMORY_KEY,
  assistantMemorySize,
  assistantSlot,
  clearPersonalAssistantMemory,
  memoryKeyFor,
} from '../src/state/assistantMemory';

const entry = (id: string, amount: number, frequency: BudgetEntry['frequency']): BudgetEntry => ({ id, title: id, amount, frequency, category: 'Test' });

describe('isBaselineKnown: weekly-hour placeholders are never compared with saved scenarios', () => {
  const evaluation = {} as ScenarioEvaluation;

  it('is always true in the demo workspace', () => {
    expect(isBaselineKnown(true, { status: 'loading' })).toBe(true);
  });

  it('is false in personal mode until the server has answered', () => {
    expect(isBaselineKnown(false, { status: 'loading' })).toBe(false);
    expect(isBaselineKnown(false, { status: 'error', error: 'down' })).toBe(false);
  });

  it('is true once a server result exists, including while a refresh is running', () => {
    const refreshing: PlanState = { status: 'loading', evaluation };
    expect(isBaselineKnown(false, { status: 'ready', evaluation })).toBe(true);
    expect(isBaselineKnown(false, refreshing)).toBe(true);
  });
});

describe('demo budget summary mirrors BudgetService.summary', () => {
  // Same data as BudgetIntegrationTests.budgetSummaryNormalizesWeeklyAmountsAndPreservesDecimalPrecision.
  const income = [entry('i1', 100.1, 'MONTHLY'), entry('i2', 25.25, 'WEEKLY')];
  const expenses = [entry('e1', 10.05, 'MONTHLY'), entry('e2', 2.35, 'WEEKLY')];

  it('produces the same totals as the backend integration test', () => {
    expect(clientBudgetSummary(income, expenses)).toMatchObject({
      totalMonthlyIncome: 209.52,
      totalMonthlyExpenses: 20.23,
      remainingMonthlyBalance: 189.29,
      incomeEntriesCount: 2,
      expenseEntriesCount: 2,
      source: 'client',
    });
  });

  it('utilization is expenses x 100 / income, two decimals half up (20.23 / 209.52 = 9.66)', () => {
    expect(clientBudgetSummary(income, expenses).budgetUtilizationPercent).toBe(9.66);
  });

  it('utilization is exactly 100 when expenses equal income, and 0 when there is no income', () => {
    expect(clientBudgetSummary([entry('i', 300, 'MONTHLY')], [entry('e', 300, 'MONTHLY')]).budgetUtilizationPercent).toBe(100);
    expect(clientBudgetSummary([], [entry('e', 300, 'MONTHLY')]).budgetUtilizationPercent).toBe(0);
  });

  it('rounds half up like HALF_UP: 1/8 of income is 12.5, 1/16 is 6.25, 1/32 is 3.13 (3.125)', () => {
    const base = [entry('i', 3200, 'MONTHLY')];
    expect(clientBudgetSummary(base, [entry('e', 400, 'MONTHLY')]).budgetUtilizationPercent).toBe(12.5);
    expect(clientBudgetSummary(base, [entry('e', 200, 'MONTHLY')]).budgetUtilizationPercent).toBe(6.25);
    expect(clientBudgetSummary(base, [entry('e', 100, 'MONTHLY')]).budgetUtilizationPercent).toBe(3.13);
  });
});

describe('personal mode never presents browser totals when the server summary is missing', () => {
  it('the placeholder is flagged unavailable and carries only zeros', () => {
    expect(UNAVAILABLE_BUDGET.source).toBe('unavailable');
    expect(UNAVAILABLE_BUDGET).toMatchObject({ totalMonthlyIncome: 0, totalMonthlyExpenses: 0, remainingMonthlyBalance: 0, incomeEntriesCount: 0, expenseEntriesCount: 0 });
  });
});

describe('assistant memory belongs to one workspace identity', () => {
  it('keys personal memory by user and keeps the demo key stable', () => {
    expect(memoryKeyFor('demo')).toBe(DEMO_MEMORY_KEY);
    expect(memoryKeyFor('personal', 'u1')).toBe('personal-u1');
    expect(memoryKeyFor('personal', 'u1')).not.toBe(memoryKeyFor('personal', 'u2'));
  });

  it("one user's conversation is not visible to another user", () => {
    clearPersonalAssistantMemory();
    const a = assistantSlot<{ messages: string[] }>(memoryKeyFor('personal', 'user-a'), () => ({ messages: [] }));
    a.messages.push('my salary is 5000');

    const b = assistantSlot<{ messages: string[] }>(memoryKeyFor('personal', 'user-b'), () => ({ messages: [] }));
    expect(b.messages).toEqual([]);
    expect(assistantSlot(memoryKeyFor('personal', 'user-a'), () => ({ messages: ['x'] }))).toBe(a);
  });

  it('signing out clears every personal conversation but keeps the demo workspace memory', () => {
    clearPersonalAssistantMemory();
    const demo = assistantSlot<{ messages: string[] }>(memoryKeyFor('demo'), () => ({ messages: [] }));
    demo.messages.push('demo question');
    assistantSlot<{ messages: string[] }>(memoryKeyFor('personal', 'user-a'), () => ({ messages: ['secret'] }));

    clearPersonalAssistantMemory();

    const again = assistantSlot<{ messages: string[] }>(memoryKeyFor('personal', 'user-a'), () => ({ messages: [] }));
    expect(again.messages).toEqual([]);
    expect(assistantSlot(memoryKeyFor('demo'), () => ({ messages: [] }))).toBe(demo);
    expect(assistantMemorySize()).toBeGreaterThanOrEqual(2);
  });
});
