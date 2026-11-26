import { describe, expect, it } from 'vitest';
import { toAnalysis } from '../src/lib/agent';
import {
  baselineFigures,
  baselineFindings,
  comparisonView,
  firstMonthText,
  formatFigure,
  objectiveRows,
  outlookWords,
  priorityMethodLabel,
  priorityTone,
  priorityView,
  riskView,
  scenarioRows,
  staleNotice,
  stepOf,
  statusNote,
  statusTone,
  trajectoryView,
} from '../src/lib/analysisView';

const baseline = {
  weeklyCapacity: 40,
  committed: 25,
  available: 15,
  required: 21,
  timeBalance: -6,
  monthlyInflow: 1800,
  monthlyOutflow: 1500,
  monthlyBalance: 300,
  reserveTarget: 1000,
  reserveGap: 700,
  conflictCount: 1,
};

function analysis(steps: unknown[]) {
  return toAnalysis({ analysisId: 'a-1', steps, narrative: { source: 'DETERMINISTIC', content: { summary: 's' } }, provider: { providerUsed: false } });
}

const step = (tool: string, data: unknown, status = 'COMPLETED') => ({ tool, capability: 'X', status, message: null, data });

describe('stored analysis views', () => {
  it('reads the baseline exactly as the server stored it, in a fixed order, without arithmetic', () => {
    const a = analysis([step('get_entity_summary', { result: { baseline, baselineConflicts: [{ type: 'TIME_DEFICIT', title: 'Not enough time', severity: 'HIGH', explanation: 'Your goals need 21 h.' }] }, objectives: [{ name: 'Thesis', priority: 'HIGH', status: 'PLANNING', targetDate: '2027-06-30', weeklyHours: 6, cost: 0, progressPercent: 10 }] })]);
    const figures = baselineFigures(a)!;
    expect(figures.map((f) => f.key)).toEqual(['weeklyCapacity', 'committed', 'available', 'required', 'timeBalance', 'monthlyInflow', 'monthlyOutflow', 'monthlyBalance', 'reserveTarget', 'reserveGap', 'conflictCount']);
    expect(figures.find((f) => f.key === 'timeBalance')?.value).toBe(-6);
    expect(figures.find((f) => f.key === 'monthlyBalance')?.value).toBe(300);
    expect(baselineFindings(a)).toEqual([{ type: 'TIME_DEFICIT', title: 'Not enough time', severity: 'HIGH', explanation: 'Your goals need 21 h.' }]);
    expect(objectiveRows(a)[0]).toMatchObject({ name: 'Thesis', weeklyHours: 6, targetDate: '2027-06-30' });
  });

  it('shows a dash for a missing figure instead of a guess', () => {
    const a = analysis([step('get_entity_summary', { result: { baseline: { timeBalance: 4 } } })]);
    const figures = baselineFigures(a)!;
    expect(figures.find((f) => f.key === 'timeBalance')?.value).toBe(4);
    expect(figures.find((f) => f.key === 'monthlyBalance')?.value).toBeNull();
  });

  it('marks a figure that covers only the part that was recorded as a lower or an upper bound, and never an unknown one', () => {
    const coverage = {
      metrics: [
        { key: 'WEEKLY_TIME_REQUIRED', label: 'x', status: 'PARTIAL', reason: '', needs: [] },
        { key: 'WEEKLY_TIME_BALANCE', label: 'x', status: 'PARTIAL', reason: '', needs: [] },
        { key: 'OBJECTIVE_COST', label: 'x', status: 'PARTIAL', reason: '', needs: [] },
      ],
      unknownInputs: [],
      assumptions: [],
      available: 0,
      partial: 3,
      unavailable: 0,
    };
    const stored = analysis([step('get_entity_summary', { result: { baseline: { required: 10, timeBalance: 30, activeObjectiveCost: 0, monthlyBalance: null, available: 40 } } })]);
    const figures = baselineFigures({ steps: stored.steps, coverage })!;
    expect(figures.find((f) => f.key === 'required')?.bound).toBe('at least');
    expect(figures.find((f) => f.key === 'timeBalance')?.bound).toBe('at most');
    expect(figures.find((f) => f.key === 'available')?.bound).toBeUndefined();
    // activeObjectiveCost is not one of the listed figures of the grid, so it is not shown at all (and so cannot be shown as a bound)
    expect(figures.some((f) => f.key === 'activeObjectiveCost')).toBe(false);
    // Without coverage (an analysis stored before it existed) nothing is marked.
    expect(baselineFigures(stored)!.every((f) => f.bound === undefined)).toBe(true);
    // An unknown figure is a dash and is never also called a bound.
    const unknownTime = analysis([step('get_entity_summary', { result: { baseline: { required: null, timeBalance: null } } })]);
    expect(baselineFigures({ steps: unknownTime.steps, coverage })!.every((f) => f.bound === undefined)).toBe(true);
  });

  it('a step that failed or was skipped yields no figures at all', () => {
    expect(baselineFigures(analysis([step('get_entity_summary', { result: { baseline } }, 'FAILED')]))).toBeNull();
    expect(baselineFigures(analysis([step('get_entity_summary', null, 'COMPLETED')]))).toBeNull();
    expect(baselineFigures(analysis([]))).toBeNull();
    expect(scenarioRows(step('run_simulation', { scenarios: [{ name: 'x' }] }, 'SKIPPED'))).toEqual([]);
    expect(trajectoryView(undefined)).toBeNull();
    expect(riskView(step('analyze_risk', {}, 'FAILED'))).toBeNull();
  });

  it('lists scenarios with their differences from today and the conflicts they resolve or add', () => {
    const rows = scenarioRows(
      step('run_simulation', {
        scenarios: [
          {
            name: 'Weekend job',
            changes: [{ type: 'ADD_INFLOW', name: 'Job', value: 400 }],
            metrics: { timeBalance: -14, monthlyBalance: 700, conflictCount: 2 },
            deltas: { timeBalance: -8, monthlyBalance: 400, conflictCount: 1 },
            resolvedConflicts: [{ type: 'BUDGET_SHORTFALL', title: 'Savings gap' }],
            addedConflicts: [{ type: 'TIME_DEFICIT', title: 'Time deficit' }],
            warnings: ['Assumed 8 hours'],
          },
        ],
      }),
    );
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({ name: 'Weekend job', timeBalance: -14, timeBalanceDelta: -8, monthlyBalance: 700, monthlyBalanceDelta: 400, conflictDelta: 1, resolved: ['Savings gap'], added: ['Time deficit'], warnings: ['Assumed 8 hours'] });
    expect(rows[0].changes[0]).toContain('add inflow');
  });

  it('keeps an assumed opening balance flagged and never turns a missing month into 0', () => {
    const t = trajectoryView(
      step('project_trajectory', {
        months: 2,
        openingBalance: 0,
        openingBalanceAssumed: true,
        firstTimeDeficitMonth: null,
        firstFundingShortfallMonth: 2,
        endingFundedBalance: -50,
        periods: [{ month: 0, date: '2026-11-14', cashBalance: 0, fundedBalance: 0, timeBalance: 4, conflictCount: 0 }, { month: 1, date: '2026-12-14', cashBalance: 300, fundedBalance: 300, timeBalance: 4, conflictCount: 0 }],
        objectiveOutlook: [{ name: 'Laptop', dueMonth: 2, fundedAtDue: false, timeFeasibleAtDue: true, note: 'Short by 50' }],
        assumptions: ['The opening balance is assumed to be 0.'],
      }),
    )!;
    expect(t.openingBalanceAssumed).toBe(true);
    expect(t.firstTimeDeficitMonth).toBeNull();
    expect(t.firstFundingShortfallMonth).toBe(2);
    expect(t.periods).toHaveLength(2);
    expect(t.objectives[0].fundedAtDue).toBe(false);
  });

  it('a margin with no value means "cannot break the plan", not zero', () => {
    const r = riskView(
      step('analyze_risk', {
        margins: [{ name: 'Income drop', description: 'd', value: null, unit: 'percent' }, { name: 'Capacity loss', description: 'd', value: 6, unit: 'hours' }],
        register: { items: [{ name: 'Churn', probability: null, monthlyImpact: 500, note: '' }], complete: false, expectedMonthlyBalance: 300, worstCaseMonthlyBalance: -200 },
        sampling: null,
      }),
    )!;
    expect(r.margins[0].value).toBeNull();
    expect(r.margins[1].value).toBe(6);
    expect(r.register?.items[0].probability).toBeNull();
    expect(r.register?.complete).toBe(false);
    expect(r.sampling).toBeNull();
  });

  it('reads priorities and comparisons in the order the engine ranked them', () => {
    const p = priorityView(
      step('prioritize_goals', {
        method: 'Weighted score',
        availableHours: 15,
        selectedHours: 12,
        fundingLimit: null,
        objectives: [{ rank: 1, name: 'Thesis', decision: 'PURSUE_NOW', reason: 'Fits', score: 8.5, weeklyHours: 6, cost: 0 }, { rank: 2, name: 'Course', decision: 'DEFER', reason: 'No time', score: 3, weeklyHours: 9, cost: 200 }],
      }),
    )!;
    expect(p.fundingLimit).toBeNull();
    expect(p.objectives.map((o) => o.name)).toEqual(['Thesis', 'Course']);
    const c = comparisonView(step('compare_alternatives', { highestScoring: 'Offer B', rankingStable: false, ranking: [{ rank: 1, name: 'Offer B', totalScore: 61.2 }], tradeOffs: ['B pays more, A is closer'] }))!;
    expect(c.rankingStable).toBe(false);
    expect(c.highestScoring).toBe('Offer B');
    expect(c.criteria).toEqual([]);
  });

  it('keeps the criteria that counted, their weights and what each added to every score', () => {
    const c = comparisonView(
      step('compare_alternatives', {
        highestScoring: 'Cut costs',
        rankingStable: true,
        weights: { RESERVE_GAP: 0.6667, MONTHLY_OUTFLOW: 0.3333 },
        bestPerCriterion: { RESERVE_GAP: 'Extra work', MONTHLY_OUTFLOW: 'Cut costs' },
        ranking: [
          { rank: 1, name: 'Cut costs', totalScore: 0.875, criteria: [{ criterion: 'RESERVE_GAP', rawValue: 1000, contribution: 0.5 }, { criterion: 'MONTHLY_OUTFLOW', rawValue: 1500, contribution: 0.375 }] },
        ],
      }),
    )!;
    expect(c.criteria).toEqual([
      { key: 'RESERVE_GAP', weight: 0.6667, best: 'Extra work' },
      { key: 'MONTHLY_OUTFLOW', weight: 0.3333, best: 'Cut costs' },
    ]);
    expect(c.ranking[0].parts).toEqual([
      { criterion: 'RESERVE_GAP', raw: 1000, contribution: 0.5 },
      { criterion: 'MONTHLY_OUTFLOW', raw: 1500, contribution: 0.375 },
    ]);
  });

  it('finds a step by tool and labels statuses honestly', () => {
    const a = analysis([step('analyze_risk', {})]);
    expect(stepOf(a, 'analyze_risk')?.tool).toBe('analyze_risk');
    expect(stepOf(a, 'run_simulation')).toBeUndefined();
    expect(statusTone('COMPLETED')).toBe('success');
    expect(statusTone('PARTIAL')).toBe('warning');
    expect(statusTone('NEEDS_CLARIFICATION')).toBe('warning');
  });
});

