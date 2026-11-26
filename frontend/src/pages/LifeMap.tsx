import { useMemo, useState } from 'react';
import {
  CalendarDays,
  CircleCheck,
  Clock,
  GitCompareArrows,
  Link2,
  List,
  Milestone,
  Network,
  Pencil,
  Plus,
  RotateCcw,
  Target,
  Trash2,
  TriangleAlert,
  Wallet,
} from 'lucide-react';
import { Badge, Button, Card, CardBody, CardHeader, cn, Heading, PageHeader, Progress, Stat, TextLink, Tooltip, TONE_DOT } from '@/components/ui/core';
import { Checkbox, Field, Input, SearchInput, Segmented, Select } from '@/components/ui/form';
import { EmptyState, ErrorState, SourceTag, useToast } from '@/components/ui/feedback';
import { ConfirmDialog, Drawer, Menu } from '@/components/ui/overlay';
import { DataTable, type Column } from '@/components/ui/table';
import { GoalStatusBadge, HealthBadge, PriorityBadge, SeverityBadge } from '@/components/domain/badges';
import { GoalFormDialog } from '@/components/domain/forms';
import { errorMessage } from '@/lib/api';
import { exactDiff, goalHealth, HEALTH_META, isActiveGoal, timeFigure, type GoalHealth } from '@/lib/calc';
import { DAY_SHORT, dateLabel, hours, LABELS, money, parseISODate, percent, relativeDays, timeRange } from '@/lib/format';
import type { Goal, GoalInput } from '@/lib/types';
import { hrefFor, useRouter } from '@/router';
import { useWorkspace } from '@/state/workspace';

type StatusFilter = 'all' | 'active' | 'attention' | 'completed';
type View = 'map' | 'list';
const PRIORITY_RANK: Record<string, number> = { HIGH: 0, MEDIUM: 1, LOW: 2 };

function toInput(g: Goal): GoalInput {
  const { id: _i, createdAt: _c, updatedAt: _u, ...rest } = g;
  return rest;
}

