import fs from 'node:fs';
import { describe, expect, it } from 'vitest';
import { capacityOf, clientBudgetSummary, evaluateScenarioLocal, fromHundredths, toHundredths, type PlanInputs } from '../src/lib/calc';
import type { BudgetEntry, Goal, PlanMetrics, ScenarioField, ScenarioValues, ScheduleEvent } from '../src/lib/types';

/**
 * Runs the SAME golden vectors as the backend (CalculationVectorTests) through the demo engine.
 * Expected values were derived by hand in the vector file; nothing here computes an expectation.
 */
const FILE = new URL('../../backend/src/test/resources/calculation-vectors/plan-vectors.json', import.meta.url);
const vectors = JSON.parse(fs.readFileSync(FILE, 'utf8')) as { vectors: Vector[] };

interface Vector {
  id: string;
  reconstructed?: boolean;
  description: string;
  input: {
    analysisDate: string;
    weeklyCapacityHours: string;
    savingsTarget: string;
    events: { id: string; dayOfWeek: number; startTime: string; durationMinutes: number; recurrence: ScheduleEvent['recurrence']; eventType: ScheduleEvent['eventType']; status?: ScheduleEvent['status'] }[];
    goals: { id: string; title: string; priority: Goal['priority']; status: Goal['status']; requiredWeeklyHours: string; estimatedBudget: string; targetDate: string }[];
    income: { amount: string; frequency: BudgetEntry['frequency'] }[];
    expenses: { amount: string; frequency: BudgetEntry['frequency'] }[];
    modifications: Record<string, string>;
  };
  expected: {
    baseline: Record<keyof Omit<PlanMetrics, 'conflictCount'>, string>;
    scenario?: Record<keyof Omit<PlanMetrics, 'conflictCount'>, string>;
    deltas?: Record<string, string | number>;
    baselineConflictTypes: string[];
    scenarioConflictTypes: string[];
    resolvedConflictTypes: string[];
    addedConflictTypes: string[];
    issueCodes: string[];
  };
}

const METRICS: (keyof Omit<PlanMetrics, 'conflictCount'>)[] = [
  'weeklyCapacityHours', 'committedWeeklyHours', 'availableWeeklyHours', 'requiredGoalHours', 'weeklyTimeBalance',
  'highPriorityRequiredHours', 'monthlyIncome', 'monthlyExpenses', 'monthlyBalance', 'savingsTarget', 'savingsGap', 'activeGoalBudget',
];

function build(v: Vector) {
  const events: ScheduleEvent[] = v.input.events.map((e) => ({
    id: e.id, title: `Event ${e.id}`, dayOfWeek: e.dayOfWeek, startTime: e.startTime, durationMinutes: e.durationMinutes,
    recurrence: e.recurrence, eventType: e.eventType, category: 'Test', status: e.status ?? 'SCHEDULED',
  }));
  const goals: Goal[] = v.input.goals.map((g) => ({
    id: g.id, title: g.title, description: '', category: 'Test', priority: g.priority, targetDate: g.targetDate,
    requiredWeeklyHours: Number(g.requiredWeeklyHours), estimatedBudget: Number(g.estimatedBudget), status: g.status, progressPercent: 0,
  }));
  const entry = (e: { amount: string; frequency: BudgetEntry['frequency'] }, i: number): BudgetEntry => ({
    id: `x${i}`, title: 'entry', amount: Number(e.amount), frequency: e.frequency, category: 'Other',
  });
  const budget = clientBudgetSummary(v.input.income.map(entry), v.input.expenses.map(entry));
  const inputs: PlanInputs = {
    weeklyCapacityHours: Number(v.input.weeklyCapacityHours),
    savingsTarget: Number(v.input.savingsTarget),
    monthlyIncome: budget.totalMonthlyIncome,
    monthlyExpenses: budget.totalMonthlyExpenses,
    goals,
    events,
    analysisDate: v.input.analysisDate,
  };
  const modifications: ScenarioValues = {};
  for (const [field, value] of Object.entries(v.input.modifications)) modifications[field as ScenarioField] = Number(value);
  return { inputs, modifications, goals, events };
}

