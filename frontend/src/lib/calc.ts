/*
 * Demo Workspace planning engine (offline) plus display helpers.
 *
 * In PERSONAL mode the backend is authoritative: weekly time, money metrics, conflicts and scenario results
 * come from POST /api/v1/scenarios/evaluate (PlanningCalculator, ConflictDetectionService,
 * WhatIfScenarioService) and are NOT recomputed here. This file implements the same canonical definitions for the
 * DEMO workspace, which must work with no backend. It is held to the backend by the shared golden vectors in
 * backend/src/test/resources/calculation-vectors/plan-vectors.json (see tests/calc.parity.test.ts).
 *
 * Canonical definitions (exact to two decimals; all comparisons use integer hundredths):
 *   committed = Σ minutes × factor / 60 over events that are not CANCELLED
 *               (WEEKLY 1, BIWEEKLY ½, MONTHLY 12/52, ONCE 0, other 1)
 *   available = max(0, capacity − committed)
 *   required  = Σ hours of goals whose status is not COMPLETED (ON_HOLD counts)
 *   balance   = available − required; TIME_DEFICIT exactly when required > available
 *   monthly amount = round2(amount × 52 / 12) per WEEKLY entry; balance = income − expenses
 *   savings gap = balance − savings target; BUDGET_CONSTRAINT exactly when the gap is negative
 *   goal funding (approved current rule): Σ budgets of PLANNING / IN_PROGRESS goals > one month of balance
 */
import { DAY_NAMES, daysUntil, money, parseISODate, timeToMinutes, todayISO } from './format';
import type {
  BudgetEntry,
  BudgetSummary,
  Conflict,
  Goal,
  PlanDeltas,
  PlanMetrics,
  ScenarioEvaluation,
  ScenarioField,
  ScenarioIssue,
  ScenarioValues,
  ScheduleEvent,
} from './types';

export const WEEKS_PER_MONTH = 52 / 12;

/* ---------- exact decimal helpers (integer hundredths = BigDecimal scale 2) ---------- */

/** Rounds half up to two decimals and returns integer hundredths. -0 is normalised to 0. */
export function toHundredths(n: number): number {
  const h = Math.round((Number.isFinite(n) ? n : 0) * 100);
  return h === 0 ? 0 : h;
}

export function fromHundredths(h: number): number {
  return h === 0 ? 0 : h / 100;
}

/** a − b computed on hundredths, so 12.9 − 12.6 is exactly 0.3. */
export function exactDiff(a: number, b: number): number {
  return fromHundredths(toHundredths(a) - toHundredths(b));
}

/** Hours without trailing zeros, like the backend: 12.6, 12, 0.3. */
function fmtHours(h: number) {
  return String(fromHundredths(h));
}

/** Hard limits that mirror the backend (numeric(6,2), numeric(12,2) and a 168-hour week). */
export const MAX_WEEKLY_HOURS = 168;
export const MAX_HOURS_VALUE = 9999.99;
export const MAX_AMOUNT_VALUE = 9_999_999_999.99;

/* ---------- budget ---------- */

function monthlyAmountHundredths(entry: Pick<BudgetEntry, 'amount' | 'frequency'>): number {
  const a = toHundredths(entry.amount);
  // 52 / 12 = 13 / 3 exactly; per-entry rounding like BudgetService.
  return entry.frequency === 'WEEKLY' ? Math.round((a * 13) / 3) : a;
}

export function monthlyAmount(entry: Pick<BudgetEntry, 'amount' | 'frequency'>) {
  return fromHundredths(monthlyAmountHundredths(entry));
}

/**
 * Demo-workspace budget totals. Mirrors BudgetService.summary: per-entry rounding, and
 * budgetUtilizationPercent = expenses x 100 / income, two decimals half up, 0 when there is no income.
 */
