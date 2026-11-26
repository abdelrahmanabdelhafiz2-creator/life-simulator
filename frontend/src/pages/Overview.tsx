import { useMemo, useState } from 'react';
import {
  ArrowRight,
  CalendarDays,
  CalendarPlus,
  CircleCheck,
  Clock,
  GitCompareArrows,
  Network,
  Send,
  ShieldCheck,
  Sparkles,
  Target,
  TriangleAlert,
  Wallet,
} from 'lucide-react';
import { Badge, Button, Card, CardBody, CardHeader, cn, Heading, PageHeader, Progress, Stat, TextLink } from '@/components/ui/core';
import { ColumnChart, Meter } from '@/components/ui/charts';
import { EmptyState, ErrorState, Skeleton, SourceTag } from '@/components/ui/feedback';
import { HealthBadge, SeverityBadge } from '@/components/domain/badges';
import { scenarioDeltas, scenarioLabel } from '@/components/domain/scenario';
import { useQuickAdd } from '@/components/shell/AppShell';
import { dayLoads, DAILY_OVERLOAD_HOURS, daysUntilWeekday, goalHealth, isActiveGoal, timeFigure } from '@/lib/calc';
import { DAY_NAMES, DAY_SHORT, dateLabel, greeting, hours, LABELS, money, percent, relativeDays, timeRange, timeToMinutes } from '@/lib/format';
import { EXAMPLE_PROMPTS } from '@/lib/parser';
import { isBaselineKnown } from '@/lib/plan';
import { hrefFor, useRouter } from '@/router';
import { useWorkspace } from '@/state/workspace';

const PRIORITY_RANK: Record<string, number> = { HIGH: 0, MEDIUM: 1, LOW: 2 };

