import { createContext, useContext, useState } from 'react';
import { CircleHelp, Download, FileText, FlaskConical, Info, RefreshCw, ShieldCheck, TriangleAlert } from 'lucide-react';
import { Badge, Button, Card, CardBody, CardHeader } from '@/components/ui/core';
import { ErrorState, LoadingState, Notice, useToast } from '@/components/ui/feedback';
import { API_BASE_URL, errorMessage } from '@/lib/api';
import { agentApi, capabilityLabel, describeProvider, downloadReport, sourceSummary, stepLabel, type Analysis, type Report, type StepView } from '@/lib/agent';
import {
  baselineFigures,
  baselineFindings,
  comparisonView,
  firstMonthText,
  formatFigure,
  objectiveRows,
  outlookWords,
  priorityMethodLabel,
  priorityTone,
  priorityView,
  riskView,
  scenarioRows,
  staleNotice,
  statusNote,
  STATUS_LABEL,
  statusTone,
  STEP_STATUS_LABEL,
  stepTone,
  trajectoryView,
  type Figure,
  type Unit,
} from '@/lib/analysisView';
import { CRITERIA } from '@/lib/builder';
import { coverageShortfalls, coverageSummary, hiddenCheckCount, metricStateLabel } from '@/lib/coverage';
import { dateLabel } from '@/lib/format';

const CRITERION_LABEL: Record<string, string> = Object.fromEntries(CRITERIA.map((c) => [c.key, c.label]));

/** The currency of the analysed amounts (the decision's, else the account's): a label only, nothing is converted. */
const AnalysisCurrency = createContext<string | null | undefined>(undefined);
function useFmt() {
  const currency = useContext(AnalysisCurrency);
  return (value: number | null, unit: Unit, signed = false) => formatFigure(value, unit, signed, currency);
}

function List({ items, label }: { items: string[]; label: string }) {
  if (!items.length) return null;
  return (
    <div>
      <h4 className="mb-1 text-xs font-semibold text-ink-2">{label}</h4>
      <ul className="ml-4 grid list-disc gap-1 text-sm text-ink-2">
        {items.map((t) => (
          <li key={t}>{t}</li>
        ))}
      </ul>
    </div>
  );
}

function FigureGrid({ figures }: { figures: Figure[] }) {
  const fmt = useFmt();
  return (
    <dl className="grid grid-cols-2 gap-2 sm:grid-cols-3 lg:grid-cols-4">
      {figures.map((f) => (
        <div key={f.key} className="rounded-lg border border-line bg-sunken/40 px-3 py-2">
          <dt className="text-2xs text-ink-3">{f.label}</dt>
          <dd className={`text-sm font-semibold tabular-nums ${f.value !== null && f.value < 0 && (f.key === 'timeBalance' || f.key === 'monthlyBalance') ? 'text-danger' : 'text-ink'}`}>
            {fmt(f.value, f.unit, f.key === 'timeBalance' || f.key === 'monthlyBalance')}
            {f.bound && <span className="ml-1 text-2xs font-normal text-ink-3">({f.bound}: some goals have no figure yet)</span>}
          </dd>
        </div>
      ))}
    </dl>
  );
}