export function clientBudgetSummary(income: BudgetEntry[], expenses: BudgetEntry[]): BudgetSummary {
  const incomeH = income.reduce((s, e) => s + monthlyAmountHundredths(e), 0);
  const expensesH = expenses.reduce((s, e) => s + monthlyAmountHundredths(e), 0);
  return {
    totalMonthlyIncome: fromHundredths(incomeH),
    totalMonthlyExpenses: fromHundredths(expensesH),
    remainingMonthlyBalance: fromHundredths(incomeH - expensesH),
    incomeEntriesCount: income.length,
    expenseEntriesCount: expenses.length,
    budgetUtilizationPercent: incomeH > 0 ? fromHundredths(Math.round((expensesH * 10000) / incomeH)) : 0,
    source: 'client',
  };
}

/**
 * Personal mode when GET /budget/summary failed: placeholders only. Pages must check `source === 'unavailable'`
 * and show a dash instead of these zeros; the browser never substitutes its own totals for the server's.
 */
export const UNAVAILABLE_BUDGET: BudgetSummary = {
  totalMonthlyIncome: 0,
  totalMonthlyExpenses: 0,
  remainingMonthlyBalance: 0,
  incomeEntriesCount: 0,
  expenseEntriesCount: 0,
  source: 'unavailable',
};

/* ---------- weekly time ---------- */

/**
 * Weekly-equivalent load of a recurring event. Events only store a weekday (no anchor date),
 * so: weekly = 1×, every two weeks = ½×, monthly = 12/52×, one-time = not part of the weekly load.
 */
export const RECURRENCE_WEEKLY_FACTOR: Record<string, number> = { WEEKLY: 1, BIWEEKLY: 0.5, MONTHLY: 12 / 52, ONCE: 0 };

export function weeklyHours(event: ScheduleEvent) {
  if (event.status === 'CANCELLED') return 0;
  return (event.durationMinutes / 60) * (RECURRENCE_WEEKLY_FACTOR[event.recurrence] ?? 1);
}

function weeklyMinutes(event: ScheduleEvent) {
  if (event.status === 'CANCELLED') return 0;
  return event.durationMinutes * (RECURRENCE_WEEKLY_FACTOR[event.recurrence] ?? 1);
}

function committedHundredths(events: ScheduleEvent[]) {
  const minutes = events.reduce((s, e) => s + weeklyMinutes(e), 0);
  return Math.round((minutes * 100) / 60);
}

export function isActiveGoal(goal: Goal) {
  return goal.status !== 'COMPLETED';
}

const isActiveHighPriority = (g: Goal) => isActiveGoal(g) && g.priority === 'HIGH';
const countsTowardGoalBudget = (g: Goal) => g.status === 'PLANNING' || g.status === 'IN_PROGRESS';

function requiredHundredths(goals: Goal[]) {
  return goals.filter(isActiveGoal).reduce((s, g) => s + toHundredths(g.requiredWeeklyHours), 0);
}
function highPriorityHundredths(goals: Goal[]) {
  return goals.filter(isActiveHighPriority).reduce((s, g) => s + toHundredths(g.requiredWeeklyHours), 0);
}
function goalBudgetHundredths(goals: Goal[]) {
  return goals.filter(countsTowardGoalBudget).reduce((s, g) => s + toHundredths(g.estimatedBudget), 0);
}

/** ready = fresh result; loading = a new result is being fetched; error = the server could not calculate it. */
export type PlanStatus = 'loading' | 'ready' | 'error';

export interface Capacity {
  capacity: number;
  committed: number;
  available: number;
  required: number;
  /** available − required; negative means a weekly time deficit */
  balance: number;
  overCommitted: boolean;
  /** Only `ready` figures may be shown as results. `loading` and `error` figures must show a placeholder. */
  state: PlanStatus;
  /** server = backend result (personal mode); client = calculated in this browser (demo workspace only) */
  source: 'server' | 'client';
}

