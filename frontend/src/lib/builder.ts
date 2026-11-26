/*
 * The Decision Lab builder: lets a person choose the analyses and describe the changes themselves, without any AI.
 * This file only turns the form state into the request the server validates (the same steps and the same rules an
 * AI plan goes through). It checks that required fields are filled in; ranges and meaning are the server's job and
 * its refusal reasons are shown as they are. It computes nothing.
 */

export type ChangeType =
  | 'SET_CAPACITY'
  | 'SET_MONTHLY_INFLOW'
  | 'SET_MONTHLY_OUTFLOW'
  | 'SET_RESERVE_TARGET'
  | 'ADD_MONTHLY_INFLOW'
  | 'ADD_MONTHLY_OUTFLOW'
  | 'SCALE_CAPACITY_PERCENT'
  | 'SCALE_INFLOW_PERCENT'
  | 'SCALE_OUTFLOW_PERCENT'
  | 'SCALE_OBJECTIVE_HOURS_PERCENT'
  | 'SCALE_OBJECTIVE_COSTS_PERCENT'
  | 'ADD_COMMITMENT'
  | 'REMOVE_COMMITMENT'
  | 'ADD_OBJECTIVE'
  | 'REMOVE_OBJECTIVE'
  | 'COMPLETE_OBJECTIVE'
  | 'SET_OBJECTIVE_HOURS'
  | 'SET_OBJECTIVE_COST'
  | 'POSTPONE_OBJECTIVE_MONTHS';

export type ValueUnit = 'hours' | 'money' | 'percent' | 'months';

export interface ChangeSpec {
  type: ChangeType;
  label: string;
  /** Needs the name of an existing item (id or name). */
  target?: boolean;
  /** Needs a name for a new item. */
  name?: boolean;
  /** The main figure, and what it means. */
  value?: ValueUnit;
  valueLabel?: string;
  /** A second figure (the one-time cost of a new objective). */
  value2?: boolean;
  /** Priority and date may be given for a new objective. */
  objectiveExtras?: boolean;
}

/** The closed set of edits the engine understands, in the order a person would look for them. */
export const CHANGE_SPECS: ChangeSpec[] = [
  { type: 'SET_CAPACITY', label: 'Set weekly capacity', value: 'hours', valueLabel: 'Hours per week' },
  { type: 'SCALE_CAPACITY_PERCENT', label: 'Change capacity by a percentage', value: 'percent', valueLabel: 'Percent (-10 means 10% less)' },
  { type: 'ADD_COMMITMENT', label: 'Add a weekly commitment', name: true, value: 'hours', valueLabel: 'Hours per week' },
  { type: 'REMOVE_COMMITMENT', label: 'Remove a commitment', target: true },
  { type: 'SET_MONTHLY_INFLOW', label: 'Set monthly money in', value: 'money', valueLabel: 'Money per month' },
  { type: 'ADD_MONTHLY_INFLOW', label: 'Add monthly money in', value: 'money', valueLabel: 'Extra money per month' },
  { type: 'SCALE_INFLOW_PERCENT', label: 'Change money in by a percentage', value: 'percent', valueLabel: 'Percent (-20 means 20% less)' },
  { type: 'SET_MONTHLY_OUTFLOW', label: 'Set monthly money out', value: 'money', valueLabel: 'Money per month' },
  { type: 'ADD_MONTHLY_OUTFLOW', label: 'Add monthly money out', value: 'money', valueLabel: 'Extra cost per month' },
  { type: 'SCALE_OUTFLOW_PERCENT', label: 'Change money out by a percentage', value: 'percent', valueLabel: 'Percent (-10 means 10% less)' },
  { type: 'SET_RESERVE_TARGET', label: 'Set the reserve / savings target', value: 'money', valueLabel: 'Amount' },
  { type: 'ADD_OBJECTIVE', label: 'Add a goal or objective', name: true, value: 'hours', valueLabel: 'Hours per week', value2: true, objectiveExtras: true },
  { type: 'REMOVE_OBJECTIVE', label: 'Remove a goal or objective', target: true },
  { type: 'COMPLETE_OBJECTIVE', label: 'Mark a goal as completed', target: true },
  { type: 'SET_OBJECTIVE_HOURS', label: 'Change the hours a goal needs', target: true, value: 'hours', valueLabel: 'Hours per week' },
  { type: 'SET_OBJECTIVE_COST', label: 'Change the cost of a goal', target: true, value: 'money', valueLabel: 'One-time cost' },
  { type: 'SCALE_OBJECTIVE_HOURS_PERCENT', label: 'Change every goal\u2019s hours by a percentage', value: 'percent', valueLabel: 'Percent' },
  { type: 'SCALE_OBJECTIVE_COSTS_PERCENT', label: 'Change every goal\u2019s cost by a percentage', value: 'percent', valueLabel: 'Percent' },
  { type: 'POSTPONE_OBJECTIVE_MONTHS', label: 'Postpone a goal', target: true, value: 'months', valueLabel: 'Whole months (1 to 120)' },
];