/** What could not be calculated, in the server's own words: label, reason and what the figure needs. */
function CoverageCard({ analysis }: { analysis: Analysis }) {
  const c = analysis.coverage;
  const missing = coverageShortfalls(c);
  const assumptions = c?.assumptions ?? [];
  if (!c || (missing.length === 0 && assumptions.length === 0)) return null;
  const hidden = hiddenCheckCount(c);
  return (
    <Card>
      <CardHeader title="What could not be calculated" description={coverageSummary(c)} />
      <CardBody className="grid gap-4">
        {missing.length > 0 && (
          <ul className="grid gap-2">
            {missing.map((m) => (
              <li key={m.key} className="rounded-lg border border-line px-3 py-2 text-sm">
                <p className="flex flex-wrap items-center gap-2 font-medium text-ink">
                  {m.label}
                  <Badge tone={m.status === 'PARTIAL' ? 'warning' : 'neutral'}>{metricStateLabel(m.status)}</Badge>
                </p>
                {m.reason && <p className="text-xs text-ink-3">{m.reason}</p>}
                {m.needs.length > 0 && <p className="mt-0.5 text-xs text-ink-2">Needs: {m.needs.join('; ')}</p>}
              </li>
            ))}
          </ul>
        )}
        {hidden > 0 && <p className="text-2xs text-ink-3">{hidden === 1 ? 'One check that does not apply to what is recorded is counted above but not listed.' : `${hidden} checks that do not apply to what is recorded are counted above but not listed.`}</p>}
        <List label="Assumptions made because something is unknown" items={assumptions} />
      </CardBody>
    </Card>
  );
}

