import { useMemo, useState } from 'react';
import { ChartNoAxesColumn, Pencil, PiggyBank, Plus, Scale, Trash2, TrendingDown, TrendingUp, Wallet } from 'lucide-react';
import { Badge, Button, Card, CardBody, CardHeader, cn, PageHeader, Stat, TextLink } from '@/components/ui/core';
import { BarList, CHART, ColumnChart, Donut, Meter, SEMANTIC } from '@/components/ui/charts';
import { EmptyState, ErrorState, Notice, SourceTag, useToast } from '@/components/ui/feedback';
import { SearchInput, Segmented } from '@/components/ui/form';
import { ConfirmDialog, Menu } from '@/components/ui/overlay';
import { DataTable, type Column } from '@/components/ui/table';
import { Tabs, TabPanel } from '@/components/ui/tabs';
import { EntryFormDialog } from '@/components/domain/forms';
import { monthlyAmount } from '@/lib/calc';
import { dateLabel, LABELS, money, percent } from '@/lib/format';
import type { BudgetEntry, EntryKind } from '@/lib/types';
import { hrefFor } from '@/router';
import { useWorkspace } from '@/state/workspace';

type Period = 'week' | 'month' | 'year';
const FACTOR: Record<Period, number> = { week: 12 / 52, month: 1, year: 12 };
const PERIOD_LABEL: Record<Period, string> = { week: 'per week', month: 'per month', year: 'per year' };

