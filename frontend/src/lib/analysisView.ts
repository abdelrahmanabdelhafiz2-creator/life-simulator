/*
 * View models for the stored results of an analysis. Each function only reads what the server returned and
 * arranges it for display. Nothing here calculates, rounds, ranks or estimates a plan figure.
 */
import { decimal, type Analysis, type StepView } from './agent';
import { hours, money } from './format';

export type Unit = 'hours' | 'money' | 'count';

/**
 * A figure as text. A figure the server could not calculate (null) is an em dash: never 0, never "NaN". `money()` and
 * `hours()` turn a non-finite number into 0, so null is handled here before they are reached.
 */
export const formatFigure = (value: number | null, unit: Unit, signed = false, currency?: string | null): string => {
  if (value === null || !Number.isFinite(value)) return '—';
  if (unit === 'money') return money(value, currency === undefined ? { cents: true, signed } : { cents: true, signed, currency });
  if (unit === 'hours') return hours(value, { signed });
  return `${signed && value > 0 ? '+' : ''}${value}`;
};

export interface Figure {
  key: string;
  label: string;
  value: number | null;
  unit: Unit;
  /**
   * Set when the figure was calculated from only the part that was recorded: it is "at least" this much (a sum over goals
   * that did not all have a figure) or "at most" (a balance that those goals would lower). Never set for an unknown (null) figure.
   */
  bound?: 'at least' | 'at most';
}

/** Which engine metric makes a displayed figure partial, and which way it is off. Mirrors CoverageAssessor and ReportBuilder. */
const PARTIAL_FIGURES: Record<string, { metric: string; bound: 'at least' | 'at most' }> = {
  required: { metric: 'WEEKLY_TIME_REQUIRED', bound: 'at least' },
  timeBalance: { metric: 'WEEKLY_TIME_BALANCE', bound: 'at most' },
  activeObjectiveCost: { metric: 'OBJECTIVE_COST', bound: 'at least' },
};

const BASELINE_FIGURES: [string, string, Unit][] = [
  ['weeklyCapacity', 'Weekly capacity', 'hours'],
  ['committed', 'Already committed', 'hours'],
  ['available', 'Available', 'hours'],
  ['required', 'Needed by objectives', 'hours'],
  ['timeBalance', 'Time balance', 'hours'],
  ['monthlyInflow', 'Money in per month', 'money'],
  ['monthlyOutflow', 'Money out per month', 'money'],
  ['monthlyBalance', 'Monthly balance', 'money'],
  ['reserveTarget', 'Reserve target', 'money'],
  ['reserveGap', 'Reserve gap', 'money'],
  ['conflictCount', 'Conflicts', 'count'],
];

export const stepOf = (a: Pick<Analysis, 'steps'>, tool: string): StepView | undefined => a.steps.find((s) => s.tool === tool);

const completed = (s: StepView | undefined): s is StepView => Boolean(s) && s!.status === 'COMPLETED' && s!.data !== null && typeof s!.data === 'object';

/** The figures of the plan as it is saved today, or null when the summary step did not run. */
export function baselineFigures(a: Pick<Analysis, 'steps'> & Partial<Pick<Analysis, 'coverage'>>): Figure[] | null {
  const step = stepOf(a, 'get_entity_summary');
  if (!completed(step)) return null;
  const baseline = step.data?.result?.baseline;
  if (!baseline || typeof baseline !== 'object') return null;
  const partial = new Set((a.coverage?.metrics ?? []).filter((m) => m.status === 'PARTIAL').map((m) => m.key));
  return BASELINE_FIGURES.map(([key, label, unit]) => {
    const value = decimal(baseline[key]);
    const rule = PARTIAL_FIGURES[key];
    const figure: Figure = { key, label, unit, value };
    if (value !== null && rule && partial.has(rule.metric)) figure.bound = rule.bound;
    return figure;
  });
}

export interface FindingView {
  type: string;
  title: string;
  severity: string;
  explanation: string;
}

const finding = (c: any): FindingView => ({ type: String(c?.type ?? ''), title: String(c?.title ?? ''), severity: String(c?.severity ?? 'MEDIUM'), explanation: String(c?.explanation ?? '') });