/** One stored analysis: what ran, where each part came from, the verified figures and the explanation. */
export function AnalysisResult({
  analysis,
  onAnalyzeAgain,
  analyzingAgain,
  currency,
}: {
  analysis: Analysis;
  onAnalyzeAgain?: () => void;
  analyzingAgain?: boolean;
  /** The currency named for the analysed decision; undefined or null falls back to the account currency. */
  currency?: string | null;
}) {
  const a = analysis;
  const figures = baselineFigures(a);
  const findings = baselineFindings(a);
  const n = a.narrative;
  const stale = staleNotice(a);
  const note = statusNote(a.status);
  return (
    <AnalysisCurrency.Provider value={currency ?? undefined}>
    <div className="grid gap-5">
      {stale.show && (
        <Notice
          tone="warning"
          icon={RefreshCw}
          title="Outdated"
          action={
            stale.canRerun && onAnalyzeAgain ? (
              <Button size="sm" variant="primary" icon={RefreshCw} loading={analyzingAgain} onClick={onAnalyzeAgain}>
                Analyze again
              </Button>
            ) : undefined
          }
        >
          <span role="status">{stale.reason}</span>
          {!stale.canRerun && <span className="mt-1 block">You built this analysis step by step. Run it again from “Build it myself” in the Decision Lab.</span>}
          <span className="mt-1 block">The figures below are exactly what was calculated then. They are not recalculated when you open them.</span>
        </Notice>
      )}
      <Card>
        <CardHeader
          icon={FlaskConical}
          title={a.objective}
          description={`${a.entityName || 'My own plan'} · ${capabilityLabel(a.capability)}${a.version ? ` · version ${a.version} of this decision` : ''}`}
          actions={<Badge tone={statusTone(a.status)}>{STATUS_LABEL[a.status] ?? a.status}</Badge>}
        />
        <CardBody className="grid gap-4">
          {note && (
            <p className="flex items-start gap-1.5 text-xs text-ink-2">
              <Info className="mt-0.5 size-3.5 shrink-0" aria-hidden />
              <span>{note}</span>
            </p>
          )}
          <p className="flex items-start gap-1.5 text-xs text-ink-3">
            <ShieldCheck className="mt-0.5 size-3.5 shrink-0" aria-hidden />
            <span>{sourceSummary(a)}</span>
          </p>
          {a.coverage && <p className="text-xs text-ink-2">{coverageSummary(a.coverage)}.</p>}
          {a.provider.fallbackUsed && (
            <Notice tone="warning" title="Fallback provider used">
              My Custom AI did not answer{a.provider.fallbackReason ? ` (${a.provider.fallbackReason})` : ''}. System AI ({describeProvider({ ...a.provider, source: null })}) was used because your settings allow it.
            </Notice>
          )}
          {!a.provider.providerUsed && a.provider.statusMessage && (
            <Notice tone="neutral" title="No AI took part in this analysis">
              {a.provider.statusMessage} Every figure below was still produced by the deterministic engine.
            </Notice>
          )}
          {a.narrativeNote && (
            <Notice tone="info" icon={Info}>
              {a.narrativeNote}
            </Notice>
          )}
          {a.warnings.map((w) => (
            <Notice key={w} tone="warning" icon={TriangleAlert}>
              {w}
            </Notice>
          ))}
          {a.status === 'NEEDS_CLARIFICATION' && (
            <Notice tone="warning" icon={CircleHelp} title={a.clarification ?? 'More information is needed'}>
              {a.missingInformation.length > 0 && (
                <ul className="mt-1 ml-4 list-disc">
                  {a.missingInformation.map((m) => (
                    <li key={`${m.field}-${m.question}`}>
                      {m.question} <span className="text-ink-3">({m.severity === 'REQUIRED' ? 'needed' : m.severity === 'QUALITY' ? 'sharpens the result' : 'optional'})</span>
                    </li>
                  ))}
                </ul>
              )}
              <span className="mt-1 block">Add it in the AI Assistant or on the data pages, then run the analysis again. The steps that could run are shown below.</span>
            </Notice>
          )}
        </CardBody>
      </Card>

      <CoverageCard analysis={a} />

      <Card>
        <CardHeader title="Explanation" description="Written from the verified results below. It cannot add figures of its own." />
        <CardBody className="grid gap-4">
          <p className="text-sm whitespace-pre-wrap text-ink">{n.summary || 'No summary was produced.'}</p>
          <List label="Key findings" items={n.keyFindings} />
          <List label="Recommendations" items={n.recommendations} />
          <List label="Assumptions" items={[...n.assumptions, ...a.assumptions.filter((x) => !n.assumptions.includes(x))]} />
          <List label="Limitations" items={n.limitations} />
          <List label="Questions that would sharpen this" items={n.followUpQuestions} />
        </CardBody>
      </Card>

      {figures && (
        <Card>
          <CardHeader title="Your plan today" description="Exact figures from the saved data. Weekly hours and monthly money." />
          <CardBody className="grid gap-4">
            <FigureGrid figures={figures} />
            {findings.length > 0 && (
              <ul className="grid gap-2">
                {findings.map((f) => (
                  <li key={`${f.type}-${f.title}`} className="rounded-lg border border-line px-3 py-2 text-sm">
                    <p className="flex items-center gap-2 font-medium text-ink">
                      {f.title}
                      <Badge tone={f.severity === 'HIGH' || f.severity === 'CRITICAL' ? 'danger' : f.severity === 'MEDIUM' ? 'warning' : 'neutral'}>{f.severity.toLowerCase()}</Badge>
                    </p>
                    <p className="text-xs text-ink-3">{f.explanation}</p>
                  </li>
                ))}
              </ul>
            )}
            {findings.length === 0 && <p className="text-xs text-ink-3">The engine found no conflicts in the saved plan.</p>}
            <ObjectivesTable analysis={a} />
          </CardBody>
        </Card>
      )}

      {a.steps
        .filter((s) => s.tool !== 'get_entity_summary' && s.tool !== 'build_report')
        .map((s) => (
          <StepCard key={s.tool} step={s} />
        ))}

      <ReportCard analysis={a} />

      <p className="text-2xs text-ink-3">
        Engine {a.engineVersion} · prompt {a.promptVersion} · capability contract {a.contractVersion} · analysis {a.analysisId} · {a.createdAt ? new Date(a.createdAt).toLocaleString() : ''}. A stored analysis is never recalculated.
      </p>
    </div>
    </AnalysisCurrency.Provider>
  );
}