describe('figures the server could not calculate (null) are shown as a dash, never as 0', () => {
  it('formats null as an em dash for every unit and sign, and a real 0 as 0', () => {
    for (const unit of ['money', 'hours', 'count'] as const) {
      expect(formatFigure(null, unit)).toBe('—');
      expect(formatFigure(null, unit, true)).toBe('—');
    }
    expect(formatFigure(Number.NaN, 'money')).toBe('—');
    // No currency chosen: a plain amount, never US dollars by default.
    expect(formatFigure(0, 'money')).toBe('0.00');
    expect(formatFigure(0, 'hours')).toBe('0 h');
    expect(formatFigure(0, 'count')).toBe('0');
    expect(formatFigure(-6, 'hours', true)).toBe('−6 h');
    expect(formatFigure(300, 'money', true)).toBe('+300.00');
  });

  it('labels money with the currency the person named and never converts it', () => {
    expect(formatFigure(20000, 'money', false, 'EGP')).toBe('EGP 20,000.00');
    expect(formatFigure(300, 'money', true, 'USD')).toBe('+$300.00');
    expect(formatFigure(-5, 'money', true, 'EUR')).toBe('−EUR 5.00');
    expect(formatFigure(null, 'money', false, 'EGP')).toBe('—');
    expect(formatFigure(12.5, 'money', false, null)).toBe('12.50');
  });

  it('a baseline whose figures are all unknown has no figure at all (not zeros)', () => {
    const a = analysis([step('get_entity_summary', { result: { baseline: { weeklyCapacity: null, committed: null, available: null, required: null, timeBalance: null, monthlyInflow: null, monthlyOutflow: null, monthlyBalance: null, reserveTarget: null, reserveGap: null, conflictCount: 0 } } })]);
    const figures = baselineFigures(a)!;
    const unknown = figures.filter((f) => f.key !== 'conflictCount');
    expect(unknown.every((f) => f.value === null)).toBe(true);
    expect(unknown.map((f) => formatFigure(f.value, f.unit))).toEqual(unknown.map(() => '—'));
    expect(figures.find((f) => f.key === 'conflictCount')?.value).toBe(0);
  });

  it('a scenario whose metrics and deltas are null keeps them null', () => {
    const rows = scenarioRows(step('run_simulation', { scenarios: [{ name: 'Job', changes: [], metrics: { timeBalance: null, monthlyBalance: null, conflictCount: 1 }, deltas: { timeBalance: null, monthlyBalance: null, conflictCount: 0 } }] }));
    expect(rows[0]).toMatchObject({ timeBalance: null, timeBalanceDelta: null, monthlyBalance: null, monthlyBalanceDelta: null, conflictCount: 1, conflictDelta: 0 });
  });

  it('a trajectory keeps null cash, funded, due and monthly balance per month, and null opening and ending balances', () => {
    const t = trajectoryView(
      step('project_trajectory', {
        months: 2,
        openingBalance: null,
        openingBalanceAssumed: false,
        firstTimeDeficitMonth: null,
        firstFundingShortfallMonth: null,
        endingFundedBalance: null,
        periods: [
          { month: 0, date: '2026-11-14', monthlyBalance: null, cashBalance: null, dueObjectiveCosts: null, fundedBalance: null, timeBalance: null, conflictCount: 0 },
          { month: 1, date: '2026-12-14', monthlyBalance: null, cashBalance: null, dueObjectiveCosts: null, fundedBalance: null, timeBalance: 4, conflictCount: 1 },
        ],
        objectiveOutlook: [{ name: 'Laptop', dueMonth: 1, fundedAtDue: null, timeFeasibleAtDue: null, note: '' }],
      }),
    )!;
    expect(t.openingBalance).toBeNull();
    expect(t.endingFundedBalance).toBeNull();
    for (const p of t.periods) {
      expect(p.monthlyBalance).toBeNull();
      expect(p.cashBalance).toBeNull();
      expect(p.dueObjectiveCosts).toBeNull();
      expect(p.fundedBalance).toBeNull();
    }
    expect(t.periods[0].timeBalance).toBeNull();
    expect(t.periods[1].timeBalance).toBe(4);
    expect(t.timeKnown).toBe('some');
    expect(t.fundedKnown).toBe('none');
  });

  it('an outlook that is null is "unknown", not false', () => {
    const t = trajectoryView(step('project_trajectory', { months: 1, periods: [], objectiveOutlook: [{ name: 'A', dueMonth: 1, fundedAtDue: null, timeFeasibleAtDue: null }, { name: 'B', dueMonth: 1, fundedAtDue: false, timeFeasibleAtDue: true }, { name: 'C', dueMonth: 1, fundedAtDue: true, timeFeasibleAtDue: false }] }))!;
    expect(t.objectives.map((o) => o.fundedAtDue)).toEqual([null, false, true]);
    expect(t.objectives.map((o) => o.timeFeasibleAtDue)).toEqual([null, true, false]);
    expect(outlookWords(null, 'funded', 'not funded', 'funding unknown')).toBe('funding unknown');
    expect(outlookWords(false, 'funded', 'not funded', 'funding unknown')).toBe('not funded');
    expect(outlookWords(true, 'funded', 'not funded', 'funding unknown')).toBe('funded');
  });

  it('an empty "first month" means nothing found, or nothing could be calculated, depending on what was known', () => {
    expect(firstMonthText(3, 'some')).toBe('Month 3');
    expect(firstMonthText(null, 'all')).toBe('Never in this period');
    expect(firstMonthText(null, 'some')).toBe('Never in the months that could be calculated');
    expect(firstMonthText(null, 'none')).toBe('—');
  });

  it('a risk register and sampling with null figures stay null', () => {
    const r = riskView(
      step('analyze_risk', {
        margins: [],
        register: { items: [{ name: 'Rent', probability: 0.2, monthlyImpact: null }], complete: false, expectedMonthlyBalance: null, worstCaseMonthlyBalance: null, expectedTimeBalance: null, worstCaseTimeBalance: null },
        sampling: { samples: 100, seed: 7, monthlyBalance: null, timeBalance: { p10: null, p50: 2, p90: null }, probabilityBalanceBelowReserve: null, probabilityTimeDeficit: null },
      }),
    )!;
    expect(r.register).toMatchObject({ expectedMonthlyBalance: null, worstCaseMonthlyBalance: null, expectedTimeBalance: null, worstCaseTimeBalance: null });
    expect(r.register?.items[0]).toMatchObject({ probability: 0.2, monthlyImpact: null });
    expect(r.sampling?.monthlyBalance).toEqual([null, null, null]);
    expect(r.sampling?.timeBalance).toEqual([null, 2, null]);
    expect(r.sampling?.probabilityBalanceBelowReserve).toBeNull();
  });

  it('a sensitivity row with null effects stays null', () => {
    const r = riskView(step('analyze_risk', { sensitivity: [{ driver: 'MONTHLY_INFLOW', percent: null, direction: 'UP', monthlyBalanceDelta: null, timeBalanceDelta: null, conflictDelta: 0 }] }))!;
    expect(r.sensitivity[0]).toMatchObject({ percent: null, monthlyBalanceDelta: null, timeBalanceDelta: null });
  });

  it('a ranking by score only has no selection totals, and RANKED is neither a pursue nor a defer', () => {
    const p = priorityView(
      step('prioritize_goals', {
        method: 'SCORE_ORDER_ONLY',
        availableHours: null,
        selectedHours: null,
        fundingLimit: null,
        selectedCost: null,
        objectives: [{ rank: 1, name: 'Thesis', decision: 'RANKED', reason: 'Ordered by score only', score: 8, weeklyHours: null, cost: null }],
      }),
    )!;
    expect(p.method).toBe('SCORE_ORDER_ONLY');
    expect([p.availableHours, p.selectedHours, p.fundingLimit, p.selectedCost]).toEqual([null, null, null, null]);
    expect(p.objectives[0]).toMatchObject({ decision: 'RANKED', weeklyHours: null, cost: null });
    expect(priorityMethodLabel('SCORE_ORDER_ONLY')).toContain('Ordered by score only');
    expect(priorityMethodLabel('EXACT_SEARCH')).toContain('Every combination');
    expect(priorityTone('RANKED')).toBe('neutral');
    expect(priorityTone('PURSUE_NOW')).toBe('success');
    expect(priorityTone('BLOCKED')).toBe('warning');
  });
});

