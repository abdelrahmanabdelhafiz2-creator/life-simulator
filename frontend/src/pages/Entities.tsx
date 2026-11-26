import { useCallback, useEffect, useMemo, useState } from 'react';
import { Building2, FlaskConical, Layers, Pencil, Plus, Trash2 } from 'lucide-react';
import { PersonalOnly } from '@/components/domain/PersonalOnly';
import { Badge, Button, Card, CardBody, CardHeader, IconButton, PageHeader } from '@/components/ui/core';
import { EmptyState, ErrorState, LoadingState, Notice, useToast } from '@/components/ui/feedback';
import { Field, FormError, Input, Select, Textarea } from '@/components/ui/form';
import { ConfirmDialog, Dialog } from '@/components/ui/overlay';
import { errorMessage } from '@/lib/api';
import { agentApi, ENTITY_TYPES, ITEM_CERTAINTIES, ITEM_KINDS, type EntityItem, type EntityItemInput, type PlanEntity } from '@/lib/agent';
import { currencyPrefix, dateLabel, hours, LABELS, money } from '@/lib/format';
import { hrefFor, useRouter } from '@/router';
import { useWorkspace } from '@/state/workspace';

export function EntitiesPage() {
  const ws = useWorkspace();
  if (ws.mode === 'demo') {
    return <PersonalOnly eyebrow="Beyond your own plan" title="Companies & platforms" what="Companies and digital platforms are stored on the server and analysed by the same engine as your own plan." />;
  }
  return <EntitiesBody />;
}

function EntitiesBody() {
  const toast = useToast();
  const { segments, navigate } = useRouter();
  const selectedId = segments[1] ?? '';
  const [state, setState] = useState<{ status: 'loading' | 'ready' | 'error'; error?: string; entities: PlanEntity[] }>({ status: 'loading', entities: [] });
  const [editing, setEditing] = useState<PlanEntity | 'new' | null>(null);
  const [deleting, setDeleting] = useState<PlanEntity | null>(null);

  const load = useCallback(async () => {
    try {
      setState({ status: 'ready', entities: await agentApi.entities() });
    } catch (e) {
      setState({ status: 'error', error: errorMessage(e), entities: [] });
    }
  }, []);
  useEffect(() => {
    void load();
  }, [load]);

  const selected = state.entities.find((e) => e.id === selectedId) ?? null;

  return (
    <div className="flex flex-col gap-6">
      <PageHeader
        eyebrow="Beyond your own plan"
        title="Companies & platforms"
        description="Describe a company or a digital platform with the same building blocks as your own plan: effort, money in and out, objectives and risks. The same engine analyses them."
        actions={
          <Button variant="primary" icon={Plus} onClick={() => setEditing('new')}>
            New company or platform
          </Button>
        }
      />
      <Notice tone="info" title="Your own plan needs no entry here">
        Your goals, commitments and budget are already your plan. Add a company or platform only when you want to analyse something else.
      </Notice>

      {state.status === 'loading' ? (
        <LoadingState label="Loading" />
      ) : state.status === 'error' ? (
        <Card>
          <ErrorState message={state.error} onRetry={() => void load()} />
        </Card>
      ) : state.entities.length === 0 ? (
        <Card>
          <EmptyState icon={Building2} title="Nothing here yet" description="Create a company or platform, then add its hours, revenue, costs, objectives and risks." action={<Button variant="primary" icon={Plus} onClick={() => setEditing('new')}>New company or platform</Button>} />
        </Card>
      ) : (
        <div className="grid gap-6 lg:grid-cols-[18rem_minmax(0,1fr)]">
          <Card as="nav" aria-label="Companies and platforms">
            <ul className="divide-y divide-line">
              {state.entities.map((e) => (
                <li key={e.id}>
                  <a
                    href={hrefFor(`/entities/${e.id}`)}
                    aria-current={e.id === selectedId ? 'page' : undefined}
                    className={`flex items-center justify-between gap-2 px-4 py-3 text-sm hover:bg-hover ${e.id === selectedId ? 'bg-primary-soft text-primary-ink' : 'text-ink'}`}
                  >
                    <span className="min-w-0">
                      <span className="block truncate font-medium">{e.name}</span>
                      <span className="block text-2xs text-ink-3">
                        {e.entityType === 'COMPANY' ? 'Company' : 'Platform'} · {e.itemCount} item{e.itemCount === 1 ? '' : 's'}
                      </span>
                    </span>
                  </a>
                </li>
              ))}
            </ul>
          </Card>
          {selected ? (
            <EntityDetail
              key={selected.id}
              entity={selected}
              onEdit={() => setEditing(selected)}
              onDelete={() => setDeleting(selected)}
              onItemsChanged={() => void load()}
              onAnalyze={() => navigate(`/analysis?entity=${selected.id}`)}
            />
          ) : (
            <Card>
              <EmptyState icon={Layers} title="Choose one on the left" description="Its data points and a shortcut to analyse it appear here." />
            </Card>
          )}
        </div>
      )}

      <EntityDialog
        target={editing}
        onClose={() => setEditing(null)}
        onSaved={async (saved, created) => {
          await load();
          toast({ tone: 'success', title: created ? 'Created' : 'Saved', description: saved.name });
          if (created) navigate(`/entities/${saved.id}`);
        }}
      />
      <ConfirmDialog
        open={Boolean(deleting)}
        onClose={() => setDeleting(null)}
        title={`Delete ${deleting?.name ?? ''}?`}
        description="Its data points, conversations and decisions about it are deleted too. This cannot be undone."
        confirmLabel="Delete"
        onConfirm={async () => {
          if (!deleting) return;
          await agentApi.deleteEntity(deleting.id);
          toast({ tone: 'success', title: 'Deleted', description: deleting.name });
          if (selectedId === deleting.id) navigate('/entities', { replace: true });
          await load();
        }}
      />
    </div>
  );
}