export const specOf = (type: string): ChangeSpec | undefined => CHANGE_SPECS.find((s) => s.type === type);

/** The criteria the comparison can weigh, with the direction each one is judged in. Mirrors DecisionScorer.CATALOG. */
export const CRITERIA: { key: string; label: string; better: 'higher' | 'lower'; defaultOn: boolean }[] = [
  { key: 'TIME_BALANCE', label: 'Weekly time balance', better: 'higher', defaultOn: true },
  { key: 'MONTHLY_BALANCE', label: 'Monthly money balance', better: 'higher', defaultOn: true },
  { key: 'CONFLICT_COUNT', label: 'Number of conflicts', better: 'lower', defaultOn: true },
  { key: 'RESERVE_GAP', label: 'Balance above the reserve target', better: 'higher', defaultOn: false },
  { key: 'AVAILABLE_HOURS', label: 'Free hours per week', better: 'higher', defaultOn: false },
  { key: 'REQUIRED_HOURS', label: 'Hours the goals need', better: 'lower', defaultOn: false },
  { key: 'MONTHLY_INFLOW', label: 'Money in per month', better: 'higher', defaultOn: false },
  { key: 'MONTHLY_OUTFLOW', label: 'Money out per month', better: 'lower', defaultOn: false },
];

export interface ChangeDraft {
  type: ChangeType;
  target: string;
  name: string;
  value: string;
  value2: string;
  priority: string;
  date: string;
}

export interface ScenarioDraft {
  name: string;
  changes: ChangeDraft[];
}

export interface BuilderState {
  scenarios: ScenarioDraft[];
  runSimulation: boolean;
  compare: boolean;
  /** criterion key -> weight text; an empty text means the criterion is not used. */
  weights: Record<string, string>;
  trajectory: boolean;
  trajectoryMonths: string;
  openingBalance: string;
  /** Index of the scenario whose changes the trajectory applies, or -1 for the saved plan as it is. */
  trajectoryScenario: number;
  risk: boolean;
  priorities: boolean;
  fundingLimit: string;
}

export const MAX_SCENARIOS = 6;
export const MAX_CHANGES = 20;

export const emptyChange = (type: ChangeType = 'SET_CAPACITY'): ChangeDraft => ({ type, target: '', name: '', value: '', value2: '', priority: 'MEDIUM', date: '' });
export const emptyScenario = (n: number): ScenarioDraft => ({ name: `Option ${n}`, changes: [emptyChange()] });

export const initialBuilder = (): BuilderState => ({
  scenarios: [emptyScenario(1)],
  runSimulation: true,
  compare: false,
  weights: {},
  trajectory: false,
  trajectoryMonths: '12',
  openingBalance: '',
  trajectoryScenario: -1,
  risk: false,
  priorities: false,
  fundingLimit: '',
});

const isNumber = (text: string) => text.trim() !== '' && Number.isFinite(Number(text));

/** One change as the server expects it. Fields that do not apply to the type are left out. */
export function changeBody(c: ChangeDraft): Record<string, unknown> {
  const spec = specOf(c.type);
  const body: Record<string, unknown> = { type: c.type };
  if (!spec) return body;
  if (spec.target) body.target = c.target.trim();
  if (spec.name) body.name = c.name.trim();
  if (spec.value) body.value = Number(c.value);
  if (spec.value2 && isNumber(c.value2)) body.value2 = Number(c.value2);
  if (spec.objectiveExtras) {
    if (c.priority) body.priority = c.priority;
    if (c.date) body.date = c.date;
  }
  return body;
}

