import { useEffect, useId, useMemo, useState } from 'react';
import { CalendarDays, Target, TriangleAlert, Wallet } from 'lucide-react';
import { Button } from '@/components/ui/core';
import { Field, FormError, Input, Segmented, Select, Textarea } from '@/components/ui/form';
import { useToast } from '@/components/ui/feedback';
import { Dialog } from '@/components/ui/overlay';
import { ApiError, errorMessage } from '@/lib/api';
import { eventsOverlap, monthlyAmount } from '@/lib/calc';
import { currencyPrefix, DAY_NAMES, LABELS, money, timeRange, todayISO } from '@/lib/format';
import {
  EVENT_STATUSES,
  EVENT_TYPES,
  FREQUENCIES,
  GOAL_STATUSES,
  PRIORITIES,
  RECURRENCES,
  type BudgetEntry,
  type BudgetEntryInput,
  type EntryKind,
  type EventStatus,
  type EventType,
  type Frequency,
  type Goal,
  type GoalInput,
  type GoalStatus,
  type Priority,
  type Recurrence,
  type ScheduleEvent,
  type ScheduleEventInput,
} from '@/lib/types';
import { useWorkspace } from '@/state/workspace';

type Errors = Record<string, string | undefined>;

const DEFAULT_GOAL_CATEGORIES = ['Education', 'Career', 'Financial', 'Health', 'Personal', 'Family'];
const DEFAULT_EVENT_CATEGORIES = ['Education', 'Work', 'Health', 'Personal', 'Family', 'Errands'];
const DEFAULT_INCOME_CATEGORIES = ['Work', 'Freelance', 'Allowance', 'Scholarship', 'Other'];
const DEFAULT_EXPENSE_CATEGORIES = ['Housing', 'Food', 'Transport', 'Utilities', 'Education', 'Lifestyle', 'Health', 'Other'];

function useCategories(defaults: string[], used: string[]) {
  return useMemo(() => Array.from(new Set([...defaults, ...used.filter(Boolean)])).sort(), [defaults, used]);
}

function apiFieldErrors(e: unknown, map: Record<string, string> = {}): Errors {
  if (!(e instanceof ApiError)) return {};
  const out: Errors = {};
  for (const [k, v] of Object.entries(e.fieldErrors)) out[map[k] ?? k] = v;
  return out;
}

const decimalOk = (s: string, integer = 10) => /^\d+(\.\d{1,2})?$/.test(s.trim()) && s.trim().split('.')[0].length <= integer;

/* =================== Goals =================== */

export interface GoalDraft {
  title: string;
  description: string;
  category: string;
  priority: Priority;
  status: GoalStatus;
  targetDate: string;
  requiredWeeklyHours: string;
  estimatedBudget: string;
  progressPercent: number;
}

export function goalDraft(g?: Partial<GoalInput>): GoalDraft {
  return {
    title: g?.title ?? '',
    description: g?.description ?? '',
    category: g?.category ?? '',
    priority: g?.priority ?? 'MEDIUM',
    status: g?.status ?? 'PLANNING',
    targetDate: g?.targetDate ?? '',
    requiredWeeklyHours: g?.requiredWeeklyHours !== undefined ? String(g.requiredWeeklyHours) : '',
    estimatedBudget: g?.estimatedBudget !== undefined ? String(g.estimatedBudget) : '0',
    progressPercent: g?.progressPercent ?? 0,
  };
}