/** Demo-workspace weekly time. Personal mode maps the backend metrics instead (see lib/plan.ts). */
export function capacityOf(weeklyCapacityHours: number, events: ScheduleEvent[], goals: Goal[]): Capacity {
  const capacityH = toHundredths(weeklyCapacityHours);
  const committedH = committedHundredths(events);
  const availableH = Math.max(0, capacityH - committedH);
  const requiredH = requiredHundredths(goals);
  return {
    capacity: fromHundredths(capacityH),
    committed: fromHundredths(committedH),
    available: fromHundredths(availableH),
    required: fromHundredths(requiredH),
    balance: fromHundredths(availableH - requiredH),
    overCommitted: committedH > capacityH,
    state: 'ready',
    source: 'client',
  };
}

/** Shows a time figure only when it is a fresh result; otherwise a placeholder. */
export function timeFigure(cap: Pick<Capacity, 'state'>, formatted: string) {
  return cap.state === 'ready' ? formatted : cap.state === 'loading' ? '…' : '—';
}

export function eventsOverlap(a: Pick<ScheduleEvent, 'dayOfWeek' | 'startTime' | 'durationMinutes'>, b: Pick<ScheduleEvent, 'dayOfWeek' | 'startTime' | 'durationMinutes'>) {
  if (a.dayOfWeek !== b.dayOfWeek) return false;
  const sa = timeToMinutes(a.startTime);
  const sb = timeToMinutes(b.startTime);
  return sa < sb + b.durationMinutes && sb < sa + a.durationMinutes;
}

export interface DayLoad {
  day: number;
  /** minutes of non-cancelled events */
  minutes: number;
  /** every event on this weekday, including cancelled ones (so the UI can still list them) */
  events: ScheduleEvent[];
  overlaps: [ScheduleEvent, ScheduleEvent][];
  overloaded: boolean;
}

/** A day is flagged overloaded when it holds more than this many scheduled hours, or any overlap. */
export const DAILY_OVERLOAD_HOURS = 10;

export function dayLoads(events: ScheduleEvent[]): DayLoad[] {
  return DAY_NAMES.map((_, day) => {
    const dayEvents = events
      .filter((e) => e.dayOfWeek === day)
      .sort((a, b) => timeToMinutes(a.startTime) - timeToMinutes(b.startTime));
    const active = dayEvents.filter((e) => e.status !== 'CANCELLED');
    const overlaps: [ScheduleEvent, ScheduleEvent][] = [];
    active.forEach((a, i) => active.slice(i + 1).forEach((b) => eventsOverlap(a, b) && overlaps.push([a, b])));
    const minutes = active.reduce((s, e) => s + e.durationMinutes, 0);
    return { day, minutes, events: dayEvents, overlaps, overloaded: minutes > DAILY_OVERLOAD_HOURS * 60 || overlaps.length > 0 };
  });
}

/* ---------- conflict rules ---------- */

export interface ConflictInput {
  goals: Goal[];
  events: ScheduleEvent[];
  monthlyIncome: number;
  monthlyExpenses: number;
  savingsTarget: number;
  availableWeeklyHours: number;
  goalRequiredHours: number;
  analysisDate?: string;
}

interface RuleInputsH {
  availableH: number;
  requiredH: number;
  incomeH: number;
  expensesH: number;
  savingsH: number;
}

/** Client implementation of ConflictDetectionService.detect (same ids, types, severities and wording). */
export function detectConflicts(input: ConflictInput): Conflict[] {
  return detectRules(input.goals, input.events, {
    availableH: toHundredths(input.availableWeeklyHours),
    requiredH: toHundredths(input.goalRequiredHours),
    incomeH: toHundredths(input.monthlyIncome),
    expensesH: toHundredths(input.monthlyExpenses),
    savingsH: toHundredths(input.savingsTarget),
  }, input.analysisDate);
}