export function LifeMapPage() {
  const ws = useWorkspace();
  const { segments, navigate } = useRouter();
  const toast = useToast();
  const [view, setView] = useState<View>('map');
  const [query, setQuery] = useState('');
  const [status, setStatus] = useState<StatusFilter>('all');
  const [category, setCategory] = useState('all');
  const [editing, setEditing] = useState<Goal | null>(null);
  const [creating, setCreating] = useState(false);
  const [deleting, setDeleting] = useState<Goal | null>(null);

  const selectedId = segments[1];
  const selected = ws.goals.find((g) => g.id === selectedId);

  const categories = useMemo(() => Array.from(new Set(ws.goals.map((g) => g.category))).sort(), [ws.goals]);
  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return ws.goals.filter((g) => {
      if (q && !`${g.title} ${g.description} ${g.category}`.toLowerCase().includes(q)) return false;
      if (category !== 'all' && g.category !== category) return false;
      const h = goalHealth(g);
      if (status === 'active' && !isActiveGoal(g)) return false;
      if (status === 'completed' && isActiveGoal(g)) return false;
      if (status === 'attention' && !['overdue', 'at-risk'].includes(h)) return false;
      return true;
    });
  }, [ws.goals, query, status, category]);

  const counts = {
    all: ws.goals.length,
    active: ws.goals.filter(isActiveGoal).length,
    attention: ws.goals.filter((g) => ['overdue', 'at-risk'].includes(goalHealth(g))).length,
    completed: ws.goals.filter((g) => !isActiveGoal(g)).length,
  };

  const toggleComplete = async (g: Goal) => {
    const done = g.status === 'COMPLETED';
    try {
      await ws.updateGoal(g.id, { ...toInput(g), status: done ? 'IN_PROGRESS' : 'COMPLETED', progressPercent: done ? Math.min(g.progressPercent, 95) : 100 });
      toast({ tone: 'success', title: done ? 'Goal reopened' : 'Goal completed', description: g.title });
    } catch (e) {
      toast({ tone: 'danger', title: 'Could not update the goal', description: errorMessage(e) });
    }
  };

  const goalMenu = (g: Goal) => (
    <Menu
      label={`Actions for ${g.title}`}
      items={[
        { label: 'Open details', icon: Target, onSelect: () => navigate(`/life-map/${g.id}`) },
        { label: 'Edit', icon: Pencil, onSelect: () => setEditing(g) },
        { label: g.status === 'COMPLETED' ? 'Reopen goal' : 'Mark as completed', icon: g.status === 'COMPLETED' ? RotateCcw : CircleCheck, onSelect: () => void toggleComplete(g) },
        'separator',
        { label: 'Delete', icon: Trash2, tone: 'danger', onSelect: () => setDeleting(g) },
      ]}
    />
  );

  const columns: Column<Goal>[] = [
    {
      key: 'title',
      header: 'Goal',
      sortValue: (g) => g.title.toLowerCase(),
      cell: (g) => (
        <a href={hrefFor(`/life-map/${g.id}`)} className="group block min-w-48">
          <span className="block font-medium text-ink group-hover:text-primary-ink">{g.title}</span>
          <span className="block text-xs text-ink-3">{g.category}</span>
        </a>
      ),
    },
    { key: 'priority', header: 'Priority', sortValue: (g) => PRIORITY_RANK[g.priority], cell: (g) => <PriorityBadge priority={g.priority} />, hideBelow: 'lg' },
    { key: 'status', header: 'Status', sortValue: (g) => g.status, cell: (g) => <GoalStatusBadge status={g.status} /> },
    { key: 'health', header: 'Health', cell: (g) => <HealthBadge goal={g} />, hideBelow: 'lg' },
    {
      key: 'target',
      header: 'Target',
      sortValue: (g) => g.targetDate,
      cell: (g) => (
        <span className="whitespace-nowrap">
          {dateLabel(g.targetDate)}
          <span className="block text-2xs text-ink-3">{relativeDays(g.targetDate)}</span>
        </span>
      ),
    },
    {
      key: 'progress',
      header: 'Progress',
      sortValue: (g) => g.progressPercent,
      cell: (g) => (
        <div className="flex w-32 items-center gap-2">
          <Progress value={g.progressPercent} label={`${g.title} progress`} size="sm" tone={g.status === 'COMPLETED' ? 'success' : 'primary'} />
          <span className="w-9 text-right text-xs tabular-nums">{percent(g.progressPercent)}</span>
        </div>
      ),
    },
    { key: 'hours', header: 'h / week', align: 'right', sortValue: (g) => g.requiredWeeklyHours, cell: (g) => hours(g.requiredWeeklyHours), hideBelow: 'lg' },
    { key: 'budget', header: 'Budget', align: 'right', sortValue: (g) => g.estimatedBudget, cell: (g) => money(g.estimatedBudget), hideBelow: 'lg' },
    { key: 'actions', header: '', align: 'right', cell: goalMenu },
  ];

  return (
    <div className="flex flex-col gap-6">
      <PageHeader
        eyebrow="Goals & relationships"
        title="Life Map"
        description="See your goals on a timeline, what needs attention, and which goals compete for the same time and money."
        meta={<SourceTag source={ws.mode === 'demo' ? 'demo' : 'server'} />}
        actions={
          <Button variant="primary" icon={Plus} onClick={() => setCreating(true)}>
            New goal
          </Button>
        }
      />

      <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        <Stat label="Active goals" value={counts.active} icon={Target} tone="primary" hint={`${counts.all} total`} />
        <Stat label="Needs attention" value={counts.attention} icon={TriangleAlert} tone={counts.attention ? 'warning' : 'success'} hint="Overdue or close to deadline" />
        <Stat label="Completed" value={counts.completed} icon={CircleCheck} tone="success" hint={counts.all ? `${percent((counts.completed / counts.all) * 100)} of all goals` : 'No goals yet'} />
        <Stat
          label="Weekly hours needed"
          value={timeFigure(ws.capacity, hours(ws.capacity.required))}
          icon={Clock}
          tone={ws.capacity.state !== 'ready' ? 'neutral' : ws.capacity.balance < 0 ? 'danger' : 'info'}
          hint={ws.capacity.state === 'ready' ? `${hours(ws.capacity.available)} available after commitments` : ws.capacity.state === 'loading' ? 'Calculating…' : 'Calculation unavailable'}
        />
      </div>

      {ws.sectionErrors.goals ? (
        <Card>
          <ErrorState message={ws.sectionErrors.goals} onRetry={() => void ws.reload()} />
        </Card>
      ) : (
        <Card>
          <div className="flex flex-col gap-3 border-b border-line p-4 xl:flex-row xl:items-center">
            <Segmented
              label="View"
              value={view}
              onChange={setView}
              options={[
                { value: 'map', label: <><Network className="size-4" aria-hidden /> Map</> },
                { value: 'list', label: <><List className="size-4" aria-hidden /> List</> },
              ]}
            />
            <div className="flex flex-1 flex-col gap-3 sm:flex-row sm:items-center xl:justify-end">
              <Segmented
                label="Filter by status"
                size="sm"
                value={status}
                onChange={setStatus}
                options={[
                  { value: 'all', label: 'All', count: counts.all },
                  { value: 'active', label: 'Active', count: counts.active },
                  { value: 'attention', label: 'Attention', count: counts.attention },
                  { value: 'completed', label: 'Done', count: counts.completed },
                ]}
              />
              <div className="grid grid-cols-2 gap-2 sm:flex">
                <Select
                  aria-label="Filter by category"
                  value={category}
                  onChange={(e) => setCategory(e.target.value)}
                  options={[{ value: 'all', label: 'All categories' }, ...categories.map((c) => ({ value: c, label: c }))]}
                  className="sm:w-44"
                />
                <SearchInput value={query} onChange={setQuery} label="Search goals" placeholder="Search goals" className="sm:w-52" />
              </div>
            </div>
          </div>
          {ws.goals.length === 0 ? (
            <EmptyState
              icon={Target}
              title="Start your Life Map"
              description="Add your first goal. Its weekly hours and budget are checked against your schedule and finances automatically."
              action={
                <Button variant="primary" icon={Plus} onClick={() => setCreating(true)}>
                  New goal
                </Button>
              }
            />
          ) : filtered.length === 0 ? (
            <EmptyState
              icon={Target}
              title="No goals match these filters"
              action={
                <Button
                  onClick={() => {
                    setQuery('');
                    setStatus('all');
                    setCategory('all');
                  }}
                >
                  Clear filters
                </Button>
              }
            />
          ) : view === 'map' ? (
            <GoalTimeline goals={filtered} onOpen={(g) => navigate(`/life-map/${g.id}`)} />
          ) : (
            <DataTable
              rows={filtered}
              columns={columns}
              rowKey={(g) => g.id}
              caption="Goals"
              initialSort={{ key: 'target', dir: 'asc' }}
              mobileRow={(g) => (
                <div className="flex items-start gap-3">
                  <a href={hrefFor(`/life-map/${g.id}`)} className="min-w-0 flex-1">
                    <span className="block font-medium text-ink">{g.title}</span>
                    <span className="mt-0.5 block text-xs text-ink-3">
                      {g.category} · due {dateLabel(g.targetDate)}
                    </span>
                    <span className="mt-2 flex flex-wrap gap-1.5">
                      <GoalStatusBadge status={g.status} />
                      <HealthBadge goal={g} />
                    </span>
                    <span className="mt-2.5 flex items-center gap-2">
                      <Progress value={g.progressPercent} label={`${g.title} progress`} size="sm" />
                      <span className="text-xs tabular-nums">{percent(g.progressPercent)}</span>
                    </span>
                  </a>
                  {goalMenu(g)}
                </div>
              )}
            />
          )}
        </Card>
      )}

      {ws.goals.length > 0 && <Relationships goals={ws.goals} />}

      <GoalFormDialog open={creating} onClose={() => setCreating(false)} onSaved={(g) => navigate(`/life-map/${g.id}`)} />
      <GoalFormDialog open={Boolean(editing)} goal={editing ?? undefined} onClose={() => setEditing(null)} />
      <ConfirmDialog
        open={Boolean(deleting)}
        onClose={() => setDeleting(null)}
        title={`Delete "${deleting?.title}"?`}
        description={ws.mode === 'demo' ? 'The goal is removed from the demo workspace.' : 'The goal is permanently removed from your account. This cannot be undone.'}
        confirmLabel="Delete goal"
        onConfirm={async () => {
          if (!deleting) return;
          await ws.deleteGoal(deleting.id);
          if (selectedId === deleting.id) navigate('/life-map');
          toast({ tone: 'success', title: 'Goal deleted', description: deleting.title });
        }}
      />
      <GoalDetail
        goal={selected}
        missing={Boolean(selectedId) && !selected}
        onClose={() => navigate('/life-map')}
        onEdit={(g) => setEditing(g)}
        onDelete={(g) => setDeleting(g)}
        onToggleComplete={toggleComplete}
      />
    </div>
  );
}

