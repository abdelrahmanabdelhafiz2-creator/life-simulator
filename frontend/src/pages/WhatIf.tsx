import { useEffect, useMemo, useRef, useState } from 'react';
import { ArrowRight, CircleCheck, CirclePlus, FlaskConical, GitCompareArrows, Play, Plus, RotateCcw, Save, ShieldCheck, Trash2, TriangleAlert, Minus } from 'lucide-react';
import { Badge, Button, Card, CardBody, CardHeader, cn, Heading, IconButton, PageHeader } from '@/components/ui/core';
import { EmptyState, ErrorState, LoadingState, Notice, SourceTag, useToast } from '@/components/ui/feedback';
import { Field, FormError, Input } from '@/components/ui/form';
import { ConfirmDialog } from '@/components/ui/overlay';
import { SeverityBadge } from '@/components/domain/badges';
import { FIELD_META, scenarioLabel } from '@/components/domain/scenario';
import { ApiError, errorMessage } from '@/lib/api';
import { scenarioValueError } from '@/lib/calc';
import { currencyPrefix, hours, money, round2 } from '@/lib/format';
import { createLatestRunner, isBaselineKnown } from '@/lib/plan';
import { SCENARIO_FIELDS, type Conflict, type ScenarioEvaluation, type ScenarioField, type ScenarioIssue, type ScenarioValues } from '@/lib/types';
import { hrefFor, useRouter } from '@/router';
import { useWorkspace } from '@/state/workspace';

export function WhatIfPage() {
  const ws = useWorkspace();
  const { segments, query } = useRouter();
  const id = segments[1];
  const isNew = id === 'new';
  const scenario = id && !isNew ? ws.scenarios.find((s) => s.id === id) : undefined;
  const preset = query.get('preset') as ScenarioField | null;
  const initialValues = useMemo(() => {
    const v: ScenarioValues = {};
    for (const f of SCENARIO_FIELDS) {
      const raw = query.get(`v_${f}`);
      if (raw !== null && Number.isFinite(Number(raw))) v[f] = Math.max(0, Number(raw));
    }
    return v;
  }, [query]);

  return (
    <div className="flex flex-col gap-6">
      <PageHeader
        eyebrow="Scenario simulation"
        title="What If?"
        description="Explore a decision before you make it. Scenarios run on copies of your numbers and never change your real goals, schedule or budget."
        meta={<SourceTag source={ws.mode === 'demo' ? 'demo' : 'server'} tip={ws.mode === 'demo' ? undefined : 'Saved scenarios are stored in your account (a name and up to five values).'} />}
        actions={
          <Button variant="primary" icon={Plus} onClick={() => (window.location.hash = '/what-if/new')}>
            New scenario
          </Button>
        }
      />
      <Notice tone="info" icon={ShieldCheck}>
        <span className="text-ink-2">
          Your real data is safe. Results are calculated with the app's conflict rules{ws.mode === 'personal' ? ' on the server' : ''}. Nothing is written to your goals, schedule or budget.
        </span>
      </Notice>

      <div className="grid gap-6 lg:grid-cols-[19rem_minmax(0,1fr)]">
        <ScenarioList activeId={isNew ? 'new' : id} />
        <div className="min-w-0">
          {ws.sectionErrors.scenarios && !isNew ? (
            <Card>
              <ErrorState message={ws.sectionErrors.scenarios} onRetry={() => void ws.reload()} />
            </Card>
          ) : ws.mode === 'personal' && !ws.plan.evaluation ? (
            // Scenario numbers are calculated by the server. Without the stored plan's result there is no
            // baseline to compare against, so wait for it (or offer a retry) instead of showing local guesses.
            <Card>
              {ws.plan.status === 'error' ? (
                <ErrorState title="The server could not calculate your plan" message={ws.plan.error} onRetry={ws.refreshConflicts} />
              ) : (
                <LoadingState label="Calculating your current plan" />
              )}
            </Card>
          ) : isNew ? (
            <ScenarioEditor key={`new-${query.toString()}`} preset={preset ?? undefined} fromTitle={query.get('from') ?? undefined} initialValues={initialValues} initialName={query.get('name') ?? undefined} />
          ) : scenario ? (
            <ScenarioEditor key={scenario.id} scenarioId={scenario.id} />
          ) : id ? (
            <Card>
              <EmptyState icon={GitCompareArrows} title="Scenario not found" description="It may have been deleted." action={<Button onClick={() => (window.location.hash = '/what-if')}>Back to scenarios</Button>} />
            </Card>
          ) : (
            <Card>
              <EmptyState
                icon={GitCompareArrows}
                title={ws.scenarios.length ? 'Pick a scenario to compare' : 'Create your first scenario'}
                description="For example: reduce monthly expenses, add a weekly commitment, postpone a goal or give a goal more time."
                action={
                  <Button variant="primary" icon={Plus} onClick={() => (window.location.hash = '/what-if/new')}>
                    New scenario
                  </Button>
                }
              />
            </Card>
          )}
        </div>
      </div>
    </div>
  );
}

