import { useCallback, useEffect, useState } from 'react';
import { Archive, CircleCheck, FlaskConical, Plus, Scale, Trash2 } from 'lucide-react';
import { PersonalOnly } from '@/components/domain/PersonalOnly';
import { Badge, Button, Card, CardBody, CardHeader, PageHeader } from '@/components/ui/core';
import { EmptyState, ErrorState, LoadingState, Notice, useToast } from '@/components/ui/feedback';
import { Field, FormError, Input, Select, Textarea } from '@/components/ui/form';
import { ConfirmDialog, Dialog } from '@/components/ui/overlay';
import { errorMessage } from '@/lib/api';
import { agentApi, capabilityLabel, metricLabel, OUTCOME_METRICS, type Accuracy, type Decision, type DecisionDetail, type PlanEntity } from '@/lib/agent';
import { currencyPrefix, hours, money } from '@/lib/format';
import { hrefFor, useRouter } from '@/router';
import { useWorkspace } from '@/state/workspace';

const STATUS_TONE: Record<string, 'neutral' | 'primary' | 'success' | 'warning'> = { OPEN: 'warning', DECIDED: 'primary', REVIEWED: 'success', ARCHIVED: 'neutral' };
const STATUS_TEXT: Record<string, string> = { OPEN: 'Open', DECIDED: 'Decided', REVIEWED: 'Reviewed', ARCHIVED: 'Archived' };

const unitOf = (metric: string) => OUTCOME_METRICS.find((m) => m.value === metric)?.unit ?? 'count';
const fmtMetric = (metric: string, v: number | null, signed = false) => {
  if (v === null) return '—';
  const u = unitOf(metric);
  return u === 'money' ? money(v, { cents: true, signed }) : u === 'hours' ? hours(v, { signed }) : `${signed && v > 0 ? '+' : ''}${v}`;
};

export function DecisionsPage() {
  const ws = useWorkspace();
  if (ws.mode === 'demo') {
    return <PersonalOnly eyebrow="Decision history" title="Decisions" what="Decisions, their analyses and their real outcomes are stored on the server so you can see how accurate past plans were." />;
  }
  return <DecisionsBody />;
}