/* ---------------- Timeline ---------------- */

const HEALTH_ORDER: GoalHealth[] = ['overdue', 'at-risk', 'on-track', 'on-hold', 'completed'];

function GoalTimeline({ goals, onOpen }: { goals: Goal[]; onOpen: (g: Goal) => void }) {
  const now = new Date();
  const dated = goals.filter((g) => g.targetDate);
  const times = dated.map((g) => parseISODate(g.targetDate).getTime());
  const start = new Date(Math.min(now.getTime(), ...times));
  start.setDate(1);
  start.setMonth(start.getMonth() - 1);
  const end = new Date(Math.max(now.getTime(), ...times));
  end.setMonth(end.getMonth() + 2, 1);
  const span = end.getTime() - start.getTime();
  const pos = (t: number) => ((t - start.getTime()) / span) * 100;
  const months: Date[] = [];
  for (let d = new Date(start); d < end; d.setMonth(d.getMonth() + 1)) months.push(new Date(d));
  const tickEvery = months.length > 24 ? 3 : months.length > 12 ? 2 : 1;

  const lanes = Array.from(new Set(dated.map((g) => g.category))).sort();
  const laneRows = lanes.map((cat) => {
    const items = dated.filter((g) => g.category === cat).sort((a, b) => a.targetDate.localeCompare(b.targetDate));
    const rows: number[] = [];
    const placed = items.map((g) => {
      const x = pos(parseISODate(g.targetDate).getTime());
      let row = rows.findIndex((lastX) => x - lastX > 22);
      if (row === -1) {
        row = rows.length;
        rows.push(x);
      } else rows[row] = x;
      return { g, x, row };
    });
    return { cat, placed, rowCount: Math.max(1, rows.length) };
  });

  // Mobile: grouped by quarter
  const byQuarter = useMemo(() => {
    const map = new Map<string, Goal[]>();
    [...dated].sort((a, b) => a.targetDate.localeCompare(b.targetDate)).forEach((g) => {
      const d = parseISODate(g.targetDate);
      const key = `Q${Math.floor(d.getMonth() / 3) + 1} ${d.getFullYear()}`;
      map.set(key, [...(map.get(key) ?? []), g]);
    });
    return Array.from(map.entries());
  }, [dated]);

  return (
    <div className="p-4 sm:p-5">
      <div className="mb-4 flex flex-wrap items-center gap-x-4 gap-y-1.5" aria-label="Legend">
        {HEALTH_ORDER.map((h) => (
          <Tooltip key={h} content={HEALTH_META[h].rule}>
            <span tabIndex={0} className="flex cursor-help items-center gap-1.5 text-xs text-ink-3">
              <span className={cn('size-2.5 rounded-full', TONE_DOT[HEALTH_META[h].tone])} aria-hidden />
              {HEALTH_META[h].label}
            </span>
          </Tooltip>
        ))}
      </div>

      {/* Desktop timeline */}
      <div className="hidden md:block">
        <div className="relative ml-36">
          <div className="relative h-6 border-b border-line">
            {months.map((m, i) =>
              i % tickEvery === 0 ? (
                <span key={m.toISOString()} className="absolute top-0 -translate-x-1/2 text-2xs whitespace-nowrap text-ink-3" style={{ left: `${pos(m.getTime())}%` }}>
                  {m.toLocaleDateString('en-US', { month: 'short', year: m.getMonth() === 0 || i === 0 ? '2-digit' : undefined })}
                </span>
              ) : null,
            )}
          </div>
        </div>
        <div className="relative">
          <div className="pointer-events-none absolute inset-y-0 right-0 left-36">
            {months.map((m, i) => (i % tickEvery === 0 ? <span key={m.toISOString()} className="absolute inset-y-0 border-l border-line/60" style={{ left: `${pos(m.getTime())}%` }} /> : null))}
            <span className="absolute inset-y-0 z-10 border-l-2 border-primary" style={{ left: `${pos(now.getTime())}%` }}>
              <span className="absolute -top-0.5 left-1 rounded bg-primary px-1 text-2xs font-medium text-on-primary">Today</span>
            </span>
          </div>
          {laneRows.map(({ cat, placed, rowCount }) => (
            <div key={cat} className="flex border-b border-line last:border-b-0">
              <div className="flex w-36 shrink-0 items-center py-3 pr-3">
                <span className="truncate text-xs font-semibold text-ink-2">{cat}</span>
              </div>
              <div className="relative flex-1" style={{ height: `${rowCount * 3.5 + 1.25}rem` }}>
                {placed.map(({ g, x, row }) => {
                  const h = HEALTH_META[goalHealth(g)];
                  return (
                    <button
                      key={g.id}
                      type="button"
                      onClick={() => onOpen(g)}
                      className={cn(
                        'group absolute z-20 flex w-max max-w-56 items-center gap-2 rounded-lg border bg-surface py-1.5 pr-2.5 pl-2 text-left shadow-card transition-shadow hover:shadow-pop',
                        g.status === 'COMPLETED' ? 'border-line opacity-75' : 'border-line-strong',
                        x < 20 ? 'translate-x-0' : '-translate-x-full',
                      )}
                      style={{ left: `${x}%`, top: `${row * 3.5 + 0.625}rem` }}
                      aria-label={`${g.title}, ${h.label}, due ${dateLabel(g.targetDate)}, ${percent(g.progressPercent)} complete`}
                    >
                      <span className={cn('size-2.5 shrink-0 rounded-full', TONE_DOT[h.tone])} aria-hidden />
                      <span className="min-w-0">
                        <span className="block truncate text-xs font-medium text-ink group-hover:text-primary-ink">{g.title}</span>
                        <span className="mt-1 flex items-center gap-1.5">
                          <span className="h-1 w-14 overflow-hidden rounded-full bg-sunken">
                            <span className={cn('block h-full rounded-full', g.status === 'COMPLETED' ? 'bg-success' : 'bg-primary')} style={{ width: `${g.progressPercent}%` }} />
                          </span>
                          <span className="text-2xs text-ink-3 tabular-nums">{dateLabel(g.targetDate, 'month')}</span>
                        </span>
                      </span>
                    </button>
                  );
                })}
              </div>
            </div>
          ))}
        </div>
        <p className="mt-3 text-2xs text-ink-3">Each card is anchored to its target date.</p>
      </div>

      {/* Mobile list grouped by quarter */}
      <ol className="grid gap-5 md:hidden">
        {byQuarter.map(([quarter, list]) => (
          <li key={quarter}>
            <p className="mb-2 text-2xs font-semibold tracking-wider text-ink-3 uppercase">{quarter}</p>
            <ul className="grid gap-2 border-l-2 border-line pl-3">
              {list.map((g) => {
                const h = HEALTH_META[goalHealth(g)];
                return (
                  <li key={g.id}>
                    <button type="button" onClick={() => onOpen(g)} className="flex w-full items-center gap-3 rounded-lg border border-line bg-surface p-3 text-left">
                      <span className={cn('size-2.5 shrink-0 rounded-full', TONE_DOT[h.tone])} aria-hidden />
                      <span className="min-w-0 flex-1">
                        <span className="block truncate text-sm font-medium text-ink">{g.title}</span>
                        <span className="block text-xs text-ink-3">
                          {g.category} · {dateLabel(g.targetDate)} · {h.label}
                        </span>
                      </span>
                      <span className="text-xs font-medium tabular-nums">{percent(g.progressPercent)}</span>
                    </button>
                  </li>
                );
              })}
            </ul>
          </li>
        ))}
      </ol>
    </div>
  );
}