export function validateGoal(d: GoalDraft): { errors: Errors; input?: GoalInput } {
  const errors: Errors = {};
  if (!d.title.trim()) errors.title = 'Give the goal a name.';
  else if (d.title.trim().length > 200) errors.title = 'Use 200 characters or fewer.';
  if (!d.category.trim()) errors.category = 'Choose or type a category.';
  else if (d.category.trim().length > 100) errors.category = 'Use 100 characters or fewer.';
  if (!d.targetDate) errors.targetDate = 'Pick a target date.';
  if (d.requiredWeeklyHours.trim() === '' || !(Number(d.requiredWeeklyHours) >= 0)) errors.requiredWeeklyHours = 'Enter 0 or more hours.';
  else if (Number(d.requiredWeeklyHours) > 168) errors.requiredWeeklyHours = 'A week has 168 hours.';
  if (d.estimatedBudget.trim() === '' || !decimalOk(d.estimatedBudget)) errors.estimatedBudget = 'Enter 0 or a positive amount (max 2 decimals).';
  if (d.description.length > 10000) errors.description = 'Use 10,000 characters or fewer.';
  if (Object.values(errors).some(Boolean)) return { errors };
  return {
    errors,
    input: {
      title: d.title.trim(),
      description: d.description.trim(),
      category: d.category.trim(),
      priority: d.priority,
      status: d.status,
      targetDate: d.targetDate,
      requiredWeeklyHours: Number(d.requiredWeeklyHours),
      estimatedBudget: Number(d.estimatedBudget),
      progressPercent: d.status === 'COMPLETED' ? 100 : Math.round(d.progressPercent),
    },
  };
}

export function GoalFields({ draft, onChange, errors }: { draft: GoalDraft; onChange: (d: GoalDraft) => void; errors: Errors }) {
  const { goals } = useWorkspace();
  const categories = useCategories(DEFAULT_GOAL_CATEGORIES, goals.map((g) => g.category));
  const listId = useId();
  const set = <K extends keyof GoalDraft>(k: K, v: GoalDraft[K]) => onChange({ ...draft, [k]: v });
  const past = draft.targetDate && draft.targetDate < todayISO() && draft.status !== 'COMPLETED';
  return (
    <div className="grid gap-4 sm:grid-cols-2">
      <Field label="Goal name" required error={errors.title} className="sm:col-span-2">
        <Input value={draft.title} onChange={(e) => set('title', e.target.value)} placeholder="e.g. Save for a new laptop" maxLength={200} />
      </Field>
      <Field label="Description" optional error={errors.description} className="sm:col-span-2">
        <Textarea value={draft.description} onChange={(e) => set('description', e.target.value)} rows={2} placeholder="What does success look like?" />
      </Field>
      <Field label="Category" required error={errors.category} hint="Pick a suggestion or type your own.">
        <Input value={draft.category} onChange={(e) => set('category', e.target.value)} list={listId} maxLength={100} placeholder="e.g. Financial" />
      </Field>
      <datalist id={listId}>
        {categories.map((c) => (
          <option key={c} value={c} />
        ))}
      </datalist>
      <Field label="Target date" required error={errors.targetDate} hint={past ? 'This date is in the past. The goal will be flagged as overdue.' : undefined}>
        <Input type="date" value={draft.targetDate} onChange={(e) => set('targetDate', e.target.value)} />
      </Field>
      <Field label="Priority" required className="sm:col-span-2">
        <Segmented label="Priority" value={draft.priority} onChange={(v) => set('priority', v)} options={PRIORITIES.map((p) => ({ value: p, label: LABELS.priority[p] }))} />
      </Field>
      <Field label="Status" required>
        <Select
          value={draft.status}
          onChange={(e) => {
            const status = e.target.value as GoalStatus;
            onChange({ ...draft, status, progressPercent: status === 'COMPLETED' ? 100 : draft.progressPercent });
          }}
          options={GOAL_STATUSES.map((s) => ({ value: s, label: LABELS.status[s] }))}
        />
      </Field>
      <Field label={`Progress: ${draft.progressPercent}%`} hint={draft.status === 'COMPLETED' ? 'Completed goals are saved at 100%.' : undefined}>
        <Input
          type="range"
          min={0}
          max={100}
          step={5}
          value={draft.progressPercent}
          disabled={draft.status === 'COMPLETED'}
          onChange={(e) => set('progressPercent', Number(e.target.value))}
          className="h-9 cursor-pointer border-0 px-0 focus:ring-0"
        />
      </Field>
      <Field label="Weekly hours needed" required error={errors.requiredWeeklyHours} hint="Counts toward your weekly time balance.">
        <Input type="number" inputMode="decimal" min={0} step={0.5} value={draft.requiredWeeklyHours} onChange={(e) => set('requiredWeeklyHours', e.target.value)} suffix="h / week" />
      </Field>
      <Field label="Estimated budget" required error={errors.estimatedBudget} hint="Use 0 if the goal needs no money.">
        <Input type="number" inputMode="decimal" min={0} step={0.01} value={draft.estimatedBudget} onChange={(e) => set('estimatedBudget', e.target.value)} prefix={currencyPrefix()} />
      </Field>
    </div>
  );
}

