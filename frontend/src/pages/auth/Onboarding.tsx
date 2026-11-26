import { useState } from 'react';
import { ArrowLeft, ArrowRight, Check, CircleAlert, CircleCheck, LoaderCircle } from 'lucide-react';
import { Button, Card, cn, Progress } from '@/components/ui/core';
import { Checkbox, Field, FormError, Input, Textarea } from '@/components/ui/form';
import { Notice } from '@/components/ui/feedback';
import { EventFields, eventDraft, GoalFields, goalDraft, validateEvent, validateGoal } from '@/components/domain/forms';
import { errorMessage } from '@/lib/api';
import { currencyPrefix, DAY_NAMES, money, timeRange } from '@/lib/format';
import { useRouter } from '@/router';
import { useSession } from '@/state/session';
import { useWorkspace } from '@/state/workspace';
import { AuthLayout } from './AuthLayout';

const STEPS = ['About you', 'First goal', 'Weekly time', 'Money', 'Review'];

type TaskState = 'pending' | 'running' | 'done' | 'failed';

export function OnboardingPage() {
  const ws = useWorkspace();
  const { finishOnboarding, session } = useSession();
  const { navigate } = useRouter();
  const [step, setStep] = useState(0);
  const [about, setAbout] = useState({ fullName: session.status === 'personal' ? session.account.fullName : '', planningFocus: '' });
  const [goal, setGoal] = useState(goalDraft());
  const [goalErrors, setGoalErrors] = useState<Record<string, string | undefined>>({});
  const [capacity, setCapacity] = useState('40');
  const [addEvent, setAddEvent] = useState(true);
  const [event, setEvent] = useState(eventDraft({ title: '', dayOfWeek: 1, startTime: '09:00', durationMinutes: 240, category: 'Education' }));
  const [eventErrors, setEventErrors] = useState<Record<string, string | undefined>>({});
  const [money_, setMoney] = useState({ income: '', expenses: '', savings: '' });
  const [errors, setErrors] = useState<Record<string, string | undefined>>({});
  const [confirmed, setConfirmed] = useState(false);
  const [tasks, setTasks] = useState<{ label: string; state: TaskState; error?: string }[] | null>(null);
  const [formError, setFormError] = useState<string>();

  const validateStep = () => {
    const errs: Record<string, string> = {};
    if (step === 0) {
      if (!about.fullName.trim()) errs.fullName = 'Enter your name.';
      if (about.planningFocus.length > 200) errs.planningFocus = 'Use 200 characters or fewer.';
    }
    if (step === 1) {
      const r = validateGoal(goal);
      setGoalErrors(r.errors);
      if (!r.input) return false;
    }
    if (step === 2) {
      if (capacity.trim() === '' || !(Number(capacity) >= 0) || Number(capacity) > 168) errs.capacity = 'Enter between 0 and 168 hours.';
      if (addEvent) {
        const r = validateEvent(event);
        setEventErrors(r.errors);
        if (!r.input) return false;
      }
    }
    if (step === 3) {
      for (const k of ['income', 'expenses', 'savings'] as const) {
        const v = money_[k];
        if (v.trim() !== '' && !(Number(v) >= 0)) errs[k] = 'Enter 0 or a positive amount.';
      }
    }
    setErrors(errs);
    return Object.keys(errs).length === 0;
  };

  const next = () => {
    if (!validateStep()) return;
    setStep((s) => Math.min(STEPS.length - 1, s + 1));
  };

  const submit = async () => {
    if (!confirmed) {
      setFormError('Confirm the details before creating your plan.');
      return;
    }
    setFormError(undefined);
    const income = Number(money_.income || 0);
    const expenses = Number(money_.expenses || 0);
    const plan: { label: string; run: () => Promise<unknown> }[] = [
      { label: 'Save your profile', run: () => ws.saveProfile({ fullName: about.fullName, planningFocus: about.planningFocus }) },
      {
        label: 'Save weekly capacity and savings target',
        run: () => ws.savePreferences({ ...ws.preferences, weeklyCapacityHours: Number(capacity), savingsTarget: Number(money_.savings || 0) }),
      },
      { label: `Create goal "${goal.title.trim()}"`, run: () => ws.createGoal(validateGoal(goal).input!) },
    ];
    if (addEvent) plan.push({ label: `Add commitment "${event.title.trim()}"`, run: () => ws.createEvent(validateEvent(event).input!) });
    if (income > 0) plan.push({ label: 'Add monthly income', run: () => ws.createEntry('income', { title: 'Monthly income', amount: income, frequency: 'MONTHLY', category: 'Income' }) });
    if (expenses > 0) plan.push({ label: 'Add recurring expenses', run: () => ws.createEntry('expense', { title: 'Recurring expenses', amount: expenses, frequency: 'MONTHLY', category: 'Living' }) });

    const state = plan.map((p) => ({ label: p.label, state: 'pending' as TaskState, error: undefined as string | undefined }));
    setTasks([...state]);
    for (let i = 0; i < plan.length; i++) {
      state[i].state = 'running';
      setTasks([...state]);
      try {
        await plan[i].run();
        state[i].state = 'done';
      } catch (e) {
        state[i].state = 'failed';
        state[i].error = errorMessage(e);
      }
      setTasks([...state]);
    }
  };

  const finish = () => {
    finishOnboarding();
    navigate('/overview', { replace: true });
  };

  const running = tasks?.some((t) => t.state === 'running' || t.state === 'pending');
  const failed = tasks?.filter((t) => t.state === 'failed') ?? [];

  if (tasks) {
    return (
      <AuthLayout wide>
        <Card className="p-6 sm:p-8">
          <p className="text-2xs font-semibold tracking-[0.12em] text-primary-ink uppercase">Setting up</p>
          <p className="mt-1.5 text-xl font-semibold text-ink">{running ? 'Creating your plan…' : failed.length ? 'Your plan was partly created' : 'Your plan is ready'}</p>
          <ul className="mt-6 grid gap-3">
            {tasks.map((t) => (
              <li key={t.label} className="flex items-start gap-3 text-sm">
                {t.state === 'done' ? (
                  <CircleCheck className="mt-0.5 size-4.5 text-success" aria-hidden />
                ) : t.state === 'failed' ? (
                  <CircleAlert className="mt-0.5 size-4.5 text-danger" aria-hidden />
                ) : t.state === 'running' ? (
                  <LoaderCircle className="mt-0.5 size-4.5 animate-spin text-primary" aria-hidden />
                ) : (
                  <span className="mt-1 size-3.5 rounded-full border border-line-strong" aria-hidden />
                )}
                <span>
                  <span className={cn(t.state === 'failed' ? 'text-danger' : 'text-ink')}>{t.label}</span>
                  {t.error && <span className="block text-xs text-ink-3">{t.error}</span>}
                  <span className="sr-only">{t.state}</span>
                </span>
              </li>
            ))}
          </ul>
          {!running && failed.length > 0 && (
            <Notice tone="warning" className="mt-6">
              Items that failed were not saved. You can add them from Life Map, Schedule, Budget or Settings.
            </Notice>
          )}
          <div className="mt-6 flex justify-end">
            <Button variant="primary" disabled={running} onClick={finish} iconRight={ArrowRight}>
              Go to my overview
            </Button>
          </div>
        </Card>
      </AuthLayout>
    );
  }

  return (
    <AuthLayout wide>
      <div className="mb-6 flex items-end justify-between gap-4">
        <div>
          <p className="text-2xs font-semibold tracking-[0.12em] text-primary-ink uppercase">Initial plan setup</p>
          <p className="mt-1.5 text-2xl font-semibold tracking-tight text-ink">Shape your first plan</p>
        </div>
        <Button variant="ghost" size="sm" onClick={finish}>
          Skip for now
        </Button>
      </div>
      <div className="mb-6">
        <div className="mb-2 flex justify-between text-xs text-ink-3">
          <span>
            Step {step + 1} of {STEPS.length} · <span className="font-medium text-ink">{STEPS[step]}</span>
          </span>
        </div>
        <Progress value={step + 1} max={STEPS.length} label="Setup progress" size="sm" />
      </div>
      <Card className="p-5 sm:p-6">
        {step === 0 && (
          <div className="grid gap-4">
            <Field label="Full name" required error={errors.fullName}>
              <Input value={about.fullName} onChange={(e) => setAbout({ ...about, fullName: e.target.value })} maxLength={200} />
            </Field>
            <Field label="Planning focus" optional error={errors.planningFocus} hint="What do you most want help balancing?">
              <Textarea value={about.planningFocus} onChange={(e) => setAbout({ ...about, planningFocus: e.target.value })} rows={2} placeholder="e.g. University, part-time work and saving for a laptop" maxLength={200} />
            </Field>
          </div>
        )}
        {step === 1 && <GoalFields draft={goal} onChange={setGoal} errors={goalErrors} />}
        {step === 2 && (
          <div className="grid gap-5">
            <Field label="Weekly capacity" required error={errors.capacity} hint="Total hours per week you can realistically plan (commitments + goals).">
              <Input type="number" min={0} max={168} value={capacity} onChange={(e) => setCapacity(e.target.value)} suffix="h / week" />
            </Field>
            <Checkbox checked={addEvent} onChange={setAddEvent} label="Add a recurring commitment now" description="For example classes, a job shift or family time." />
            {addEvent && <EventFields draft={event} onChange={setEvent} errors={eventErrors} />}
          </div>
        )}
        {step === 3 && (
          <div className="grid gap-4 sm:grid-cols-3">
            <Field label="Monthly income" optional error={errors.income}>
              <Input type="number" min={0} step={0.01} prefix={currencyPrefix()} value={money_.income} onChange={(e) => setMoney({ ...money_, income: e.target.value })} />
            </Field>
            <Field label="Recurring expenses" optional error={errors.expenses}>
              <Input type="number" min={0} step={0.01} prefix={currencyPrefix()} value={money_.expenses} onChange={(e) => setMoney({ ...money_, expenses: e.target.value })} />
            </Field>
            <Field label="Monthly savings target" optional error={errors.savings}>
              <Input type="number" min={0} step={0.01} prefix={currencyPrefix()} value={money_.savings} onChange={(e) => setMoney({ ...money_, savings: e.target.value })} />
            </Field>
            <p className="text-xs text-ink-3 sm:col-span-3">You can add detailed income and expense entries later in Budget.</p>
          </div>
        )}
        {step === 4 && (
          <div className="grid gap-4">
            <dl className="grid gap-3 text-sm sm:grid-cols-2">
              <ReviewItem label="Name" value={about.fullName} />
              <ReviewItem label="Planning focus" value={about.planningFocus || '—'} />
              <ReviewItem label="First goal" value={`${goal.title} · by ${goal.targetDate} · ${goal.requiredWeeklyHours} h/week`} />
              <ReviewItem label="Weekly capacity" value={`${capacity} hours`} />
              <ReviewItem label="Commitment" value={addEvent ? `${event.title} · ${DAY_NAMES[event.dayOfWeek]} ${timeRange(event.startTime, (Number(event.hours) || 0) * 60 + (Number(event.minutes) || 0))}` : 'None'} />
              <ReviewItem label="Money" value={`Income ${money(Number(money_.income || 0))} · Expenses ${money(Number(money_.expenses || 0))} · Target ${money(Number(money_.savings || 0))}`} />
            </dl>
            <Checkbox checked={confirmed} onChange={setConfirmed} label="I confirm these details and want to create my initial plan." />
            <FormError message={formError} />
          </div>
        )}
      </Card>
      <div className="mt-5 flex justify-between">
        <Button icon={ArrowLeft} onClick={() => setStep((s) => Math.max(0, s - 1))} disabled={step === 0}>
          Back
        </Button>
        {step < STEPS.length - 1 ? (
          <Button variant="primary" iconRight={ArrowRight} onClick={next}>
            Next
          </Button>
        ) : (
          <Button variant="primary" icon={Check} onClick={submit}>
            Create initial plan
          </Button>
        )}
      </div>
    </AuthLayout>
  );
}

function ReviewItem({ label, value }: { label: string; value: string }) {
  return (
    <div className="rounded-lg border border-line bg-sunken/60 px-3 py-2.5">
      <dt className="text-2xs font-medium tracking-wide text-ink-3 uppercase">{label}</dt>
      <dd className="mt-0.5 text-ink">{value}</dd>
    </div>
  );
}