function detectRules(goals: Goal[], events: ScheduleEvent[], r: RuleInputsH, analysisDate?: string): Conflict[] {
  const out: Conflict[] = [];

  if (r.requiredH > r.availableH) {
    out.push({
      id: 'time-deficit',
      type: 'TIME_DEFICIT',
      title: 'Weekly time deficit',
      severity: 'HIGH',
      explanation: `Your goals require ${fmtHours(r.requiredH)} hours per week, but only ${fmtHours(r.availableH)} hours are available.`,
      affectedItems: ['goals', 'schedule'],
      relevantDates: ['Every week'],
      suggestedSolution: 'Reduce goal hours, free commitment time, or extend target dates.',
    });
  }

  const highPriority = goals.filter(isActiveHighPriority);
  const highH = highPriorityHundredths(goals);
  if (highPriority.length >= 2 && highH > r.availableH) {
    out.push({
      id: 'competing-priorities',
      type: 'COMPETING_PRIORITIES',
      title: 'Competing high-priority goals',
      severity: 'MEDIUM',
      explanation: `${highPriority.length} high-priority goals alone require ${fmtHours(highH)} hours per week, exceeding your ${fmtHours(r.availableH)} available hours.`,
      affectedItems: highPriority.map((g) => `goal:${g.id}`),
      relevantDates: highPriority.filter((g) => g.targetDate).map((g) => `${g.title}: ${g.targetDate}`),
      suggestedSolution: 'Lower the priority of one goal, reduce its weekly hours, or stagger target dates.',
    });
  }

  const balanceH = r.incomeH - r.expensesH;
  if (balanceH < r.savingsH) {
    out.push({
      id: 'budget-constraint',
      type: 'BUDGET_CONSTRAINT',
      title: 'Budget constraint',
      severity: 'MEDIUM',
      explanation: `Your monthly balance is ${money(fromHundredths(balanceH), { cents: true })}, below the ${money(fromHundredths(r.savingsH), { cents: true })} savings target.`,
      affectedItems: ['income', 'expenses', 'savings'],
      relevantDates: ['Every month'],
      suggestedSolution: 'Reduce expenses, increase income, or adjust the savings target.',
    });
  }

  // Approved current rule: whole cost of active goals against one month of balance. Goals that cost nothing
  // cannot exceed a balance, so a negative balance alone is reported by the savings rule only.
  const goalBudgetH = goalBudgetHundredths(goals);
  if (goalBudgetH > 0 && goalBudgetH > balanceH) {
    out.push({
      id: 'goal-budget-exceeds-available',
      type: 'GOAL_BUDGET_EXCEEDS_AVAILABLE',
      title: 'Goal budget exceeds available funds',
      severity: 'MEDIUM',
      explanation: `Your active goals require ${money(fromHundredths(goalBudgetH), { cents: true })}, but the current monthly balance is only ${money(fromHundredths(balanceH), { cents: true })}.`,
      affectedItems: ['goals', 'budget'],
      relevantDates: ['Every month'],
      suggestedSolution: 'Prioritize goals, reduce estimated budgets, or improve monthly balance.',
    });
  }

  const today = analysisDate ?? todayISO();
  for (const goal of goals) {
    if (goal.status === 'COMPLETED' || !goal.targetDate) continue;
    if (goal.targetDate < today) {
      out.push({
        id: `past-deadline-${goal.id}`,
        type: 'PAST_DEADLINE',
        title: 'Past goal deadline',
        severity: 'HIGH',
        explanation: `Goal "${goal.title}" has a target date in the past (${goal.targetDate}) and is not completed.`,
        affectedItems: [`goal:${goal.id}`],
        relevantDates: [goal.targetDate],
        suggestedSolution: 'Choose a new target date or mark the goal as complete.',
      });
    }
    for (const dep of goal.dependencies ?? []) {
      const pre = goals.find((x) => x.id === dep.dependsOnGoalId);
      const preStatus = pre?.status ?? dep.dependsOnStatus;
      const preDate = pre?.targetDate ?? dep.dependsOnTargetDate;
      const preTitle = pre?.title ?? dep.dependsOnTitle;
      if (preStatus === 'COMPLETED') continue;
      const dateInverted = Boolean(goal.targetDate && preDate && goal.targetDate < preDate);
      if (goal.status === 'IN_PROGRESS' || dateInverted) {
        out.push({
          id: `goal-dependency-${dep.id}`,
          type: 'GOAL_DEPENDENCY',
          title: 'Blocked goal dependency',
          severity: dateInverted ? 'HIGH' : 'MEDIUM',
          explanation: dateInverted
            ? `Goal "${goal.title}" is due on ${goal.targetDate}, before its prerequisite "${preTitle}" (${preDate}).`
            : `Goal "${goal.title}" is in progress while its prerequisite "${preTitle}" is still ${preStatus}.`,
          affectedItems: [`goal:${goal.id}`, `goal:${dep.dependsOnGoalId}`],
          relevantDates: [goal.targetDate, preDate].filter(Boolean) as string[],
          suggestedSolution: 'Complete the prerequisite goal first, move this goal to Planning/On hold, or adjust target dates.',
        });
      }
    }
  }

  const fixed = events
    .filter((e) => e.eventType === 'FIXED' && e.status !== 'CANCELLED')
    .sort((a, b) => timeToMinutes(a.startTime) - timeToMinutes(b.startTime));
  fixed.forEach((a, i) =>
    fixed.slice(i + 1).forEach((b) => {
      if (!eventsOverlap(a, b)) return;
      out.push({
        id: `schedule-overlap-${a.id}-${b.id}`,
        type: 'SCHEDULE_OVERLAP',
        title: 'Overlapping fixed commitments',
        severity: 'HIGH',
        explanation: `"${a.title}" overlaps with "${b.title}" on ${DAY_NAMES[a.dayOfWeek]}.`,
        affectedItems: [`schedule:${a.id}`, `schedule:${b.id}`],
        suggestedSolution: 'Move one commitment, change one to flexible, or adjust times.',
      });
    }),
  );

  return out;
}