export function BudgetPage() {
  const ws = useWorkspace();
  const toast = useToast();
  const [period, setPeriod] = useState<Period>('month');
  const [tab, setTab] = useState<EntryKind>('expense');
  const [search, setSearch] = useState('');
  const [dialog, setDialog] = useState<{ kind: EntryKind; entry?: BudgetEntry } | null>(null);
  const [deleting, setDeleting] = useState<{ kind: EntryKind; entry: BudgetEntry } | null>(null);

  const b = ws.budget;
  const f = FACTOR[period];
  const p = (v: number) => money(v * f);
  const target = ws.preferences.savingsTarget;
  const balance = b.remainingMonthlyBalance;
  const hasEntries = ws.income.length + ws.expenses.length > 0;
  // Read from the budget summary (the server's value in personal mode); the page does no percentage arithmetic.
  const utilization = b.source !== 'unavailable' && b.totalMonthlyIncome > 0 ? b.budgetUtilizationPercent : undefined;

  const categories = useMemo(() => {
    if (b.expenseCategories?.length) {
      const top = b.expenseCategories.slice(0, 5).map((c) => [c.category, c.monthlyAmount] as [string, number]);
      const rest = b.expenseCategories.slice(5).reduce((s, c) => s + c.monthlyAmount, 0);
      return [...top, ...(rest > 0 ? [['Other categories', rest] as [string, number]] : [])];
    }
    const map = new Map<string, number>();
    for (const e of ws.expenses) map.set(e.category, (map.get(e.category) ?? 0) + monthlyAmount(e));
    const sorted = Array.from(map.entries()).sort((a, b) => b[1] - a[1]);
    const top = sorted.slice(0, 5);
    const rest = sorted.slice(5).reduce((s, [, v]) => s + v, 0);
    return [...top, ...(rest > 0 ? [['Other categories', rest] as [string, number]] : [])];
  }, [b.expenseCategories, ws.expenses]);

  const trends = useMemo(() => {
    if (b.monthlyTrends?.length) return b.monthlyTrends;
    const months = new Set<string>();
    ws.income.forEach((i) => i.entryDate && months.add(i.entryDate.slice(0, 7)));
    ws.expenses.forEach((e) => e.entryDate && months.add(e.entryDate.slice(0, 7)));
    return Array.from(months).sort().map((ym) => {
      const inc = ws.income.filter((i) => (i.entryDate ?? '').startsWith(ym)).reduce((s, i) => s + monthlyAmount(i), 0);
      const exp = ws.expenses.filter((e) => (e.entryDate ?? '').startsWith(ym)).reduce((s, e) => s + monthlyAmount(e), 0);
      return { period: ym, income: inc, expenses: exp, balance: inc - exp };
    });
  }, [b.monthlyTrends, ws.income, ws.expenses]);

  const summarySource = b.source === 'server' ? 'server-calculated' : 'calculated';

  const columns = (kind: EntryKind): Column<BudgetEntry>[] => [
    {
      key: 'title',
      header: 'Name',
      sortValue: (e) => e.title.toLowerCase(),
      cell: (e) => (
        <span>
          <span className="block font-medium text-ink">{e.title}</span>
          <span className="block text-xs text-ink-3">{e.category}{e.entryDate ? ` · ${dateLabel(e.entryDate)}` : ''}</span>
        </span>
      ),
    },
    { key: 'frequency', header: 'Frequency', sortValue: (e) => e.frequency, cell: (e) => <Badge>{LABELS.frequency[e.frequency]}</Badge> },
    { key: 'amount', header: 'Recorded amount', align: 'right', sortValue: (e) => e.amount, cell: (e) => <span className="font-medium text-ink">{money(e.amount, { cents: true })}</span> },
    {
      key: 'converted',
      header: `Calculated ${PERIOD_LABEL[period]}`,
      align: 'right',
      sortValue: (e) => monthlyAmount(e),
      cell: (e) => <span className={kind === 'income' ? 'text-success' : 'text-danger'}>{money(monthlyAmount(e) * f, { cents: true })}</span>,
    },
    { key: 'share', header: 'Share', align: 'right', hideBelow: 'lg', sortValue: (e) => monthlyAmount(e), cell: (e) => {
      const total = kind === 'income' ? b.totalMonthlyIncome : b.totalMonthlyExpenses;
      return total > 0 ? percent((monthlyAmount(e) / total) * 100) : '—';
    } },
    {
      key: 'actions',
      header: '',
      align: 'right',
      cell: (e) => (
        <Menu
          label={`Actions for ${e.title}`}
          items={[
            { label: 'Edit', icon: Pencil, onSelect: () => setDialog({ kind, entry: e }) },
            { label: 'Delete', icon: Trash2, tone: 'danger', onSelect: () => setDeleting({ kind, entry: e }) },
          ]}
        />
      ),
    },
  ];

  const list = (kind: EntryKind) => (kind === 'income' ? ws.income : ws.expenses).filter((e) => `${e.title} ${e.category}`.toLowerCase().includes(search.trim().toLowerCase()));

  return (
    <div className="flex flex-col gap-6">
      <PageHeader
        eyebrow="Financial planning"
        title="Budget"
        description="Recurring income and expenses, your monthly balance and how it compares to your savings target."
        meta={
          <>
            <SourceTag source={ws.mode === 'demo' ? 'demo' : 'server'} tip={ws.mode === 'demo' ? undefined : 'Income and expense entries are stored in your account.'} />
            <SourceTag source={summarySource} tip={b.source === 'server' ? 'Totals come from GET /budget/summary. Weekly entries × 52 ÷ 12.' : 'Totals calculated in this browser. Weekly entries × 52 ÷ 12.'} />
          </>
        }
        actions={
          <>
            <Button icon={TrendingUp} onClick={() => setDialog({ kind: 'income' })}>
              Add income
            </Button>
            <Button variant="primary" icon={TrendingDown} onClick={() => setDialog({ kind: 'expense' })}>
              Add expense
            </Button>
          </>
        }
      />

      {ws.sectionErrors.budget ? (
        <Card>
          <ErrorState message={ws.sectionErrors.budget} onRetry={() => void ws.reload()} />
        </Card>
      ) : !hasEntries ? (
        <Card>
          <EmptyState
            icon={Wallet}
            title="No income or expenses yet"
            description="Add recurring amounts (monthly or weekly). Life Simulator converts them to a monthly balance and checks it against your savings target and goal budgets."
            action={
              <>
                <Button icon={TrendingUp} onClick={() => setDialog({ kind: 'income' })}>
                  Add income
                </Button>
                <Button variant="primary" icon={TrendingDown} onClick={() => setDialog({ kind: 'expense' })}>
                  Add expense
                </Button>
              </>
            }
          />
        </Card>
      ) : (
        <>
          <div className="flex flex-wrap items-center justify-between gap-3">
            <Segmented
              label="Show amounts per"
              value={period}
              onChange={setPeriod}
              options={[
                { value: 'week', label: 'Weekly' },
                { value: 'month', label: 'Monthly' },
                { value: 'year', label: 'Yearly' },
              ]}
            />
            <p className="text-xs text-ink-3">
              Amounts are recurring and have no dates. {period !== 'month' && `Converted from monthly totals (${period === 'week' ? '× 12 ÷ 52' : '× 12'}).`}
            </p>
          </div>

          <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
            <Stat label={`Income ${PERIOD_LABEL[period]}`} value={p(b.totalMonthlyIncome)} icon={TrendingUp} tone="success" hint={`${b.incomeEntriesCount} entr${b.incomeEntriesCount === 1 ? 'y' : 'ies'}`} />
            <Stat label={`Expenses ${PERIOD_LABEL[period]}`} value={p(b.totalMonthlyExpenses)} icon={TrendingDown} tone="danger" hint={`${b.expenseEntriesCount} entr${b.expenseEntriesCount === 1 ? 'y' : 'ies'}`} />
            <Stat label={`Balance ${PERIOD_LABEL[period]}`} value={p(balance)} icon={Scale} tone={balance < 0 ? 'danger' : 'primary'} hint={balance < 0 ? 'Spending exceeds income' : 'Income minus expenses'} />
            <Stat
              label="Savings target"
              value={p(target)}
              icon={PiggyBank}
              tone={balance >= target ? 'success' : 'warning'}
              hint={balance >= target ? `${p(balance - target)} above target` : `${p(target - balance)} short of target`}
            />
          </div>

          <div className="grid gap-6 lg:grid-cols-3">
            <Card className="min-w-0 overflow-hidden">
              <CardHeader icon={Scale} title="Income vs expenses" description={`Totals ${PERIOD_LABEL[period]}`} />
              <CardBody className="pt-1">
                <BarList
                  label="Income and expenses"
                  items={[
                    { label: 'Income', value: b.totalMonthlyIncome * f, color: SEMANTIC.success, display: p(b.totalMonthlyIncome) },
                    { label: 'Expenses', value: b.totalMonthlyExpenses * f, color: SEMANTIC.danger, display: p(b.totalMonthlyExpenses) },
                    { label: 'Savings target', value: target * f, color: SEMANTIC.info, display: p(target) },
                  ]}
                />
                {utilization !== undefined ? (
                  <p className="mt-4 text-xs text-ink-3">
                    Budget utilization: expenses use <span className={cn('font-semibold', utilization > 100 ? 'text-danger' : 'text-ink')}>{percent(utilization)}</span> of income.
                  </p>
                ) : (
                  <p className="mt-4 text-xs text-ink-3">Add income to see budget utilization.</p>
                )}
              </CardBody>
            </Card>

            <Card className="min-w-0 overflow-hidden">
              <CardHeader icon={Wallet} title="Where expenses go" description="By category, monthly equivalent" />
              <CardBody className="pt-1">
                {categories.length ? (
                  <Donut
                    label="Expenses by category"
                    size={128}
                    layout="col"
                    segments={categories.map(([label, value], i) => ({ label, value, color: CHART[i % CHART.length], display: p(value) }))}
                    center={
                      <>
                        <span className="text-sm font-semibold text-ink tabular-nums">{p(b.totalMonthlyExpenses)}</span>
                        <span className="text-2xs text-ink-3">{PERIOD_LABEL[period]}</span>
                      </>
                    }
                  />
                ) : (
                  <EmptyState compact icon={Wallet} title="No expenses recorded" description="An empty list is different from expenses of $0. Nothing has been entered yet." />
                )}
              </CardBody>
            </Card>

            <Card className="min-w-0 overflow-hidden">
              <CardHeader
                icon={PiggyBank}
                title="Savings progress"
                description="Monthly balance vs. target"
                actions={
                  <TextLink href={hrefFor('/settings/preferences')} className="text-xs">
                    Change target
                  </TextLink>
                }
              />
              <CardBody className="pt-1">
                <Meter
                  label="Monthly balance versus savings target"
                  value={balance}
                  target={target}
                  valueLabel={`${money(balance)} available`}
                  targetLabel={`Target ${money(target)}`}
                />
                <p className="mt-4 text-xs text-ink-3">
                  {target === 0
                    ? 'No savings target set yet.'
                    : balance >= target
                      ? `You can meet your target with ${money(balance - target)} to spare each month.`
                      : `Reduce expenses or increase income by ${money(target - balance)} a month to reach the target.`}
                </p>
                {balance < target && (
                  <Button size="sm" className="mt-3" onClick={() => (window.location.hash = '/what-if/new?preset=MONTHLY_EXPENSES')}>
                    Simulate lower expenses
                  </Button>
                )}
              </CardBody>
            </Card>
          </div>

          {trends.length > 0 && (
            <Card>
              <CardHeader icon={ChartNoAxesColumn} title="Monthly financial trends" description="Net monthly balance grouped by entry date period." />
              <CardBody className="pt-1">
                <ColumnChart
                  label="Monthly net balance by period"
                  columns={trends.map((pt) => ({
                    key: pt.period,
                    label: pt.period,
                    value: Math.max(0, pt.balance),
                    display: money(pt.balance),
                    flagged: pt.balance < 0,
                    highlight: true,
                  }))}
                />
              </CardBody>
            </Card>
          )}

          <Card>
            <div className="flex flex-col gap-3 px-4 pt-2 sm:flex-row sm:items-end sm:justify-between sm:px-5">
              <Tabs
                idBase="budget-entries"
                label="Budget entries"
                value={tab}
                onChange={setTab}
                className="border-b-0"
                items={[
                  { value: 'expense', label: 'Expenses', icon: TrendingDown, count: ws.expenses.length },
                  { value: 'income', label: 'Income', icon: TrendingUp, count: ws.income.length },
                ]}
              />
              <div className="flex gap-2 pb-2">
                <SearchInput value={search} onChange={setSearch} label="Search entries" placeholder="Search entries" className="flex-1 sm:w-56" />
                <Button icon={Plus} onClick={() => setDialog({ kind: tab })}>
                  <span className="hidden sm:inline">Add {tab === 'income' ? 'income' : 'expense'}</span>
                </Button>
              </div>
            </div>
            <TabPanel idBase="budget-entries" value={tab}>
              <DataTable
                key={tab}
                rows={list(tab)}
                columns={columns(tab)}
                rowKey={(e) => e.id}
                caption={tab === 'income' ? 'Income entries' : 'Expense entries'}
                initialSort={{ key: 'converted', dir: 'desc' }}
                empty={
                  <EmptyState
                    compact
                    icon={tab === 'income' ? TrendingUp : TrendingDown}
                    title={search ? 'No entries match your search' : `No ${tab === 'income' ? 'income' : 'expenses'} recorded`}
                    action={!search && <Button size="sm" onClick={() => setDialog({ kind: tab })}>Add {tab === 'income' ? 'income' : 'expense'}</Button>}
                  />
                }
                mobileRow={(e) => (
                  <div className="flex items-start gap-3">
                    <div className="min-w-0 flex-1">
                      <p className="font-medium text-ink">{e.title}</p>
                      <p className="text-xs text-ink-3">
                        {e.category} · {LABELS.frequency[e.frequency]} {money(e.amount, { cents: true })}
                      </p>
                      <p className={cn('mt-1 text-xs', tab === 'income' ? 'text-success' : 'text-danger')}>
                        {money(monthlyAmount(e) * f, { cents: true })} {PERIOD_LABEL[period]} (calculated)
                      </p>
                    </div>
                    <Menu
                      label={`Actions for ${e.title}`}
                      items={[
                        { label: 'Edit', icon: Pencil, onSelect: () => setDialog({ kind: tab, entry: e }) },
                        { label: 'Delete', icon: Trash2, tone: 'danger', onSelect: () => setDeleting({ kind: tab, entry: e }) },
                      ]}
                    />
                  </div>
                )}
              />
            </TabPanel>
          </Card>
        </>
      )}

      <EntryFormDialog open={Boolean(dialog)} kind={dialog?.kind ?? 'expense'} entry={dialog?.entry} onClose={() => setDialog(null)} />
      <ConfirmDialog
        open={Boolean(deleting)}
        onClose={() => setDeleting(null)}
        title={`Delete "${deleting?.entry.title}"?`}
        description={`This ${deleting?.kind === 'income' ? 'income' : 'expense'} entry (${deleting ? money(deleting.entry.amount, { cents: true }) : ''} ${deleting ? LABELS.frequency[deleting.entry.frequency].toLowerCase() : ''}) is ${ws.mode === 'demo' ? 'removed from the demo workspace' : 'permanently removed from your account'}.`}
        confirmLabel="Delete entry"
        onConfirm={async () => {
          if (!deleting) return;
          await ws.deleteEntry(deleting.kind, deleting.entry.id);
          toast({ tone: 'success', title: 'Entry deleted', description: deleting.entry.title });
        }}
      />
    </div>
  );
}