/* ---------------- Relationships ---------------- */

function Relationships({ goals }: { goals: Goal[] }) {
  const ws = useWorkspace();
  const timeGoals = goals.filter((g) => isActiveGoal(g) && g.requiredWeeklyHours > 0).sort((a, b) => b.requiredWeeklyHours - a.requiredWeeklyHours);
  const moneyGoals = goals.filter((g) => (g.status === 'PLANNING' || g.status === 'IN_PROGRESS') && g.estimatedBudget > 0).sort((a, b) => b.estimatedBudget - a.estimatedBudget);
  // Totals and the funding verdict come from the same plan result as the Conflict Center (no local re-derivation).
  const metrics = ws.plan.evaluation?.baseline;
  const ready = ws.capacity.state === 'ready' && metrics !== undefined;
  const goalBudget = metrics?.activeGoalBudget ?? 0;
  const monthlyBalance = metrics?.monthlyBalance ?? 0;
  const timeShort = ready && ws.capacity.balance < 0;
  const moneyShort = ready && ws.conflicts.items.some((x) => x.type === 'GOAL_BUDGET_EXCEEDS_AVAILABLE');
  const pendingText = ws.capacity.state === 'loading' ? 'Calculating…' : 'Calculation unavailable';

  return (
    <div className="grid gap-6 lg:grid-cols-3">
      <Card className="lg:col-span-2">
        <CardHeader icon={Link2} title="Shared-resource links" description="Goals are linked when they draw on the same weekly hours or the same monthly balance." />
        <CardBody className="grid gap-5 pt-1 sm:grid-cols-2">
          <ResourceGroup
            icon={Clock}
            title="Competing for time"
            status={!ready ? pendingText : timeShort ? `${hours(Math.abs(ws.capacity.balance))} over available` : `${hours(ws.capacity.balance)} to spare`}
            tone={!ready ? 'neutral' : timeShort ? 'danger' : 'success'}
            total={ws.capacity.required}
            capacity={ws.capacity.available}
            items={timeGoals.map((g) => ({ id: g.id, label: g.title, value: g.requiredWeeklyHours, display: `${hours(g.requiredWeeklyHours)}/wk` }))}
            empty="No active goals need weekly time."
          />
          <ResourceGroup
            icon={Wallet}
            title="Competing for money"
            status={!ready ? pendingText : moneyShort ? `${money(exactDiff(goalBudget, monthlyBalance))} over monthly balance` : 'Within one month of balance'}
            tone={!ready ? 'neutral' : moneyShort ? 'danger' : 'success'}
            total={goalBudget}
            capacity={Math.max(0, monthlyBalance)}
            items={moneyGoals.map((g) => ({ id: g.id, label: g.title, value: g.estimatedBudget, display: money(g.estimatedBudget) }))}
            empty="No planning or in-progress goals have a budget."
          />
        </CardBody>
      </Card>
      <Card>
        <CardHeader icon={Milestone} title="Milestones & dependencies" description={`${ws.mode === 'demo' ? 'Stored in this browser (demo workspace)' : 'Stored in your account'} with circular-dependency protection.`} />
        <CardBody className="grid gap-3 pt-1 text-xs">
          {goals.some((g) => (g.dependencies?.length ?? 0) > 0) ? (
            <ul className="grid gap-2">
              {goals.flatMap((g) =>
                (g.dependencies ?? []).map((dep) => {
                  const blocked = dep.dependsOnStatus !== 'COMPLETED';
                  return (
                    <li key={dep.id} className="rounded-lg border border-line bg-sunken/50 p-2.5">
                      <div className="flex items-center justify-between gap-2">
                        <a href={hrefFor(`/life-map/${g.id}`)} className="truncate font-medium text-ink hover:text-primary-ink">
                          {g.title}
                        </a>
                        <Badge tone={blocked ? 'warning' : 'success'}>{blocked ? 'Blocked' : 'Ready'}</Badge>
                      </div>
                      <p className="mt-1 text-ink-3">
                        Depends on:{' '}
                        <a href={hrefFor(`/life-map/${dep.dependsOnGoalId}`)} className="font-medium text-ink-2 hover:underline">
                          {dep.dependsOnTitle}
                        </a>
                      </p>
                    </li>
                  );
                }),
              )}
            </ul>
          ) : (
            <p className="text-ink-3">No explicit dependencies added yet. Open any goal to add milestones or prerequisites.</p>
          )}
          <p className="text-2xs text-ink-3">
            Total milestones completed:{' '}
            <span className="font-medium text-ink">
              {goals.reduce((s, g) => s + (g.milestones ?? []).filter((m) => m.completed).length, 0)} / {goals.reduce((s, g) => s + (g.milestones ?? []).length, 0)}
            </span>
          </p>
        </CardBody>
      </Card>
    </div>
  );
}