function DecisionsBody() {
  const toast = useToast();
  const { segments, navigate } = useRouter();
  const selectedId = segments[1] ?? '';
  const [state, setState] = useState<{ status: 'loading' | 'ready' | 'error'; error?: string; decisions: Decision[]; accuracy: Accuracy | null; entities: PlanEntity[] }>({ status: 'loading', decisions: [], accuracy: null, entities: [] });
  const [creating, setCreating] = useState(false);

  const load = useCallback(async () => {
    try {
      const [decisions, accuracy, entities] = await Promise.all([agentApi.decisions(), agentApi.accuracy().catch(() => null), agentApi.entities()]);
      setState({ status: 'ready', decisions, accuracy, entities });
    } catch (e) {
      setState((s) => ({ ...s, status: 'error', error: errorMessage(e) }));
    }
  }, []);
  useEffect(() => {
    void load();
  }, [load]);

  return (
    <div className="flex flex-col gap-6">
      <PageHeader
        eyebrow="Decision history"
        title="Decisions"
        description="Keep the questions you analysed, what you chose, and what really happened. Comparing the two shows how far your plans were off, in the same units as the plan."
        actions={
          <Button variant="primary" icon={Plus} onClick={() => setCreating(true)}>
            New decision
          </Button>
        }
      />
      {state.status === 'loading' ? (
        <LoadingState label="Loading" />
      ) : state.status === 'error' ? (
        <Card>
          <ErrorState message={state.error} onRetry={() => void load()} />
        </Card>
      ) : (
        <div className="grid gap-6 lg:grid-cols-[20rem_minmax(0,1fr)]">
          <div className="grid content-start gap-6">
            <Card as="nav" aria-label="Decisions">
              {state.decisions.length === 0 ? (
                <EmptyState compact icon={Scale} title="No decisions yet" description="Create one here, or attach an analysis to a new decision in the Decision Lab." />
              ) : (
                <ul className="divide-y divide-line">
                  {state.decisions.map((d) => (
                    <li key={d.id}>
                      <a href={hrefFor(`/decisions/${d.id}`)} aria-current={d.id === selectedId ? 'page' : undefined} className={`block px-4 py-3 hover:bg-hover ${d.id === selectedId ? 'bg-primary-soft' : ''}`}>
                        <span className="flex items-center justify-between gap-2">
                          <span className="truncate text-sm font-medium text-ink">{d.title}</span>
                          <Badge tone={STATUS_TONE[d.status] ?? 'neutral'}>{STATUS_TEXT[d.status] ?? d.status}</Badge>
                        </span>
                        <span className="block text-2xs text-ink-3">
                          {d.analysisCount} analys{d.analysisCount === 1 ? 'is' : 'es'} · {d.outcomeCount} outcome{d.outcomeCount === 1 ? '' : 's'}
                        </span>
                      </a>
                    </li>
                  ))}
                </ul>
              )}
            </Card>
            {state.accuracy && <AccuracyCard accuracy={state.accuracy} />}
          </div>
          {selectedId ? (
            <DecisionDetailView
              key={selectedId}
              id={selectedId}
              onChanged={() => void load()}
              onDeleted={() => {
                navigate('/decisions', { replace: true });
                void load();
              }}
            />
          ) : (
            <Card>
              <EmptyState icon={Scale} title="Choose a decision" description="Its analyses, what you chose and the outcomes you recorded appear here." />
            </Card>
          )}
        </div>
      )}
      <NewDecisionDialog
        open={creating}
        entities={state.entities}
        onClose={() => setCreating(false)}
        onCreated={async (d) => {
          await load();
          toast({ tone: 'success', title: 'Decision created', description: d.title });
          navigate(`/decisions/${d.id}`);
        }}
      />
    </div>
  );
}