export function GoalFormDialog({
  open,
  onClose,
  goal,
  initial,
  onSaved,
}: {
  open: boolean;
  onClose: () => void;
  goal?: Goal;
  initial?: Partial<GoalInput>;
  onSaved?: (g: Goal) => void;
}) {
  const { createGoal, updateGoal, mode } = useWorkspace();
  const toast = useToast();
  const [draft, setDraft] = useState(() => goalDraft(goal ?? initial));
  const [errors, setErrors] = useState<Errors>({});
  const [formError, setFormError] = useState<string>();
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    if (open) {
      setDraft(goalDraft(goal ?? initial));
      setErrors({});
      setFormError(undefined);
    }
      // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const { errors: errs, input } = validateGoal(draft);
    setErrors(errs);
    if (!input) return;
    setBusy(true);
    setFormError(undefined);
    try {
      const saved = goal ? await updateGoal(goal.id, input) : await createGoal(input);
      toast({ tone: 'success', title: goal ? 'Goal updated' : 'Goal created', description: mode === 'demo' ? 'Saved to the demo workspace in this browser.' : 'Saved to your account.' });
      onSaved?.(saved);
      onClose();
    } catch (err) {
      setErrors(apiFieldErrors(err));
      setFormError(errorMessage(err, 'The goal could not be saved.'));
    } finally {
      setBusy(false);
    }
  };

  const formId = useId();
  return (
    <Dialog
      open={open}
      onClose={busy ? () => undefined : onClose}
      title={goal ? 'Edit goal' : 'New goal'}
      description="Goals feed your time balance, budget checks and conflict detection."
      icon={Target}
      footer={
        <>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button variant="primary" type="submit" form={formId} loading={busy}>
            {goal ? 'Save changes' : 'Create goal'}
          </Button>
        </>
      }
    >
      <form id={formId} onSubmit={submit} noValidate className="flex flex-col gap-4">
        <FormError message={formError} />
        <GoalFields draft={draft} onChange={setDraft} errors={errors} />
      </form>
    </Dialog>
  );
}

/* =================== Schedule events =================== */

export interface EventDraft {
  title: string;
  dayOfWeek: number;
  startTime: string;
  hours: string;
  minutes: string;
  recurrence: Recurrence;
  eventType: EventType;
  category: string;
  eventDate: string;
  priority: Priority;
  status: EventStatus;
}

export function eventDraft(e?: Partial<ScheduleEventInput>): EventDraft {
  const total = e?.durationMinutes ?? 60;
  return {
    title: e?.title ?? '',
    dayOfWeek: e?.dayOfWeek ?? new Date().getDay(),
    startTime: e?.startTime ?? '09:00',
    hours: String(Math.floor(total / 60)),
    minutes: String(total % 60),
    recurrence: e?.recurrence ?? 'WEEKLY',
    eventType: e?.eventType ?? 'FIXED',
    category: e?.category ?? '',
    eventDate: e?.eventDate ?? '',
    priority: e?.priority ?? 'MEDIUM',
    status: e?.status ?? 'SCHEDULED',
  };
}

export function draftDuration(d: EventDraft) {
  return (Number(d.hours) || 0) * 60 + (Number(d.minutes) || 0);
}