function ResourceGroup({
  icon: Icon,
  title,
  status,
  tone,
  items,
  total,
  capacity,
  empty,
}: {
  icon: typeof Clock;
  title: string;
  status: string;
  tone: 'danger' | 'success' | 'neutral';
  items: { id: string; label: string; value: number; display: string }[];
  total: number;
  capacity: number;
  empty: string;
}) {
  const base = Math.max(total, capacity, 1);
  return (
    <div>
      <div className="mb-2.5 flex items-center justify-between gap-2">
        <span className="flex items-center gap-1.5 text-sm font-medium text-ink">
          <Icon className="size-4 text-ink-3" aria-hidden />
          {title}
        </span>
        <Badge tone={tone}>{status}</Badge>
      </div>
      {items.length ? (
        <>
          <div className="relative mb-3 flex h-2.5 overflow-hidden rounded-full bg-sunken" role="img" aria-label={`${title}: total ${total} against ${capacity} available`}>
            {items.map((i, idx) => (
              <span key={i.id} className={cn('h-full border-r border-surface', ['bg-chart-1', 'bg-chart-2', 'bg-chart-3', 'bg-chart-4', 'bg-chart-5', 'bg-chart-6'][idx % 6])} style={{ width: `${(i.value / base) * 100}%` }} />
            ))}
            <span className="absolute inset-y-0 w-0.5 bg-ink" style={{ left: `${Math.min(100, (capacity / base) * 100)}%` }} aria-hidden />
          </div>
          <ul className="grid gap-1.5">
            {items.map((i, idx) => (
              <li key={i.id} className="flex items-center gap-2 text-xs">
                <span className={cn('size-2 shrink-0 rounded-sm', ['bg-chart-1', 'bg-chart-2', 'bg-chart-3', 'bg-chart-4', 'bg-chart-5', 'bg-chart-6'][idx % 6])} aria-hidden />
                <a href={hrefFor(`/life-map/${i.id}`)} className="min-w-0 flex-1 truncate text-ink-2 hover:text-primary-ink hover:underline">
                  {i.label}
                </a>
                <span className="font-medium text-ink tabular-nums">{i.display}</span>
              </li>
            ))}
          </ul>
          <p className="mt-2 text-2xs text-ink-3">The black marker shows what is available.</p>
        </>
      ) : (
        <p className="text-xs text-ink-3">{empty}</p>
      )}
    </div>
  );
}