function ObjectivesTable({ analysis }: { analysis: Analysis }) {
  const fmt = useFmt();
  const rows = objectiveRows(analysis);
  if (!rows.length) return null;
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[32rem] text-left text-xs">
        <caption className="sr-only">Goals or objectives in the plan</caption>
        <thead className="text-ink-3">
          <tr>
            <th className="py-1.5 pr-3 font-medium">Goal</th>
            <th className="py-1.5 pr-3 font-medium">Status</th>
            <th className="py-1.5 pr-3 text-right font-medium">Hours/wk</th>
            <th className="py-1.5 pr-3 text-right font-medium">Cost</th>
            <th className="py-1.5 font-medium">Due</th>
          </tr>
        </thead>
        <tbody className="divide-y divide-line text-ink-2">
          {rows.map((r) => (
            <tr key={r.name}>
              <td className="py-1.5 pr-3 font-medium text-ink">{r.name}</td>
              <td className="py-1.5 pr-3">{r.status.replace(/_/g, ' ').toLowerCase()}</td>
              <td className="py-1.5 pr-3 text-right tabular-nums">{fmt(r.weeklyHours, 'hours')}</td>
              <td className="py-1.5 pr-3 text-right tabular-nums">{fmt(r.cost, 'money')}</td>
              <td className="py-1.5">{r.targetDate ? dateLabel(r.targetDate) : '—'}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/* ---------------- one step ---------------- */

function StepCard({ step }: { step: StepView }) {
  return (
    <Card>
      <CardHeader
        title={stepLabel(step.tool)}
        description={capabilityLabel(step.capability)}
        actions={
          <Badge tone={stepTone(step.status)} dot>
            {STEP_STATUS_LABEL[step.status] ?? step.status}
          </Badge>
        }
      />
      <CardBody className="grid gap-3">
        {step.message && <p className="text-xs text-ink-3">{step.message}</p>}
        {step.status === 'COMPLETED' && <StepBody step={step} />}
      </CardBody>
    </Card>
  );
}

function Notes({ assumptions, warnings }: { assumptions: string[]; warnings: string[] }) {
  return (
    <>
      {warnings.map((w) => (
        <p key={w} className="flex items-start gap-1.5 text-xs text-warning">
          <TriangleAlert className="mt-0.5 size-3.5 shrink-0" aria-hidden />
          {w}
        </p>
      ))}
      {assumptions.length > 0 && (
        <details className="text-xs text-ink-3">
          <summary className="cursor-pointer">Assumptions ({assumptions.length})</summary>
          <ul className="mt-1 ml-4 list-disc">
            {assumptions.map((t) => (
              <li key={t}>{t}</li>
            ))}
          </ul>
        </details>
      )}
    </>
  );
}

function StepBody({ step }: { step: StepView }) {
  switch (step.tool) {
    case 'run_simulation':
      return <Scenarios step={step} />;
    case 'project_trajectory':
      return <Trajectory step={step} />;
    case 'analyze_risk':
      return <Risk step={step} />;
    case 'prioritize_goals':
      return <Priorities step={step} />;
    case 'compare_alternatives':
      return <Comparison step={step} />;
    default:
      return (
        <details className="text-xs text-ink-3">
          <summary className="cursor-pointer">Stored result</summary>
          <pre className="mt-1 max-h-72 overflow-auto rounded-lg bg-sunken p-3 text-2xs text-ink-2">{JSON.stringify(step.data, null, 2)}</pre>
        </details>
      );
  }
}

function Scenarios({ step }: { step: StepView }) {
  const fmt = useFmt();
  const rows = scenarioRows(step);
  return (
    <div className="grid gap-3">
      {rows.map((r) => (
        <div key={r.name} className="rounded-lg border border-line p-3 text-sm">
          <p className="font-medium text-ink">{r.name}</p>
          {r.changes.length > 0 && <p className="text-xs text-ink-3">{r.changes.join('; ')}</p>}
          <dl className="mt-2 grid grid-cols-1 gap-2 sm:grid-cols-3">
            <div>
              <dt className="text-2xs text-ink-3">Weekly time balance</dt>
              <dd className="font-semibold tabular-nums">
                {fmt(r.timeBalance, 'hours', true)} <span className="text-xs font-normal text-ink-3">({fmt(r.timeBalanceDelta, 'hours', true)} vs today)</span>
              </dd>
            </div>
            <div>
              <dt className="text-2xs text-ink-3">Monthly balance</dt>
              <dd className="font-semibold tabular-nums">
                {fmt(r.monthlyBalance, 'money', true)} <span className="text-xs font-normal text-ink-3">({fmt(r.monthlyBalanceDelta, 'money', true)} vs today)</span>
              </dd>
            </div>
            <div>
              <dt className="text-2xs text-ink-3">Conflicts</dt>
              <dd className="font-semibold tabular-nums">
                {fmt(r.conflictCount, 'count')} <span className="text-xs font-normal text-ink-3">({fmt(r.conflictDelta, 'count', true)} vs today)</span>
              </dd>
            </div>
          </dl>
          {r.resolved.length > 0 && <p className="mt-2 text-xs text-success">Resolved: {r.resolved.join(', ')}</p>}
          {r.added.length > 0 && <p className="mt-1 text-xs text-danger">New: {r.added.join(', ')}</p>}
          {r.warnings.map((w) => (
            <p key={w} className="mt-1 text-xs text-warning">
              {w}
            </p>
          ))}
        </div>
      ))}
      {rows.length === 0 && <p className="text-xs text-ink-3">No scenarios were run.</p>}
    </div>
  );
}

function Trajectory({ step }: { step: StepView }) {
  const fmt = useFmt();
  const t = trajectoryView(step);
  if (!t) return null;
  return (
    <div className="grid gap-3 text-sm">
      <dl className="grid grid-cols-2 gap-2 sm:grid-cols-4">
        <Fact label="Months projected" value={String(t.months)} />
        <Fact label={t.openingBalanceAssumed ? 'Opening balance (assumed)' : 'Opening balance'} value={fmt(t.openingBalance, 'money', true)} />
        <Fact label="First month short of time" value={firstMonthText(t.firstTimeDeficitMonth, t.timeKnown)} />
        <Fact label="First month short of funds" value={firstMonthText(t.firstFundingShortfallMonth, t.fundedKnown)} />
        <Fact label="Funded balance at the end" value={fmt(t.endingFundedBalance, 'money', true)} />
      </dl>
      <div className="max-h-72 overflow-auto">
        <table className="w-full min-w-[40rem] text-left text-xs">
          <caption className="sr-only">Month by month projection. A dash means the figure could not be calculated from what is recorded.</caption>
          <thead className="text-ink-3">
            <tr>
              <th className="py-1 pr-3 font-medium">Month</th>
              <th className="py-1 pr-3 text-right font-medium">Monthly balance</th>
              <th className="py-1 pr-3 text-right font-medium">Cash</th>
              <th className="py-1 pr-3 text-right font-medium">Objective costs due</th>
              <th className="py-1 pr-3 text-right font-medium">After objective costs</th>
              <th className="py-1 pr-3 text-right font-medium">Time balance</th>
              <th className="py-1 text-right font-medium">Conflicts</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-line text-ink-2">
            {t.periods.map((p) => (
              <tr key={p.month}>
                <td className="py-1 pr-3">{p.month === 0 ? 'Now' : `${p.month} (${p.date})`}</td>
                <td className="py-1 pr-3 text-right tabular-nums">{fmt(p.monthlyBalance, 'money', true)}</td>
                <td className="py-1 pr-3 text-right tabular-nums">{fmt(p.cashBalance, 'money', true)}</td>
                <td className="py-1 pr-3 text-right tabular-nums">{fmt(p.dueObjectiveCosts, 'money')}</td>
                <td className="py-1 pr-3 text-right tabular-nums">{fmt(p.fundedBalance, 'money', true)}</td>
                <td className="py-1 pr-3 text-right tabular-nums">{fmt(p.timeBalance, 'hours', true)}</td>
                <td className="py-1 text-right tabular-nums">{fmt(p.conflictCount, 'count')}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {t.objectives.length > 0 && (
        <ul className="grid gap-1 text-xs text-ink-2">
          {t.objectives.map((o) => (
            <li key={o.name}>
              <span className="font-medium text-ink">{o.name}</span> due in month {o.dueMonth}: {outlookWords(o.fundedAtDue, 'funded', 'not funded', 'funding unknown')},{' '}
              {outlookWords(o.timeFeasibleAtDue, 'time fits', 'time does not fit', 'time fit unknown')}. {o.note}
            </li>
          ))}
        </ul>
      )}
      <Notes assumptions={t.assumptions} warnings={t.warnings} />
    </div>
  );
}

function Fact({ label, value }: { label: string; value: string }) {
  return (
    <div className="rounded-lg border border-line bg-sunken/40 px-3 py-2">
      <dt className="text-2xs text-ink-3">{label}</dt>
      <dd className="text-sm font-semibold tabular-nums text-ink">{value}</dd>
    </div>
  );
}

function Risk({ step }: { step: StepView }) {
  const fmt = useFmt();
  const r = riskView(step);
  if (!r) return null;
  return (
    <div className="grid gap-4 text-sm">
      {r.margins.length > 0 && (
        <div>
          <h4 className="mb-1 text-xs font-semibold text-ink-2">How far things can move before the plan breaks</h4>
          <ul className="grid gap-1 text-xs text-ink-2">
            {r.margins.map((m) => (
              <li key={m.name}>
                <span className="font-medium text-ink">{m.name}:</span> {m.value === null ? 'it cannot break the plan this way' : `${m.unit === 'money' || m.unit.includes('$') ? fmt(m.value, 'money', true) : `${m.value} ${m.unit}`}`}. {m.description}
              </li>
            ))}
          </ul>
        </div>
      )}
      {r.sensitivity.length > 0 && (
        <div className="overflow-x-auto">
          <table className="w-full min-w-[28rem] text-left text-xs">
            <caption className="sr-only">Sensitivity of the plan</caption>
            <thead className="text-ink-3">
              <tr>
                <th className="py-1 pr-3 font-medium">Input</th>
                <th className="py-1 pr-3 font-medium">Change</th>
                <th className="py-1 pr-3 text-right font-medium">Monthly balance</th>
                <th className="py-1 pr-3 text-right font-medium">Time balance</th>
                <th className="py-1 text-right font-medium">Conflicts</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-line text-ink-2">
              {r.sensitivity.map((s) => (
                <tr key={`${s.driver}-${s.direction}-${s.percent}`}>
                  <td className="py-1 pr-3">{s.driver.replace(/_/g, ' ').toLowerCase()}</td>
                  <td className="py-1 pr-3">
                    {s.percent === null ? (
                      '—'
                    ) : (
                      <>
                        {s.direction === 'UP' ? '+' : '−'}
                        {s.percent}%
                      </>
                    )}
                  </td>
                  <td className="py-1 pr-3 text-right tabular-nums">{fmt(s.monthlyBalanceDelta, 'money', true)}</td>
                  <td className="py-1 pr-3 text-right tabular-nums">{fmt(s.timeBalanceDelta, 'hours', true)}</td>
                  <td className="py-1 text-right tabular-nums">{fmt(s.conflictDelta, 'count', true)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {r.register && (
        <div className="grid gap-1 text-xs text-ink-2">
          <h4 className="text-xs font-semibold text-ink-2">Known risks</h4>
          {r.register.items.length === 0 && <p>No risks are recorded.</p>}
          {r.register.items.map((i) => (
            <p key={i.name}>
              <span className="font-medium text-ink">{i.name}</span>: {i.probability === null ? 'no probability given, so it is listed but not weighted' : `${Math.round(i.probability * 100)}% likely`}
              {i.monthlyImpact !== null ? `, ${fmt(i.monthlyImpact, 'money')} per month if it happens` : ''}.
            </p>
          ))}
          <p>
            Expected monthly balance with the weighted risks: {fmt(r.register.expectedMonthlyBalance, 'money', true)}. Worst case if every listed risk happens: {fmt(r.register.worstCaseMonthlyBalance, 'money', true)}.
            {r.register.complete ? '' : ' Some risks have no probability and are not part of the expected figure.'}
          </p>
        </div>
      )}
      {r.sampling && (
        <p className="text-xs text-ink-2">
          Sampling over the ranges you gave ({r.sampling.samples} draws, seed {r.sampling.seed}): monthly balance {fmt(r.sampling.monthlyBalance[0], 'money', true)} / {fmt(r.sampling.monthlyBalance[1], 'money', true)} / {fmt(r.sampling.monthlyBalance[2], 'money', true)} (10th / 50th / 90th percentile). The same seed gives the same result.
        </p>
      )}
      <Notes assumptions={r.assumptions} warnings={r.warnings} />
    </div>
  );
}

function Priorities({ step }: { step: StepView }) {
  const fmt = useFmt();
  const p = priorityView(step);
  if (!p) return null;
  return (
    <div className="grid gap-3 text-sm">
      <p className="text-xs text-ink-3">
        {priorityMethodLabel(p.method)}. Available effort {fmt(p.availableHours, 'hours')} per week
        {p.method === 'SCORE_ORDER_ONLY' ? '' : `; selected ${fmt(p.selectedHours, 'hours')}`}
        {p.method !== 'SCORE_ORDER_ONLY' && p.fundingLimit !== null ? `; funding limit ${fmt(p.fundingLimit, 'money')}, selected ${fmt(p.selectedCost, 'money')}` : ''}.
      </p>
      <ol className="grid gap-2">
        {p.objectives.map((o) => (
          <li key={`${o.rank}-${o.name}`} className="rounded-lg border border-line px-3 py-2">
            <p className="flex flex-wrap items-center gap-2 font-medium text-ink">
              {o.rank}. {o.name}
              <Badge tone={priorityTone(o.decision)}>{o.decision.replace(/_/g, ' ').toLowerCase()}</Badge>
            </p>
            <p className="text-xs text-ink-3">{o.reason}</p>
          </li>
        ))}
      </ol>
      <Notes assumptions={p.assumptions} warnings={p.warnings} />
    </div>
  );
}

function Comparison({ step }: { step: StepView }) {
  const c = comparisonView(step);
  if (!c) return null;
  return (
    <div className="grid gap-3 text-sm">
      <p className="text-xs text-ink-2">
        Highest score: <span className="font-medium text-ink">{c.highestScoring}</span>. {c.rankingStable ? 'The order does not change when the weights are varied.' : 'The order changes when the weights are varied, so treat the ranking with care.'}
      </p>
      <div className="overflow-x-auto">
        <table className="w-full min-w-[32rem] text-left text-xs">
          <caption className="sr-only">Score of each option and the contribution of each criterion</caption>
          <thead className="text-ink-3">
            <tr>
              <th className="py-1 pr-3 font-medium">Option</th>
              <th className="py-1 pr-3 text-right font-medium">Score (0 to 1)</th>
              {c.criteria.map((k) => (
                <th key={k.key} className="py-1 pr-3 text-right font-medium">
                  {CRITERION_LABEL[k.key] ?? k.key}
                  <span className="block font-normal text-ink-3">weight {k.weight === null ? '—' : k.weight}</span>
                </th>
              ))}
            </tr>
          </thead>
          <tbody className="divide-y divide-line text-ink-2">
            {c.ranking.map((r) => (
              <tr key={r.name}>
                <td className="py-1.5 pr-3 font-medium text-ink">
                  {r.rank}. {r.name}
                </td>
                <td className="py-1.5 pr-3 text-right tabular-nums">{r.totalScore === null ? '—' : r.totalScore}</td>
                {c.criteria.map((k) => {
                  const p = r.parts.find((x) => x.criterion === k.key);
                  return (
                    <td key={k.key} className="py-1.5 pr-3 text-right tabular-nums">
                      {p?.raw === null || p === undefined ? '—' : p.raw}
                      <span className="block text-ink-3">+{p?.contribution === null || p === undefined ? '—' : p.contribution}</span>
                    </td>
                  );
                })}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {c.criteria.length > 0 && (
        <p className="text-xs text-ink-3">
          Best on each criterion: {c.criteria.map((k) => `${CRITERION_LABEL[k.key] ?? k.key}: ${k.best || '—'}`).join('; ')}. The small figure under each value is what that criterion added to the score.
        </p>
      )}
      <List label="Trade-offs" items={c.tradeOffs} />
      <List label="The ranking changes when" items={c.rankingChangesWhen} />
      <Notes assumptions={c.assumptions} warnings={c.warnings} />
    </div>
  );
}

/* ---------------- report ---------------- */

function ReportCard({ analysis }: { analysis: Analysis }) {
  const toast = useToast();
  const [state, setState] = useState<{ status: 'idle' | 'loading' | 'ready' | 'error'; report?: Report; error?: string }>({ status: 'idle' });
  const hasData = analysis.steps.some((s) => s.status === 'COMPLETED');

  const open = async () => {
    setState({ status: 'loading' });
    try {
      setState({ status: 'ready', report: await agentApi.report(analysis.analysisId) });
    } catch (e) {
      setState({ status: 'error', error: errorMessage(e) });
    }
  };
  const save = async (format: 'csv' | 'html') => {
    try {
      await downloadReport(API_BASE_URL, analysis.analysisId, format);
    } catch (e) {
      toast({ tone: 'danger', title: 'Download failed', description: errorMessage(e) });
    }
  };

  return (
    <Card>
      <CardHeader
        icon={FileText}
        title="Report"
        description="Built from the stored results above. It never recalculates anything."
        actions={
          <>
            <Button size="sm" icon={Download} onClick={() => void save('csv')} disabled={!hasData}>
              CSV
            </Button>
            <Button size="sm" icon={Download} onClick={() => void save('html')} disabled={!hasData}>
              HTML (print or save as PDF)
            </Button>
            {state.status !== 'ready' && (
              <Button size="sm" variant="primary" onClick={() => void open()} loading={state.status === 'loading'} disabled={!hasData}>
                Show report
              </Button>
            )}
          </>
        }
      />
      {state.status === 'loading' && <LoadingState label="Building the report" />}
      {state.status === 'error' && <ErrorState compact message={state.error} onRetry={() => void open()} />}
      {state.status === 'ready' && state.report && (
        <CardBody className="grid gap-5">
          {state.report.insights.length > 0 && <List label="Insights" items={state.report.insights} />}
          {state.report.sections.map((s) => (
            <section key={s.id}>
              <h4 className="mb-1 text-xs font-semibold text-ink-2">{s.title}</h4>
              <dl className="grid gap-x-4 gap-y-1 text-xs sm:grid-cols-[minmax(0,14rem)_minmax(0,1fr)]">
                {s.rows.map((r, i) => (
                  <div key={`${r.label}-${i}`} className="contents">
                    <dt className="text-ink-3">{r.label}</dt>
                    <dd className="text-ink">{r.value}</dd>
                  </div>
                ))}
              </dl>
              {s.notes.map((t) => (
                <p key={t} className="mt-1 text-xs text-ink-3">
                  {t}
                </p>
              ))}
            </section>
          ))}
          <List label="Assumptions" items={state.report.assumptions} />
          <List label="Limitations" items={state.report.limitations} />
        </CardBody>
      )}
    </Card>
  );
}
