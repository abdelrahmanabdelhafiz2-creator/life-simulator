/*
 * Deterministic assistant answers. Every number comes from calc.ts / workspace state,
 * never from a language model.
 */
import { dayLoads, DAILY_OVERLOAD_HOURS, exactDiff, goalHealth, isActiveGoal, monthlyAmount } from '@/lib/calc';
import { DAY_NAMES, daysUntil, dateLabel, hours, money, percent } from '@/lib/format';
import type { ParseResult } from '@/lib/parser';
import type { WorkspaceCtx } from '@/state/workspace';

export interface Answer {
  title: string;
  lines: string[];
  links: { label: string; to: string }[];
  tone?: 'success' | 'warning' | 'danger' | 'info';
}

export function answerFor(parse: ParseResult, ws: WorkspaceCtx): Answer {
  const cap = ws.capacity;
  const loads = dayLoads(ws.events);
  const byLoad = [...loads].sort((a, b) => a.minutes - b.minutes);

  // Weekly time comes from the server in personal mode. Never answer from a missing or stale figure.
  if ((parse.intent === 'capacity' || parse.intent === 'organize-week' || parse.intent === 'organize-goals') && cap.state !== 'ready') {
    return {
      title: 'Your weekly time',
      lines: [
        cap.state === 'loading'
          ? 'Your weekly time is still being calculated by the server. Ask again in a moment.'
          : 'Your weekly time is unavailable because the server could not calculate it. Try again from the Overview.',
      ],
      links: [{ label: 'Open schedule', to: '/schedule' }],
      tone: 'warning',
    };
  }

  if (parse.intent === 'capacity') {
    const lines = [
      `You have ${hours(cap.available)} a week left after commitments (${hours(cap.committed)} committed of ${hours(cap.capacity)} capacity).`,
      `Your active goals need ${hours(cap.required)}, which ${cap.balance >= 0 ? `leaves ${hours(cap.balance)} spare` : `is ${hours(-cap.balance)} more than you have`}.`,
    ];
    let tone: Answer['tone'] = cap.balance >= 0 ? 'success' : 'danger';
    if (parse.hours) {
      const after = exactDiff(cap.balance, parse.hours);
      lines.push(
        after >= 0
          ? `A ${hours(parse.hours)} commitment fits. You'd still have ${hours(after)} spare.`
          : `A ${hours(parse.hours)} commitment doesn't fit without changes. You'd be ${hours(-after)} short each week.`,
      );
      tone = after >= 0 ? 'success' : 'warning';
    }
    lines.push(`Lightest days: ${byLoad.slice(0, 2).map((l) => `${DAY_NAMES[l.day]} (${hours(l.minutes / 60)} scheduled)`).join(', ')}.`);
    const sim = parse.hours
      ? `/what-if/new?preset=AVAILABLE_WEEKLY_HOURS&v_AVAILABLE_WEEKLY_HOURS=${Math.max(0, exactDiff(cap.available, parse.hours))}&name=${encodeURIComponent(`Add a ${parse.hours} h commitment`)}`
      : '/what-if/new?preset=AVAILABLE_WEEKLY_HOURS';
    return { title: 'Your weekly time', lines, tone, links: [{ label: 'Open schedule', to: '/schedule' }, { label: 'Simulate a new commitment', to: sim }] };
  }

  if (parse.intent === 'organize-week') {
    const busiest = [...loads].sort((a, b) => b.minutes - a.minutes)[0];
    const over = loads.filter((l) => l.overloaded);
    const movable = over.flatMap((l) => l.events.filter((e) => e.eventType === 'FLEXIBLE'));
    const lines = [
      `This week has ${hours(cap.committed)} of commitments. ${busiest.minutes ? `${DAY_NAMES[busiest.day]} is busiest at ${hours(busiest.minutes / 60)}.` : 'Nothing is scheduled yet.'}`,
      over.length ? `Overloaded (over ${DAILY_OVERLOAD_HOURS} h or overlapping): ${over.map((l) => DAY_NAMES[l.day]).join(', ')}.` : 'No day is overloaded.',
      movable.length
        ? `Flexible commitments you could move to a lighter day (${DAY_NAMES[byLoad[0].day]}): ${movable.map((e) => e.title).join(', ')}.`
        : over.length
          ? 'The overloaded days only have fixed commitments, so consider changing one of them.'
          : '',
      cap.balance < 0 ? `Goal time is ${hours(-cap.balance)} short. Lower goal hours or free commitment time.` : `About ${hours(cap.balance)} a week is free for goals beyond what they need.`,
    ].filter(Boolean);
    return {
      title: 'Organizing your week',
      lines,
      tone: over.length || cap.balance < 0 ? 'warning' : 'success',
      links: [{ label: 'Open week view', to: '/schedule?view=week' }, { label: 'Conflict Center', to: '/conflicts' }],
    };
  }

  if (parse.intent === 'organize-goals') {
    const active = ws.goals.filter(isActiveGoal);
    const soon = active.filter((g) => daysUntil(g.targetDate) <= 92).sort((a, b) => a.targetDate.localeCompare(b.targetDate));
    const overdue = active.filter((g) => goalHealth(g) === 'overdue');
    const rank: Record<string, number> = { HIGH: 0, MEDIUM: 1, LOW: 2 };
    const focus = [...active].sort((a, b) => rank[a.priority] - rank[b.priority] || a.targetDate.localeCompare(b.targetDate)).slice(0, 3);
    const lines = [
      `${active.length} active goal${active.length === 1 ? '' : 's'} need ${hours(cap.required)} a week. You have ${hours(cap.available)} available.`,
      soon.length
        ? `Due in the next three months: ${soon.map((g) => `${g.title} (${dateLabel(g.targetDate)}, ${percent(g.progressPercent)} done)`).join('; ')}.`
        : 'No goals are due in the next three months.',
      overdue.length ? `Overdue: ${overdue.map((g) => g.title).join(', ')}. Pick a new date or mark them complete.` : '',
      focus.length ? `Suggested focus order (priority, then deadline): ${focus.map((g, i) => `${i + 1}. ${g.title}`).join('  ')}` : '',
    ].filter(Boolean);
    return { title: 'Your goals for the next three months', lines, tone: overdue.length ? 'warning' : 'info', links: [{ label: 'Open Life Map', to: '/life-map' }] };
  }

  if (parse.intent === 'budget-status') {
    const b = ws.budget;
    // Personal mode: totals are the server's. If they could not be loaded, say so instead of quoting zeros.
    if (b.source === 'unavailable') {
      return {
        title: 'Your budget',
        lines: ['Your budget totals are unavailable because the server could not calculate them. Open the budget page and retry.'],
        links: [{ label: 'Open budget', to: '/budget' }],
        tone: 'warning',
      };
    }
    const target = ws.preferences.savingsTarget;
    const cats = new Map<string, number>();
    ws.expenses.forEach((e) => cats.set(e.category, (cats.get(e.category) ?? 0) + monthlyAmount(e)));
    const top = Array.from(cats.entries()).sort((a, b) => b[1] - a[1]).slice(0, 3);
    const lines = [
      `Monthly income ${money(b.totalMonthlyIncome)}, expenses ${money(b.totalMonthlyExpenses)}, balance ${money(b.remainingMonthlyBalance)}.`,
      target
        ? b.remainingMonthlyBalance >= target
          ? `That covers your ${money(target)} savings target with ${money(b.remainingMonthlyBalance - target)} to spare.`
          : `That's ${money(target - b.remainingMonthlyBalance)} short of your ${money(target)} savings target.`
        : 'No savings target is set.',
      top.length
        ? `Largest expense categories: ${top.map(([c, v]) => `${c} ${money(v)} (${percent(b.totalMonthlyExpenses ? (v / b.totalMonthlyExpenses) * 100 : 0)})`).join(', ')}.`
        : 'No expenses recorded yet.',
      top.length ? `Cutting ${top[0][0]} by 10% would add ${money(top[0][1] * 0.1)} a month.` : '',
      "Life Simulator can't tell which expenses are unnecessary. Review the largest categories and try a reduction in What If?.",
    ].filter(Boolean);
    const sim = top.length
      ? `/what-if/new?preset=MONTHLY_EXPENSES&v_MONTHLY_EXPENSES=${Math.round((b.totalMonthlyExpenses - top[0][1] * 0.1) * 100) / 100}&name=${encodeURIComponent(`Cut ${top[0][0]} by 10%`)}`
      : '/what-if/new?preset=MONTHLY_EXPENSES';
    return {
      title: 'Your budget',
      lines,
      tone: b.remainingMonthlyBalance >= target ? 'success' : 'warning',
      links: [{ label: 'Open budget', to: '/budget' }, { label: 'Simulate lower expenses', to: sim }],
    };
  }

  // conflicts
  const c = ws.conflicts;
  if (c.status !== 'ready') {
    return {
      title: 'Conflicts',
      lines: [c.status === 'loading' ? 'Conflict detection is still running. Ask again in a moment.' : `Conflict detection is unavailable: ${c.error}`],
      links: [{ label: 'Conflict Center', to: '/conflicts' }],
      tone: 'warning',
    };
  }
  return {
    title: c.items.length ? `${c.items.length} active conflict${c.items.length === 1 ? '' : 's'}` : 'No conflicts',
    lines: c.items.length ? c.items.map((x) => `${x.title}: ${x.explanation} Next step: ${x.suggestedSolution}`) : ['Your plan has no detected conflicts.'],
    links: [{ label: 'Conflict Center', to: '/conflicts' }],
    tone: c.items.length ? 'danger' : 'success',
  };
}