/* ---------------- entity dialog ---------------- */

function EntityDialog({ target, onClose, onSaved }: { target: PlanEntity | 'new' | null; onClose: () => void; onSaved: (e: PlanEntity, created: boolean) => Promise<void> }) {
  const [name, setName] = useState('');
  const [type, setType] = useState('COMPANY');
  const [description, setDescription] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const [nameError, setNameError] = useState<string>();

  useEffect(() => {
    if (!target) return;
    setName(target === 'new' ? '' : target.name);
    setType(target === 'new' ? 'COMPANY' : target.entityType);
    setDescription(target === 'new' ? '' : target.description);
    setError(undefined);
    setNameError(undefined);
  }, [target]);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!name.trim()) {
      setNameError('Give it a name.');
      return;
    }
    setBusy(true);
    setError(undefined);
    try {
      const body = { name, entityType: type, description: description.trim() };
      const saved = target === 'new' || !target ? await agentApi.createEntity(body) : await agentApi.updateEntity(target.id, body);
      onClose();
      await onSaved(saved, target === 'new');
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog
      open={Boolean(target)}
      onClose={busy ? () => undefined : onClose}
      title={target === 'new' ? 'New company or platform' : 'Edit'}
      icon={Building2}
      footer={
        <>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button variant="primary" type="submit" form="entity-form" loading={busy}>
            Save
          </Button>
        </>
      }
    >
      <form id="entity-form" onSubmit={submit} noValidate className="grid gap-4">
        <FormError message={error} />
        <Field label="Name" required error={nameError}>
          <Input value={name} onChange={(e) => setName(e.target.value)} maxLength={200} autoFocus />
        </Field>
        <Field label="Type" hint={ENTITY_TYPES.find((t) => t.value === type)?.hint}>
          <Select value={type} onChange={(e) => setType(e.target.value)} disabled={target !== 'new'} options={ENTITY_TYPES.map((t) => ({ value: t.value, label: t.label }))} />
        </Field>
        <Field label="Description" optional>
          <Textarea value={description} onChange={(e) => setDescription(e.target.value)} maxLength={2000} rows={3} />
        </Field>
      </form>
    </Dialog>
  );
}

/* ---------------- detail ---------------- */