/** What is missing, as sentences. Empty when the form can be sent. */
export function builderProblems(state: BuilderState): string[] {
  const problems: string[] = [];
  const needsScenarios = state.runSimulation || state.compare;
  if (needsScenarios && state.scenarios.length === 0) problems.push('Add at least one option to simulate or compare.');
  const names = new Set<string>();
  // Options that no chosen analysis uses are not sent, so an unfinished one does not block the run.
  const usedScenarios = needsScenarios ? state.scenarios : state.trajectory && state.scenarios[state.trajectoryScenario] ? [state.scenarios[state.trajectoryScenario]] : [];
  usedScenarios.forEach((s, i) => {
    const label = s.name.trim() || `Option ${i + 1}`;
    if (!s.name.trim()) problems.push(`Option ${i + 1} needs a name.`);
    else if (names.has(s.name.trim().toLowerCase())) problems.push(`Two options are called "${s.name.trim()}". Names must differ.`);
    names.add(s.name.trim().toLowerCase());
    if (needsScenarios && s.changes.length === 0) problems.push(`"${label}" has no changes.`);
    s.changes.forEach((c, j) => {
      const spec = specOf(c.type);
      const where = `"${label}", change ${j + 1}`;
      if (!spec) return problems.push(`${where}: unknown change.`);
      if (spec.target && !c.target.trim()) problems.push(`${where}: say which item (its name).`);
      if (spec.name && !c.name.trim()) problems.push(`${where}: give the new item a name.`);
      if (spec.value && !isNumber(c.value)) problems.push(`${where}: enter ${spec.valueLabel?.toLowerCase() ?? 'a number'}.`);
      if (spec.value2 && c.value2.trim() !== '' && !isNumber(c.value2)) problems.push(`${where}: the one-time cost must be a number.`);
    });
  });
  for (const [key, text] of Object.entries(state.weights)) {
    if (text.trim() !== '' && (!isNumber(text) || Number(text) < 0)) problems.push(`The weight of ${CRITERIA.find((c) => c.key === key)?.label ?? key} must be a number of at least 0.`);
  }
  if (state.trajectory) {
    const months = Number(state.trajectoryMonths);
    if (!Number.isInteger(months) || months < 1 || months > 60) problems.push('The projection needs a whole number of months from 1 to 60.');
    if (state.openingBalance.trim() !== '' && !isNumber(state.openingBalance)) problems.push('The opening balance must be a number, or left empty.');
  }
  if (state.priorities && state.fundingLimit.trim() !== '' && (!isNumber(state.fundingLimit) || Number(state.fundingLimit) < 0)) problems.push('The funding limit must be a number of at least 0, or left empty.');
  if (!state.runSimulation && !state.compare && !state.trajectory && !state.risk && !state.priorities) problems.push('Choose at least one analysis.');
  return problems;
}

export interface PlanStepBody {
  tool: string;
  args: Record<string, unknown>;
}

/** The steps to send. The saved plan's figures always come first so the result can show where things stand today. */
export function buildSteps(state: BuilderState): PlanStepBody[] {
  const steps: PlanStepBody[] = [{ tool: 'get_entity_summary', args: {} }];
  const scenarios = state.scenarios.map((s) => ({ name: s.name.trim(), changes: s.changes.map(changeBody) }));
  if (state.runSimulation && scenarios.length) steps.push({ tool: 'run_simulation', args: { scenarios } });
  if (state.compare && scenarios.length) {
    const weights: Record<string, number> = {};
    for (const [key, text] of Object.entries(state.weights)) {
      if (isNumber(text) && Number(text) > 0) weights[key] = Number(text);
    }
    steps.push({ tool: 'compare_alternatives', args: { alternatives: scenarios, ...(Object.keys(weights).length ? { weights } : {}) } });
  }
  if (state.trajectory) {
    const args: Record<string, unknown> = { months: Number(state.trajectoryMonths) };
    if (isNumber(state.openingBalance)) args.openingBalance = Number(state.openingBalance);
    const chosen = state.scenarios[state.trajectoryScenario];
    if (chosen) args.changes = chosen.changes.map(changeBody);
    steps.push({ tool: 'project_trajectory', args });
  }
  if (state.risk) steps.push({ tool: 'analyze_risk', args: {} });
  if (state.priorities) steps.push({ tool: 'prioritize_goals', args: isNumber(state.fundingLimit) ? { fundingLimit: Number(state.fundingLimit) } : {} });
  return steps;
}

/** A readable name for the analysis when the person did not type a question. */
export function defaultObjective(state: BuilderState): string {
  const parts: string[] = [];
  if (state.runSimulation) parts.push('what-if simulation');
  if (state.compare) parts.push('comparison');
  if (state.trajectory) parts.push('long-term projection');
  if (state.risk) parts.push('risk analysis');
  if (state.priorities) parts.push('goal priorities');
  return `My own analysis: ${parts.join(', ') || 'overview'}`;
}
