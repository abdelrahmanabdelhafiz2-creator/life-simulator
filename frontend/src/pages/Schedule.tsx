import { useMemo, useState } from 'react';
import {
  CalendarDays,
  CalendarPlus,
  ChevronLeft,
  ChevronRight,
  Clock,
  Gauge,
  Pencil,
  Plus,
  Repeat,
  Tag,
  Trash2,
  TriangleAlert,
} from 'lucide-react';
import { Badge, Button, Card, CardBody, CardHeader, cn, Heading, IconButton, PageHeader, Stat } from '@/components/ui/core';
import { ColumnChart, SEMANTIC, StackedBar } from '@/components/ui/charts';
import { EmptyState, ErrorState, Notice, SourceTag, useToast } from '@/components/ui/feedback';
import { SearchInput, Segmented } from '@/components/ui/form';
import { ConfirmDialog, Dialog, Menu } from '@/components/ui/overlay';
import { DataTable, type Column } from '@/components/ui/table';
import { Tabs, TabPanel } from '@/components/ui/tabs';
import { EventFormDialog } from '@/components/domain/forms';
import { dayLoads, DAILY_OVERLOAD_HOURS, daysUntilWeekday, RECURRENCE_WEEKLY_FACTOR, timeFigure, weeklyHours } from '@/lib/calc';
import { DAY_NAMES, DAY_SHORT, durationLabel, hours, LABELS, timeLabel, timeRange, timeToMinutes } from '@/lib/format';
import type { ScheduleEvent } from '@/lib/types';
import { useRouter } from '@/router';
import { useWorkspace } from '@/state/workspace';

type View = 'day' | 'week' | 'month';
const HOUR_REM = 3;

function layoutColumns(events: ScheduleEvent[]) {
  // Greedy column assignment for overlapping events within a day.
  const sorted = [...events].sort((a, b) => timeToMinutes(a.startTime) - timeToMinutes(b.startTime));
  const colEnds: number[] = [];
  const placed = sorted.map((e) => {
    const start = timeToMinutes(e.startTime);
    const end = Math.min(1440, start + e.durationMinutes);
    let col = colEnds.findIndex((c) => c <= start);
    if (col === -1) {
      col = colEnds.length;
      colEnds.push(end);
    } else colEnds[col] = end;
    return { e, start, end, col };
  });
  return placed.map((p) => ({ ...p, cols: Math.max(1, ...placed.filter((q) => q.start < p.end && p.start < q.end).map((q) => q.col + 1)) }));
}

function hourRange(events: ScheduleEvent[]) {
  let min = 7;
  let max = 22;
  for (const e of events) {
    const s = timeToMinutes(e.startTime);
    min = Math.min(min, Math.floor(s / 60));
    max = Math.max(max, Math.min(24, Math.ceil((s + e.durationMinutes) / 60)));
  }
  return { min, max };
}

function EventBlock({ e, start, end, col, cols, offset, onOpen, compact }: { e: ScheduleEvent; start: number; end: number; col: number; cols: number; offset: number; onOpen: (e: ScheduleEvent) => void; compact?: boolean }) {
  const fixed = e.eventType === 'FIXED';
  return (
    <button
      type="button"
      onClick={() => onOpen(e)}
      className={cn(
        'absolute overflow-hidden rounded-md border-l-[3px] px-2 py-1 text-left text-xs transition-shadow hover:z-10 hover:shadow-pop',
        fixed ? 'border-primary bg-primary-soft text-primary-ink' : 'border-chart-2 bg-sunken text-ink-2',
      )}
      style={{
        top: `${((start - offset * 60) / 60) * HOUR_REM}rem`,
        height: `${Math.max(0.9, ((end - start) / 60) * HOUR_REM - 0.125)}rem`,
        left: `calc(${(col / cols) * 100}% + 2px)`,
        width: `calc(${100 / cols}% - 4px)`,
      }}
      aria-label={`${e.title}, ${DAY_NAMES[e.dayOfWeek]} ${timeRange(e.startTime, e.durationMinutes)}, ${LABELS.eventType[e.eventType]}`}
    >
      <span className="block truncate font-medium">{e.title}</span>
      {!compact && end - start >= 45 && <span className="block truncate text-2xs opacity-80">{timeRange(e.startTime, e.durationMinutes)}</span>}
    </button>
  );
}