function itemValueText(i: EntityItem): string {
  const parts: string[] = [];
  if (i.hours !== null) parts.push(`${hours(i.hours)}/wk`);
  if (i.amount !== null) parts.push(i.kind === 'OBJECTIVE' ? `${money(i.amount, { cents: true })} one-time` : `${money(i.amount, { cents: true })}/mo`);
  if (i.probability !== null) parts.push(`${Math.round(i.probability * 100)}% likely`);
  if (i.kind === 'OBJECTIVE') {
    if (i.priority) parts.push(`${LABELS.priority[i.priority] ?? i.priority} priority`);
    if (i.status) parts.push(LABELS.status[i.status] ?? i.status);
    if (i.progressPercent !== null) parts.push(`${Math.round(i.progressPercent)}% done`);
    if (i.targetDate) parts.push(`due ${dateLabel(i.targetDate)}`);
  }
  return parts.join(' · ') || 'No figures';
}

function EntityDetail({ entity, onEdit, onDelete, onItemsChanged, onAnalyze }: { entity: PlanEntity; onEdit: () => void; onDelete: () => void; onItemsChanged: () => void; onAnalyze: () => void }) {
  const toast = useToast();
  const [state, setState] = useState<{ status: 'loading' | 'ready' | 'error'; error?: string; items: EntityItem[] }>({ status: 'loading', items: [] });
  const [editing, setEditing] = useState<EntityItem | 'new' | null>(null);
  const [removing, setRemoving] = useState<EntityItem | null>(null);

  const load = useCallback(async () => {
    try {
      setState({ status: 'ready', items: await agentApi.items(entity.id) });
    } catch (e) {
      setState({ status: 'error', error: errorMessage(e), items: [] });
    }
  }, [entity.id]);
  useEffect(() => {
    void load();
  }, [load]);

  const grouped = useMemo(() => ITEM_KINDS.map((k) => ({ kind: k, items: state.items.filter((i) => i.kind === k.value) })).filter((g) => g.items.length > 0), [state.items]);

  return (
    <Card>
      <CardHeader
        icon={Building2}
        title={entity.name}
        description={entity.description || (entity.entityType === 'COMPANY' ? 'Company' : 'Digital platform')}
        actions={
          <>
            <Button size="sm" variant="primary" icon={FlaskConical} onClick={onAnalyze}>
              Analyze
            </Button>
            <IconButton icon={Pencil} label="Edit name and description" onClick={onEdit} />
            <IconButton icon={Trash2} label="Delete" onClick={onDelete} />
          </>
        }
      />
      <CardBody className="grid gap-5">
        <div className="flex items-center justify-between gap-2">
          <p className="text-xs text-ink-3">Hours are per week and money is per month, except an objective's cost, which is one-time.</p>
          <Button size="sm" icon={Plus} onClick={() => setEditing('new')}>
            Add data point
          </Button>
        </div>
        {state.status === 'loading' ? (
          <LoadingState label="Loading data points" />
        ) : state.status === 'error' ? (
          <ErrorState compact message={state.error} onRetry={() => void load()} />
        ) : grouped.length === 0 ? (
          <EmptyState compact icon={Layers} title="No data points yet" description="Add hours, revenue, costs, objectives or risks. You can also tell the Agent about them in the AI Assistant." />
        ) : (
          grouped.map(({ kind, items }) => (
            <section key={kind.value} aria-label={kind.label}>
              <h3 className="mb-1.5 text-xs font-semibold text-ink-2">{kind.label}</h3>
              <ul className="divide-y divide-line rounded-lg border border-line">
                {items.map((i) => (
                  <li key={i.id} className="flex items-center justify-between gap-3 px-3.5 py-2.5">
                    <div className="min-w-0">
                      <p className="truncate text-sm font-medium text-ink">
                        {i.name}{' '}
                        {i.certainty && i.certainty !== 'CONFIRMED' && <Badge tone={i.certainty === 'ASSUMPTION' ? 'warning' : 'neutral'}>{i.certainty.toLowerCase()}</Badge>}
                      </p>
                      <p className="text-xs text-ink-3">{itemValueText(i)}</p>
                    </div>
                    <div className="flex shrink-0 gap-1">
                      <IconButton icon={Pencil} label={`Edit ${i.name}`} size="sm" onClick={() => setEditing(i)} />
                      <IconButton icon={Trash2} label={`Delete ${i.name}`} size="sm" onClick={() => setRemoving(i)} />
                    </div>
                  </li>
                ))}
              </ul>
            </section>
          ))
        )}
      </CardBody>

      <ItemDialog
        entityId={entity.id}
        target={editing}
        siblings={state.items}
        onClose={() => setEditing(null)}
        onSaved={async () => {
          await load();
          onItemsChanged();
          toast({ tone: 'success', title: 'Saved' });
        }}
      />
      <ConfirmDialog
        open={Boolean(removing)}
        onClose={() => setRemoving(null)}
        title={`Delete ${removing?.name ?? ''}?`}
        confirmLabel="Delete"
        onConfirm={async () => {
          if (!removing) return;
          await agentApi.deleteItem(entity.id, removing.id);
          await load();
          onItemsChanged();
        }}
      />
    </Card>
  );
}