function ScenarioList({ activeId }: { activeId?: string }) {
  const ws = useWorkspace();
  const baselineKnown = isBaselineKnown(ws.mode === 'demo', ws.plan);
  return (
    <Card className="h-fit min-w-0 overflow-hidden">
      <CardHeader title="Saved scenarios" description={`${ws.scenarios.length} saved`} />
      <nav aria-label="Saved scenarios" className="min-w-0 overflow-hidden px-2 pb-2">
        {activeId === 'new' && (
          <span className="mb-1 flex min-w-0 items-center gap-2 rounded-md bg-primary-soft px-3 py-2.5 text-sm font-medium text-primary-ink">
            <CirclePlus className="size-4 shrink-0" aria-hidden /> <span className="truncate">Unsaved scenario</span>
          </span>
        )}
        {ws.scenarios.length ? (
          <ul className="grid min-w-0 gap-1">
            {ws.scenarios.map((s) => (
              <li key={s.id} className="min-w-0">
                <a
                  href={hrefFor(`/what-if/${s.id}`)}
                  aria-current={activeId === s.id ? 'page' : undefined}
                  className={cn(
                    'block min-w-0 overflow-hidden rounded-md px-3 py-2.5 transition-colors',
                    activeId === s.id ? 'bg-primary-soft' : 'hover:bg-hover'
                  )}
                >
                  <span className={cn('block truncate text-sm font-medium', activeId === s.id ? 'text-primary-ink' : 'text-ink')}>{s.name}</span>
                  <span className="mt-0.5 block break-words [overflow-wrap:anywhere] text-2xs leading-relaxed text-ink-3">
                    {baselineKnown ? scenarioLabel(s, ws.baseline) : 'Calculating…'}
                  </span>
                </a>
              </li>
            ))}
          </ul>
        ) : (
          activeId !== 'new' && <p className="px-3 pb-3 text-xs text-ink-3">No saved scenarios yet.</p>
        )}
      </nav>
    </Card>
  );
}

interface RunResult {
  evaluation: ScenarioEvaluation;
  values: ScenarioValues;
  ranAt: Date;
}

