import { afterEach, describe, expect, it, vi } from 'vitest';
import { clientBudgetSummary, evaluateScenarioLocal, timeFigure, type PlanInputs } from '../src/lib/calc';
import { demoSeed } from '../src/lib/demo';
import { derivePlanView, type PlanState } from '../src/lib/plan';
import type { Conflict, ScenarioEvaluation } from '../src/lib/types';
import { event, goal } from './helpers';

/**
 * Which numbers does each page see?
 *  - Personal mode: only the backend result. Local data is deliberately set to DISAGREE with the server result in
 *    these tests, so any local calculation would show up as a wrong number.
 *  - Demo mode: the offline engine, with no network access at all.
 */
const SERVER_BASELINE = {
  weeklyCapacityHours: 12.9, committedWeeklyHours: 0, availableWeeklyHours: 12.9, requiredGoalHours: 12.6,
  weeklyTimeBalance: 0.3, highPriorityRequiredHours: 10, monthlyIncome: 1000.1, monthlyExpenses: 500,
  monthlyBalance: 500.1, savingsTarget: 500.1, savingsGap: 0, activeGoalBudget: 0, conflictCount: 0,
};

function serverEvaluation(conflicts: Conflict[] = []): ScenarioEvaluation {
  const zero = { availableWeeklyHours: 0, requiredGoalHours: 0, weeklyTimeBalance: 0, monthlyIncome: 0, monthlyExpenses: 0, monthlyBalance: 0, savingsGap: 0, conflictCount: 0 };
  return {
    analysisDate: '2026-11-08',
    baseline: { ...SERVER_BASELINE, conflictCount: conflicts.length },
    scenario: { ...SERVER_BASELINE, conflictCount: conflicts.length },
    deltas: zero,
    baselineConflicts: conflicts,
    scenarioConflicts: conflicts,
    resolvedConflicts: [],
    addedConflicts: [],
    issues: [],
    source: 'server',
  };
}

/** Local data that would produce completely different numbers if the browser calculated anything. */
const DISAGREEING_LOCAL: PlanInputs = {
  weeklyCapacityHours: 40,
  savingsTarget: 9999,
  monthlyIncome: 1,
  monthlyExpenses: 2,
  // locally: 40 h capacity - 10 h committed = 30 h available against a 35 h goal, i.e. a deficit the browser could "find"
  goals: [goal('g', 'HIGH', 'IN_PROGRESS', 35)],
  events: [event('e', 1, '08:00', 600)],
};

const timeDeficit: Conflict = {
  id: 'time-deficit', type: 'TIME_DEFICIT', title: 'Weekly time deficit', severity: 'HIGH', explanation: 'x', affectedItems: ['goals'], suggestedSolution: 's',
};

afterEach(() => vi.unstubAllGlobals());

describe('personal mode shows the backend result and nothing else', () => {
  const ready: PlanState = { status: 'ready', evaluation: serverEvaluation(), checkedAt: new Date('2026-11-08T10:00:00Z') };

  it('time, baseline and conflicts are the server numbers, not a local recalculation', () => {
    const view = derivePlanView({ isDemo: false, plan: ready, local: DISAGREEING_LOCAL });
    expect(view.capacity).toMatchObject({ capacity: 12.9, committed: 0, available: 12.9, required: 12.6, balance: 0.3, overCommitted: false, state: 'ready', source: 'server' });
    expect(view.baseline).toMatchObject({ AVAILABLE_WEEKLY_HOURS: 12.9, REQUIRED_GOAL_HOURS: 12.6, MONTHLY_INCOME: 1000.1, MONTHLY_EXPENSES: 500, SAVINGS_TARGET: 500.1, savingsTarget: 500.1 });
    expect(view.conflicts).toMatchObject({ status: 'ready', items: [], source: 'server' });
  });

  it('Overview, Conflict Center and What If read one object, so they cannot disagree (FX-LS01)', () => {
    const view = derivePlanView({ isDemo: false, plan: ready, local: DISAGREEING_LOCAL });
    const evaluation = view.plan.evaluation!;
    // Overview / Schedule / Life Map time balance
    expect(view.capacity.balance).toBe(evaluation.baseline.weeklyTimeBalance);
    // What If baseline column
    expect(view.baseline.AVAILABLE_WEEKLY_HOURS).toBe(evaluation.baseline.availableWeeklyHours);
    expect(view.baseline.REQUIRED_GOAL_HOURS).toBe(evaluation.baseline.requiredGoalHours);
    // Conflict Center: the +0.3 spare balance comes with no time deficit
    expect(view.capacity.balance).toBeGreaterThanOrEqual(0);
    expect(view.conflicts.items.some((c) => c.type === 'TIME_DEFICIT')).toBe(false);
    expect(view.conflicts.items).toBe(evaluation.baselineConflicts);
    // sanity check of the test setup: the local data alone WOULD report a deficit, so it is not used.
    expect(evaluateScenarioLocal(DISAGREEING_LOCAL, {}).baselineConflicts.some((c) => c.type === 'TIME_DEFICIT')).toBe(true);
  });

  it('shows server conflicts when the server reports some', () => {
    const view = derivePlanView({ isDemo: false, plan: { status: 'ready', evaluation: serverEvaluation([timeDeficit]) }, local: DISAGREEING_LOCAL });
    expect(view.conflicts.items).toEqual([timeDeficit]);
  });

  it('while refreshing, figures are marked loading and conflicts are withheld (no stale result is presented)', () => {
    const view = derivePlanView({ isDemo: false, plan: { status: 'loading', evaluation: serverEvaluation([timeDeficit]) }, local: DISAGREEING_LOCAL });
    expect(view.capacity.state).toBe('loading');
    expect(timeFigure(view.capacity, '12.9 h')).toBe('…');
    expect(view.conflicts).toMatchObject({ status: 'loading', items: [] });
  });

  it('before the first result there is no time figure at all, only the saved capacity setting', () => {
    const view = derivePlanView({ isDemo: false, plan: { status: 'loading' }, local: DISAGREEING_LOCAL });
    expect(view.capacity).toMatchObject({ capacity: 40, committed: 0, available: 0, required: 0, balance: 0, state: 'loading' });
    expect(view.baseline.AVAILABLE_WEEKLY_HOURS).toBe(0);
    expect(view.baseline.REQUIRED_GOAL_HOURS).toBe(0);
    expect(view.conflicts.items).toEqual([]);
  });

  it('on failure the figures are unavailable and the error is shown; no local numbers fill the gap', () => {
    const view = derivePlanView({ isDemo: false, plan: { status: 'error', error: 'Can’t reach the server' }, local: DISAGREEING_LOCAL });
    expect(view.capacity.state).toBe('error');
    expect(timeFigure(view.capacity, '12.9 h')).toBe('—');
    expect(view.capacity.available).toBe(0);
    expect(view.capacity.required).toBe(0);
    expect(view.conflicts).toMatchObject({ status: 'error', items: [], error: 'Can’t reach the server' });
    // the browser must not produce the time deficit it could compute from its own data (35 h goal, 30 h free)
    expect(evaluateScenarioLocal(DISAGREEING_LOCAL, {}).baselineConflicts.some((c) => c.type === 'TIME_DEFICIT')).toBe(true);
    expect(view.conflicts.items).toEqual([]);
  });

  it('flags over-commitment from server numbers', () => {
    const evaluation = serverEvaluation();
    evaluation.baseline = { ...evaluation.baseline, weeklyCapacityHours: 10, committedWeeklyHours: 12, availableWeeklyHours: 0 };
    const view = derivePlanView({ isDemo: false, plan: { status: 'ready', evaluation }, local: DISAGREEING_LOCAL });
    expect(view.capacity.overCommitted).toBe(true);
    expect(view.capacity.available).toBe(0);
  });
});