export function OverviewPage() {
  const ws = useWorkspace();
  const { navigate } = useRouter();
  const quickAdd = useQuickAdd();
  const [prompt, setPrompt] = useState('');
  const now = new Date();
  const today = now.getDay();
  const firstName = (ws.profile.fullName || '').split(' ')[0];

  const activeGoals = ws.goals.filter(isActiveGoal);
  const completed = ws.goals.length - activeGoals.length;
  const attention = ws.goals.filter((g) => ['overdue', 'at-risk'].includes(goalHealth(g)));
  const loads = useMemo(() => dayLoads(ws.events), [ws.events]);
  // Cancelled commitments do not happen, so they are neither "today" nor "coming up".
  const todayEvents = loads[today].events.filter((e) => e.status !== 'CANCELLED');
  const minutesNow = now.getHours() * 60 + now.getMinutes();
  const upcoming = useMemo(
    () =>
      ws.events
        .filter((e) => e.status !== 'CANCELLED')
        .map((e) => ({ e, inDays: daysUntilWeekday(e.dayOfWeek, now) }))
        .filter(({ e, inDays }) => inDays > 0 || timeToMinutes(e.startTime) > minutesNow)
        .sort((a, b) => a.inDays - b.inDays || timeToMinutes(a.e.startTime) - timeToMinutes(b.e.startTime))
        .slice(0, 4),
    // `now` itself changes every render; the day and the minute are what matter.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [ws.events, today, minutesNow],
  );
  const focusGoals = [...activeGoals]
    .sort((a, b) => {
      const ha = ['overdue', 'at-risk'].includes(goalHealth(a)) ? 0 : 1;
      const hb = ['overdue', 'at-risk'].includes(goalHealth(b)) ? 0 : 1;
      return ha - hb || PRIORITY_RANK[a.priority] - PRIORITY_RANK[b.priority] || a.targetDate.localeCompare(b.targetDate);
    })
    .slice(0, 4);

  const c = ws.conflicts;
  const high = c.items.filter((x) => x.severity === 'HIGH').length;
  const cap = ws.capacity;
  const b = ws.budget;
  const budgetKnown = b.source !== 'unavailable';
  // Read from the budget summary (server value in personal mode); no percentage is computed in the page.
  const utilization = budgetKnown && b.totalMonthlyIncome > 0 ? b.budgetUtilizationPercent : undefined;
  const isDemo = ws.mode === 'demo';
  const baselineKnown = isBaselineKnown(isDemo, ws.plan);

  const summary = [
    `${todayEvents.length ? todayEvents.length : 'No'} commitment${todayEvents.length === 1 ? '' : 's'} today`,
    c.status === 'ready' ? (c.items.length ? `${c.items.length} conflict${c.items.length === 1 ? '' : 's'} to review` : 'no conflicts detected') : null,
    attention.length ? `${attention.length} goal${attention.length === 1 ? '' : 's'} need${attention.length === 1 ? 's' : ''} attention` : null,
  ].filter(Boolean);

  const ask = (text: string) => {
    const q = text.trim();
    if (!q) return;
    navigate(`/assistant?q=${encodeURIComponent(q)}`);
  };

  return (
    <div className="flex flex-col gap-6">
      <PageHeader
        eyebrow={dateLabel(`${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`, 'long')}
        title={`${greeting(now)}${firstName ? `, ${firstName}` : ''}`}
        description={summary.join(' · ').replace(/^./, (m) => m.toUpperCase()) + '.'}
        meta={<SourceTag source={isDemo ? 'demo' : 'server'} />}
        actions={
          <Button icon={GitCompareArrows} onClick={() => navigate('/what-if')}>
            Explore What If?
          </Button>
        }
      />

      {/* Assistant entry */}
      <Card className="overflow-hidden">
        <div className="flex flex-col gap-4 p-5 lg:flex-row lg:items-center lg:gap-8">
          <div className="flex items-start gap-3 lg:w-80 lg:shrink-0">
            <span className="grid size-9 shrink-0 place-items-center rounded-lg bg-primary-soft text-primary-ink">
              <Sparkles className="size-4.5" aria-hidden />
            </span>
            <div>
              <Heading level={2}>What do you want to accomplish?</Heading>
              <p className="mt-0.5 text-xs text-ink-3">Describe it in your own words. The assistant turns it into goals, commitments, entries or a scenario for you to review.</p>
            </div>
          </div>
          <div className="min-w-0 flex-1">
            <form
              onSubmit={(e) => {
                e.preventDefault();
                ask(prompt);
              }}
              className="flex gap-2"
            >
              <label htmlFor="overview-ask" className="sr-only">
                Describe what you want to accomplish
              </label>
              <input
                id="overview-ask"
                value={prompt}
                onChange={(e) => setPrompt(e.target.value)}
                placeholder="e.g. I want to save for a new laptop by June"
                className="h-10 min-w-0 flex-1 rounded-lg border border-line-strong bg-surface px-3.5 text-sm text-ink outline-none placeholder:text-ink-3 focus:border-primary focus:ring-3 focus:ring-primary-soft"
              />
              <Button type="submit" variant="primary" size="lg" icon={Send} disabled={!prompt.trim()} className="h-10!">
                <span className="hidden sm:inline">Ask</span>
              </Button>
            </form>
            <div className="mt-2.5 flex flex-wrap gap-1.5">
              {[EXAMPLE_PROMPTS[0], EXAMPLE_PROMPTS[1], EXAMPLE_PROMPTS[3], 'What happens if I reduce my monthly expenses?'].map((p) => (
                <button
                  key={p}
                  type="button"
                  onClick={() => ask(p)}
                  className="rounded-full border border-line bg-sunken/60 px-2.5 py-1 text-2xs text-ink-2 transition-colors hover:border-primary/40 hover:bg-primary-soft hover:text-primary-ink"
                >
                  {p}
                </button>
              ))}
            </div>
          </div>
        </div>
      </Card>

      {/* KPIs */}
      <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">
        <Stat
          label="Active goals"
          value={activeGoals.length}
          icon={Target}
          tone="primary"
          hint={`${completed} completed · ${attention.length} need attention`}
        />
        <Stat
          label="Weekly time for goals"
          value={timeFigure(cap, hours(cap.available))}
          icon={Clock}
          tone={cap.state !== 'ready' ? 'neutral' : cap.balance < 0 ? 'danger' : 'info'}
          hint={
            cap.state === 'loading'
              ? 'Calculating…'
              : cap.state === 'error'
                ? 'Calculation unavailable'
                : cap.balance < 0
                  ? `${hours(Math.abs(cap.balance))} short of goal needs`
                  : `${hours(cap.balance)} spare after goals`
          }
          footer={<Progress value={cap.committed} max={cap.capacity} label="Committed share of weekly capacity" size="sm" tone={cap.overCommitted ? 'danger' : 'primary'} />}
        />
        <Stat
          label="Monthly balance"
          value={budgetKnown ? money(b.remainingMonthlyBalance) : '—'}
          icon={Wallet}
          tone={!budgetKnown ? 'neutral' : b.remainingMonthlyBalance < ws.preferences.savingsTarget ? 'warning' : 'success'}
          hint={budgetKnown ? `Target ${money(ws.preferences.savingsTarget)} · ${b.source === 'server' ? 'server-calculated' : 'calculated'}` : 'Calculation unavailable'}
        />
        <Stat
          label="Active conflicts"
          value={c.status === 'loading' ? '…' : c.status === 'error' ? '—' : c.items.length}
          icon={c.items.length ? TriangleAlert : ShieldCheck}
          tone={c.items.length ? 'danger' : 'success'}
          hint={c.status === 'error' ? 'Detection unavailable' : `${high} high severity`}
        />
      </div>

      <div className="grid gap-6 lg:grid-cols-3">
        <div className="flex flex-col gap-6 lg:col-span-2">
          {/* Today */}
          <Card>
            <CardHeader
              icon={CalendarDays}
              title={`Today · ${DAY_NAMES[today]}`}
              description={`${hours(loads[today].minutes / 60)} scheduled${loads[today].overloaded ? ' · overloaded' : ''}`}
              actions={
                <TextLink href={hrefFor(`/schedule?view=day&day=${today}`)} className="text-xs">
                  Open day
                </TextLink>
              }
            />
            <CardBody className="pt-0">
              {ws.sectionErrors.events ? (
                <ErrorState compact message={ws.sectionErrors.events} onRetry={() => void ws.reload()} />
              ) : todayEvents.length ? (
                <ol className="grid gap-2">
                  {todayEvents.map((e) => {
                    const start = timeToMinutes(e.startTime);
                    const live = minutesNow >= start && minutesNow < start + e.durationMinutes;
                    const past = minutesNow >= start + e.durationMinutes;
                    return (
                      <li key={e.id}>
                        <a
                          href={hrefFor(`/schedule?event=${e.id}`)}
                          className={cn('flex items-center gap-3 rounded-lg border border-line px-3 py-2.5 transition-colors hover:bg-sunken', past && 'opacity-60')}
                        >
                          <span className={cn('h-8 w-1 rounded-full', e.eventType === 'FIXED' ? 'bg-primary' : 'bg-chart-2')} aria-hidden />
                          <span className="min-w-0 flex-1">
                            <span className="block truncate text-sm font-medium text-ink">{e.title}</span>
                            <span className="block text-xs text-ink-3">{timeRange(e.startTime, e.durationMinutes)} · {e.category}</span>
                          </span>
                          {live ? <Badge tone="success" dot>Now</Badge> : <Badge>{LABELS.eventType[e.eventType]}</Badge>}
                        </a>
                      </li>
                    );
                  })}
                </ol>
              ) : (
                <EmptyState
                  compact
                  icon={CalendarPlus}
                  title="Nothing scheduled today"
                  description={cap.state === 'ready' ? `${hours(cap.available)} of weekly time is free for your goals.` : 'Your free weekly time is being calculated.'}
                  action={<Button size="sm" onClick={() => quickAdd('event')}>Add commitment</Button>}
                />
              )}
              {upcoming.length > 0 && (
                <div className="mt-4 border-t border-line pt-3.5">
                  <p className="mb-2 text-2xs font-semibold tracking-wider text-ink-3 uppercase">Coming up</p>
                  <ul className="grid gap-1.5 sm:grid-cols-2">
                    {upcoming.map(({ e, inDays }) => (
                      <li key={e.id} className="flex items-center gap-2 text-xs">
                        <span className="w-16 shrink-0 font-medium text-ink-2">{inDays === 0 ? 'Later today' : inDays === 1 ? 'Tomorrow' : DAY_SHORT[e.dayOfWeek]}</span>
                        <span className="truncate text-ink">{e.title}</span>
                        <span className="ml-auto shrink-0 text-ink-3 tabular-nums">{timeRange(e.startTime, e.durationMinutes).split(' – ')[0]}</span>
                      </li>
                    ))}
                  </ul>
                </div>
              )}
            </CardBody>
          </Card>

          {/* Goals */}
          <Card>
            <CardHeader
              icon={Network}
              title="Goals in focus"
              description="Goals needing attention first, then by priority and target date."
              actions={
                <TextLink href={hrefFor('/life-map')} className="text-xs">
                  Life Map
                </TextLink>
              }
            />
            <CardBody className="pt-0">
              {ws.sectionErrors.goals ? (
                <ErrorState compact message={ws.sectionErrors.goals} onRetry={() => void ws.reload()} />
              ) : focusGoals.length ? (
                <ul className="divide-y divide-line">
                  {focusGoals.map((g) => (
                    <li key={g.id}>
                      <a href={hrefFor(`/life-map/${g.id}`)} className="-mx-2 flex items-center gap-4 rounded-md px-2 py-3 transition-colors hover:bg-sunken">
                        <div className="min-w-0 flex-1">
                          <div className="flex flex-wrap items-center gap-2">
                            <span className="truncate text-sm font-medium text-ink">{g.title}</span>
                            <HealthBadge goal={g} />
                          </div>
                          <p className="mt-0.5 text-xs text-ink-3">
                            {g.category} · {LABELS.priority[g.priority]} priority · due {dateLabel(g.targetDate)} ({relativeDays(g.targetDate)})
                          </p>
                        </div>
                        <div className="hidden w-32 shrink-0 sm:block">
                          <div className="mb-1 flex justify-between text-2xs text-ink-3">
                            <span>Progress</span>
                            <span className="font-medium text-ink tabular-nums">{percent(g.progressPercent)}</span>
                          </div>
                          <Progress value={g.progressPercent} label={`${g.title} progress`} size="sm" />
                        </div>
                      </a>
                    </li>
                  ))}
                </ul>
              ) : (
                <EmptyState
                  compact
                  icon={Target}
                  title={ws.goals.length ? 'All goals completed' : 'No goals yet'}
                  description={ws.goals.length ? 'Nice work. Set a new goal when you are ready.' : 'Goals drive your time balance, budget checks and conflicts.'}
                  action={<Button size="sm" variant="primary" onClick={() => quickAdd('goal')}>New goal</Button>}
                />
              )}
            </CardBody>
          </Card>

          {/* Week load */}
          <Card>
            <CardHeader
              icon={Clock}
              title="This week's load"
              description={`Scheduled hours per weekday. Days above ${DAILY_OVERLOAD_HOURS} h or with overlaps are flagged.`}
              actions={
                <TextLink href={hrefFor('/schedule')} className="text-xs">
                  Schedule
                </TextLink>
              }
            />
            <CardBody className="pt-1">
              <ColumnChart
                label="Scheduled hours per weekday"
                threshold={DAILY_OVERLOAD_HOURS}
                thresholdLabel={`${DAILY_OVERLOAD_HOURS} h`}
                onSelect={(k) => navigate(`/schedule?view=day&day=${k}`)}
                columns={loads.map((l) => ({
                  key: String(l.day),
                  label: DAY_SHORT[l.day],
                  value: l.minutes / 60,
                  display: hours(l.minutes / 60),
                  flagged: l.overloaded,
                  highlight: l.day === today,
                }))}
              />
            </CardBody>
          </Card>
        </div>

        <div className="flex flex-col gap-6">
          {/* Conflicts */}
          <Card>
            <CardHeader
              icon={TriangleAlert}
              title="Conflicts"
              description={c.source === 'server' ? 'Detected by the server' : 'Detected from demo data'}
              actions={
                <TextLink href={hrefFor('/conflicts')} className="text-xs">
                  View all
                </TextLink>
              }
            />
            <CardBody className="pt-0">
              {c.status === 'loading' ? (
                <div className="grid gap-2">
                  <Skeleton className="h-14" />
                  <Skeleton className="h-14" />
                </div>
              ) : c.status === 'error' ? (
                <ErrorState compact title="Conflict detection unavailable" message={c.error} onRetry={ws.refreshConflicts} />
              ) : c.items.length ? (
                <ul className="grid gap-2">
                  {c.items.slice(0, 3).map((x) => (
                    <li key={x.id}>
                      <a href={hrefFor(`/conflicts?focus=${encodeURIComponent(x.id)}`)} className="block rounded-lg border border-line p-3 transition-colors hover:bg-sunken">
                        <div className="flex items-start justify-between gap-2">
                          <span className="text-sm font-medium text-ink">{x.title}</span>
                          <SeverityBadge severity={x.severity} />
                        </div>
                        <p className="mt-1 line-clamp-2 text-xs text-ink-3">{x.explanation}</p>
                      </a>
                    </li>
                  ))}
                  {c.items.length > 3 && (
                    <li>
                      <Button variant="ghost" size="sm" block iconRight={ArrowRight} onClick={() => navigate('/conflicts')}>
                        {c.items.length - 3} more
                      </Button>
                    </li>
                  )}
                </ul>
              ) : (
                <EmptyState compact icon={CircleCheck} title="Your plan is clear" description="No time, budget, deadline or schedule conflicts were detected." />
              )}
            </CardBody>
          </Card>

          {/* Budget */}
          <Card>
            <CardHeader
              icon={Wallet}
              title="Money this month"
              actions={<SourceTag source={b.source === 'server' ? 'server-calculated' : 'calculated'} />}
            />
            <CardBody className="pt-0">
              {ws.sectionErrors.budget ? (
                <ErrorState compact message={ws.sectionErrors.budget} onRetry={() => void ws.reload()} />
              ) : b.incomeEntriesCount + b.expenseEntriesCount === 0 ? (
                <EmptyState compact icon={Wallet} title="No budget entries yet" description="Add income and expenses to see your monthly balance." action={<Button size="sm" onClick={() => quickAdd('income')}>Add income</Button>} />
              ) : (
                <div className="grid gap-4">
                  <dl className="grid grid-cols-3 gap-2 text-center">
                    <div className="rounded-lg bg-sunken/70 px-2 py-2.5">
                      <dt className="text-2xs text-ink-3">Income</dt>
                      <dd className="mt-0.5 text-sm font-semibold text-success tabular-nums">{money(b.totalMonthlyIncome)}</dd>
                    </div>
                    <div className="rounded-lg bg-sunken/70 px-2 py-2.5">
                      <dt className="text-2xs text-ink-3">Expenses</dt>
                      <dd className="mt-0.5 text-sm font-semibold text-danger tabular-nums">{money(b.totalMonthlyExpenses)}</dd>
                    </div>
                    <div className="rounded-lg bg-sunken/70 px-2 py-2.5">
                      <dt className="text-2xs text-ink-3">Balance</dt>
                      <dd className={cn('mt-0.5 text-sm font-semibold tabular-nums', b.remainingMonthlyBalance < 0 ? 'text-danger' : 'text-ink')}>{money(b.remainingMonthlyBalance)}</dd>
                    </div>
                  </dl>
                  <div>
                    <p className="mb-2 text-xs font-medium text-ink-2">Savings target</p>
                    <Meter
                      label="Monthly balance versus savings target"
                      value={b.remainingMonthlyBalance}
                      target={ws.preferences.savingsTarget}
                      valueLabel={`${money(b.remainingMonthlyBalance)} available`}
                      targetLabel={`Target ${money(ws.preferences.savingsTarget)}`}
                    />
                  </div>
                  {utilization !== undefined && (
                    <p className="text-xs text-ink-3">
                      Expenses use <span className="font-medium text-ink">{percent(utilization)}</span> of income.{' '}
                      <TextLink href={hrefFor('/budget')}>Open budget</TextLink>
                    </p>
                  )}
                </div>
              )}
            </CardBody>
          </Card>

          {/* What If */}
          <Card>
            <CardHeader
              icon={GitCompareArrows}
              title="Scenarios"
              description="Hypotheticals that never change your real data."
              actions={
                <TextLink href={hrefFor('/what-if')} className="text-xs">
                  What If?
                </TextLink>
              }
            />
            <CardBody className="pt-0">
              {ws.sectionErrors.scenarios ? (
                <ErrorState compact message={ws.sectionErrors.scenarios} onRetry={() => void ws.reload()} />
              ) : ws.scenarios.length ? (
                <ul className="grid gap-2">
                  {ws.scenarios.slice(0, 3).map((s) => {
                    // Until the server has answered, the baseline hours are placeholders: show no comparison at all
                    // rather than something like "Available time 0 h → 20 h".
                    const d = baselineKnown ? scenarioDeltas(s.modifications, ws.baseline) : { balance: 0, time: 0 };
                    return (
                      <li key={s.id}>
                        <a href={hrefFor(`/what-if/${s.id}`)} className="block rounded-lg border border-line p-3 transition-colors hover:bg-sunken">
                          <span className="block truncate text-sm font-medium text-ink">{s.name}</span>
                          <span className="mt-0.5 block truncate text-xs text-ink-3">{baselineKnown ? scenarioLabel(s, ws.baseline) : 'Calculating your current plan…'}</span>
                          <span className="mt-2 flex flex-wrap gap-1.5">
                            {Math.abs(d.balance) > 0.004 && (
                              <Badge tone={d.balance > 0 ? 'success' : 'danger'}>{money(d.balance, { signed: true })}/mo balance</Badge>
                            )}
                            {Math.abs(d.time) > 0.004 && <Badge tone={d.time > 0 ? 'success' : 'danger'}>{hours(d.time, { signed: true })}/wk time</Badge>}
                          </span>
                        </a>
                      </li>
                    );
                  })}
                </ul>
              ) : (
                <EmptyState
                  compact
                  icon={GitCompareArrows}
                  title="No scenarios yet"
                  description="Try a decision before you make it."
                  action={<Button size="sm" onClick={() => navigate('/what-if/new')}>New scenario</Button>}
                />
              )}
            </CardBody>
          </Card>
        </div>
      </div>
    </div>
  );
}