export function validateEvent(d: EventDraft): { errors: Errors; input?: ScheduleEventInput } {
  const errors: Errors = {};
  if (!d.title.trim()) errors.title = 'Give the commitment a name.';
  else if (d.title.trim().length > 200) errors.title = 'Use 200 characters or fewer.';
  if (!d.category.trim()) errors.category = 'Choose or type a category.';
  else if (d.category.trim().length > 100) errors.category = 'Use 100 characters or fewer.';
  if (!/^\d{2}:\d{2}$/.test(d.startTime)) errors.startTime = 'Pick a start time.';
  const dur = draftDuration(d);
  if (!Number.isInteger(Number(d.hours)) || !Number.isInteger(Number(d.minutes)) || Number(d.hours) < 0 || Number(d.minutes) < 0) errors.duration = 'Use whole hours and minutes.';
  else if (dur < 15) errors.duration = 'Commitments must last at least 15 minutes.';
  else if (dur > 1440) errors.duration = 'Commitments can last at most 24 hours.';
  if (Object.values(errors).some(Boolean)) return { errors };
  return {
    errors,
    input: {
      title: d.title.trim(),
      dayOfWeek: d.dayOfWeek,
      startTime: d.startTime,
      durationMinutes: dur,
      recurrence: d.recurrence,
      eventType: d.eventType,
      category: d.category.trim(),
      eventDate: d.eventDate || undefined,
      priority: d.priority,
      status: d.status,
    },
  };
}