/** What the engine found wrong with the saved plan, as the engine worded it. */
export function baselineFindings(a: Pick<Analysis, 'steps'>): FindingView[] {
  const step = stepOf(a, 'get_entity_summary');
  if (!completed(step)) return [];
  const list = step.data?.result?.baselineConflicts;
  return Array.isArray(list) ? list.map(finding) : [];
}

export interface ObjectiveRow {
  name: string;
  priority: string;
  status: string;
  targetDate: string | null;
  weeklyHours: number | null;
  cost: number | null;
  progressPercent: number | null;
}

export function objectiveRows(a: Pick<Analysis, 'steps'>): ObjectiveRow[] {
  const step = stepOf(a, 'get_entity_summary');
  if (!completed(step) || !Array.isArray(step.data?.objectives)) return [];
  return step.data.objectives.map((o: any) => ({
    name: String(o?.name ?? ''),
    priority: String(o?.priority ?? ''),
    status: String(o?.status ?? ''),
    targetDate: typeof o?.targetDate === 'string' ? o.targetDate : null,
    weeklyHours: decimal(o?.weeklyHours),
    cost: decimal(o?.cost),
    progressPercent: decimal(o?.progressPercent),
  }));
}

/* ---------- simulation ---------- */

export interface ScenarioRow {
  name: string;
  changes: string[];
  timeBalance: number | null;
  timeBalanceDelta: number | null;
  monthlyBalance: number | null;
  monthlyBalanceDelta: number | null;
  conflictCount: number | null;
  conflictDelta: number | null;
  resolved: string[];
  added: string[];
  warnings: string[];
}

const describeChange = (c: any): string => {
  const name = c?.name ? ` "${c.name}"` : '';
  const value = c?.value !== null && c?.value !== undefined ? ` = ${c.value}` : '';
  return `${String(c?.type ?? '').replace(/_/g, ' ').toLowerCase()}${name}${value}`;
};

export function scenarioRows(step: StepView | undefined): ScenarioRow[] {
  if (!completed(step) || !Array.isArray(step.data?.scenarios)) return [];
  return step.data.scenarios.map((s: any) => ({
    name: String(s?.name ?? 'Scenario'),
    changes: Array.isArray(s?.changes) ? s.changes.map(describeChange) : [],
    timeBalance: decimal(s?.metrics?.timeBalance),
    timeBalanceDelta: decimal(s?.deltas?.timeBalance),
    monthlyBalance: decimal(s?.metrics?.monthlyBalance),
    monthlyBalanceDelta: decimal(s?.deltas?.monthlyBalance),
    conflictCount: decimal(s?.metrics?.conflictCount),
    conflictDelta: decimal(s?.deltas?.conflictCount),
    resolved: Array.isArray(s?.resolvedConflicts) ? s.resolvedConflicts.map((c: any) => String(c?.title ?? c?.type ?? '')) : [],
    added: Array.isArray(s?.addedConflicts) ? s.addedConflicts.map((c: any) => String(c?.title ?? c?.type ?? '')) : [],
    warnings: Array.isArray(s?.warnings) ? s.warnings.map(String) : [],
  }));
}

/* ---------- trajectory ---------- */

/** true / false as the server said it, null when it is not known. Null is never read as false. */
const tri = (v: unknown): boolean | null => (v === true ? true : v === false ? false : null);

/** How many months of a projection hold a figure: "all", "some" or "none". Used only to word what a missing "first month" means. */
export type KnownMonths = 'all' | 'some' | 'none';
const knownMonths = (values: (number | null)[]): KnownMonths => {
  const known = values.filter((v) => v !== null).length;
  return known === 0 ? 'none' : known === values.length ? 'all' : 'some';
};

export interface TrajectoryView {
  months: number;
  openingBalance: number | null;
  openingBalanceAssumed: boolean;
  firstTimeDeficitMonth: number | null;
  firstFundingShortfallMonth: number | null;
  /** In how many months the time balance / the funded balance could be calculated at all. */
  timeKnown: KnownMonths;
  fundedKnown: KnownMonths;
  endingFundedBalance: number | null;
  periods: {
    month: number;
    date: string;
    monthlyBalance: number | null;
    cashBalance: number | null;
    dueObjectiveCosts: number | null;
    fundedBalance: number | null;
    timeBalance: number | null;
    conflictCount: number | null;
  }[];
  objectives: { name: string; dueMonth: number; fundedAtDue: boolean | null; timeFeasibleAtDue: boolean | null; note: string }[];
  assumptions: string[];
  warnings: string[];
}

