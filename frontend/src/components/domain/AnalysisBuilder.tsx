import { Plus, Trash2 } from 'lucide-react';
import { Button, IconButton } from '@/components/ui/core';
import { Checkbox, Field, Input, Select } from '@/components/ui/form';
import { currencyPrefix } from '@/lib/format';
import {
  CHANGE_SPECS,
  CRITERIA,
  emptyChange,
  emptyScenario,
  MAX_CHANGES,
  MAX_SCENARIOS,
  specOf,
  type BuilderState,
  type ChangeDraft,
  type ChangeType,
  type ScenarioDraft,
} from '@/lib/builder';

const UNIT_SUFFIX: Record<string, string | undefined> = { hours: 'h/wk', money: undefined, percent: '%', months: 'months' };

/**
 * The Decision Lab builder: choose the analyses and describe each option's changes yourself, no AI involved. The form
 * only collects what the person typed; the server validates every step with the same rules it applies to an AI plan
 * and shows its reasons when it refuses.
 */
export function AnalysisBuilder({ state, onChange }: { state: BuilderState; onChange: (s: BuilderState) => void }) {
  const patch = (p: Partial<BuilderState>) => onChange({ ...state, ...p });
  const setScenario = (i: number, s: ScenarioDraft) => patch({ scenarios: state.scenarios.map((x, j) => (j === i ? s : x)) });
  const needsOptions = state.runSimulation || state.compare || state.trajectory;

  return (
    <div className="grid gap-5">
      <fieldset className="grid gap-2.5 rounded-lg border border-line p-4">
        <legend className="px-1 text-xs font-semibold text-ink-2">What should be calculated?</legend>
        <Checkbox checked={state.runSimulation} onChange={(v) => patch({ runSimulation: v })} label="Simulate each option against my plan" description="Exact time, money and conflicts for each option, and how they differ from today." />
        <Checkbox checked={state.compare} onChange={(v) => patch({ compare: v })} label="Compare and score the options" description="Weighted score with each criterion's contribution, the trade-offs, and whether the ranking holds when the weights change." />
        <Checkbox checked={state.trajectory} onChange={(v) => patch({ trajectory: v })} label="Project the plan month by month" description="Cash, goal costs as their dates arrive, time balance, and when problems first appear. Nothing grows or shrinks unless you say so." />
        <Checkbox checked={state.risk} onChange={(v) => patch({ risk: v })} label="Show how fragile the plan is" description="Exact sensitivity to income, costs and capacity, and how far each can move before something breaks." />
        <Checkbox checked={state.priorities} onChange={(v) => patch({ priorities: v })} label="Rank my goals" description="Which goals fit the time and the money, and which to defer." />
      </fieldset>

      {needsOptions && (
        <section aria-label="Options to try" className="grid gap-3">
          <h3 className="text-xs font-semibold text-ink-2">Options to try ({state.scenarios.length} of {MAX_SCENARIOS})</h3>
          {state.scenarios.map((s, i) => (
            <ScenarioEditor key={i} index={i} scenario={s} onChange={(next) => setScenario(i, next)} onRemove={state.scenarios.length > 1 ? () => patch({ scenarios: state.scenarios.filter((_, j) => j !== i), trajectoryScenario: state.trajectoryScenario === i ? -1 : state.trajectoryScenario > i ? state.trajectoryScenario - 1 : state.trajectoryScenario }) : undefined} />
          ))}
          <div>
            <Button size="sm" icon={Plus} disabled={state.scenarios.length >= MAX_SCENARIOS} onClick={() => patch({ scenarios: [...state.scenarios, emptyScenario(state.scenarios.length + 1)] })}>
              Add another option
            </Button>
          </div>
        </section>
      )}

      {state.compare && (
        <fieldset className="grid gap-3 rounded-lg border border-line p-4">
          <legend className="px-1 text-xs font-semibold text-ink-2">How much does each criterion matter?</legend>
          <p className="text-xs text-ink-3">Give a weight above 0 to every criterion that should count; leave the others empty. With no weights, time balance, money balance and conflicts count equally. Weights are scaled to add up to 1.</p>
          <div className="grid gap-3 sm:grid-cols-2">
            {CRITERIA.map((c) => (
              <Field key={c.key} label={c.label} optional hint={c.better === 'higher' ? 'Higher is better.' : 'Lower is better.'}>
                <Input type="number" min={0} step="0.1" value={state.weights[c.key] ?? ''} onChange={(e) => patch({ weights: { ...state.weights, [c.key]: e.target.value } })} placeholder={c.defaultOn ? 'default: equal' : 'not used'} />
              </Field>
            ))}
          </div>
        </fieldset>
      )}

      {state.trajectory && (
        <fieldset className="grid gap-3 rounded-lg border border-line p-4 sm:grid-cols-3">
          <legend className="px-1 text-xs font-semibold text-ink-2">The projection</legend>
          <Field label="Months to project" required>
            <Input type="number" min={1} max={60} step={1} value={state.trajectoryMonths} onChange={(e) => patch({ trajectoryMonths: e.target.value })} suffix="months" />
          </Field>
          <Field label="Money you have now" optional hint="Empty assumes 0, and says so.">
            <Input type="number" step="0.01" value={state.openingBalance} onChange={(e) => patch({ openingBalance: e.target.value })} />
          </Field>
          <Field label="Apply the changes of" hint="The changes start in month 0.">
            <Select value={String(state.trajectoryScenario)} onChange={(e) => patch({ trajectoryScenario: Number(e.target.value) })} options={[{ value: '-1', label: 'None: the plan as saved' }, ...state.scenarios.map((s, i) => ({ value: String(i), label: s.name || `Option ${i + 1}` }))]} />
          </Field>
        </fieldset>
      )}

      {state.priorities && (
        <Field label="Money available for goals" optional hint="Empty means no limit. Goals that cost more than this are deferred.">
          <Input type="number" min={0} step="0.01" value={state.fundingLimit} onChange={(e) => patch({ fundingLimit: e.target.value })} />
        </Field>
      )}
    </div>
  );
}