function ScenarioEditor({ scenarioId, preset, fromTitle, initialValues, initialName }: { scenarioId?: string; preset?: ScenarioField; fromTitle?: string; initialValues?: ScenarioValues; initialName?: string }) {
  const ws = useWorkspace();
  const toast = useToast();
  const { navigate } = useRouter();
  const saved = ws.scenarios.find((s) => s.id === scenarioId);
  const b = ws.baseline;
  const [name, setName] = useState(saved?.name ?? initialName ?? (fromTitle ? `Resolve: ${fromTitle}` : preset ? `Change ${FIELD_META[preset].short.toLowerCase()}` : ''));
  const [values, setValues] = useState<ScenarioValues>(() => ({ ...(saved?.modifications ?? initialValues ?? {}) }));
  const [nameError, setNameError] = useState<string>();
  const [saveError, setSaveError] = useState<string>();
  const [saving, setSaving] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [run, setRun] = useState<{ status: 'idle' | 'running' | 'done' | 'error'; result?: RunResult; error?: string }>({ status: 'idle' });
  const presetRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    if (preset) setTimeout(() => presetRef.current?.focus(), 50);
  }, [preset]);

  const dirty = !saved || saved.name !== name.trim() || SCENARIO_FIELDS.some((f) => (saved.modifications[f] ?? undefined) !== (values[f] ?? undefined));
  const changedCount = SCENARIO_FIELDS.filter((f) => values[f] !== undefined && Math.abs((values[f] as number) - b[f]) > 0.004).length;
  const stale = run.result && JSON.stringify(run.result.values) !== JSON.stringify(values);

  // One request per run. Starting a new run aborts the previous one, and a superseded run can never overwrite
  // the newer result ("latest call wins").
  const runner = useRef(createLatestRunner());

  const execute = async () => {
    const problem = scenarioValueError(values);
    if (problem) {
      runner.current.cancel();
      setRun({ status: 'error', error: problem });
      return;
    }
    const submitted = { ...values };
    setRun((r) => ({ status: 'running', result: r.result }));
    try {
      const outcome = await runner.current.run((signal) => ws.evaluate(submitted, signal));
      if (outcome.stale) return;
      setRun({ status: 'done', result: { evaluation: outcome.value, values: submitted, ranAt: new Date() } });
    } catch (e) {
      setRun({ status: 'error', error: errorMessage(e) });
    }
  };

  // Run once on open so a saved scenario shows its comparison immediately.
  useEffect(() => {
    void execute();
    const current = runner.current;
    return () => current.cancel();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const save = async () => {
    if (!name.trim()) return setNameError('Give the scenario a name.');
    if (name.trim().length > 200) return setNameError('Use 200 characters or fewer.');
    setNameError(undefined);
    setSaveError(undefined);
    // Same limits as the server (a week has 168 hours, and so on): report them before sending anything.
    const problem = scenarioValueError(values);
    if (problem) return setSaveError(problem);
    setSaving(true);
    try {
      const clean: ScenarioValues = {};
      for (const f of SCENARIO_FIELDS) if (values[f] !== undefined) clean[f] = round2(Math.max(0, values[f] as number));
      // One request, one server transaction: either the name and every value are saved, or nothing is.
      const s = await ws.saveScenario({ id: saved?.id, name, values: clean });
      toast({ tone: 'success', title: saved ? 'Scenario updated' : 'Scenario saved', description: ws.mode === 'demo' ? 'Saved in the demo workspace.' : 'Saved to your account.' });
      if (!saved) navigate(`/what-if/${s.id}`, { replace: true });
    } catch (e) {
      if (e instanceof ApiError && e.code === 'SCENARIO_NAME_TAKEN') setNameError(e.message);
      else setSaveError(errorMessage(e, 'The scenario could not be saved.'));
    } finally {
      setSaving(false);
    }
  };

  const setField = (f: ScenarioField, v: number | undefined) => setValues((cur) => ({ ...cur, [f]: v }));

  return (
    <div className="flex flex-col gap-6">
      <Card>
        <div className="flex flex-col gap-4 border-b border-line p-5 sm:flex-row sm:items-end">
          <Field label="Scenario name" required error={nameError} className="flex-1">
            <Input value={name} onChange={(e) => setName(e.target.value)} placeholder="e.g. Take a weekend job" maxLength={200} />
          </Field>
          <div className="flex flex-wrap gap-2">
            {saved && (
              <IconButton icon={Trash2} label="Delete scenario" variant="danger-ghost" onClick={() => setDeleting(true)} />
            )}
            <Button icon={Save} onClick={save} loading={saving} disabled={!dirty}>
              {saved ? (dirty ? 'Save changes' : 'Saved') : 'Save scenario'}
            </Button>
            <Button variant="primary" icon={Play} onClick={execute} loading={run.status === 'running'}>
              Run comparison
            </Button>
          </div>
        </div>
        {saveError && (
          <div className="px-5 pt-4">
            <FormError message={saveError} />
          </div>
        )}
        <div className="p-5">
          <div className="mb-3 flex items-center justify-between gap-2">
            <Heading level={3}>Hypothetical values</Heading>
            <span className="text-2xs text-ink-3">{changedCount ? `${changedCount} changed from your current plan` : 'Same as your current plan'}</span>
          </div>
          <ul className="grid gap-3">
            {SCENARIO_FIELDS.map((f) => (
              <VariableRow key={f} field={f} baseline={b[f]} value={values[f]} onChange={(v) => setField(f, v)} max={FIELD_META[f].max(b)} inputRef={f === preset ? presetRef : undefined} highlight={f === preset} />
            ))}
          </ul>
        </div>
      </Card>

      <Card>
        <CardHeader
          icon={GitCompareArrows}
          title="Baseline vs. scenario"
          description={run.result ? `Calculated ${run.result.ranAt.toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' })}${ws.mode === 'personal' ? ' by the server' : ' in this browser'}` : 'Run the comparison to see results.'}
          actions={stale && <Badge tone="warning">Inputs changed. Run again.</Badge>}
        />
        <CardBody className="pt-0">
          {run.status === 'running' && !run.result ? (
            <LoadingState label="Calculating" />
          ) : run.status === 'error' ? (
            <ErrorState compact title="The comparison could not be calculated" message={run.error} onRetry={execute} />
          ) : run.result ? (
            <Comparison result={run.result} />
          ) : null}
        </CardBody>
      </Card>

      <ConfirmDialog
        open={deleting}
        onClose={() => setDeleting(false)}
        title={`Delete "${saved?.name}"?`}
        description="Only the scenario is deleted. Your real goals, schedule and budget are not affected."
        confirmLabel="Delete scenario"
        onConfirm={async () => {
          if (!saved) return;
          await ws.deleteScenario(saved.id);
          toast({ tone: 'success', title: 'Scenario deleted', description: saved.name });
          window.location.hash = '/what-if';
        }}
      />
    </div>
  );
}

function VariableRow({
  field,
  label,
  description,
  baseline,
  value,
  onChange,
  max,
  money: isMoney,
  unsaved,
  inputRef,
  highlight,
}: {
  field: ScenarioField | 'SAVINGS';
  label?: string;
  description?: string;
  baseline: number;
  value: number | undefined;
  onChange: (v: number | undefined) => void;
  max: number;
  money?: boolean;
  unsaved?: boolean;
  inputRef?: React.Ref<HTMLInputElement>;
  highlight?: boolean;
}) {
  const meta = field === 'SAVINGS' ? undefined : FIELD_META[field];
  const monetary = isMoney ?? meta?.unit === 'money';
  const step = meta?.step ?? 10;
  const current = value ?? baseline;
  const changed = value !== undefined && Math.abs(value - baseline) > 0.004;
  const fmt = (v: number) => (monetary ? money(v) : hours(v));
  const id = `var-${field}`;
  return (
    <li className={cn('rounded-lg border p-3.5 transition-colors', changed ? 'border-primary/40 bg-primary-soft/40' : 'border-line', highlight && 'ring-2 ring-primary/40')}>
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <label htmlFor={id} className="flex flex-wrap items-center gap-2 text-sm font-medium text-ink">
            {label ?? meta?.label}
            {unsaved && <Badge>Not saved</Badge>}
            {changed && (
              <Badge tone="primary">
                {fmt(baseline)} → {fmt(current)}
              </Badge>
            )}
          </label>
          <p className="mt-0.5 text-xs text-ink-3">{description ?? meta?.description}</p>
        </div>
        <span className="text-2xs whitespace-nowrap text-ink-3">Current plan: <span className="font-medium text-ink-2">{fmt(baseline)}</span></span>
      </div>
      <div className="mt-3 flex items-center gap-3">
        <IconButton icon={Minus} label={`Decrease ${label ?? meta?.label}`} size="sm" variant="secondary" onClick={() => onChange(Math.max(0, round2(current - step)))} />
        <input
          type="range"
          min={0}
          max={Math.max(max, current)}
          step={step}
          value={current}
          onChange={(e) => onChange(Number(e.target.value))}
          aria-label={`${label ?? meta?.label} slider`}
          className="min-w-0 flex-1 cursor-pointer"
        />
        <IconButton icon={Plus} label={`Increase ${label ?? meta?.label}`} size="sm" variant="secondary" onClick={() => onChange(round2(current + step))} />
        <div className="w-32 shrink-0">
          <Input
            id={id}
            ref={inputRef}
            type="number"
            min={0}
            step={step}
            value={Number.isFinite(current) ? round2(current) : ''}
            onChange={(e) => onChange(e.target.value === '' ? undefined : Math.max(0, Number(e.target.value)))}
            prefix={monetary ? currencyPrefix() : undefined}
            suffix={monetary ? '/mo' : 'h/wk'}
          />
        </div>
        <IconButton icon={RotateCcw} label={`Reset ${label ?? meta?.label} to current plan`} size="sm" disabled={!changed} onClick={() => onChange(undefined)} />
      </div>
    </li>
  );
}

function Comparison({ result }: { result: RunResult }) {
  // Every figure below is taken from the evaluation (server in personal mode, demo engine in demo mode).
  // Nothing is recalculated here; the page only formats and orders what it was given.
  const { baseline: base, scenario: scn, deltas } = result.evaluation;
  const rows: { label: string; base: number; scn: number; diff: number; kind: 'hours' | 'money' | 'count'; better: 'up' | 'down' }[] = [
    { label: 'Available weekly hours', base: base.availableWeeklyHours, scn: scn.availableWeeklyHours, diff: deltas.availableWeeklyHours, kind: 'hours', better: 'up' },
    { label: 'Required goal hours', base: base.requiredGoalHours, scn: scn.requiredGoalHours, diff: deltas.requiredGoalHours, kind: 'hours', better: 'down' },
    { label: 'Weekly time balance', base: base.weeklyTimeBalance, scn: scn.weeklyTimeBalance, diff: deltas.weeklyTimeBalance, kind: 'hours', better: 'up' },
    { label: 'Monthly income', base: base.monthlyIncome, scn: scn.monthlyIncome, diff: deltas.monthlyIncome, kind: 'money', better: 'up' },
    { label: 'Monthly expenses', base: base.monthlyExpenses, scn: scn.monthlyExpenses, diff: deltas.monthlyExpenses, kind: 'money', better: 'down' },
    { label: 'Monthly balance', base: base.monthlyBalance, scn: scn.monthlyBalance, diff: deltas.monthlyBalance, kind: 'money', better: 'up' },
    { label: 'Balance vs savings target', base: base.savingsGap, scn: scn.savingsGap, diff: deltas.savingsGap, kind: 'money', better: 'up' },
    { label: 'Active conflicts', base: base.conflictCount, scn: scn.conflictCount, diff: deltas.conflictCount, kind: 'count', better: 'down' },
  ];
  const fmt = (n: number, kind: string, signed = false) => (kind === 'money' ? money(n, { signed }) : kind === 'hours' ? hours(n, { signed }) : `${signed && n > 0 ? '+' : n < 0 ? '−' : ''}${Math.abs(n)}`);

  const resolved = result.evaluation.resolvedConflicts;
  const added = result.evaluation.addedConflicts;
  const resolvedIds = new Set(resolved.map((c) => c.id));
  const remaining = result.evaluation.scenarioConflicts.filter((c) => !added.some((a) => a.id === c.id) && !resolvedIds.has(c.id));
  const issues = result.evaluation.issues;

  const verdict =
    resolved.length && !added.length
      ? { tone: 'success' as const, text: `This scenario resolves ${resolved.length} conflict${resolved.length === 1 ? '' : 's'} and adds none.` }
      : added.length && !resolved.length
        ? { tone: 'danger' as const, text: `This scenario adds ${added.length} conflict${added.length === 1 ? '' : 's'}.` }
        : resolved.length || added.length
          ? { tone: 'warning' as const, text: `Mixed outcome: ${resolved.length} resolved, ${added.length} new.` }
          : { tone: 'neutral' as const, text: scn.conflictCount ? 'Conflicts are unchanged by this scenario.' : 'Neither plan has conflicts.' };
  const verdictText = issues.length ? `${verdict.text} (inputs conflict with your current plan)` : verdict.text;

  return (
    <div className="grid gap-5">
      {issues.length > 0 && <IssueNotice issues={issues} />}
      <Notice tone={verdict.tone} icon={verdict.tone === 'success' ? CircleCheck : verdict.tone === 'neutral' ? FlaskConical : TriangleAlert} title={verdictText} />
      <div className="overflow-x-auto">
        <table className="w-full min-w-[30rem] text-sm">
          <caption className="sr-only">Comparison of current plan and scenario</caption>
          <thead>
            <tr className="border-b border-line text-2xs tracking-wider text-ink-3 uppercase">
              <th scope="col" className="py-2 pr-3 text-left font-semibold">Metric</th>
              <th scope="col" className="px-3 py-2 text-right font-semibold">Current plan</th>
              <th scope="col" className="px-3 py-2 text-right font-semibold">Scenario</th>
              <th scope="col" className="py-2 pl-3 text-right font-semibold">Difference</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-line">
            {rows.map((r) => {
              const diff = r.diff;
              const good = diff === 0 ? null : (diff > 0) === (r.better === 'up');
              return (
                <tr key={r.label}>
                  <th scope="row" className="py-2.5 pr-3 text-left font-normal text-ink-2">{r.label}</th>
                  <td className={cn('px-3 py-2.5 text-right tabular-nums', r.base < 0 ? 'text-danger' : 'text-ink-2')}>{fmt(r.base, r.kind)}</td>
                  <td className={cn('px-3 py-2.5 text-right font-medium tabular-nums', r.scn < 0 ? 'text-danger' : 'text-ink')}>{fmt(r.scn, r.kind)}</td>
                  <td className={cn('py-2.5 pl-3 text-right font-medium tabular-nums', good === null ? 'text-ink-3' : good ? 'text-success' : 'text-danger')}>
                    {diff === 0 ? 'No change' : fmt(diff, r.kind, true)}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      <div className="grid gap-4 md:grid-cols-3">
        <ConflictColumn title="Resolved" tone="success" items={resolved} empty="None" />
        <ConflictColumn title="New in scenario" tone="danger" items={added} empty="None" />
        <ConflictColumn title="Still present" tone="neutral" items={remaining} empty="None" />
      </div>
      <p className="text-2xs text-ink-3">
        Potential consequences come from the same rules as the Conflict Center. Values apply to your current goals and commitments.{' '}
        <a href={hrefFor('/conflicts')} className="inline-flex items-center gap-0.5 font-medium text-primary-ink hover:underline">
          Open Conflict Center <ArrowRight className="size-3" aria-hidden />
        </a>
      </p>
    </div>
  );
}

/** Contradictory inputs: the scenario was still evaluated, but the user should know the inputs cannot all be true. */
function IssueNotice({ issues }: { issues: ScenarioIssue[] }) {
  return (
    <Notice tone="warning" icon={TriangleAlert} title="Some inputs conflict with your current plan">
      <ul className="mt-1 grid gap-1">
        {issues.map((i) => (
          <li key={i.code} className="text-xs text-ink-2">
            {i.message}
          </li>
        ))}
      </ul>
    </Notice>
  );
}

function ConflictColumn({ title, tone, items, empty }: { title: string; tone: 'success' | 'danger' | 'neutral'; items: Conflict[]; empty: string }) {
  return (
    <div className="rounded-lg border border-line p-3">
      <p className={cn('mb-2 flex items-center justify-between text-xs font-semibold', tone === 'success' ? 'text-success' : tone === 'danger' ? 'text-danger' : 'text-ink-2')}>
        {title}
        <span className="tabular-nums">{items.length}</span>
      </p>
      {items.length ? (
        <ul className="grid gap-2">
          {items.map((c) => (
            <li key={c.id} className="text-xs">
              <span className="flex items-center gap-1.5">
                <span className="font-medium text-ink">{c.title}</span>
              </span>
              <span className="mt-0.5 block text-ink-3">{c.explanation}</span>
              <span className="mt-1 block">
                <SeverityBadge severity={c.severity} />
              </span>
            </li>
          ))}
        </ul>
      ) : (
        <p className="text-xs text-ink-3">{empty}</p>
      )}
    </div>
  );
}