export function trajectoryView(step: StepView | undefined): TrajectoryView | null {
  if (!completed(step)) return null;
  const d = step.data;
  const periods: TrajectoryView['periods'] = Array.isArray(d.periods)
    ? d.periods.map((p: any) => ({
        month: Number(p?.month ?? 0),
        date: String(p?.date ?? ''),
        monthlyBalance: decimal(p?.monthlyBalance),
        cashBalance: decimal(p?.cashBalance),
        dueObjectiveCosts: decimal(p?.dueObjectiveCosts),
        fundedBalance: decimal(p?.fundedBalance),
        timeBalance: decimal(p?.timeBalance),
        conflictCount: decimal(p?.conflictCount),
      }))
    : [];
  return {
    months: Number(d.months ?? 0),
    openingBalance: decimal(d.openingBalance),
    openingBalanceAssumed: d.openingBalanceAssumed === true,
    firstTimeDeficitMonth: decimal(d.firstTimeDeficitMonth),
    firstFundingShortfallMonth: decimal(d.firstFundingShortfallMonth),
    timeKnown: knownMonths(periods.map((p) => p.timeBalance)),
    fundedKnown: knownMonths(periods.map((p) => p.fundedBalance)),
    endingFundedBalance: decimal(d.endingFundedBalance),
    periods,
    objectives: Array.isArray(d.objectiveOutlook)
      ? d.objectiveOutlook.map((o: any) => ({ name: String(o?.name ?? ''), dueMonth: Number(o?.dueMonth ?? 0), fundedAtDue: tri(o?.fundedAtDue), timeFeasibleAtDue: tri(o?.timeFeasibleAtDue), note: String(o?.note ?? '') }))
      : [],
    assumptions: Array.isArray(d.assumptions) ? d.assumptions.map(String) : [],
    warnings: Array.isArray(d.warnings) ? d.warnings.map(String) : [],
  };
}

/** "funded" / "not funded" / "funding unknown": a null outlook is unknown, not false. */
export const outlookWords = (value: boolean | null, yes: string, no: string, unknown: string): string => (value === null ? unknown : value ? yes : no);

/** What an empty "first month short of ..." means: nothing found in the months that could be calculated, or nothing could be calculated. */
export function firstMonthText(month: number | null, known: KnownMonths): string {
  if (month !== null) return `Month ${month}`;
  if (known === 'none') return '—';
  return known === 'all' ? 'Never in this period' : 'Never in the months that could be calculated';
}

/* ---------- risk ---------- */

export interface RiskView {
  margins: { name: string; description: string; value: number | null; unit: string }[];
  sensitivity: { driver: string; percent: number | null; direction: string; monthlyBalanceDelta: number | null; timeBalanceDelta: number | null; conflictDelta: number }[];
  moneyDrivers: string[];
  timeDrivers: string[];
  register: { complete: boolean; expectedMonthlyBalance: number | null; worstCaseMonthlyBalance: number | null; expectedTimeBalance: number | null; worstCaseTimeBalance: number | null; items: { name: string; probability: number | null; monthlyImpact: number | null; note: string }[] } | null;
  sampling: { samples: number; seed: number; monthlyBalance: [number | null, number | null, number | null]; timeBalance: [number | null, number | null, number | null]; probabilityBalanceBelowReserve: number | null; probabilityTimeDeficit: number | null } | null;
  assumptions: string[];
  warnings: string[];
}

const trio = (p: any): [number | null, number | null, number | null] => [decimal(p?.p10), decimal(p?.p50), decimal(p?.p90)];