/* ---------- What If? (demo workspace) ---------- */

export interface Baseline {
  AVAILABLE_WEEKLY_HOURS: number;
  REQUIRED_GOAL_HOURS: number;
  MONTHLY_INCOME: number;
  MONTHLY_EXPENSES: number;
  SAVINGS_TARGET: number;
  savingsTarget: number;
}

/** The five scenario inputs of a metrics block, in the shape the What If sliders use. */
export function baselineFrom(m: Pick<PlanMetrics, 'availableWeeklyHours' | 'requiredGoalHours' | 'monthlyIncome' | 'monthlyExpenses' | 'savingsTarget'>): Baseline {
  return {
    AVAILABLE_WEEKLY_HOURS: m.availableWeeklyHours,
    REQUIRED_GOAL_HOURS: m.requiredGoalHours,
    MONTHLY_INCOME: m.monthlyIncome,
    MONTHLY_EXPENSES: m.monthlyExpenses,
    SAVINGS_TARGET: m.savingsTarget,
    savingsTarget: m.savingsTarget,
  };
}

/**
 * Same hard limits as the backend (HTTP 400 INVALID_SCENARIO_VALUE). Returns the first problem, or undefined.
 */
export function scenarioValueError(values: ScenarioValues): string | undefined {
  for (const field of Object.keys(values) as ScenarioField[]) {
    const value = values[field];
    if (value === undefined) continue;
    if (!Number.isFinite(value)) return `Invalid value for ${field}: a number is required.`;
    const h = toHundredths(value);
    if (h < 0) return `Invalid value for ${field}: it cannot be negative.`;
    if (field === 'AVAILABLE_WEEKLY_HOURS' && h > MAX_WEEKLY_HOURS * 100) return `Invalid value for ${field}: a week has only 168 hours.`;
    if (field === 'REQUIRED_GOAL_HOURS' && h > Math.round(MAX_HOURS_VALUE * 100)) return `Invalid value for ${field}: the maximum is 9999.99 hours per week.`;
    if ((field === 'MONTHLY_INCOME' || field === 'MONTHLY_EXPENSES' || field === 'SAVINGS_TARGET') && h > Math.round(MAX_AMOUNT_VALUE * 100)) {
      return `Invalid value for ${field}: the maximum is 9999999999.99.`;
    }
  }
  return undefined;
}