export function EventFields({
  draft,
  onChange,
  errors,
  excludeId,
  multiDays,
}: {
  draft: EventDraft;
  onChange: (d: EventDraft) => void;
  errors: Errors;
  excludeId?: string;
  /** When set, a weekday multi-select replaces the single day field (one event is created per day). */
  multiDays?: { days: number[]; onChange: (days: number[]) => void; error?: string };
}) {
  const { events } = useWorkspace();
  const categories = useCategories(DEFAULT_EVENT_CATEGORIES, events.map((e) => e.category));
  const listId = useId();
  const set = <K extends keyof EventDraft>(k: K, v: EventDraft[K]) => onChange({ ...draft, [k]: v });
  const dur = draftDuration(draft);
  const overlaps =
    dur >= 15 && /^\d{2}:\d{2}$/.test(draft.startTime)
      ? events.filter((e) => e.id !== excludeId && e.status !== 'CANCELLED' && eventsOverlap(e, { dayOfWeek: draft.dayOfWeek, startTime: draft.startTime, durationMinutes: dur }))
      : [];
  const fixedClash = draft.eventType === 'FIXED' && overlaps.some((e) => e.eventType === 'FIXED');
  return (
    <div className="grid gap-4 sm:grid-cols-2">
      <Field label="Commitment" required error={errors.title} className="sm:col-span-2">
        <Input value={draft.title} onChange={(e) => set('title', e.target.value)} placeholder="e.g. University classes" maxLength={200} />
      </Field>
      {multiDays ? (
        <fieldset className="sm:col-span-2">
          <legend className="mb-1.5 text-xs font-medium text-ink-2">
            Days<span className="ml-0.5 text-danger" aria-hidden>*</span>
            <span className="ml-1 font-normal text-ink-3">(one commitment is created per day)</span>
          </legend>
          <div className="flex flex-wrap gap-1.5">
            {DAY_NAMES.map((d, i) => {
              const on = multiDays.days.includes(i);
              return (
                <button
                  key={d}
                  type="button"
                  aria-pressed={on}
                  onClick={() => multiDays.onChange(on ? multiDays.days.filter((x) => x !== i) : [...multiDays.days, i].sort())}
                  className={`h-8 rounded-md border px-3 text-xs font-medium transition-colors ${on ? 'border-primary bg-primary-soft text-primary-ink' : 'border-line-strong text-ink-2 hover:bg-hover'}`}
                >
                  {d.slice(0, 3)}
                </button>
              );
            })}
          </div>
          {multiDays.error && <p className="mt-1.5 text-xs text-danger" role="alert">{multiDays.error}</p>}
        </fieldset>
      ) : (
        <Field label="Day" required>
          <Select value={String(draft.dayOfWeek)} onChange={(e) => set('dayOfWeek', Number(e.target.value))} options={DAY_NAMES.map((d, i) => ({ value: String(i), label: d }))} />
        </Field>
      )}
      <Field label="Start time" required error={errors.startTime} className={multiDays ? 'sm:col-span-2' : undefined}>
        <Input type="time" value={draft.startTime} onChange={(e) => set('startTime', e.target.value)} step={300} />
      </Field>
      <fieldset className="sm:col-span-2">
        <legend className="mb-1.5 text-xs font-medium text-ink-2">
          Duration<span className="ml-0.5 text-danger" aria-hidden>*</span>
        </legend>
        <div className="grid grid-cols-2 gap-3">
          <Input type="number" min={0} max={24} step={1} value={draft.hours} onChange={(e) => set('hours', e.target.value)} suffix="hours" aria-label="Duration hours" aria-invalid={Boolean(errors.duration) || undefined} invalid={Boolean(errors.duration)} />
          <Input type="number" min={0} max={59} step={5} value={draft.minutes} onChange={(e) => set('minutes', e.target.value)} suffix="min" aria-label="Duration minutes" aria-invalid={Boolean(errors.duration) || undefined} invalid={Boolean(errors.duration)} />
        </div>
        {errors.duration ? (
          <p className="mt-1.5 text-xs text-danger" role="alert">
            {errors.duration}
          </p>
        ) : dur >= 15 && dur <= 1440 && /^\d{2}:\d{2}$/.test(draft.startTime) ? (
          <p className="mt-1.5 text-xs text-ink-3">{timeRange(draft.startTime, dur)}</p>
        ) : null}
      </fieldset>
      <Field label="Repeats" required hint="Events store a weekday only, so they apply to that weekday.">
        <Select value={draft.recurrence} onChange={(e) => set('recurrence', e.target.value as Recurrence)} options={RECURRENCES.map((r) => ({ value: r, label: LABELS.recurrence[r] }))} />
      </Field>
      <Field label="Category" required error={errors.category}>
        <Input value={draft.category} onChange={(e) => set('category', e.target.value)} list={listId} maxLength={100} placeholder="e.g. Education" />
      </Field>
      <datalist id={listId}>
        {categories.map((c) => (
          <option key={c} value={c} />
        ))}
      </datalist>
      <Field label="Anchor date" optional hint="Optional calendar date (used for one-time or dated queries).">
        <Input type="date" value={draft.eventDate} onChange={(e) => set('eventDate', e.target.value)} />
      </Field>
      <Field label="Status" required>
        <Select value={draft.status} onChange={(e) => set('status', e.target.value as EventStatus)} options={EVENT_STATUSES.map((s) => ({ value: s, label: s[0] + s.slice(1).toLowerCase() }))} />
      </Field>
      <Field label="Priority" required>
        <Segmented label="Priority" value={draft.priority} onChange={(v) => set('priority', v)} options={PRIORITIES.map((p) => ({ value: p, label: LABELS.priority[p] }))} />
      </Field>
      <Field label="Flexibility" required hint="Overlapping fixed commitments are flagged as conflicts.">
        <Segmented label="Flexibility" value={draft.eventType} onChange={(v) => set('eventType', v)} options={EVENT_TYPES.map((t) => ({ value: t, label: LABELS.eventType[t] }))} />
      </Field>
      {overlaps.length > 0 && (
        <div role="status" className={`flex gap-2.5 rounded-lg border px-3 py-2.5 text-xs sm:col-span-2 ${fixedClash ? 'border-danger/30 bg-danger-soft text-danger' : 'border-warning/30 bg-warning-soft text-warning'}`}>
          <TriangleAlert className="mt-0.5 size-4 shrink-0" aria-hidden />
          <div>
            <p className="font-medium">
              {fixedClash ? 'This will create a schedule conflict' : 'Overlaps with another commitment'}
            </p>
            <ul className="mt-1 text-ink-2">
              {overlaps.map((o) => (
                <li key={o.id}>
                  {o.title} · {timeRange(o.startTime, o.durationMinutes)} ({LABELS.eventType[o.eventType].toLowerCase()})
                </li>
              ))}
            </ul>
          </div>
        </div>
      )}
    </div>
  );
}