function AccuracyCard({ accuracy }: { accuracy: Accuracy }) {
  return (
    <Card>
      <CardHeader title="How accurate were past plans?" description="Planned against what actually happened, over every decision with outcomes." />
      <CardBody className="grid gap-3 pt-0 text-xs text-ink-2">
        {accuracy.rows.length === 0 ? (
          <p>Nothing to compare yet. Record what actually happened on a decision to see this.</p>
        ) : (
          <table className="w-full text-left">
            <caption className="sr-only">Accuracy by metric</caption>
            <thead className="text-ink-3">
              <tr>
                <th className="py-1 pr-2 font-medium">Metric</th>
                <th className="py-1 pr-2 text-right font-medium">Samples</th>
                <th className="py-1 pr-2 text-right font-medium">Mean error</th>
                <th className="py-1 text-right font-medium">Bias</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-line">
              {accuracy.rows.map((r) => (
                <tr key={r.metric}>
                  <td className="py-1 pr-2">{metricLabel(r.metric)}</td>
                  <td className="py-1 pr-2 text-right tabular-nums">{r.samples}</td>
                  <td className="py-1 pr-2 text-right tabular-nums">{fmtMetric(r.metric, r.meanAbsoluteError)}</td>
                  <td className="py-1 text-right tabular-nums">{fmtMetric(r.metric, r.bias, true)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        {accuracy.notes.map((n) => (
          <p key={n} className="text-ink-3">
            {n}
          </p>
        ))}
      </CardBody>
    </Card>
  );
}

function NewDecisionDialog({ open, entities, onClose, onCreated }: { open: boolean; entities: PlanEntity[]; onClose: () => void; onCreated: (d: Decision) => Promise<void> }) {
  const [title, setTitle] = useState('');
  const [question, setQuestion] = useState('');
  const [entityId, setEntityId] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  useEffect(() => {
    if (!open) return;
    setTitle('');
    setQuestion('');
    setEntityId('');
    setError(undefined);
  }, [open]);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!title.trim()) {
      setError('Give the decision a title.');
      return;
    }
    setBusy(true);
    setError(undefined);
    try {
      const d = await agentApi.createDecision({ title, question, entityId: entityId || null });
      onClose();
      await onCreated(d);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog
      open={open}
      onClose={busy ? () => undefined : onClose}
      title="New decision"
      icon={Scale}
      footer={
        <>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button variant="primary" type="submit" form="decision-form" loading={busy}>
            Create
          </Button>
        </>
      }
    >
      <form id="decision-form" onSubmit={submit} noValidate className="grid gap-4">
        <FormError message={error} />
        <Field label="Title" required>
          <Input value={title} onChange={(e) => setTitle(e.target.value)} maxLength={200} autoFocus placeholder="e.g. Take the weekend job?" />
        </Field>
        <Field label="The question" optional>
          <Textarea value={question} onChange={(e) => setQuestion(e.target.value)} rows={3} maxLength={4000} />
        </Field>
        <Field label="About" optional>
          <Select value={entityId} onChange={(e) => setEntityId(e.target.value)} options={[{ value: '', label: 'My own plan' }, ...entities.map((en) => ({ value: en.id, label: en.name }))]} />
        </Field>
      </form>
    </Dialog>
  );
}

/* ---------------- one decision ---------------- */

function DecisionDetailView({ id, onChanged, onDeleted }: { id: string; onChanged: () => void; onDeleted: () => void }) {
  const toast = useToast();
  const { navigate } = useRouter();
  const [state, setState] = useState<{ status: 'loading' | 'ready' | 'error'; error?: string; detail?: DecisionDetail }>({ status: 'loading' });
  const [deleting, setDeleting] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();

  const load = useCallback(async () => {
    try {
      setState({ status: 'ready', detail: await agentApi.decision(id) });
    } catch (e) {
      setState({ status: 'error', error: errorMessage(e) });
    }
  }, [id]);
  useEffect(() => {
    void load();
  }, [load]);

  if (state.status === 'loading') return <LoadingState label="Loading the decision" />;
  if (state.status === 'error' || !state.detail)
    return (
      <Card>
        <ErrorState message={state.error} onRetry={() => void load()} />
      </Card>
    );

  const { decision: d, analyses, outcomes, accuracy } = state.detail;
  const act = async (fn: () => Promise<unknown>, done: string) => {
    setBusy(true);
    setError(undefined);
    try {
      await fn();
      await load();
      onChanged();
      toast({ tone: 'success', title: done });
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="grid min-w-0 gap-6">
      <Card>
        <CardHeader
          icon={Scale}
          title={d.title}
          description={d.question || undefined}
          actions={
            <>
              <Badge tone={STATUS_TONE[d.status] ?? 'neutral'}>{STATUS_TEXT[d.status] ?? d.status}</Badge>
              <Button size="sm" variant="danger-ghost" icon={Trash2} onClick={() => setDeleting(true)}>
                Delete
              </Button>
            </>
          }
        />
        <CardBody className="grid gap-4">
          <FormError message={error} />
          {d.chosenAlternative ? (
            <div className="rounded-lg border border-line bg-sunken/40 px-3.5 py-3 text-sm">
              <p className="text-2xs text-ink-3">What you chose{d.decidedAt ? ` on ${new Date(d.decidedAt).toLocaleDateString()}` : ''}</p>
              <p className="font-medium text-ink">{d.chosenAlternative}</p>
              {d.rationale && <p className="mt-1 text-xs text-ink-2">{d.rationale}</p>}
            </div>
          ) : (
            d.status === 'OPEN' && <DecideForm busy={busy} onDecide={(b) => act(() => agentApi.decide(d.id, b), 'Decision recorded')} />
          )}
          <div className="flex flex-wrap gap-2">
            <Button size="sm" icon={FlaskConical} onClick={() => navigate(`/analysis?decision=${d.id}${d.entityId ? `&entity=${d.entityId}` : ''}`)}>
              Analyse this decision
            </Button>
            {d.status === 'DECIDED' && (
              <Button
                size="sm"
                icon={CircleCheck}
                disabled={busy || outcomes.length === 0}
                title={outcomes.length === 0 ? 'Record at least one outcome first' : undefined}
                onClick={() => void act(() => agentApi.reviewDecision(d.id), 'Marked as reviewed')}
              >
                Mark as reviewed
              </Button>
            )}
            {d.status !== 'ARCHIVED' && (
              <Button size="sm" icon={Archive} disabled={busy} onClick={() => void act(() => agentApi.archiveDecision(d.id), 'Archived')}>
                Archive
              </Button>
            )}
          </div>
        </CardBody>
      </Card>

      <Card>
        <CardHeader title="Analyses" description="Each run is stored exactly as it was produced, in numbered versions." />
        <CardBody className="pt-0">
          {analyses.length === 0 ? (
            <p className="text-xs text-ink-3">None yet.</p>
          ) : (
            <ul className="divide-y divide-line">
              {analyses.map((a) => (
                <li key={a.id} className="py-2">
                  <a href={hrefFor(`/analysis/${a.id}`)} className="text-sm font-medium text-ink hover:text-primary-ink">
                    Version {a.version ?? '—'}: {a.objective}
                  </a>
                  <p className="text-2xs text-ink-3">
                    {capabilityLabel(a.capability)} · {a.createdAt ? new Date(a.createdAt).toLocaleString() : ''} · engine {a.engineVersion}
                  </p>
                </li>
              ))}
            </ul>
          )}
        </CardBody>
      </Card>

      <Card>
        <CardHeader title="What actually happened" description="Record a real figure. If the analysis of your chosen option had one, it is compared automatically." />
        <CardBody className="grid gap-4">
          {outcomes.length > 0 && (
            <div className="overflow-x-auto">
              <table className="w-full min-w-[30rem] text-left text-xs">
                <caption className="sr-only">Recorded outcomes</caption>
                <thead className="text-ink-3">
                  <tr>
                    <th className="py-1 pr-3 font-medium">Metric</th>
                    <th className="py-1 pr-3 text-right font-medium">Planned</th>
                    <th className="py-1 pr-3 text-right font-medium">Actual</th>
                    <th className="py-1 pr-3 text-right font-medium">Difference</th>
                    <th className="py-1 font-medium">Note</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-line text-ink-2">
                  {outcomes.map((o) => (
                    <tr key={o.id}>
                      <td className="py-1.5 pr-3">{metricLabel(o.metric)}</td>
                      <td className="py-1.5 pr-3 text-right tabular-nums">{fmtMetric(o.metric, o.planned)}</td>
                      <td className="py-1.5 pr-3 text-right tabular-nums">{fmtMetric(o.metric, o.actual)}</td>
                      <td className="py-1.5 pr-3 text-right tabular-nums">{o.error === null ? 'no plan to compare' : fmtMetric(o.metric, o.error, true)}</td>
                      <td className="py-1.5">{o.note}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {accuracy.notes.map((n) => (
            <p key={n} className="text-xs text-ink-3">
              {n}
            </p>
          ))}
          {d.status === 'ARCHIVED' ? (
            <Notice tone="neutral">This decision is archived. Outcomes can no longer be added.</Notice>
          ) : d.status === 'OPEN' ? (
            <Notice tone="neutral">Outcomes can be recorded once you have recorded what you chose.</Notice>
          ) : (
            <OutcomeForm busy={busy} onRecord={(b) => act(() => agentApi.recordOutcome(d.id, b), 'Outcome recorded')} />
          )}
        </CardBody>
      </Card>

      <ConfirmDialog
        open={deleting}
        onClose={() => setDeleting(false)}
        title="Delete this decision?"
        description="Its analyses and outcomes are deleted with it. This cannot be undone."
        confirmLabel="Delete"
        onConfirm={async () => {
          await agentApi.deleteDecision(d.id);
          toast({ tone: 'success', title: 'Decision deleted' });
          onDeleted();
        }}
      />
    </div>
  );
}

function DecideForm({ busy, onDecide }: { busy: boolean; onDecide: (b: { chosenAlternative: string; rationale: string }) => Promise<void> }) {
  const [chosen, setChosen] = useState('');
  const [why, setWhy] = useState('');
  return (
    <form
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        if (chosen.trim()) void onDecide({ chosenAlternative: chosen, rationale: why });
      }}
      className="grid gap-3 rounded-lg border border-line p-3.5"
    >
      <p className="text-xs font-medium text-ink-2">Have you decided? Record what you chose.</p>
      <Field label="What did you choose?" required>
        <Input value={chosen} onChange={(e) => setChosen(e.target.value)} maxLength={200} />
      </Field>
      <Field label="Why?" optional>
        <Textarea value={why} onChange={(e) => setWhy(e.target.value)} rows={2} maxLength={4000} />
      </Field>
      <div className="flex justify-end">
        <Button type="submit" variant="primary" loading={busy} disabled={!chosen.trim()}>
          Record my decision
        </Button>
      </div>
    </form>
  );
}

function OutcomeForm({ busy, onRecord }: { busy: boolean; onRecord: (b: { metric: string; planned: number | null; actual: number; note: string }) => Promise<void> }) {
  const [metric, setMetric] = useState(OUTCOME_METRICS[0].value);
  const [planned, setPlanned] = useState('');
  const [actual, setActual] = useState('');
  const [note, setNote] = useState('');
  const [errors, setErrors] = useState<Record<string, string>>({});
  const unit = unitOf(metric);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const errs: Record<string, string> = {};
    const actualNumber = Number(actual);
    if (actual.trim() === '' || !Number.isFinite(actualNumber)) errs.actual = 'Enter the real figure as a number.';
    const plannedNumber = planned.trim() === '' ? null : Number(planned);
    if (plannedNumber !== null && !Number.isFinite(plannedNumber)) errs.planned = 'Enter a number, or leave it blank.';
    setErrors(errs);
    if (Object.keys(errs).length) return;
    await onRecord({ metric, planned: plannedNumber, actual: actualNumber, note });
    setActual('');
    setPlanned('');
    setNote('');
  };

  return (
    <form onSubmit={submit} noValidate className="grid gap-3 rounded-lg border border-line p-3.5 sm:grid-cols-2">
      <p className="text-xs font-medium text-ink-2 sm:col-span-2">Record an outcome</p>
      <Field label="Metric" className="sm:col-span-2">
        <Select value={metric} onChange={(e) => setMetric(e.target.value)} options={OUTCOME_METRICS.map((m) => ({ value: m.value, label: m.label }))} />
      </Field>
      <Field label="What was planned" optional error={errors.planned} hint="Leave blank to use the figure from the analysis of the option you chose.">
        <Input type="number" step="0.01" value={planned} onChange={(e) => setPlanned(e.target.value)} prefix={unit === 'money' ? currencyPrefix() : undefined} suffix={unit === 'hours' ? 'h/wk' : undefined} />
      </Field>
      <Field label="What actually happened" required error={errors.actual}>
        <Input type="number" step="0.01" value={actual} onChange={(e) => setActual(e.target.value)} prefix={unit === 'money' ? currencyPrefix() : undefined} suffix={unit === 'hours' ? 'h/wk' : undefined} />
      </Field>
      <Field label="Note" optional className="sm:col-span-2">
        <Input value={note} onChange={(e) => setNote(e.target.value)} maxLength={2000} />
      </Field>
      <div className="flex justify-end sm:col-span-2">
        <Button type="submit" variant="primary" loading={busy}>
          Record outcome
        </Button>
      </div>
    </form>
  );
}