describe('demo mode stays offline and follows the same rules', () => {
  function demoInputs(): PlanInputs {
    const seed = demoSeed();
    const budget = clientBudgetSummary(seed.income, seed.expenses);
    return {
      weeklyCapacityHours: seed.preferences.weeklyCapacityHours,
      savingsTarget: seed.preferences.savingsTarget,
      monthlyIncome: budget.totalMonthlyIncome,
      monthlyExpenses: budget.totalMonthlyExpenses,
      goals: seed.goals,
      events: seed.events,
      analysisDate: '2026-11-08',
    };
  }

  it('calculates the seeded demo workspace entirely in the browser (no network)', () => {
    const fetchSpy = vi.fn(() => {
      throw new Error('demo mode must not use the network');
    });
    vi.stubGlobal('fetch', fetchSpy);
    const view = derivePlanView({ isDemo: true, plan: { status: 'loading' }, local: demoInputs() });
    expect(fetchSpy).not.toHaveBeenCalled();
    expect(view.plan.status).toBe('ready');
    expect(view.capacity.source).toBe('client');
    expect(view.capacity.state).toBe('ready');
    expect(view.conflicts.source).toBe('client');
    expect(view.conflicts.status).toBe('ready');
  });

  it('the demo seed gives the hand-derived figures and conflicts', () => {
    // committed 4+4+4+6+3+1.5+4 + (2 h every two weeks = 1) = 27.5; available 40 - 27.5 = 12.5;
    // required 10+5+1+3 (ON_HOLD counts) = 19; income 800 + 60x52/12 = 1060; expenses 300+150+195+25 = 670.
    const view = derivePlanView({ isDemo: true, plan: { status: 'loading' }, local: demoInputs() });
    expect(view.capacity).toMatchObject({ capacity: 40, committed: 27.5, available: 12.5, required: 19, balance: -6.5, overCommitted: false });
    const m = view.plan.evaluation!.baseline;
    expect(m).toMatchObject({ monthlyIncome: 1060, monthlyExpenses: 670, monthlyBalance: 390, savingsGap: 140, highPriorityRequiredHours: 15, activeGoalBudget: 550 });
    expect(view.conflicts.items.map((c) => c.type).sort()).toEqual([
      'COMPETING_PRIORITIES', 'GOAL_BUDGET_EXCEEDS_AVAILABLE', 'GOAL_DEPENDENCY', 'SCHEDULE_OVERLAP', 'TIME_DEFICIT',
    ]);
  });

  it('demo what-if evaluation also works offline and is deterministic', () => {
    vi.stubGlobal('fetch', vi.fn(() => {
      throw new Error('demo mode must not use the network');
    }));
    const inputs = demoInputs();
    const a = evaluateScenarioLocal(inputs, { MONTHLY_EXPENSES: 560 });
    const b = evaluateScenarioLocal(inputs, { MONTHLY_EXPENSES: 560 });
    expect(a).toEqual(b);
    expect(a.scenario.monthlyBalance).toBe(500);
    expect(a.deltas.monthlyBalance).toBe(110);
    expect(a.source).toBe('client');
  });
});