/** Everything the demo engine needs: money totals are already monthly (clientBudgetSummary). */
export interface PlanInputs {
  weeklyCapacityHours: number;
  savingsTarget: number;
  monthlyIncome: number;
  monthlyExpenses: number;
  goals: Goal[];
  events: ScheduleEvent[];
  analysisDate?: string;
}

interface VariantH {
  availableH: number;
  requiredH: number;
  incomeH: number;
  expensesH: number;
  savingsH: number;
}

function issuesFor(capacityH: number, scenario: VariantH, highH: number, highCount: number): ScenarioIssue[] {
  const issues: ScenarioIssue[] = [];
  if (scenario.availableH > capacityH) {
    issues.push({
      code: 'SCENARIO_AVAILABLE_EXCEEDS_CAPACITY',
      severity: 'WARNING',
      fields: ['AVAILABLE_WEEKLY_HOURS'],
      message: `Available hours (${fmtHours(scenario.availableH)}) are higher than your weekly capacity (${fmtHours(capacityH)}). Change weekly capacity in Settings, or lower this value.`,
    });
  }
  if (scenario.requiredH < highH) {
    issues.push({
      code: 'SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY',
      severity: 'WARNING',
      fields: ['REQUIRED_GOAL_HOURS'],
      message: `Required goal hours (${fmtHours(scenario.requiredH)}) are lower than the ${fmtHours(highH)} hours needed by your ${highCount} active High-priority goal${highCount === 1 ? '' : 's'}. Edit those goals in Life Map to model this change; time results may not be meaningful.`,
    });
  }
  return issues.sort((a, b) => a.code.localeCompare(b.code));
}

/**
 * Demo-workspace counterpart of POST /api/v1/scenarios/evaluate: baseline and scenario from the same inputs,
 * the same metrics, deltas, conflicts and contradiction issues. Throws like the server's 400 for invalid values.
 */