/* ---------------- Detail drawer ---------------- */

function GoalDetail({
  goal,
  missing,
  onClose,
  onEdit,
  onDelete,
  onToggleComplete,
}: {
  goal?: Goal;
  missing: boolean;
  onClose: () => void;
  onEdit: (g: Goal) => void;
  onDelete: (g: Goal) => void;
  onToggleComplete: (g: Goal) => Promise<void>;
}) {
  const ws = useWorkspace();
  const toast = useToast();
  const [progress, setProgress] = useState<number | null>(null);
  const [saving, setSaving] = useState(false);
  const open = Boolean(goal) || missing;

  if (!goal) {
    return (
      <Drawer open={open} onClose={onClose} title="Goal not found">
        <ErrorState title="This goal no longer exists" message="It may have been deleted." />
      </Drawer>
    );
  }

  const value = progress ?? goal.progressPercent;
  const related = ws.conflicts.items.filter(
    (c) =>
      c.affectedItems.includes(`goal:${goal.id}`) ||
      (c.type === 'TIME_DEFICIT' && isActiveGoal(goal) && goal.requiredWeeklyHours > 0) ||
      (c.type === 'GOAL_BUDGET_EXCEEDS_AVAILABLE' && (goal.status === 'PLANNING' || goal.status === 'IN_PROGRESS') && goal.estimatedBudget > 0),
  );
  const sameCategoryEvents = ws.events.filter((e) => e.category.toLowerCase() === goal.category.toLowerCase());
  // Only meaningful once the weekly time is a real result; while it is loading or failed `available` is a 0 placeholder.
  const timeShare = ws.capacity.state === 'ready' && ws.capacity.available > 0 ? (goal.requiredWeeklyHours / ws.capacity.available) * 100 : undefined;
  const budgetShare = ws.budget.source !== 'unavailable' && ws.budget.remainingMonthlyBalance > 0 ? (goal.estimatedBudget / ws.budget.remainingMonthlyBalance) * 100 : undefined;

  const saveProgress = async () => {
    setSaving(true);
    try {
      await ws.updateGoal(goal.id, { ...toInput(goal), progressPercent: value, status: value === 100 ? 'COMPLETED' : goal.status === 'PLANNING' && value > 0 ? 'IN_PROGRESS' : goal.status });
      toast({ tone: 'success', title: 'Progress saved', description: `${goal.title}: ${value}%` });
      setProgress(null);
    } catch (e) {
      toast({ tone: 'danger', title: 'Progress not saved', description: errorMessage(e) });
    } finally {
      setSaving(false);
    }
  };

  return (
    <Drawer
      open={open}
      onClose={() => {
        setProgress(null);
        onClose();
      }}
      title={goal.title}
      width="lg"
      headerExtra={<p className="mt-0.5 text-xs text-ink-3">{goal.category}</p>}
      footer={
        <>
          <Button variant="danger-ghost" icon={Trash2} onClick={() => onDelete(goal)} className="mr-auto">
            Delete
          </Button>
          <Button icon={goal.status === 'COMPLETED' ? RotateCcw : CircleCheck} onClick={() => void onToggleComplete(goal)}>
            {goal.status === 'COMPLETED' ? 'Reopen' : 'Mark complete'}
          </Button>
          <Button variant="primary" icon={Pencil} onClick={() => onEdit(goal)}>
            Edit
          </Button>
        </>
      }
    >
      <div className="grid gap-6 p-5">
        <div className="flex flex-wrap gap-1.5">
          <GoalStatusBadge status={goal.status} />
          <PriorityBadge priority={goal.priority} />
          <HealthBadge goal={goal} />
        </div>
        {goal.description && <p className="text-sm whitespace-pre-line text-ink-2">{goal.description}</p>}

        <dl className="grid grid-cols-2 gap-3">
          <DetailItem icon={CalendarDays} label="Target date" value={dateLabel(goal.targetDate)} hint={relativeDays(goal.targetDate)} />
          <DetailItem icon={Clock} label="Weekly hours" value={hours(goal.requiredWeeklyHours)} hint={timeShare !== undefined ? `${percent(timeShare)} of available time` : 'No time available'} />
          <DetailItem icon={Wallet} label="Estimated budget" value={money(goal.estimatedBudget)} hint={budgetShare !== undefined && goal.estimatedBudget > 0 ? `${percent(budgetShare)} of monthly balance` : goal.estimatedBudget ? 'No positive balance' : 'No money needed'} />
          <DetailItem icon={Target} label="Priority" value={LABELS.priority[goal.priority]} />
        </dl>

        <section aria-labelledby="goal-progress">
          <div className="mb-2 flex items-center justify-between">
            <Heading level={3} id="goal-progress">
              Progress
            </Heading>
            <span className="text-sm font-semibold tabular-nums">{value}%</span>
          </div>
          <input
            type="range"
            min={0}
            max={100}
            step={5}
            value={value}
            aria-label="Goal progress"
            onChange={(e) => setProgress(Number(e.target.value))}
            className="w-full cursor-pointer"
            disabled={saving}
          />
          {progress !== null && progress !== goal.progressPercent && (
            <div className="mt-2 flex justify-end gap-2">
              <Button size="sm" variant="ghost" onClick={() => setProgress(null)}>
                Cancel
              </Button>
              <Button size="sm" variant="primary" loading={saving} onClick={saveProgress}>
                Save progress
              </Button>
            </div>
          )}
        </section>

        <section aria-labelledby="goal-conflicts">
          <Heading level={3} id="goal-conflicts" className="mb-2">
            Related conflicts
          </Heading>
          {related.length ? (
            <ul className="grid gap-2">
              {related.map((c) => (
                <li key={c.id}>
                  <a href={hrefFor(`/conflicts?focus=${encodeURIComponent(c.id)}`)} className="block rounded-lg border border-line p-3 hover:bg-sunken">
                    <span className="flex items-center justify-between gap-2">
                      <span className="text-sm font-medium text-ink">{c.title}</span>
                      <SeverityBadge severity={c.severity} />
                    </span>
                    <span className="mt-1 block text-xs text-ink-3">{c.explanation}</span>
                  </a>
                </li>
              ))}
            </ul>
          ) : (
            <p className="text-xs text-ink-3">This goal isn't part of any detected conflict.</p>
          )}
        </section>

        <section aria-labelledby="goal-events">
          <Heading level={3} id="goal-events" className="mb-1">
            Commitments in "{goal.category}"
          </Heading>
          <p className="mb-2 text-2xs text-ink-3">Matched by category. Commitments can't be linked to a specific goal yet.</p>
          {sameCategoryEvents.length ? (
            <ul className="grid gap-1.5">
              {sameCategoryEvents.map((e) => (
                <li key={e.id}>
                  <a href={hrefFor(`/schedule?event=${e.id}`)} className="flex items-center gap-2 rounded-md px-2 py-1.5 text-sm hover:bg-sunken">
                    <span className="w-9 text-xs font-medium text-ink-3">{DAY_SHORT[e.dayOfWeek]}</span>
                    <span className="flex-1 truncate text-ink">{e.title}</span>
                    <span className="text-xs text-ink-3">{timeRange(e.startTime, e.durationMinutes)}</span>
                  </a>
                </li>
              ))}
            </ul>
          ) : (
            <p className="text-xs text-ink-3">No commitments share this category.</p>
          )}
        </section>

        <GoalMilestonesAndDependencies goal={goal} />

        <div className="flex flex-wrap gap-2">
          <Button size="sm" icon={GitCompareArrows} onClick={() => (window.location.hash = '/what-if/new?preset=REQUIRED_GOAL_HOURS')}>
            Simulate changing goal time
          </Button>
          <TextLink href={hrefFor('/conflicts')} className="self-center text-xs">
            Open Conflict Center
          </TextLink>
        </div>
      </div>
    </Drawer>
  );
}