function ScenarioEditor({ index, scenario, onChange, onRemove }: { index: number; scenario: ScenarioDraft; onChange: (s: ScenarioDraft) => void; onRemove?: () => void }) {
  const setChange = (j: number, c: ChangeDraft) => onChange({ ...scenario, changes: scenario.changes.map((x, k) => (k === j ? c : x)) });
  return (
    <div className="grid gap-3 rounded-lg border border-line bg-sunken/30 p-3.5" role="group" aria-label={`Option ${index + 1}`}>
      <div className="flex items-end gap-2">
        <Field label={`Name of option ${index + 1}`} required className="flex-1">
          <Input value={scenario.name} maxLength={120} onChange={(e) => onChange({ ...scenario, name: e.target.value })} />
        </Field>
        {onRemove && <IconButton icon={Trash2} label={`Remove option ${index + 1}`} onClick={onRemove} />}
      </div>
      {scenario.changes.map((c, j) => (
        <ChangeEditor key={j} number={j + 1} change={c} onChange={(next) => setChange(j, next)} onRemove={scenario.changes.length > 1 ? () => onChange({ ...scenario, changes: scenario.changes.filter((_, k) => k !== j) }) : undefined} />
      ))}
      <div>
        <Button size="sm" icon={Plus} disabled={scenario.changes.length >= MAX_CHANGES} onClick={() => onChange({ ...scenario, changes: [...scenario.changes, emptyChange()] })}>
          Add a change
        </Button>
      </div>
    </div>
  );
}

function ChangeEditor({ number, change, onChange, onRemove }: { number: number; change: ChangeDraft; onChange: (c: ChangeDraft) => void; onRemove?: () => void }) {
  const spec = specOf(change.type);
  const set = <K extends keyof ChangeDraft>(key: K, value: ChangeDraft[K]) => onChange({ ...change, [key]: value });
  return (
    <div className="grid gap-3 rounded-md border border-line bg-surface p-3 sm:grid-cols-6" role="group" aria-label={`Change ${number}`}>
      <Field label={`Change ${number}`} className="sm:col-span-6">
        <Select value={change.type} onChange={(e) => set('type', e.target.value as ChangeType)} options={CHANGE_SPECS.map((s) => ({ value: s.type, label: s.label }))} />
      </Field>
      {spec?.target && (
        <Field label="Which one (its name)" required className="sm:col-span-3">
          <Input value={change.target} maxLength={200} onChange={(e) => set('target', e.target.value)} />
        </Field>
      )}
      {spec?.name && (
        <Field label="Name of the new item" required className="sm:col-span-3">
          <Input value={change.name} maxLength={200} onChange={(e) => set('name', e.target.value)} />
        </Field>
      )}
      {spec?.value && (
        <Field label={spec.valueLabel ?? 'Value'} required className="sm:col-span-3">
          <Input type="number" step="0.01" value={change.value} onChange={(e) => set('value', e.target.value)} suffix={UNIT_SUFFIX[spec.value]} prefix={spec.value === 'money' ? currencyPrefix() : undefined} />
        </Field>
      )}
      {spec?.value2 && (
        <Field label="One-time cost" optional className="sm:col-span-3">
          <Input type="number" min={0} step="0.01" value={change.value2} onChange={(e) => set('value2', e.target.value)} prefix={currencyPrefix()} />
        </Field>
      )}
      {spec?.objectiveExtras && (
        <>
          <Field label="Priority" className="sm:col-span-3">
            <Select value={change.priority} onChange={(e) => set('priority', e.target.value)} options={[{ value: 'HIGH', label: 'High' }, { value: 'MEDIUM', label: 'Medium' }, { value: 'LOW', label: 'Low' }]} />
          </Field>
          <Field label="Target date" optional className="sm:col-span-3">
            <Input type="date" value={change.date} onChange={(e) => set('date', e.target.value)} />
          </Field>
        </>
      )}
      {onRemove && (
        <div className="flex items-end justify-end sm:col-span-6">
          <Button size="sm" variant="ghost" icon={Trash2} onClick={onRemove}>
            Remove this change
          </Button>
        </div>
      )}
    </div>
  );
}