/* ---------------- item dialog ---------------- */

interface ItemDraft {
  kind: string;
  name: string;
  amount: string;
  hours: string;
  priority: string;
  status: string;
  targetDate: string;
  progressPercent: string;
  probability: string;
  dependsOnItemId: string;
  certainty: string;
  notes: string;
}

const emptyDraft = (kind = 'OBJECTIVE'): ItemDraft => ({
  kind,
  name: '',
  amount: '',
  hours: '',
  priority: 'MEDIUM',
  status: 'PLANNING',
  targetDate: '',
  progressPercent: '0',
  probability: '',
  dependsOnItemId: '',
  certainty: 'CONFIRMED',
  notes: '',
});

const draftOf = (i: EntityItem): ItemDraft => ({
  kind: i.kind,
  name: i.name,
  amount: i.amount === null ? '' : String(i.amount),
  hours: i.hours === null ? '' : String(i.hours),
  priority: i.priority ?? 'MEDIUM',
  status: i.status ?? 'PLANNING',
  targetDate: i.targetDate ?? '',
  progressPercent: i.progressPercent === null ? '0' : String(i.progressPercent),
  probability: i.probability === null ? '' : String(i.probability),
  dependsOnItemId: i.dependsOnItemId ?? '',
  certainty: i.certainty ?? 'CONFIRMED',
  notes: i.notes ?? '',
});

/** Blank stays blank (null). A value must be a finite number inside the range, or the field is reported. */
function numberField(raw: string, label: string, min: number, max: number, errors: Record<string, string>, key: string): number | null {
  if (raw.trim() === '') return null;
  const n = Number(raw);
  if (!Number.isFinite(n) || n < min || n > max) {
    errors[key] = `${label} must be a number from ${min} to ${max}.`;
    return null;
  }
  return n;
}