export function EventFormDialog({
  open,
  onClose,
  event,
  initial,
}: {
  open: boolean;
  onClose: () => void;
  event?: ScheduleEvent;
  initial?: Partial<ScheduleEventInput>;
}) {
  const { createEvent, updateEvent, mode } = useWorkspace();
  const toast = useToast();
  const [draft, setDraft] = useState(() => eventDraft(event ?? initial));
  const [errors, setErrors] = useState<Errors>({});
  const [formError, setFormError] = useState<string>();
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    if (open) {
      setDraft(eventDraft(event ?? initial));
      setErrors({});
      setFormError(undefined);
    }
      // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);
  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const { errors: errs, input } = validateEvent(draft);
    setErrors(errs);
    if (!input) return;
    setBusy(true);
    setFormError(undefined);
    try {
      if (event) await updateEvent(event.id, input);
      else await createEvent(input);
      toast({ tone: 'success', title: event ? 'Commitment updated' : 'Commitment added', description: mode === 'demo' ? 'Saved to the demo workspace in this browser.' : 'Saved to your account.' });
      onClose();
    } catch (err) {
      setErrors(apiFieldErrors(err, { durationMinutes: 'duration' }));
      setFormError(errorMessage(err, 'The commitment could not be saved.'));
    } finally {
      setBusy(false);
    }
  };
  const formId = useId();
  return (
    <Dialog
      open={open}
      onClose={busy ? () => undefined : onClose}
      title={event ? 'Edit commitment' : 'New commitment'}
      description="Recurring commitments shape how much weekly time is left for your goals."
      icon={CalendarDays}
      footer={
        <>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button variant="primary" type="submit" form={formId} loading={busy}>
            {event ? 'Save changes' : 'Add commitment'}
          </Button>
        </>
      }
    >
      <form id={formId} onSubmit={submit} noValidate className="flex flex-col gap-4">
        <FormError message={formError} />
        <EventFields draft={draft} onChange={setDraft} errors={errors} excludeId={event?.id} />
      </form>
    </Dialog>
  );
}

/* =================== Budget entries =================== */

export interface EntryDraft {
  title: string;
  amount: string;
  frequency: Frequency;
  category: string;
  entryDate: string;
}

export function entryDraft(e?: Partial<BudgetEntryInput>): EntryDraft {
  return {
    title: e?.title ?? '',
    amount: e?.amount !== undefined ? String(e.amount) : '',
    frequency: e?.frequency ?? 'MONTHLY',
    category: e?.category ?? '',
    entryDate: e?.entryDate ?? todayISO(),
  };
}

export function validateEntry(d: EntryDraft): { errors: Errors; input?: BudgetEntryInput } {
  const errors: Errors = {};
  if (!d.title.trim()) errors.title = 'Give this entry a name.';
  else if (d.title.trim().length > 200) errors.title = 'Use 200 characters or fewer.';
  if (!d.category.trim()) errors.category = 'Choose or type a category.';
  else if (d.category.trim().length > 100) errors.category = 'Use 100 characters or fewer.';
  if (!decimalOk(d.amount) || Number(d.amount) < 0.01) errors.amount = 'Enter an amount of at least 0.01 (max 2 decimals).';
  if (Object.values(errors).some(Boolean)) return { errors };
  if (!d.entryDate) errors.entryDate = 'Pick an entry date.';
  if (Object.values(errors).some(Boolean)) return { errors };
  return { errors, input: { title: d.title.trim(), amount: Number(d.amount), frequency: d.frequency, category: d.category.trim(), entryDate: d.entryDate } };
}