export function riskView(step: StepView | undefined): RiskView | null {
  if (!completed(step)) return null;
  const d = step.data;
  const reg = d.register;
  const sam = d.sampling;
  return {
    margins: Array.isArray(d.margins) ? d.margins.map((m: any) => ({ name: String(m?.name ?? ''), description: String(m?.description ?? ''), value: decimal(m?.value), unit: String(m?.unit ?? '') })) : [],
    sensitivity: Array.isArray(d.sensitivity)
      ? d.sensitivity.map((r: any) => ({ driver: String(r?.driver ?? ''), percent: decimal(r?.percent), direction: String(r?.direction ?? ''), monthlyBalanceDelta: decimal(r?.monthlyBalanceDelta), timeBalanceDelta: decimal(r?.timeBalanceDelta), conflictDelta: Number(r?.conflictDelta ?? 0) }))
      : [],
    moneyDrivers: Array.isArray(d.moneyDriversByImpact) ? d.moneyDriversByImpact.map(String) : [],
    timeDrivers: Array.isArray(d.timeDriversByImpact) ? d.timeDriversByImpact.map(String) : [],
    register: reg
      ? {
          complete: reg.complete === true,
          expectedMonthlyBalance: decimal(reg.expectedMonthlyBalance),
          worstCaseMonthlyBalance: decimal(reg.worstCaseMonthlyBalance),
          expectedTimeBalance: decimal(reg.expectedTimeBalance),
          worstCaseTimeBalance: decimal(reg.worstCaseTimeBalance),
          items: Array.isArray(reg.items) ? reg.items.map((i: any) => ({ name: String(i?.name ?? ''), probability: decimal(i?.probability), monthlyImpact: decimal(i?.monthlyImpact), note: String(i?.note ?? '') })) : [],
        }
      : null,
    sampling: sam
      ? { samples: Number(sam.samples ?? 0), seed: Number(sam.seed ?? 0), monthlyBalance: trio(sam.monthlyBalance), timeBalance: trio(sam.timeBalance), probabilityBalanceBelowReserve: decimal(sam.probabilityBalanceBelowReserve), probabilityTimeDeficit: decimal(sam.probabilityTimeDeficit) }
      : null,
    assumptions: Array.isArray(d.assumptions) ? d.assumptions.map(String) : [],
    warnings: Array.isArray(d.warnings) ? d.warnings.map(String) : [],
  };
}

/* ---------- prioritisation and comparison ---------- */

/** The selection methods of PrioritizationResult.method. SCORE_ORDER_ONLY means nothing could be selected against a limit. */
export const PRIORITY_METHOD_LABEL: Record<string, string> = {
  EXACT_SEARCH: 'Every combination of the active goals was checked, so the selection is the best one that fits the limits',
  GREEDY_BY_SCORE: 'Chosen greedily by score because many goals are active, so it may not be the exact best',
  SCORE_ORDER_ONLY: 'Ordered by score only: neither the weekly time nor a funding limit is known, so nothing could be selected against a limit',
};
export const priorityMethodLabel = (method: string): string => PRIORITY_METHOD_LABEL[method] ?? method.replace(/_/g, ' ').toLowerCase();

/** RANKED (ordered, not selected) is neutral; PURSUE_NOW is good; DEFER and BLOCKED need attention. */
export const priorityTone = (decision: string): 'success' | 'warning' | 'neutral' => (decision === 'PURSUE_NOW' ? 'success' : decision === 'DEFER' || decision === 'BLOCKED' ? 'warning' : 'neutral');

export interface PriorityView {
  method: string;
  availableHours: number | null;
  selectedHours: number | null;
  fundingLimit: number | null;
  selectedCost: number | null;
  objectives: { rank: number; name: string; decision: string; reason: string; score: number | null; weeklyHours: number | null; cost: number | null }[];
  assumptions: string[];
  warnings: string[];
}

export function priorityView(step: StepView | undefined): PriorityView | null {
  if (!completed(step)) return null;
  const d = step.data;
  return {
    method: String(d.method ?? ''),
    availableHours: decimal(d.availableHours),
    selectedHours: decimal(d.selectedHours),
    fundingLimit: decimal(d.fundingLimit),
    selectedCost: decimal(d.selectedCost),
    objectives: Array.isArray(d.objectives)
      ? d.objectives.map((o: any) => ({ rank: Number(o?.rank ?? 0), name: String(o?.name ?? ''), decision: String(o?.decision ?? ''), reason: String(o?.reason ?? ''), score: decimal(o?.score), weeklyHours: decimal(o?.weeklyHours), cost: decimal(o?.cost) }))
      : [],
    assumptions: Array.isArray(d.assumptions) ? d.assumptions.map(String) : [],
    warnings: Array.isArray(d.warnings) ? d.warnings.map(String) : [],
  };
}