function DetailItem({ icon: Icon, label, value, hint }: { icon: typeof Clock; label: string; value: string; hint?: string }) {
  return (
    <div className="rounded-lg border border-line bg-sunken/50 p-3">
      <dt className="flex items-center gap-1.5 text-2xs font-medium text-ink-3">
        <Icon className="size-3.5" aria-hidden />
        {label}
      </dt>
      <dd className="mt-1 text-sm font-semibold text-ink">{value}</dd>
      {hint && <dd className="text-2xs text-ink-3">{hint}</dd>}
    </div>
  );
}

function GoalMilestonesAndDependencies({ goal }: { goal: Goal }) {
  const ws = useWorkspace();
  const toast = useToast();
  const [msTitle, setMsTitle] = useState('');
  const [msDate, setMsDate] = useState('');
  const [depTarget, setDepTarget] = useState('');
  const [busy, setBusy] = useState(false);

  const milestones = goal.milestones ?? [];
  const dependencies = goal.dependencies ?? [];
  const candidates = ws.goals.filter((g) => g.id !== goal.id && !dependencies.some((d) => d.dependsOnGoalId === g.id));

  const addMs = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!msTitle.trim()) return;
    setBusy(true);
    try {
      await ws.createMilestone(goal.id, { title: msTitle.trim(), targetDate: msDate || undefined, completed: false, sortOrder: milestones.length });
      setMsTitle('');
      setMsDate('');
      toast({ tone: 'success', title: 'Milestone added' });
    } catch (err) {
      toast({ tone: 'danger', title: 'Could not add milestone', description: errorMessage(err) });
    } finally {
      setBusy(false);
    }
  };

  const toggleMs = async (m: NonNullable<Goal['milestones']>[number]) => {
    try {
      await ws.updateMilestone(goal.id, m.id, { title: m.title, targetDate: m.targetDate, completed: !m.completed, sortOrder: m.sortOrder });
    } catch (err) {
      toast({ tone: 'danger', title: 'Could not update milestone', description: errorMessage(err) });
    }
  };

  const removeMs = async (id: string) => {
    try {
      await ws.deleteMilestone(goal.id, id);
      toast({ tone: 'success', title: 'Milestone deleted' });
    } catch (err) {
      toast({ tone: 'danger', title: 'Could not delete milestone', description: errorMessage(err) });
    }
  };

  const addDep = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!depTarget) return;
    setBusy(true);
    try {
      await ws.addDependency(goal.id, depTarget);
      setDepTarget('');
      toast({ tone: 'success', title: 'Prerequisite linked' });
    } catch (err) {
      toast({ tone: 'danger', title: 'Dependency rejected', description: errorMessage(err) });
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="grid gap-5">
      <section aria-labelledby="goal-ms" className="rounded-lg border border-line p-4">
        <div className="mb-3 flex items-center justify-between">
          <Heading level={3} id="goal-ms" className="flex items-center gap-1.5">
            <Milestone className="size-4 text-ink-3" aria-hidden /> Milestones ({milestones.filter((m) => m.completed).length}/{milestones.length})
          </Heading>
          <span className="text-2xs text-ink-3">Updates goal progress automatically</span>
        </div>
        {milestones.length > 0 ? (
          <ul className="mb-3 grid gap-2">
            {milestones.map((m) => (
              <li key={m.id} className="flex items-center justify-between gap-2 rounded-md bg-sunken/60 px-3 py-2 text-xs">
                <Checkbox
                  checked={m.completed}
                  onChange={() => void toggleMs(m)}
                  label={<span className={cn(m.completed && 'line-through text-ink-3')}>{m.title}</span>}
                  description={m.targetDate ? `Target ${dateLabel(m.targetDate)}` : undefined}
                />
                <Button size="sm" variant="danger-ghost" onClick={() => void removeMs(m.id)}>
                  Remove
                </Button>
              </li>
            ))}
          </ul>
        ) : (
          <p className="mb-3 text-xs text-ink-3">No milestones yet. Add checkpoints to break this goal into steps.</p>
        )}
        <form onSubmit={addMs} className="grid gap-2 sm:grid-cols-[1fr_10rem_auto]">
          <Input value={msTitle} onChange={(e) => setMsTitle(e.target.value)} placeholder="New milestone title" maxLength={200} aria-label="Milestone title" />
          <Input type="date" value={msDate} onChange={(e) => setMsDate(e.target.value)} aria-label="Milestone target date" />
          <Button type="submit" size="sm" variant="primary" disabled={!msTitle.trim() || busy}>
            Add milestone
          </Button>
        </form>
      </section>

      <section aria-labelledby="goal-deps" className="rounded-lg border border-line p-4">
        <Heading level={3} id="goal-deps" className="mb-2 flex items-center gap-1.5">
          <Link2 className="size-4 text-ink-3" aria-hidden /> Goal dependencies ({dependencies.length})
        </Heading>
        {dependencies.length > 0 ? (
          <ul className="mb-3 grid gap-2">
            {dependencies.map((d) => (
              <li key={d.id} className="flex items-center justify-between gap-2 rounded-md bg-sunken/60 px-3 py-2 text-xs">
                <div>
                  <a href={hrefFor(`/life-map/${d.dependsOnGoalId}`)} className="font-medium text-ink hover:text-primary-ink hover:underline">
                    {d.dependsOnTitle}
                  </a>
                  <span className="ml-2 text-ink-3">({LABELS.status[d.dependsOnStatus] ?? d.dependsOnStatus})</span>
                </div>
                <Button size="sm" variant="danger-ghost" onClick={() => void ws.removeDependency(goal.id, d.id)}>
                  Unlink
                </Button>
              </li>
            ))}
          </ul>
        ) : (
          <p className="mb-3 text-xs text-ink-3">This goal does not depend on any prerequisite goal.</p>
        )}
        {candidates.length > 0 && (
          <form onSubmit={addDep} className="flex gap-2">
            <Field label="Prerequisite goal" className="flex-1">
              <Select
                value={depTarget}
                placeholder="Select a prerequisite goal"
                onChange={(e) => setDepTarget(e.target.value)}
                options={candidates.map((c) => ({ value: c.id, label: `${c.title} (${LABELS.status[c.status]})` }))}
              />
            </Field>
            <Button type="submit" size="sm" className="self-end" disabled={!depTarget || busy}>
              Link dependency
            </Button>
          </form>
        )}
      </section>
    </div>
  );
}