export function EntryFields({ kind, draft, onChange, errors }: { kind: EntryKind; draft: EntryDraft; onChange: (d: EntryDraft) => void; errors: Errors }) {
  const { income, expenses } = useWorkspace();
  const categories = useCategories(kind === 'income' ? DEFAULT_INCOME_CATEGORIES : DEFAULT_EXPENSE_CATEGORIES, (kind === 'income' ? income : expenses).map((e) => e.category));
  const listId = useId();
  const set = <K extends keyof EntryDraft>(k: K, v: EntryDraft[K]) => onChange({ ...draft, [k]: v });
  // Same conversion and rounding as the budget totals (monthlyAmount), so the hint matches what is saved.
  const monthly = draft.frequency === 'WEEKLY' && Number(draft.amount) > 0 ? monthlyAmount({ amount: Number(draft.amount), frequency: 'WEEKLY' }) : undefined;
  return (
    <div className="grid gap-4 sm:grid-cols-2">
      <Field label="Name" required error={errors.title} className="sm:col-span-2">
        <Input value={draft.title} onChange={(e) => set('title', e.target.value)} placeholder={kind === 'income' ? 'e.g. Part-time salary' : 'e.g. Groceries'} maxLength={200} />
      </Field>
      <Field label="Amount" required error={errors.amount} hint={monthly !== undefined ? `≈ ${money(monthly, { cents: true })} per month (× 52 ÷ 12)` : undefined}>
        <Input type="number" inputMode="decimal" min={0.01} step={0.01} value={draft.amount} onChange={(e) => set('amount', e.target.value)} prefix={currencyPrefix()} />
      </Field>
      <Field label="Frequency" required>
        <Segmented label="Frequency" value={draft.frequency} onChange={(v) => set('frequency', v)} options={FREQUENCIES.map((f) => ({ value: f, label: LABELS.frequency[f] }))} />
      </Field>
      <Field label="Category" required error={errors.category}>
        <Input value={draft.category} onChange={(e) => set('category', e.target.value)} list={listId} maxLength={100} placeholder="e.g. Food" />
      </Field>
      <Field label="Date" required error={errors.entryDate}>
        <Input type="date" value={draft.entryDate} onChange={(e) => set('entryDate', e.target.value)} />
      </Field>
      <datalist id={listId}>
        {categories.map((c) => (
          <option key={c} value={c} />
        ))}
      </datalist>
    </div>
  );
}

export function EntryFormDialog({
  open,
  onClose,
  kind,
  entry,
  initial,
}: {
  open: boolean;
  onClose: () => void;
  kind: EntryKind;
  entry?: BudgetEntry;
  initial?: Partial<BudgetEntryInput>;
}) {
  const { createEntry, updateEntry, mode } = useWorkspace();
  const toast = useToast();
  const [draft, setDraft] = useState(() => entryDraft(entry ?? initial));
  const [errors, setErrors] = useState<Errors>({});
  const [formError, setFormError] = useState<string>();
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    if (open) {
      setDraft(entryDraft(entry ?? initial));
      setErrors({});
      setFormError(undefined);
    }
      // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);
  const noun = kind === 'income' ? 'income' : 'expense';
  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const { errors: errs, input } = validateEntry(draft);
    setErrors(errs);
    if (!input) return;
    setBusy(true);
    setFormError(undefined);
    try {
      if (entry) await updateEntry(kind, entry.id, input);
      else await createEntry(kind, input);
      toast({ tone: 'success', title: entry ? `${noun[0].toUpperCase() + noun.slice(1)} updated` : `${noun[0].toUpperCase() + noun.slice(1)} added`, description: mode === 'demo' ? 'Saved to the demo workspace in this browser.' : 'Saved to your account.' });
      onClose();
    } catch (err) {
      setErrors(apiFieldErrors(err));
      setFormError(errorMessage(err, `The ${noun} could not be saved.`));
    } finally {
      setBusy(false);
    }
  };
  const formId = useId();
  return (
    <Dialog
      open={open}
      onClose={busy ? () => undefined : onClose}
      title={entry ? `Edit ${noun}` : `Add ${noun}`}
      description="Recurring amounts. Weekly entries are converted to monthly using 52 ÷ 12."
      icon={Wallet}
      size="sm"
      footer={
        <>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button variant="primary" type="submit" form={formId} loading={busy}>
            {entry ? 'Save changes' : `Add ${noun}`}
          </Button>
        </>
      }
    >
      <form id={formId} onSubmit={submit} noValidate className="flex flex-col gap-4">
        <FormError message={formError} />
        <EntryFields kind={kind} draft={draft} onChange={setDraft} errors={errors} />
      </form>
    </Dialog>
  );
}
