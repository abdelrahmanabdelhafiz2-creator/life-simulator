import { useEffect, useState } from 'react';
import { CalendarClock, ChevronDown, CircleCheck, Clock, GitCompareArrows, Info, RefreshCw, ScanSearch, Wallet, ArrowUpRight, type LucideIcon } from 'lucide-react';
import { Badge, Button, Card, CardBody, CardHeader, cn, Heading, PageHeader, Stat } from '@/components/ui/core';
import { EmptyState, ErrorState, Notice, Skeleton, SourceTag } from '@/components/ui/feedback';
import { Segmented } from '@/components/ui/form';
import { SeverityBadge, SEVERITY_TONE } from '@/components/domain/badges';
import { CONFLICT_META, conflictLinks } from '@/lib/calc';
import { DAY_NAMES, dateLabel, relativeDays, timeRange } from '@/lib/format';
import type { Conflict } from '@/lib/types';
import { hrefFor, useRouter } from '@/router';
import { useWorkspace } from '@/state/workspace';

const CATEGORY_ICON: Record<string, LucideIcon> = { Time: Clock, Budget: Wallet, Deadline: CalendarClock, Schedule: CalendarClock };
type Filter = 'all' | 'Time' | 'Budget' | 'Deadline' | 'Schedule';

function categoryOf(c: Conflict) {
  return CONFLICT_META[c.type]?.category ?? 'Other';
}