function TimeGrid({ days, events, onOpen, today }: { days: number[]; events: ScheduleEvent[]; onOpen: (e: ScheduleEvent) => void; today: number }) {
  const { min, max } = hourRange(events);
  const hoursList = Array.from({ length: max - min }, (_, i) => min + i);
  return (
    <div className="flex">
      <div className="w-14 shrink-0 pt-8">
        {hoursList.map((h) => (
          <div key={h} className="relative text-right" style={{ height: `${HOUR_REM}rem` }}>
            <span className="absolute -top-2 right-2 text-2xs text-ink-3 tabular-nums">{timeLabel(`${String(h).padStart(2, '0')}:00`)}</span>
          </div>
        ))}
      </div>
      <div className="grid min-w-0 flex-1" style={{ gridTemplateColumns: `repeat(${days.length}, minmax(0, 1fr))` }}>
        {days.map((d) => {
          const dayEvents = events.filter((e) => e.dayOfWeek === d);
          return (
            <div key={d} className="min-w-0 border-l border-line">
              <div className={cn('flex h-8 items-center justify-center border-b border-line text-xs font-medium', d === today ? 'text-primary-ink' : 'text-ink-2')}>
                {days.length > 1 ? DAY_SHORT[d] : DAY_NAMES[d]}
                {d === today && <span className="ml-1.5 size-1.5 rounded-full bg-primary" aria-label="today" />}
              </div>
              <div className="relative" style={{ height: `${hoursList.length * HOUR_REM}rem` }}>
                {hoursList.map((h, i) => (
                  <div key={h} className="absolute inset-x-0 border-t border-line/70" style={{ top: `${i * HOUR_REM}rem` }} />
                ))}
                {layoutColumns(dayEvents).map((p) => (
                  <EventBlock key={p.e.id} {...p} offset={min} onOpen={onOpen} compact={days.length > 1} />
                ))}
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
}

function MonthView({ events, onPickDay }: { events: ScheduleEvent[]; onPickDay: (d: number) => void }) {
  const [cursor, setCursor] = useState(() => {
    const d = new Date();
    return new Date(d.getFullYear(), d.getMonth(), 1);
  });
  const weekly = events.filter((e) => e.recurrence === 'WEEKLY');
  const unplaced = events.filter((e) => e.recurrence !== 'WEEKLY');
  const first = new Date(cursor.getFullYear(), cursor.getMonth(), 1);
  const daysInMonth = new Date(cursor.getFullYear(), cursor.getMonth() + 1, 0).getDate();
  const cells: (Date | null)[] = [...Array(first.getDay()).fill(null), ...Array.from({ length: daysInMonth }, (_, i) => new Date(cursor.getFullYear(), cursor.getMonth(), i + 1))];
  while (cells.length % 7) cells.push(null);
  const todayStr = new Date().toDateString();
  return (
    <div>
      <div className="mb-3 flex items-center justify-between gap-2">
        <Heading level={3}>{cursor.toLocaleDateString('en-US', { month: 'long', year: 'numeric' })}</Heading>
        <div className="flex items-center gap-1">
          <IconButton icon={ChevronLeft} label="Previous month" size="sm" variant="secondary" onClick={() => setCursor(new Date(cursor.getFullYear(), cursor.getMonth() - 1, 1))} />
          <Button size="sm" onClick={() => setCursor(new Date(new Date().getFullYear(), new Date().getMonth(), 1))}>
            This month
          </Button>
          <IconButton icon={ChevronRight} label="Next month" size="sm" variant="secondary" onClick={() => setCursor(new Date(cursor.getFullYear(), cursor.getMonth() + 1, 1))} />
        </div>
      </div>
      <div className="grid grid-cols-7 overflow-hidden rounded-lg border border-line">
        {DAY_SHORT.map((d) => (
          <div key={d} className="border-b border-line bg-sunken/70 py-1.5 text-center text-2xs font-semibold text-ink-3 uppercase">
            {d}
          </div>
        ))}
        {cells.map((date, i) => {
          if (!date) return <div key={`e${i}`} className="min-h-16 border-b border-l border-line bg-sunken/30 first:border-l-0 sm:min-h-24" />;
          const list = weekly.filter((e) => e.dayOfWeek === date.getDay()).sort((a, b) => timeToMinutes(a.startTime) - timeToMinutes(b.startTime));
          const isToday = date.toDateString() === todayStr;
          return (
            <button
              key={date.toISOString()}
              type="button"
              onClick={() => onPickDay(date.getDay())}
              className={cn('flex min-h-16 flex-col items-stretch gap-1 border-b border-l border-line p-1.5 text-left transition-colors hover:bg-sunken sm:min-h-24', i % 7 === 0 && 'border-l-0')}
              aria-label={`${date.toLocaleDateString('en-US', { weekday: 'long', month: 'long', day: 'numeric' })}: ${list.length} weekly commitment${list.length === 1 ? '' : 's'}`}
            >
              <span className={cn('grid size-6 place-items-center rounded-full text-xs tabular-nums', isToday ? 'bg-primary font-semibold text-on-primary' : 'text-ink-2')}>{date.getDate()}</span>
              <span className="hidden flex-col gap-0.5 sm:flex">
                {list.slice(0, 2).map((e) => (
                  <span key={e.id} className={cn('truncate rounded px-1 py-0.5 text-2xs', e.eventType === 'FIXED' ? 'bg-primary-soft text-primary-ink' : 'bg-sunken text-ink-2')}>
                    {e.title}
                  </span>
                ))}
                {list.length > 2 && <span className="px-1 text-2xs text-ink-3">+{list.length - 2} more</span>}
              </span>
              {list.length > 0 && <span className="text-2xs text-ink-3 sm:hidden">{list.length}</span>}
            </button>
          );
        })}
      </div>
      <Notice tone="neutral" className="mt-3" title="How this month is drawn">
        Commitments store a weekday, not a calendar date. Weekly commitments appear on every matching weekday.
        {unplaced.length > 0 && (
          <>
            {' '}
            {unplaced.length} commitment{unplaced.length === 1 ? '' : 's'} with other repeat patterns ({unplaced.map((e) => `${e.title}: ${LABELS.recurrence[e.recurrence].toLowerCase()}`).join(', ')}) can't be placed on exact dates and are not shown here.
          </>
        )}
      </Notice>
    </div>
  );
}

export function SchedulePage() {
  const ws = useWorkspace();
  const { query, navigate } = useRouter();
  const toast = useToast();
  const today = new Date().getDay();
  const view = (['day', 'week', 'month'].includes(query.get('view') ?? '') ? query.get('view') : 'week') as View;
  const day = Number.isInteger(Number(query.get('day'))) && query.get('day') !== null ? Math.min(6, Math.max(0, Number(query.get('day')))) : today;
  const openEventId = query.get('event');
  const openEvent = ws.events.find((e) => e.id === openEventId);

  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState<ScheduleEvent | null>(null);
  const [deleting, setDeleting] = useState<ScheduleEvent | null>(null);
  const [search, setSearch] = useState('');
  const [typeFilter, setTypeFilter] = useState<'all' | 'FIXED' | 'FLEXIBLE'>('all');

  const setQuery = (patch: Record<string, string | null>) => {
    const next = new URLSearchParams(query);
    for (const [k, v] of Object.entries(patch)) v === null ? next.delete(k) : next.set(k, v);
    const s = next.toString();
    navigate(`/schedule${s ? `?${s}` : ''}`, { replace: true });
  };

  const loads = useMemo(() => dayLoads(ws.events), [ws.events]);
  const cap = ws.capacity;
  const overloaded = loads.filter((l) => l.overloaded);
  const now = new Date();
  const minutesNow = now.getHours() * 60 + now.getMinutes();
  const upcoming = ws.events
    .map((e) => ({ e, inDays: daysUntilWeekday(e.dayOfWeek, now) }))
    .filter(({ e, inDays }) => inDays > 0 || timeToMinutes(e.startTime) > minutesNow)
    .sort((a, b) => a.inDays - b.inDays || timeToMinutes(a.e.startTime) - timeToMinutes(b.e.startTime))
    .slice(0, 5);

  const tableRows = ws.events.filter(
    (e) => (typeFilter === 'all' || e.eventType === typeFilter) && `${e.title} ${e.category}`.toLowerCase().includes(search.trim().toLowerCase()),
  );

  const eventMenu = (e: ScheduleEvent) => (
    <Menu
      label={`Actions for ${e.title}`}
      items={[
        { label: 'View details', icon: CalendarDays, onSelect: () => setQuery({ event: e.id }) },
        { label: 'Edit', icon: Pencil, onSelect: () => setEditing(e) },
        'separator',
        { label: 'Delete', icon: Trash2, tone: 'danger', onSelect: () => setDeleting(e) },
      ]}
    />
  );

  const columns: Column<ScheduleEvent>[] = [
    {
      key: 'title',
      header: 'Commitment',
      sortValue: (e) => e.title.toLowerCase(),
      cell: (e) => (
        <button type="button" onClick={() => setQuery({ event: e.id })} className="text-left">
          <span className="block font-medium text-ink hover:text-primary-ink">{e.title}</span>
          <span className="block text-xs text-ink-3">{e.category}</span>
        </button>
      ),
    },
    { key: 'day', header: 'When', sortValue: (e) => e.dayOfWeek * 1440 + timeToMinutes(e.startTime), cell: (e) => <span className="whitespace-nowrap">{DAY_NAMES[e.dayOfWeek]} · {timeRange(e.startTime, e.durationMinutes)}</span> },
    { key: 'duration', header: 'Duration', align: 'right', sortValue: (e) => e.durationMinutes, cell: (e) => durationLabel(e.durationMinutes), hideBelow: 'lg' },
    { key: 'recurrence', header: 'Repeats', sortValue: (e) => e.recurrence, cell: (e) => LABELS.recurrence[e.recurrence], hideBelow: 'lg' },
    { key: 'weekly', header: 'Weekly load', align: 'right', sortValue: (e) => weeklyHours(e), cell: (e) => hours(weeklyHours(e)) },
    { key: 'type', header: 'Type', sortValue: (e) => e.eventType, cell: (e) => <Badge tone={e.eventType === 'FIXED' ? 'primary' : 'neutral'}>{LABELS.eventType[e.eventType]}</Badge> },
    { key: 'actions', header: '', align: 'right', cell: eventMenu },
  ];

  return (
    <div className="flex flex-col gap-6">
      <PageHeader
        eyebrow="Time & commitments"
        title="Schedule"
        description="Your recurring week: where time goes, what's left for goals, and where it gets too crowded."
        meta={<SourceTag source={ws.mode === 'demo' ? 'demo' : 'server'} />}
        actions={
          <Button variant="primary" icon={Plus} onClick={() => setCreating(true)}>
            New commitment
          </Button>
        }
      />

      <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        <Stat label="Weekly capacity" value={hours(cap.capacity)} icon={Gauge} tone="neutral" hint="From your preferences" />
        <Stat label="Committed" value={timeFigure(cap, hours(cap.committed))} icon={CalendarDays} tone={cap.state !== 'ready' ? 'neutral' : cap.overCommitted ? 'danger' : 'primary'} hint={cap.state !== 'ready' ? (cap.state === 'loading' ? 'Calculating…' : 'Calculation unavailable') : cap.overCommitted ? 'More than your capacity' : `${ws.events.length} commitments, weekly load`} />
        <Stat label="Available for goals" value={timeFigure(cap, hours(cap.available))} icon={Clock} tone="info" hint={cap.state === 'ready' ? `Goals need ${hours(cap.required)}` : undefined} />
        <Stat
          label="Time balance"
          value={timeFigure(cap, hours(cap.balance, { signed: true }))}
          icon={cap.state === 'ready' && cap.balance < 0 ? TriangleAlert : Clock}
          tone={cap.state !== 'ready' ? 'neutral' : cap.balance < 0 ? 'danger' : 'success'}
          hint={cap.state !== 'ready' ? undefined : cap.balance < 0 ? 'Weekly time deficit' : 'Spare hours each week'}
        />
      </div>

      {ws.sectionErrors.events ? (
        <Card>
          <ErrorState message={ws.sectionErrors.events} onRetry={() => void ws.reload()} />
        </Card>
      ) : (
        <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_20rem]">
          <Card className="min-w-0">
            <div className="flex flex-wrap items-center justify-between gap-3 px-4 pt-3 sm:px-5">
              <Tabs
                idBase="schedule-view"
                label="Calendar view"
                value={view}
                onChange={(v) => setQuery({ view: v })}
                items={[
                  { value: 'day', label: 'Day' },
                  { value: 'week', label: 'Week' },
                  { value: 'month', label: 'Month' },
                ]}
                className="border-b-0"
              />
              {view === 'day' && (
                <div className="flex items-center gap-1">
                  <IconButton icon={ChevronLeft} label="Previous day" size="sm" variant="secondary" onClick={() => setQuery({ day: String((day + 6) % 7) })} />
                  <Button size="sm" onClick={() => setQuery({ day: String(today) })} disabled={day === today}>
                    Today
                  </Button>
                  <IconButton icon={ChevronRight} label="Next day" size="sm" variant="secondary" onClick={() => setQuery({ day: String((day + 1) % 7) })} />
                </div>
              )}
            </div>
            <div className="border-t border-line p-4 sm:p-5">
              {ws.events.length === 0 ? (
                <EmptyState
                  icon={CalendarPlus}
                  title="Your week is empty"
                  description="Add classes, work shifts, family time and other recurring commitments to see how much time is left for your goals."
                  action={
                    <Button variant="primary" icon={Plus} onClick={() => setCreating(true)}>
                      New commitment
                    </Button>
                  }
                />
              ) : (
                <>
                  {view === 'day' && (
                    <TabPanel idBase="schedule-view" value="day">
                      <div className="mb-3 flex flex-wrap items-center gap-2 text-xs text-ink-3">
                        <span className="font-medium text-ink">{DAY_NAMES[day]}</span>· {hours(loads[day].minutes / 60)} scheduled
                        {loads[day].overloaded && (
                          <Badge tone="danger" icon={TriangleAlert}>
                            {loads[day].overlaps.length ? 'Overlapping commitments' : `Over ${DAILY_OVERLOAD_HOURS} h`}
                          </Badge>
                        )}
                      </div>
                      {loads[day].events.length ? (
                        <TimeGrid days={[day]} events={ws.events} onOpen={(e) => setQuery({ event: e.id })} today={today} />
                      ) : (
                        <EmptyState compact icon={CalendarDays} title={`Nothing on ${DAY_NAMES[day]}s`} action={<Button size="sm" onClick={() => setCreating(true)}>Add commitment</Button>} />
                      )}
                    </TabPanel>
                  )}
                  {view === 'week' && (
                    <TabPanel idBase="schedule-view" value="week">
                      <div className="hidden md:block">
                        <TimeGrid days={[0, 1, 2, 3, 4, 5, 6]} events={ws.events} onOpen={(e) => setQuery({ event: e.id })} today={today} />
                      </div>
                      <ol className="grid gap-4 md:hidden">
                        {loads.map((l) => (
                          <li key={l.day}>
                            <p className={cn('mb-1.5 flex items-center gap-2 text-xs font-semibold', l.day === today ? 'text-primary-ink' : 'text-ink-2')}>
                              {DAY_NAMES[l.day]}
                              <span className="font-normal text-ink-3">{hours(l.minutes / 60)}</span>
                              {l.overloaded && <Badge tone="danger">Overloaded</Badge>}
                            </p>
                            {l.events.length ? (
                              <ul className="grid gap-1.5">
                                {l.events.map((e) => (
                                  <li key={e.id}>
                                    <button type="button" onClick={() => setQuery({ event: e.id })} className="flex w-full items-center gap-2.5 rounded-lg border border-line p-2.5 text-left">
                                      <span className={cn('h-7 w-1 rounded-full', e.eventType === 'FIXED' ? 'bg-primary' : 'bg-chart-2')} aria-hidden />
                                      <span className="min-w-0 flex-1">
                                        <span className="block truncate text-sm font-medium text-ink">{e.title}</span>
                                        <span className="block text-xs text-ink-3">{timeRange(e.startTime, e.durationMinutes)}</span>
                                      </span>
                                    </button>
                                  </li>
                                ))}
                              </ul>
                            ) : (
                              <p className="text-xs text-ink-3">Free</p>
                            )}
                          </li>
                        ))}
                      </ol>
                      <div className="mt-3 flex flex-wrap gap-4 text-2xs text-ink-3">
                        <span className="flex items-center gap-1.5"><span className="size-2.5 rounded-sm bg-primary" aria-hidden />Fixed</span>
                        <span className="flex items-center gap-1.5"><span className="size-2.5 rounded-sm bg-chart-2" aria-hidden />Flexible</span>
                      </div>
                    </TabPanel>
                  )}
                  {view === 'month' && (
                    <TabPanel idBase="schedule-view" value="month">
                      <MonthView events={ws.events} onPickDay={(d) => setQuery({ view: 'day', day: String(d) })} />
                    </TabPanel>
                  )}
                </>
              )}
            </div>
          </Card>

          <div className="flex flex-col gap-6">
            <Card>
              <CardHeader icon={Gauge} title="Weekly capacity" description={`${hours(cap.capacity)} you can plan each week`} />
              <CardBody className="pt-1">
                {cap.state === 'ready' ? (
                  <>
                    <StackedBar
                      label="Weekly capacity split"
                      total={cap.capacity}
                      overflowLabel="Commitments and goals exceed your weekly capacity."
                      segments={[
                        { label: 'Committed', value: cap.committed, color: SEMANTIC.primary, display: hours(cap.committed) },
                        { label: 'Goals', value: Math.min(cap.required, cap.available), color: SEMANTIC.info, display: hours(cap.required) },
                        { label: 'Unallocated', value: Math.max(0, cap.balance), color: SEMANTIC.muted, display: hours(Math.max(0, cap.balance)) },
                      ]}
                    />
                    {cap.balance < 0 && (
                      <Notice tone="danger" className="mt-4">
                        Goals need {hours(Math.abs(cap.balance), { unit: 'long' })} more each week than you have available.
                      </Notice>
                    )}
                  </>
                ) : (
                  <p className="text-xs text-ink-3">
                    {cap.state === 'loading' ? 'Calculating your weekly time…' : 'The weekly time split is unavailable because the server could not calculate it.'}
                  </p>
                )}
                <p className="mt-3 text-2xs text-ink-3">
                  Weekly load counts weekly commitments in full, every-2-weeks as ½, monthly as 12/52, and one-time as 0.
                </p>
              </CardBody>
            </Card>

            <Card>
              <CardHeader icon={TriangleAlert} title="Daily load" description={`Flagged above ${DAILY_OVERLOAD_HOURS} h or when commitments overlap.`} />
              <CardBody className="pt-1">
                <ColumnChart
                  label="Hours scheduled per weekday"
                  threshold={DAILY_OVERLOAD_HOURS}
                  onSelect={(k) => setQuery({ view: 'day', day: k })}
                  selected={view === 'day' ? String(day) : undefined}
                  columns={loads.map((l) => ({ key: String(l.day), label: DAY_SHORT[l.day].slice(0, 2), value: l.minutes / 60, display: hours(l.minutes / 60), flagged: l.overloaded, highlight: l.day === today }))}
                />
                {overloaded.length > 0 ? (
                  <ul className="mt-4 grid gap-1.5">
                    {overloaded.map((l) => (
                      <li key={l.day} className="text-xs text-ink-2">
                        <span className="font-medium text-danger">{DAY_NAMES[l.day]}:</span>{' '}
                        {l.overlaps.length ? l.overlaps.map(([a, b]) => `${a.title} overlaps ${b.title}`).join('; ') : `${hours(l.minutes / 60)} scheduled`}
                      </li>
                    ))}
                  </ul>
                ) : (
                  <p className="mt-3 text-xs text-success">No overloaded days.</p>
                )}
              </CardBody>
            </Card>

            <Card>
              <CardHeader icon={Clock} title="Up next" />
              <CardBody className="pt-0">
                {upcoming.length ? (
                  <ul className="grid gap-2">
                    {upcoming.map(({ e, inDays }) => (
                      <li key={e.id}>
                        <button type="button" onClick={() => setQuery({ event: e.id })} className="flex w-full items-center gap-3 rounded-md px-1 py-1 text-left hover:bg-sunken">
                          <span className="grid w-11 shrink-0 text-center">
                            <span className="text-2xs text-ink-3 uppercase">{inDays === 0 ? 'Today' : inDays === 1 ? 'Tmrw' : DAY_SHORT[e.dayOfWeek]}</span>
                            <span className="text-xs font-semibold text-ink tabular-nums">{timeLabel(e.startTime)}</span>
                          </span>
                          <span className="min-w-0 flex-1">
                            <span className="block truncate text-sm text-ink">{e.title}</span>
                            <span className="block text-2xs text-ink-3">{durationLabel(e.durationMinutes)} · {e.category}</span>
                          </span>
                        </button>
                      </li>
                    ))}
                  </ul>
                ) : (
                  <p className="text-xs text-ink-3">No upcoming commitments.</p>
                )}
              </CardBody>
            </Card>
          </div>
        </div>
      )}

      {ws.events.length > 0 && (
        <Card>
          <CardHeader title="All commitments" description={`${ws.events.length} recurring commitments`} />
          <div className="flex flex-col gap-2 px-4 pb-3 sm:flex-row sm:items-center sm:px-5">
            <Segmented
              label="Filter by type"
              size="sm"
              value={typeFilter}
              onChange={setTypeFilter}
              options={[
                { value: 'all', label: 'All' },
                { value: 'FIXED', label: 'Fixed' },
                { value: 'FLEXIBLE', label: 'Flexible' },
              ]}
            />
            <SearchInput value={search} onChange={setSearch} label="Search commitments" placeholder="Search commitments" className="sm:ml-auto sm:w-64" />
          </div>
          <DataTable
            rows={tableRows}
            columns={columns}
            rowKey={(e) => e.id}
            caption="All commitments"
            initialSort={{ key: 'day', dir: 'asc' }}
            empty={<EmptyState compact icon={CalendarDays} title="No commitments match" />}
            mobileRow={(e) => (
              <div className="flex items-start gap-3">
                <button type="button" onClick={() => setQuery({ event: e.id })} className="min-w-0 flex-1 text-left">
                  <span className="block font-medium text-ink">{e.title}</span>
                  <span className="block text-xs text-ink-3">
                    {DAY_NAMES[e.dayOfWeek]} · {timeRange(e.startTime, e.durationMinutes)}
                  </span>
                  <span className="mt-1.5 flex gap-1.5">
                    <Badge tone={e.eventType === 'FIXED' ? 'primary' : 'neutral'}>{LABELS.eventType[e.eventType]}</Badge>
                    <Badge>{LABELS.recurrence[e.recurrence]}</Badge>
                  </span>
                </button>
                {eventMenu(e)}
              </div>
            )}
          />
        </Card>
      )}

      <EventFormDialog open={creating} onClose={() => setCreating(false)} initial={view === 'day' ? { dayOfWeek: day } : undefined} />
      <EventFormDialog open={Boolean(editing)} event={editing ?? undefined} onClose={() => setEditing(null)} />
      <ConfirmDialog
        open={Boolean(deleting)}
        onClose={() => setDeleting(null)}
        title={`Delete "${deleting?.title}"?`}
        description={`${deleting ? `${DAY_NAMES[deleting.dayOfWeek]} · ${timeRange(deleting.startTime, deleting.durationMinutes)}. ` : ''}${ws.mode === 'demo' ? 'It is removed from the demo workspace.' : 'It is permanently removed from your account.'}`}
        confirmLabel="Delete commitment"
        onConfirm={async () => {
          if (!deleting) return;
          await ws.deleteEvent(deleting.id);
          if (openEventId === deleting.id) setQuery({ event: null });
          toast({ tone: 'success', title: 'Commitment deleted', description: deleting.title });
        }}
      />
      <Dialog
        open={Boolean(openEventId)}
        onClose={() => setQuery({ event: null })}
        title={openEvent ? openEvent.title : 'Commitment not found'}
        description={openEvent ? `${DAY_NAMES[openEvent.dayOfWeek]} · ${timeRange(openEvent.startTime, openEvent.durationMinutes)}` : 'It may have been deleted.'}
        icon={CalendarDays}
        size="sm"
        footer={
          openEvent ? (
            <>
              <Button variant="danger-ghost" icon={Trash2} onClick={() => setDeleting(openEvent)} className="sm:mr-auto">
                Delete
              </Button>
              <Button icon={Pencil} variant="primary" onClick={() => setEditing(openEvent)}>
                Edit
              </Button>
            </>
          ) : (
            <Button onClick={() => setQuery({ event: null })}>Close</Button>
          )
        }
      >
        {openEvent && (
          <dl className="grid gap-3 text-sm">
            {[
              { icon: Clock, label: 'Duration', value: durationLabel(openEvent.durationMinutes) },
              { icon: Repeat, label: 'Repeats', value: `${LABELS.recurrence[openEvent.recurrence]} · weekly load ${hours(weeklyHours(openEvent))} (×${Math.round((RECURRENCE_WEEKLY_FACTOR[openEvent.recurrence] ?? 1) * 100) / 100})` },
              { icon: Tag, label: 'Category', value: openEvent.category },
              { icon: Gauge, label: 'Flexibility', value: openEvent.eventType === 'FIXED' ? 'Fixed (can’t move)' : 'Flexible' },
            ].map((r) => (
              <div key={r.label} className="flex items-start gap-3">
                <r.icon className="mt-0.5 size-4 text-ink-3" aria-hidden />
                <dt className="w-24 shrink-0 text-ink-3">{r.label}</dt>
                <dd className="text-ink">{r.value}</dd>
              </div>
            ))}
            {loads[openEvent.dayOfWeek].overlaps.some(([a, b]) => a.id === openEvent.id || b.id === openEvent.id) && (
              <Notice tone="warning">
                Overlaps with{' '}
                {loads[openEvent.dayOfWeek].overlaps
                  .filter(([a, b]) => a.id === openEvent.id || b.id === openEvent.id)
                  .map(([a, b]) => (a.id === openEvent.id ? b.title : a.title))
                  .join(', ')}
                .
              </Notice>
            )}
          </dl>
        )}
      </Dialog>
    </div>
  );
}