function ItemDialog({ entityId, target, siblings, onClose, onSaved }: { entityId: string; target: EntityItem | 'new' | null; siblings: EntityItem[]; onClose: () => void; onSaved: () => Promise<void> }) {
  const [d, setD] = useState<ItemDraft>(emptyDraft());
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!target) return;
    setD(target === 'new' ? emptyDraft() : draftOf(target));
    setErrors({});
    setError(undefined);
  }, [target]);

  const spec = ITEM_KINDS.find((k) => k.value === d.kind)!;
  const has = (f: (typeof spec.fields)[number]) => spec.fields.includes(f);
  const set = <K extends keyof ItemDraft>(k: K, v: ItemDraft[K]) => setD((cur) => ({ ...cur, [k]: v }));
  const dependencyChoices = siblings.filter((s) => s.kind === 'OBJECTIVE' && (target === 'new' || !target || s.id !== target.id));

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const errs: Record<string, string> = {};
    if (!d.name.trim()) errs.name = 'Give it a name.';
    const input: EntityItemInput = {
      kind: d.kind,
      name: d.name,
      amount: has('amount') ? numberField(d.amount, 'Amount', 0, 999_999_999_999.99, errs, 'amount') : null,
      hours: has('hours') ? numberField(d.hours, 'Hours', 0, 10_000_000, errs, 'hours') : null,
      priority: has('priority') ? d.priority : null,
      status: has('status') ? d.status : null,
      targetDate: has('targetDate') && d.targetDate ? d.targetDate : null,
      progressPercent: has('progressPercent') ? numberField(d.progressPercent, 'Progress', 0, 100, errs, 'progressPercent') : null,
      probability: has('probability') ? numberField(d.probability, 'Probability', 0, 1, errs, 'probability') : null,
      dependsOnItemId: d.dependsOnItemId || null,
      certainty: d.certainty,
      notes: d.notes,
    };
    setErrors(errs);
    if (Object.keys(errs).length) return;
    setBusy(true);
    setError(undefined);
    try {
      if (target === 'new' || !target) await agentApi.createItem(entityId, input);
      else await agentApi.updateItem(entityId, target.id, input);
      onClose();
      await onSaved();
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog
      open={Boolean(target)}
      onClose={busy ? () => undefined : onClose}
      title={target === 'new' ? 'Add a data point' : 'Edit data point'}
      description={spec.hint}
      footer={
        <>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button variant="primary" type="submit" form="item-form" loading={busy}>
            Save
          </Button>
        </>
      }
    >
      <form id="item-form" onSubmit={submit} noValidate className="grid gap-4 sm:grid-cols-2">
        <div className="sm:col-span-2">
          <FormError message={error} />
        </div>
        <Field label="Kind">
          <Select value={d.kind} onChange={(e) => set('kind', e.target.value)} disabled={target !== 'new'} options={ITEM_KINDS.map((k) => ({ value: k.value, label: k.label }))} />
        </Field>
        <Field label="Name" required error={errors.name}>
          <Input value={d.name} onChange={(e) => set('name', e.target.value)} maxLength={200} />
        </Field>
        {has('hours') && (
          <Field label="Hours per week" optional error={errors.hours}>
            <Input type="number" min={0} step="0.5" value={d.hours} onChange={(e) => set('hours', e.target.value)} suffix="h/wk" />
          </Field>
        )}
        {has('amount') && (
          <Field label={d.kind === 'OBJECTIVE' ? 'One-time cost' : d.kind === 'RISK' ? 'Cost per month if it happens' : d.kind === 'RESERVE' ? 'Reserve to hold' : 'Amount per month'} optional={d.kind === 'OBJECTIVE' || d.kind === 'RISK'} error={errors.amount}>
            <Input type="number" min={0} step="0.01" value={d.amount} onChange={(e) => set('amount', e.target.value)} prefix={currencyPrefix()} suffix={d.kind === 'OBJECTIVE' || d.kind === 'RESERVE' ? undefined : '/mo'} />
          </Field>
        )}
        {has('probability') && (
          <Field label="Probability" optional error={errors.probability} hint="From 0 to 1, for example 0.2 for one in five. Leave blank if you do not know: it is then listed but never guessed.">
            <Input type="number" min={0} max={1} step="0.01" value={d.probability} onChange={(e) => set('probability', e.target.value)} />
          </Field>
        )}
        {has('priority') && (
          <Field label="Priority">
            <Select value={d.priority} onChange={(e) => set('priority', e.target.value)} options={Object.entries(LABELS.priority).map(([value, label]) => ({ value, label }))} />
          </Field>
        )}
        {has('status') && (
          <Field label="Status">
            <Select value={d.status} onChange={(e) => set('status', e.target.value)} options={Object.entries(LABELS.status).map(([value, label]) => ({ value, label }))} />
          </Field>
        )}
        {has('targetDate') && (
          <Field label="Target date" optional>
            <Input type="date" value={d.targetDate} onChange={(e) => set('targetDate', e.target.value)} />
          </Field>
        )}
        {has('progressPercent') && (
          <Field label="Progress" error={errors.progressPercent}>
            <Input type="number" min={0} max={100} step="1" value={d.progressPercent} onChange={(e) => set('progressPercent', e.target.value)} suffix="%" />
          </Field>
        )}
        {d.kind === 'OBJECTIVE' && dependencyChoices.length > 0 && (
          <Field label="Depends on" optional className="sm:col-span-2" hint="This objective is blocked until the other one is completed.">
            <Select value={d.dependsOnItemId} onChange={(e) => set('dependsOnItemId', e.target.value)} placeholder="Nothing" options={dependencyChoices.map((s) => ({ value: s.id, label: s.name }))} />
          </Field>
        )}
        <Field label="How sure are you?" hint="Assumptions are labelled as such in every analysis.">
          <Select value={d.certainty} onChange={(e) => set('certainty', e.target.value)} options={ITEM_CERTAINTIES} />
        </Field>
        <Field label="Notes" optional className="sm:col-span-2">
          <Textarea value={d.notes} onChange={(e) => set('notes', e.target.value)} rows={2} maxLength={2000} />
        </Field>
      </form>
    </Dialog>
  );
}
