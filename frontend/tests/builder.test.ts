import { describe, expect, it } from 'vitest';
import { buildSteps, builderProblems, changeBody, CHANGE_SPECS, CRITERIA, defaultObjective, emptyChange, initialBuilder, type BuilderState, type ChangeDraft } from '../src/lib/builder';

const change = (over: Partial<ChangeDraft>): ChangeDraft => ({ ...emptyChange(), ...over });

function filled(over: Partial<BuilderState> = {}): BuilderState {
  return {
    ...initialBuilder(),
    scenarios: [{ name: '  Cut costs ', changes: [change({ type: 'SET_MONTHLY_OUTFLOW', value: '1500' })] }],
    ...over,
  };
}

describe('the analysis builder', () => {
  it('a new form is incomplete until the first change has its figure', () => {
    expect(builderProblems(initialBuilder())).toEqual(['"Option 1", change 1: enter hours per week.']);
  });

  it('a filled form has no problems and sends the saved plan first, then each chosen analysis', () => {
    const state = filled({ compare: true, weights: { RESERVE_GAP: '1', MONTHLY_OUTFLOW: '1', TIME_BALANCE: '' } });
    expect(builderProblems(state)).toEqual([]);
    const steps = buildSteps(state);
    expect(steps.map((s) => s.tool)).toEqual(['get_entity_summary', 'run_simulation', 'compare_alternatives']);
    expect(steps[1].args).toEqual({ scenarios: [{ name: 'Cut costs', changes: [{ type: 'SET_MONTHLY_OUTFLOW', value: 1500 }] }] });
    expect(steps[2].args).toEqual({ alternatives: [{ name: 'Cut costs', changes: [{ type: 'SET_MONTHLY_OUTFLOW', value: 1500 }] }], weights: { RESERVE_GAP: 1, MONTHLY_OUTFLOW: 1 } });
  });

  it('empty or zero weights are not sent, so the server applies its documented default', () => {
    const steps = buildSteps(filled({ compare: true, weights: { TIME_BALANCE: '', RESERVE_GAP: '0' } }));
    expect(steps.at(-1)?.args).not.toHaveProperty('weights');
  });

  it('only the fields that belong to a change type are sent', () => {
    expect(changeBody(change({ type: 'SET_CAPACITY', value: '30', target: 'ignored', name: 'ignored' }))).toEqual({ type: 'SET_CAPACITY', value: 30 });
    expect(changeBody(change({ type: 'REMOVE_COMMITMENT', target: ' Gym ', value: '9' }))).toEqual({ type: 'REMOVE_COMMITMENT', target: 'Gym' });
    expect(changeBody(change({ type: 'ADD_OBJECTIVE', name: 'Course', value: '4', value2: '300', priority: 'HIGH', date: '2027-03-01' }))).toEqual({
      type: 'ADD_OBJECTIVE',
      name: 'Course',
      value: 4,
      value2: 300,
      priority: 'HIGH',
      date: '2027-03-01',
    });
    expect(changeBody(change({ type: 'ADD_OBJECTIVE', name: 'Course', value: '4', value2: '' }))).not.toHaveProperty('value2');
  });

  it('says what is missing in sentences', () => {
    const state = filled({
      scenarios: [
        { name: 'A', changes: [change({ type: 'REMOVE_COMMITMENT', target: '' }), change({ type: 'ADD_COMMITMENT', name: '', value: 'abc' })] },
        { name: 'a', changes: [change({ type: 'SET_CAPACITY', value: '30' })] },
      ],
      compare: true,
      weights: { RESERVE_GAP: '-1' },
    });
    const problems = builderProblems(state);
    expect(problems).toContain('"A", change 1: say which item (its name).');
    expect(problems).toContain('"A", change 2: give the new item a name.');
    expect(problems.some((p) => p.includes('change 2: enter hours per week'))).toBe(true);
    expect(problems).toContain('Two options are called "a". Names must differ.');
    expect(problems.some((p) => p.includes('weight of Balance above the reserve target'))).toBe(true);
  });

  it('an unfinished option that no chosen analysis uses does not block the run', () => {
    const state: BuilderState = { ...initialBuilder(), runSimulation: false, risk: true };
    expect(builderProblems(state)).toEqual([]);
    expect(buildSteps(state).map((s) => s.tool)).toEqual(['get_entity_summary', 'analyze_risk']);
  });

  it('a run with nothing chosen is refused', () => {
    expect(builderProblems({ ...initialBuilder(), runSimulation: false })).toEqual(['Choose at least one analysis.']);
  });

  it('the projection checks its months and carries the changes of the chosen option', () => {
    const state = filled({ runSimulation: false, trajectory: true, trajectoryMonths: '24', openingBalance: '1500.5', trajectoryScenario: 0 });
    expect(builderProblems(state)).toEqual([]);
    const step = buildSteps(state).at(-1)!;
    expect(step.tool).toBe('project_trajectory');
    expect(step.args).toEqual({ months: 24, openingBalance: 1500.5, changes: [{ type: 'SET_MONTHLY_OUTFLOW', value: 1500 }] });
    expect(builderProblems(filled({ runSimulation: false, trajectory: true, trajectoryMonths: '61' }))).toEqual(['The projection needs a whole number of months from 1 to 60.']);
    expect(builderProblems(filled({ runSimulation: false, trajectory: true, trajectoryMonths: '12.5' }))).toHaveLength(1);
    const plain = buildSteps(filled({ runSimulation: false, trajectory: true, trajectoryMonths: '6', trajectoryScenario: -1 })).at(-1)!;
    expect(plain.args).toEqual({ months: 6 });
  });

  it('the funding limit is optional but never negative', () => {
    expect(buildSteps(filled({ runSimulation: false, priorities: true })).at(-1)?.args).toEqual({});
    expect(buildSteps(filled({ runSimulation: false, priorities: true, fundingLimit: '2500' })).at(-1)?.args).toEqual({ fundingLimit: 2500 });
    expect(builderProblems(filled({ runSimulation: false, priorities: true, fundingLimit: '-5' }))).toHaveLength(1);
  });

  it('names the analysis from what was chosen when the person gave no title', () => {
    expect(defaultObjective(filled({ compare: true, risk: true }))).toBe('My own analysis: what-if simulation, comparison, risk analysis');
  });

  it('offers every criterion with its direction, three of them on by default', () => {
    expect(CRITERIA).toHaveLength(8);
    expect(CRITERIA.filter((c) => c.defaultOn).map((c) => c.key)).toEqual(['TIME_BALANCE', 'MONTHLY_BALANCE', 'CONFLICT_COUNT']);
    expect(CRITERIA.filter((c) => c.better === 'lower').map((c) => c.key).sort()).toEqual(['CONFLICT_COUNT', 'MONTHLY_OUTFLOW', 'REQUIRED_HOURS']);
  });

  it('every change type knows what it needs', () => {
    expect(new Set(CHANGE_SPECS.map((s) => s.type)).size).toBe(CHANGE_SPECS.length);
    for (const s of CHANGE_SPECS) {
      expect(Boolean(s.target || s.name || s.value), s.type).toBe(true);
    }
  });
});