export interface ComparisonView {
  highestScoring: string;
  rankingStable: boolean;
  /** The criteria that counted, in order, with the weight each had (they add up to 1). */
  criteria: { key: string; weight: number | null; best: string }[];
  ranking: { rank: number; name: string; totalScore: number | null; parts: { criterion: string; raw: number | null; contribution: number | null }[] }[];
  tradeOffs: string[];
  rankingChangesWhen: string[];
  assumptions: string[];
  warnings: string[];
}

export function comparisonView(step: StepView | undefined): ComparisonView | null {
  if (!completed(step)) return null;
  const d = step.data;
  return {
    highestScoring: String(d.highestScoring ?? ''),
    rankingStable: d.rankingStable === true,
    criteria:
      d.weights && typeof d.weights === 'object'
        ? Object.keys(d.weights).map((key) => ({ key, weight: decimal(d.weights[key]), best: String(d.bestPerCriterion?.[key] ?? '') }))
        : [],
    ranking: Array.isArray(d.ranking)
      ? d.ranking.map((r: any) => ({
          rank: Number(r?.rank ?? 0),
          name: String(r?.name ?? ''),
          totalScore: decimal(r?.totalScore),
          parts: Array.isArray(r?.criteria) ? r.criteria.map((p: any) => ({ criterion: String(p?.criterion ?? ''), raw: decimal(p?.rawValue), contribution: decimal(p?.contribution) })) : [],
        }))
      : [],
    tradeOffs: Array.isArray(d.tradeOffs) ? d.tradeOffs.map(String) : [],
    rankingChangesWhen: Array.isArray(d.rankingChangesWhen) ? d.rankingChangesWhen.map(String) : [],
    assumptions: Array.isArray(d.assumptions) ? d.assumptions.map(String) : [],
    warnings: Array.isArray(d.warnings) ? d.warnings.map(String) : [],
  };
}

/* ---------- status wording ---------- */

export const STATUS_LABEL: Record<string, string> = {
  COMPLETED: 'Complete',
  PARTIAL: 'Partly complete',
  NEEDS_CLARIFICATION: 'Needs more information',
};

/** One sentence under the status badge, for the statuses that need explaining. */
export const STATUS_NOTE: Record<string, string> = {
  PARTIAL: 'Some figures could not be calculated from what is recorded. They are shown as “—” (unknown), never as 0. “What could not be calculated” below says what each one needs.',
  NEEDS_CLARIFICATION: 'Something a check needs is missing. The checks that could run are shown.',
};
export const statusNote = (status: string): string | null => STATUS_NOTE[status] ?? null;

export const DEFAULT_STALE_REASON = 'The inputs this analysis used have changed since it ran.';

export interface StaleNotice {
  show: boolean;
  reason: string;
  /** An analysis the person built step by step cannot be repeated from here: it is run again from the builder. */
  canRerun: boolean;
}

/** Only an explicit `stale === true` is called outdated. Unknown (null) and false show nothing. */
export function staleNotice(a: Pick<Analysis, 'stale' | 'staleReason' | 'planSource'>): StaleNotice {
  return { show: a.stale === true, reason: a.staleReason || DEFAULT_STALE_REASON, canRerun: a.planSource !== 'DIRECT' };
}
export const statusTone = (s: string): 'success' | 'warning' | 'neutral' => (s === 'COMPLETED' ? 'success' : s === 'NEEDS_CLARIFICATION' || s === 'PARTIAL' ? 'warning' : 'neutral');

export const STEP_STATUS_LABEL: Record<string, string> = { COMPLETED: 'Done', SKIPPED: 'Skipped', FAILED: 'Could not run', NEEDS_INPUT: 'Needs input' };
export const stepTone = (s: string): 'success' | 'warning' | 'danger' | 'neutral' => (s === 'COMPLETED' ? 'success' : s === 'FAILED' ? 'danger' : s === 'SKIPPED' || s === 'NEEDS_INPUT' ? 'warning' : 'neutral');