export function evaluateScenarioLocal(inputs: PlanInputs, modifications: ScenarioValues = {}): ScenarioEvaluation {
  const problem = scenarioValueError(modifications);
  if (problem) throw new Error(problem);

  const capacityH = toHundredths(inputs.weeklyCapacityHours);
  const committedH = committedHundredths(inputs.events);
  const highH = highPriorityHundredths(inputs.goals);
  const highCount = inputs.goals.filter(isActiveHighPriority).length;
  const goalBudgetH = goalBudgetHundredths(inputs.goals);
  const analysisDate = inputs.analysisDate ?? todayISO();

  const base: VariantH = {
    availableH: Math.max(0, capacityH - committedH),
    requiredH: requiredHundredths(inputs.goals),
    incomeH: toHundredths(inputs.monthlyIncome),
    expensesH: toHundredths(inputs.monthlyExpenses),
    savingsH: toHundredths(inputs.savingsTarget),
  };
  const pick = (field: ScenarioField, fallback: number) => (modifications[field] === undefined ? fallback : toHundredths(modifications[field] as number));
  const scenario: VariantH = {
    availableH: pick('AVAILABLE_WEEKLY_HOURS', base.availableH),
    requiredH: pick('REQUIRED_GOAL_HOURS', base.requiredH),
    incomeH: pick('MONTHLY_INCOME', base.incomeH),
    expensesH: pick('MONTHLY_EXPENSES', base.expensesH),
    savingsH: pick('SAVINGS_TARGET', base.savingsH),
  };

  const baselineConflicts = detectRules(inputs.goals, inputs.events, base, analysisDate);
  const scenarioConflicts = detectRules(inputs.goals, inputs.events, scenario, analysisDate);
  const baseIds = new Set(baselineConflicts.map((c) => c.id));
  const scnIds = new Set(scenarioConflicts.map((c) => c.id));

  const metrics = (v: VariantH, conflictCount: number): PlanMetrics => ({
    weeklyCapacityHours: fromHundredths(capacityH),
    committedWeeklyHours: fromHundredths(committedH),
    availableWeeklyHours: fromHundredths(v.availableH),
    requiredGoalHours: fromHundredths(v.requiredH),
    weeklyTimeBalance: fromHundredths(v.availableH - v.requiredH),
    highPriorityRequiredHours: fromHundredths(highH),
    monthlyIncome: fromHundredths(v.incomeH),
    monthlyExpenses: fromHundredths(v.expensesH),
    monthlyBalance: fromHundredths(v.incomeH - v.expensesH),
    savingsTarget: fromHundredths(v.savingsH),
    savingsGap: fromHundredths(v.incomeH - v.expensesH - v.savingsH),
    activeGoalBudget: fromHundredths(goalBudgetH),
    conflictCount,
  });
  const baseMetrics = metrics(base, baselineConflicts.length);
  const scnMetrics = metrics(scenario, scenarioConflicts.length);
  const deltas: PlanDeltas = {
    availableWeeklyHours: exactDiff(scnMetrics.availableWeeklyHours, baseMetrics.availableWeeklyHours),
    requiredGoalHours: exactDiff(scnMetrics.requiredGoalHours, baseMetrics.requiredGoalHours),
    weeklyTimeBalance: exactDiff(scnMetrics.weeklyTimeBalance, baseMetrics.weeklyTimeBalance),
    monthlyIncome: exactDiff(scnMetrics.monthlyIncome, baseMetrics.monthlyIncome),
    monthlyExpenses: exactDiff(scnMetrics.monthlyExpenses, baseMetrics.monthlyExpenses),
    monthlyBalance: exactDiff(scnMetrics.monthlyBalance, baseMetrics.monthlyBalance),
    savingsGap: exactDiff(scnMetrics.savingsGap, baseMetrics.savingsGap),
    conflictCount: scnMetrics.conflictCount - baseMetrics.conflictCount,
  };

  return {
    analysisDate,
    baseline: baseMetrics,
    scenario: scnMetrics,
    deltas,
    baselineConflicts,
    scenarioConflicts,
    resolvedConflicts: baselineConflicts.filter((c) => !scnIds.has(c.id)),
    addedConflicts: scenarioConflicts.filter((c) => !baseIds.has(c.id)),
    issues: issuesFor(capacityH, scenario, highH, highCount),
    source: 'client',
  };
}

/* ---------- Goal health ---------- */

export type GoalHealth = 'completed' | 'overdue' | 'at-risk' | 'on-hold' | 'on-track';

/** Goals due within this many days with less than AT_RISK_PROGRESS % progress need attention. */
export const AT_RISK_DAYS = 60;
export const AT_RISK_PROGRESS = 75;

export function goalHealth(goal: Goal, today = new Date()): GoalHealth {
  if (goal.status === 'COMPLETED') return 'completed';
  if (goal.targetDate && daysUntil(goal.targetDate, today) < 0) return 'overdue';
  if (goal.status === 'ON_HOLD') return 'on-hold';
  if (goal.targetDate && daysUntil(goal.targetDate, today) <= AT_RISK_DAYS && goal.progressPercent < AT_RISK_PROGRESS) return 'at-risk';
  return 'on-track';
}

export const HEALTH_META: Record<GoalHealth, { label: string; tone: 'success' | 'danger' | 'warning' | 'neutral' | 'primary'; rule: string }> = {
  completed: { label: 'Completed', tone: 'success', rule: 'Status is Completed.' },
  overdue: { label: 'Overdue', tone: 'danger', rule: 'Target date has passed and the goal is not completed.' },
  'at-risk': {
    label: 'Needs attention',
    tone: 'warning',
    rule: `Due within ${AT_RISK_DAYS} days with less than ${AT_RISK_PROGRESS}% progress.`,
  },
  'on-hold': { label: 'On hold', tone: 'neutral', rule: 'Status is On hold.' },
  'on-track': { label: 'On track', tone: 'primary', rule: 'Not overdue and not close to its deadline with low progress.' },
};