describe('outdated analyses and partial status', () => {
  const base = { stale: null as boolean | null, staleReason: null as string | null, planSource: 'DECISION_INPUT' };

  it('only an explicit stale === true is called outdated', () => {
    expect(staleNotice({ ...base, stale: true, staleReason: 'The decision inputs changed after this analysis ran.' })).toEqual({ show: true, reason: 'The decision inputs changed after this analysis ran.', canRerun: true });
    expect(staleNotice({ ...base, stale: false }).show).toBe(false);
    expect(staleNotice({ ...base, stale: null }).show).toBe(false);
  });

  it('gives a reason even when the server sent none, and says an analysis built by hand is run again from the builder', () => {
    expect(staleNotice({ ...base, stale: true }).reason.length).toBeGreaterThan(0);
    expect(staleNotice({ ...base, stale: true, planSource: 'DIRECT' }).canRerun).toBe(false);
    expect(staleNotice({ ...base, stale: true, planSource: 'AI' }).canRerun).toBe(true);
  });

  it('explains PARTIAL in words and has nothing to add for a complete analysis', () => {
    expect(statusNote('PARTIAL')).toMatch(/could not be calculated/);
    expect(statusNote('PARTIAL')).toMatch(/never as 0/);
    expect(statusNote('COMPLETED')).toBeNull();
  });
});