const hundredths = (decimal: string) => toHundredths(Number(decimal));
const sorted = (list: string[]) => [...list].sort();

describe('golden vectors: the demo engine matches the backend', () => {
  it('loads the shared vector file', () => {
    expect(vectors.vectors.length).toBeGreaterThanOrEqual(20);
    expect(new Set(vectors.vectors.map((v) => v.id)).size).toBe(vectors.vectors.length);
    expect(vectors.vectors.find((v) => v.id === 'LS01-A')?.reconstructed).toBe(true);
  });

  for (const vector of vectors.vectors) {
    it(`${vector.id}: ${vector.description.slice(0, 70)}`, () => {
      const { inputs, modifications, goals, events } = build(vector);
      const result = evaluateScenarioLocal(inputs, modifications);

      const compare = (label: string, actual: PlanMetrics, expected: Record<string, string>) => {
        for (const key of METRICS) {
          // Compared as integer hundredths: exact, and independent of any formatting.
          expect(toHundredths(actual[key]), `${vector.id} ${label}.${key}`).toBe(hundredths(expected[key]));
        }
      };
      compare('baseline', result.baseline, vector.expected.baseline);
      compare('scenario', result.scenario, vector.expected.scenario ?? vector.expected.baseline);

      if (vector.expected.deltas) {
        const d = vector.expected.deltas;
        expect(toHundredths(result.deltas.availableWeeklyHours)).toBe(hundredths(d.availableWeeklyHours as string));
        expect(toHundredths(result.deltas.requiredGoalHours)).toBe(hundredths(d.requiredGoalHours as string));
        expect(toHundredths(result.deltas.weeklyTimeBalance)).toBe(hundredths(d.weeklyTimeBalance as string));
        expect(toHundredths(result.deltas.monthlyIncome)).toBe(hundredths(d.monthlyIncome as string));
        expect(toHundredths(result.deltas.monthlyExpenses)).toBe(hundredths(d.monthlyExpenses as string));
        expect(toHundredths(result.deltas.monthlyBalance)).toBe(hundredths(d.monthlyBalance as string));
        expect(toHundredths(result.deltas.savingsGap)).toBe(hundredths(d.savingsGap as string));
        expect(result.deltas.conflictCount).toBe(d.conflictCount);
      }

      const types = (list: { type: string }[]) => sorted(list.map((c) => c.type));
      expect(types(result.baselineConflicts)).toEqual(sorted(vector.expected.baselineConflictTypes));
      expect(types(result.scenarioConflicts)).toEqual(sorted(vector.expected.scenarioConflictTypes));
      expect(types(result.resolvedConflicts)).toEqual(sorted(vector.expected.resolvedConflictTypes));
      expect(types(result.addedConflicts)).toEqual(sorted(vector.expected.addedConflictTypes));
      expect(sorted(result.issues.map((i) => i.code))).toEqual(sorted(vector.expected.issueCodes));
      expect(result.baseline.conflictCount).toBe(result.baselineConflicts.length);
      expect(result.scenario.conflictCount).toBe(result.scenarioConflicts.length);
      expect(result.source).toBe('client');

      // The simple capacity helper used by the demo pages must agree with the evaluation's baseline.
      const cap = capacityOf(inputs.weeklyCapacityHours, events, goals);
      expect(toHundredths(cap.committed)).toBe(hundredths(vector.expected.baseline.committedWeeklyHours));
      expect(toHundredths(cap.available)).toBe(hundredths(vector.expected.baseline.availableWeeklyHours));
      expect(toHundredths(cap.required)).toBe(hundredths(vector.expected.baseline.requiredGoalHours));
      expect(toHundredths(cap.balance)).toBe(hundredths(vector.expected.baseline.weeklyTimeBalance));
    });
  }

  it('hundredths round-trip: fromHundredths(toHundredths(x)) is x for two-decimal values', () => {
    for (const text of ['0.30', '12.60', '1000.10', '2599.99', '9999999999.99', '0.01', '168.00']) {
      expect(fromHundredths(toHundredths(Number(text)))).toBe(Number(text));
    }
  });
});