export function ConflictsPage() {
  const ws = useWorkspace();
  const { query, navigate } = useRouter();
  const focus = query.get('focus');
  const [filter, setFilter] = useState<Filter>('all');
  const [expanded, setExpanded] = useState<Set<string>>(() => new Set(focus ? [focus] : []));
  const c = ws.conflicts;

  useEffect(() => {
    if (!focus || c.status !== 'ready') return;
    setExpanded((s) => new Set(s).add(focus));
    const t = setTimeout(() => document.getElementById(`conflict-${focus}`)?.scrollIntoView({ behavior: 'smooth', block: 'center' }), 80);
    return () => clearTimeout(t);
  }, [focus, c.status]);

  const counts = (cat: Filter) => (cat === 'all' ? c.items.length : c.items.filter((x) => categoryOf(x) === cat).length);
  const visible = c.items.filter((x) => filter === 'all' || categoryOf(x) === filter);
  const order = { HIGH: 0, MEDIUM: 1, LOW: 2 } as Record<string, number>;
  const sorted = [...visible].sort((a, b) => (order[a.severity] ?? 3) - (order[b.severity] ?? 3));
  const decisions = c.items.filter((x) => x.type === 'SCHEDULE_OVERLAP' || x.type === 'PAST_DEADLINE' || x.type === 'GOAL_DEPENDENCY').length;

  const toggle = (id: string) =>
    setExpanded((s) => {
      const n = new Set(s);
      if (n.has(id)) n.delete(id);
      else n.add(id);
      return n;
    });

  return (
    <div className="flex flex-col gap-6">
      <PageHeader
        eyebrow="Plan diagnostics"
        title="Conflict Center"
        description="Constraints that could stop your plan from working. Every item comes from your data and a fixed, explainable rule."
        meta={
          <>
            <SourceTag source={c.source === 'server' ? 'server-calculated' : 'calculated'} tip={c.source === 'server' ? 'Detected by the server (POST /api/v1/scenarios/evaluate) using your saved data.' : 'Detected in this browser from demo data using the same rules as the backend.'} />
            {c.checkedAt && <span className="text-2xs text-ink-3">Checked {c.checkedAt.toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' })}</span>}
          </>
        }
        actions={
          <Button icon={RefreshCw} onClick={ws.refreshConflicts} loading={c.status === 'loading'}>
            Re-run detection
          </Button>
        }
      />

      <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        <Stat label="Active conflicts" value={c.status === 'ready' ? c.items.length : '—'} icon={ScanSearch} tone={c.items.length ? 'danger' : 'success'} />
        <Stat label="High severity" value={c.status === 'ready' ? c.items.filter((x) => x.severity === 'HIGH').length : '—'} icon={Info} tone="danger" />
        <Stat label="Medium severity" value={c.status === 'ready' ? c.items.filter((x) => x.severity === 'MEDIUM').length : '—'} icon={Info} tone="warning" />
        <Stat label="Need a decision" value={c.status === 'ready' ? decisions : '—'} icon={CalendarClock} tone="info" hint="Overlaps and past deadlines" />
      </div>

      <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_22rem]">
        <div className="flex min-w-0 flex-col gap-4">
          {c.status === 'ready' && c.items.length > 0 && (
            <Segmented
              label="Filter by category"
              value={filter}
              onChange={setFilter}
              options={(['all', 'Time', 'Budget', 'Deadline', 'Schedule'] as Filter[]).map((f) => ({ value: f, label: f === 'all' ? 'All' : f, count: counts(f) }))}
            />
          )}
          {c.status === 'loading' ? (
            <div className="grid gap-3">
              <Skeleton className="h-28" />
              <Skeleton className="h-28" />
            </div>
          ) : c.status === 'error' ? (
            <Card>
              <ErrorState title="Conflict detection is unavailable" message={c.error} onRetry={ws.refreshConflicts} />
            </Card>
          ) : c.items.length === 0 ? (
            <Card>
              <EmptyState
                icon={CircleCheck}
                title="Your plan is clear"
                description="No time deficits, budget shortfalls, past deadlines or overlapping fixed commitments were found. Conflicts reappear here automatically when your data changes."
                action={
                  <Button icon={GitCompareArrows} onClick={() => navigate('/what-if/new')}>
                    Try a what-if scenario
                  </Button>
                }
              />
            </Card>
          ) : sorted.length === 0 ? (
            <Card>
              <EmptyState compact icon={CircleCheck} title={`No ${filter.toLowerCase()} conflicts`} action={<Button size="sm" onClick={() => setFilter('all')}>Show all</Button>} />
            </Card>
          ) : (
            <ul className="grid gap-3">
              {sorted.map((x) => (
                <li key={x.id} id={`conflict-${x.id}`}>
                  <ConflictCard conflict={x} open={expanded.has(x.id)} onToggle={() => toggle(x.id)} highlighted={focus === x.id} />
                </li>
              ))}
            </ul>
          )}
        </div>

        <div className="flex flex-col gap-6">
          <Card>
            <CardHeader icon={ScanSearch} title="How detection works" description="All seven deterministic rules run on your persisted data." />
            <CardBody className="pt-1">
              <ol className="grid gap-3.5">
                {Object.entries(CONFLICT_META).map(([type, m]) => {
                  const Icon = CATEGORY_ICON[m.category] ?? Info;
                  const active = c.items.some((x) => x.type === type);
                  return (
                    <li key={type} className="flex gap-3">
                      <span className={cn('grid size-7 shrink-0 place-items-center rounded-md', active ? 'bg-danger-soft text-danger' : 'bg-success-soft text-success')}>
                        <Icon className="size-3.5" aria-hidden />
                      </span>
                      <span className="min-w-0">
                        <span className="flex items-center gap-1.5 text-xs font-medium text-ink">
                          {m.category}
                          <span className={cn('text-2xs font-normal', active ? 'text-danger' : 'text-success')}>{active ? '· triggered' : '· clear'}</span>
                        </span>
                        <span className="block text-xs text-ink-3">{m.rule}</span>
                      </span>
                    </li>
                  );
                })}
              </ol>
              <Notice tone="info" className="mt-5" title="Deterministic rules only">
                Every conflict is derived from your persisted goals, milestones, dependencies, schedule events and budget entries.
              </Notice>
            </CardBody>
          </Card>
        </div>
      </div>
    </div>
  );
}

function ConflictCard({ conflict: x, open, onToggle, highlighted }: { conflict: Conflict; open: boolean; onToggle: () => void; highlighted: boolean }) {
  const ws = useWorkspace();
  const meta = CONFLICT_META[x.type];
  const category = categoryOf(x);
  const Icon = CATEGORY_ICON[category] ?? Info;
  const links = conflictLinks(x, ws.goals, ws.events);
  const tone = SEVERITY_TONE[x.severity] ?? 'neutral';
  const panelId = `conflict-panel-${x.id}`;

  const dates: string[] = [];
  for (const item of x.affectedItems) {
    if (item.startsWith('goal:')) {
      const g = ws.goals.find((q) => q.id === item.slice(5));
      if (g) dates.push(`${g.title}: target ${dateLabel(g.targetDate)} (${relativeDays(g.targetDate)})`);
    }
    if (item.startsWith('schedule:')) {
      const e = ws.events.find((q) => q.id === item.slice(9));
      if (e) dates.push(`${e.title}: ${DAY_NAMES[e.dayOfWeek]} ${timeRange(e.startTime, e.durationMinutes)}`);
    }
  }
  if (x.type === 'TIME_DEFICIT' || x.type === 'BUDGET_CONSTRAINT' || x.type === 'GOAL_BUDGET_EXCEEDS_AVAILABLE') dates.push(x.type === 'TIME_DEFICIT' ? 'Every week' : 'Every month');

  return (
    <Card className={cn('overflow-hidden transition-shadow', highlighted && 'ring-2 ring-primary')}>
      <button type="button" onClick={onToggle} aria-expanded={open} aria-controls={panelId} className="flex w-full items-start gap-3.5 p-4 text-left hover:bg-sunken/50 sm:p-5">
        <span className={cn('grid size-9 shrink-0 place-items-center rounded-lg', tone === 'danger' ? 'bg-danger-soft text-danger' : tone === 'warning' ? 'bg-warning-soft text-warning' : 'bg-info-soft text-info')}>
          <Icon className="size-4.5" aria-hidden />
        </span>
        <span className="min-w-0 flex-1">
          <span className="flex flex-wrap items-center gap-2">
            <Heading level={3} className="text-[0.9375rem]">
              {x.title}
            </Heading>
            <SeverityBadge severity={x.severity} />
            <Badge>{category}</Badge>
          </span>
          <span className="mt-1 block text-sm text-ink-2">{x.explanation}</span>
        </span>
        <ChevronDown className={cn('mt-1 size-4 shrink-0 text-ink-3 transition-transform', open && 'rotate-180')} aria-hidden />
      </button>
      {open && (
        <div id={panelId} className="grid gap-4 border-t border-line bg-sunken/40 p-4 sm:grid-cols-2 sm:p-5">
          <Section title="Why this was flagged">{meta?.rule ?? 'Reported by the conflict detection service.'}</Section>
          <Section title="Potential consequences">{meta?.consequence ?? '—'}</Section>
          <Section title="Suggested next step">{x.suggestedSolution}</Section>
          <Section title="Relevant dates">
            {dates.length ? (
              <ul className="grid gap-0.5">
                {dates.map((d) => (
                  <li key={d}>{d}</li>
                ))}
              </ul>
            ) : (
              '—'
            )}
          </Section>
          <div className="sm:col-span-2">
            <p className="mb-1.5 text-2xs font-semibold tracking-wider text-ink-3 uppercase">Related records</p>
            <div className="flex flex-wrap gap-2">
              {links.map((l) => (
                <a key={l.to + l.label} href={hrefFor(l.to)} className="inline-flex items-center gap-1 rounded-md border border-line bg-surface px-2.5 py-1.5 text-xs font-medium text-ink-2 hover:border-primary/40 hover:text-primary-ink">
                  {l.label}
                  <ArrowUpRight className="size-3" aria-hidden />
                </a>
              ))}
            </div>
          </div>
          <div className="flex flex-wrap gap-2 sm:col-span-2">
            {meta?.preset && (
              <Button size="sm" variant="primary" icon={GitCompareArrows} onClick={() => (window.location.hash = `/what-if/new?preset=${meta.preset}&from=${encodeURIComponent(x.title)}`)}>
                Explore solutions in What If?
              </Button>
            )}
            {links[0] && (
              <Button size="sm" iconRight={ArrowUpRight} onClick={() => (window.location.hash = links[0].to)}>
                Open {links[0].kind === 'goal' ? 'goal' : links[0].kind === 'event' ? 'commitment' : links[0].label.toLowerCase()}
              </Button>
            )}
          </div>
        </div>
      )}
    </Card>
  );
}

function Section({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <div>
      <p className="mb-1 text-2xs font-semibold tracking-wider text-ink-3 uppercase">{title}</p>
      <div className="text-sm text-ink-2">{children}</div>
    </div>
  );
}