/** Next occurrence (in days from today, 0–6) of a weekday. */
export function daysUntilWeekday(day: number, from = new Date()) {
  return (day - from.getDay() + 7) % 7;
}

export function goalMonthSpan(goals: Goal[]) {
  const dates = goals.filter((g) => g.targetDate).map((g) => parseISODate(g.targetDate).getTime());
  return dates.length ? { min: Math.min(...dates), max: Math.max(...dates) } : null;
}

/** Resolve conflict affectedItems into navigable references. */
export function conflictLinks(conflict: Conflict, goals: Goal[], events: ScheduleEvent[]) {
  const links: { label: string; to: string; kind: 'goal' | 'event' | 'module' }[] = [];
  for (const item of conflict.affectedItems) {
    if (item.startsWith('goal:')) {
      const id = item.slice(5);
      const g = goals.find((x) => x.id === id);
      links.push({ label: g ? g.title : 'Goal (no longer exists)', to: `/life-map/${id}`, kind: 'goal' });
    } else if (item.startsWith('schedule:')) {
      const id = item.slice(9);
      const e = events.find((x) => x.id === id);
      links.push({ label: e ? `${e.title} · ${DAY_NAMES[e.dayOfWeek]}` : 'Event (no longer exists)', to: `/schedule?event=${id}`, kind: 'event' });
    } else if (item === 'goals') links.push({ label: 'Life Map goals', to: '/life-map', kind: 'module' });
    else if (item === 'schedule') links.push({ label: 'Weekly schedule', to: '/schedule', kind: 'module' });
    else if (item === 'income' || item === 'expenses' || item === 'budget') {
      if (!links.some((l) => l.to === '/budget')) links.push({ label: 'Budget entries', to: '/budget', kind: 'module' });
    } else if (item === 'savings') links.push({ label: 'Savings target', to: '/settings/preferences', kind: 'module' });
  }
  return links;
}

export const CONFLICT_META: Record<
  string,
  { category: string; rule: string; consequence: string; preset?: ScenarioField }
> = {
  TIME_DEFICIT: {
    category: 'Time',
    rule: 'Weekly hours required by active (not completed) goals exceed the hours left after scheduled commitments.',
    consequence: 'Goals will progress slower than planned and target dates are likely to slip.',
    preset: 'REQUIRED_GOAL_HOURS',
  },
  BUDGET_CONSTRAINT: {
    category: 'Budget',
    rule: 'Monthly income minus monthly expenses (weekly amounts × 52/12) is below your savings target.',
    consequence: 'You will save less each month than you planned to.',
    preset: 'MONTHLY_EXPENSES',
  },
  GOAL_BUDGET_EXCEEDS_AVAILABLE: {
    category: 'Budget',
    rule: 'Estimated budgets of Planning and In-progress goals add up to more than one month of remaining balance.',
    consequence: 'Funding every active goal at once would need more than a month of surplus.',
    preset: 'MONTHLY_INCOME',
  },
  PAST_DEADLINE: {
    category: 'Deadline',
    rule: 'A goal that is not completed has a target date before today.',
    consequence: 'Plans and reminders that depend on this date are no longer accurate.',
  },
  COMPETING_PRIORITIES: {
    category: 'Time',
    rule: 'Two or more active High-priority goals alone require more weekly hours than you have available.',
    consequence: 'Even if you pause lower-priority goals, your top-priority goals cannot all advance on schedule.',
    preset: 'REQUIRED_GOAL_HOURS',
  },
  GOAL_DEPENDENCY: {
    category: 'Deadline',
    rule: 'A goal is in progress before its prerequisite goal is completed, or its target date is earlier than its prerequisite.',
    consequence: 'Work on the dependent goal is blocked or sequenced out of order.',
  },
  SCHEDULE_OVERLAP: {
    category: 'Schedule',
    rule: 'Two Fixed commitments on the same weekday have overlapping times.',
    consequence: 'You cannot attend both commitments as scheduled.',
    preset: 'AVAILABLE_WEEKLY_HOURS',
  },
};
