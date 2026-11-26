import { useCallback, useEffect, useRef, useState } from 'react';
import { CircleCheck, CircleDashed, CircleX, FlaskConical, History, PlugZap } from 'lucide-react';
import { AnalysisResult } from '@/components/domain/AnalysisResult';
import { Badge, Button, Card, CardBody, CardHeader, PageHeader } from '@/components/ui/core';
import { EmptyState, ErrorState, LoadingState, Notice } from '@/components/ui/feedback';
import { Field, FormError, Input, Segmented, Select, Switch, Textarea } from '@/components/ui/form';
import { AnalysisBuilder } from '@/components/domain/AnalysisBuilder';
import { buildSteps, builderProblems, defaultObjective, initialBuilder, type BuilderState } from '@/lib/builder';
import { errorMessage } from '@/lib/api';
import {
  AGENT_TEXT_LIMIT,
  agentApi,
  capabilityLabel,
  findConversationOfAnalysis,
  providerBanner,
  type AiStatus,
  type Analysis,
  type AnalysisSummary,
  type CapabilityContractView,
  type Decision,
  type PlanEntity,
} from '@/lib/agent';
import { objectiveForRerun } from '@/lib/decisionInput';
import { hrefFor, useRouter } from '@/router';
import { demoAgentApi } from '@/lib/demoAgent';
import { useWorkspace } from '@/state/workspace';

const EXAMPLES = [
  'What will my time and money look like over the next 12 months?',
  'Which of my goals should I pursue first?',
  'How exposed is my plan if my income drops by 20%?',
  'What if I take a weekend job that pays 400 a month for 8 hours a week?',
];

const STATUS_ICON = { IMPLEMENTED: CircleCheck, PARTIALLY_IMPLEMENTED: CircleDashed, PLANNED: CircleDashed, UNAVAILABLE: CircleX } as const;
const STATUS_TEXT: Record<string, string> = { IMPLEMENTED: 'Available', PARTIALLY_IMPLEMENTED: 'Partly available', PLANNED: 'Planned', UNAVAILABLE: 'Not available' };

export function AnalysisPage() {
  return <AnalysisBody />;
}

function AnalysisBody() {
  const ws = useWorkspace();
  const client = ws.mode === 'demo' ? demoAgentApi : agentApi;
  const { segments, query, navigate } = useRouter();
  const openId = segments[1] ?? '';
  const [setup, setSetup] = useState<{ status: 'loading' | 'ready' | 'error'; error?: string; entities: PlanEntity[]; decisions: Decision[]; recent: AnalysisSummary[]; ai: AiStatus | null; contract: CapabilityContractView | null }>({
    status: 'loading',
    entities: [],
    decisions: [],
    recent: [],
    ai: null,
    contract: null,
  });
  const [entityId, setEntityId] = useState(query.get('entity') ?? '');
  const [mode, setMode] = useState<'ask' | 'build'>('ask');
  const [builder, setBuilder] = useState<BuilderState>(initialBuilder);
  const [objective, setObjective] = useState('');
  const [useAi, setUseAi] = useState(true);
  const [decisionChoice, setDecisionChoice] = useState(query.get('decision') ?? '');
  const [decisionTitle, setDecisionTitle] = useState('');
  const [running, setRunning] = useState(false);
  const [reanalyzing, setReanalyzing] = useState(false);
  const [rerunError, setRerunError] = useState<string>();
  const [error, setError] = useState<string>();
  const [result, setResult] = useState<Analysis | null>(null);
  const [opening, setOpening] = useState(false);
  const resultRef = useRef<HTMLDivElement>(null);
  const shownId = useRef('');
  // The conversation stays in the address (/analysis/<id>?conversation=<id>), so it is not lost after the first run.
  const conversationId = query.get('conversation');
  const [conversation, setConversation] = useState<{ status: 'none' | 'loading' | 'ready' | 'missing' }>({ status: conversationId ? 'loading' : 'none' });
  // Only a conversation that exists is used; the analysis then runs on its latest decision input.
  const activeConversation = conversationId && conversation.status === 'ready' ? conversationId : null;
  const conversationQuery = conversationId ? `?conversation=${encodeURIComponent(conversationId)}` : '';

  const [sheetCurrency, setSheetCurrency] = useState<string | null>(null);
  useEffect(() => {
    setSheetCurrency(null);
    if (!conversationId) {
      setConversation({ status: 'none' });
      return;
    }
    let alive = true;
    setConversation({ status: 'loading' });
    client
      .conversations()
      .then((all) => {
        if (!alive) return;
        const found = all.find((c) => c.id === conversationId);
        if (found) {
          setEntityId(found.entityId ?? '');
          setConversation({ status: 'ready' });
          // The currency named in that conversation labels the analysed amounts (nothing is converted).
          client
            .decisionInput(conversationId)
            .then((s) => alive && setSheetCurrency(s.currencyCode))
            .catch(() => undefined);
        } else setConversation({ status: 'missing' });
      })
      .catch(() => alive && setConversation({ status: 'missing' }));
    return () => {
      alive = false;
    };
  }, [client, conversationId]);

  const loadSetup = useCallback(async () => {
    try {
      const [entities, decisions, recent, ai, contract] = await Promise.all([
        client.entities(),
        client.decisions(),
        client.analyses(10),
        client.aiStatus().catch(() => null),
        client.capabilities().catch(() => null),
      ]);
      setSetup({ status: 'ready', entities, decisions, recent, ai, contract });
    } catch (e) {
      setSetup((s) => ({ ...s, status: 'error', error: errorMessage(e) }));
    }
  }, [client]);
  useEffect(() => {
    void loadSetup();
  }, [loadSetup]);

  // /analysis/<id> opens a stored analysis exactly as it was produced.
  useEffect(() => {
    if (!openId || shownId.current === openId) return;
    let alive = true;
    setOpening(true);
    setError(undefined);
    client
      .analysis(openId)
      .then((a) => {
        if (!alive) return;
        shownId.current = a.analysisId;
        setResult(a);
      })
      .catch((e) => alive && setError(errorMessage(e)))
      .finally(() => alive && setOpening(false));
    return () => {
      alive = false;
    };
  }, [client, openId]);

  const run = async (e: React.FormEvent) => {
    e.preventDefault();
    const building = mode === 'build';
    if (building) {
      const problems = builderProblems(builder);
      if (problems.length) {
        setError(problems.join(' '));
        return;
      }
    }
    else if (!objective.trim() && !activeConversation) {
      // With a conversation the question is optional: the decision objective of the decision inputs is used.
      setError('Say what you want to find out.');
      return;
    }
    setRunning(true);
    setError(undefined);
    try {
      const analysis = await client.analyze({
        objective: building ? objective.trim() || defaultObjective(builder) : objective,
        // The subject of a conversation is fixed by the conversation; the server reads it from there.
        entityId: activeConversation ? null : entityId || null,
        conversationId: activeConversation,
        decisionId: decisionChoice && decisionChoice !== 'new' ? decisionChoice : null,
        decisionTitle: decisionChoice === 'new' ? decisionTitle : undefined,
        useAi,
        steps: building ? buildSteps(builder) : undefined,
      });
      showResult(analysis, conversationQuery);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setRunning(false);
    }
  };

  const showResult = (analysis: Analysis, query: string) => {
    shownId.current = analysis.analysisId;
    setResult(analysis);
    setRerunError(undefined);
    navigate(`/analysis/${analysis.analysisId}${query}`, { replace: true });
    void loadSetup();
    requestAnimationFrame(() => resultRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' }));
  };

  /** Runs an outdated analysis again on the current inputs: the same conversation (or saved plan), subject and decision. */
  const analyzeAgain = async () => {
    if (!result || reanalyzing) return;
    setReanalyzing(true);
    setRerunError(undefined);
    try {
      if (result.decisionInputId) {
        const cid = conversationId ?? (await findConversationOfAnalysis(result));
        if (!cid) {
          setRerunError('The conversation this analysis was made from could not be found. Open it in the Agent and press “Analyze now” there.');
          return;
        }
        const sheet = await client.decisionInput(cid);
        const analysis = await client.analyze({
          conversationId: cid,
          entityId: result.entityId,
          // Only a question the person typed is repeated; the decision objective is read again so a change in it is used.
          objective: objectiveForRerun(result.objective, sheet.objective),
          decisionId: result.decisionId,
          useAi,
        });
        showResult(analysis, `?conversation=${encodeURIComponent(cid)}`);
      } else {
        const analysis = await client.analyze({ objective: result.objective, entityId: result.entityId, decisionId: result.decisionId, useAi });
        showResult(analysis, '');
      }
    } catch (err) {
      setRerunError(errorMessage(err));
    } finally {
      setReanalyzing(false);
    }
  };

  const banner = providerBanner(setup.ai);
  const useAiLabel =
    mode === 'build'
      ? 'Let the AI word the explanation (the calculations are yours)'
      : activeConversation
        ? 'Let the AI word the explanation (the checks follow from your decision inputs)'
        : 'Let the AI choose the checks and word the explanation';

  return (
    <div className="flex flex-col gap-6">
      <PageHeader
        eyebrow="Decision Lab"
        title="Analysis"
        description="Ask a question about your plan, a company or a platform. A deterministic engine produces every figure. An AI provider, if one is connected, only chooses which checks to run and words the explanation."
        meta={
          <Badge tone={banner.tone === 'danger' ? 'danger' : banner.tone === 'success' ? 'success' : 'neutral'} icon={PlugZap} title={banner.detail}>
            {banner.title}
          </Badge>
        }
      />

      {setup.status === 'loading' ? (
        <LoadingState label="Loading" />
      ) : setup.status === 'error' ? (
        <Card>
          <ErrorState message={setup.error} onRetry={() => void loadSetup()} />
        </Card>
      ) : (
        <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_20rem]">
          <div className="grid min-w-0 gap-6">
            <Card>
              <CardHeader icon={FlaskConical} title="New analysis" />
              <CardBody>
                <form onSubmit={run} noValidate className="grid gap-4">
                  <FormError message={error} />
                  {activeConversation && <p className="text-xs text-ink-3">Continuing from your conversation with the Agent. The analysis uses its decision inputs as they are recorded right now, not your last message.</p>}
                  {conversation.status === 'missing' && (
                    <Notice tone="warning" title="That conversation could not be found">
                      It may have been deleted. This analysis uses your saved plan instead.
                    </Notice>
                  )}
                  <div className="grid gap-4 sm:grid-cols-2">
                    <Field label="Analyse" hint={activeConversation ? 'Fixed by the conversation.' : undefined}>
                      <Select
                        value={entityId}
                        disabled={Boolean(activeConversation) || conversation.status === 'loading'}
                        onChange={(e) => setEntityId(e.target.value)}
                        options={[{ value: '', label: 'My own plan' }, ...setup.entities.map((en) => ({ value: en.id, label: `${en.name} (${en.entityType === 'COMPANY' ? 'company' : 'platform'})` }))]}
                      />
                    </Field>
                    <Field label="Keep it as a decision" optional hint="Saves this analysis as a numbered version you can compare with real outcomes later.">
                      <Select
                        value={decisionChoice}
                        onChange={(e) => setDecisionChoice(e.target.value)}
                        options={[{ value: '', label: 'Do not attach to a decision' }, { value: 'new', label: 'A new decision…' }, ...setup.decisions.filter((d) => d.status !== 'ARCHIVED').map((d) => ({ value: d.id, label: d.title }))]}
                      />
                    </Field>
                    {decisionChoice === 'new' && (
                      <Field label="Decision title" required className="sm:col-span-2">
                        <Input value={decisionTitle} onChange={(e) => setDecisionTitle(e.target.value)} maxLength={200} placeholder="e.g. Take the weekend job?" />
                      </Field>
                    )}
                  </div>
                  <Segmented
                    label="How to set up the analysis"
                    value={mode}
                    onChange={setMode}
                    options={[
                      { value: 'ask', label: 'Ask a question' },
                      { value: 'build', label: 'Build it myself' },
                    ]}
                  />
                  {mode === 'ask' ? (
                    <>
                      <Field
                        label="What do you want to find out?"
                        required={!activeConversation}
                        optional={Boolean(activeConversation)}
                        hint={activeConversation ? 'Leave it empty to use the decision objective recorded in the decision inputs.' : undefined}
                      >
                        <Textarea value={objective} onChange={(e) => setObjective(e.target.value)} rows={3} maxLength={AGENT_TEXT_LIMIT} placeholder="Ask in your own words" />
                      </Field>
                      <div className="flex flex-wrap gap-1.5">
                        {EXAMPLES.map((x) => (
                          <button key={x} type="button" onClick={() => setObjective(x)} className="rounded-full border border-line bg-sunken/60 px-2.5 py-1 text-2xs text-ink-2 hover:border-primary/40 hover:bg-primary-soft hover:text-primary-ink">
                            {x}
                          </button>
                        ))}
                      </div>
                    </>
                  ) : (
                    <>
                      <p className="text-xs text-ink-3">Choose the calculations and describe each option's changes yourself. No AI is needed: the server checks every setting with the same rules it applies to an AI plan and tells you what it refuses.</p>
                      <Field label="Name this analysis" optional>
                        <Input value={objective} onChange={(e) => setObjective(e.target.value)} maxLength={AGENT_TEXT_LIMIT} placeholder="e.g. Weekend job against cutting costs" />
                      </Field>
                      <AnalysisBuilder state={builder} onChange={setBuilder} />
                    </>
                  )}
                  <div className="flex flex-wrap items-center justify-between gap-3 border-t border-line pt-4">
                    <label className="flex items-center gap-2.5 text-xs text-ink-2">
                      <Switch checked={useAi} onChange={setUseAi} label={useAiLabel} />
                      <span>{useAiLabel}</span>
                    </label>
                    <Button type="submit" variant="primary" icon={FlaskConical} loading={running} disabled={(decisionChoice === 'new' && !decisionTitle.trim()) || conversation.status === 'loading'}>
                      Run analysis
                    </Button>
                  </div>
                  {!useAi && (
                    <p className="text-xs text-ink-3">
                      {activeConversation
                        ? 'Without the AI, the explanation is written by fixed rules. The checks follow from your decision inputs either way.'
                        : 'Without the AI, a built-in set of checks runs and the explanation is written by fixed rules. The figures are the same kind either way.'}
                    </p>
                  )}
                </form>
              </CardBody>
            </Card>

            <div ref={resultRef} aria-live="polite">
              {running ? (
                <Card>
                  <LoadingState label="Running the analysis. The engine is checking your plan." />
                </Card>
              ) : opening ? (
                <LoadingState label="Opening the stored analysis" />
              ) : result ? (
                <div className="grid gap-5">
                  {rerunError && (
                    <Notice tone="danger" title="It could not be analysed again">
                      {rerunError}
                    </Notice>
                  )}
                  <AnalysisResult analysis={result} onAnalyzeAgain={() => void analyzeAgain()} analyzingAgain={reanalyzing} currency={result.decisionInputId ? sheetCurrency : null} />
                </div>
              ) : (
                <Card>
                  <EmptyState icon={FlaskConical} title="No analysis yet" description="Ask a question above. The result keeps every figure, assumption and the exact versions used, and is never recalculated when you open it again." />
                </Card>
              )}
            </div>
          </div>

          <div className="grid content-start gap-6">
            <Card>
              <CardHeader icon={History} title="Recent analyses" />
              <CardBody className="pt-0">
                {setup.recent.length === 0 ? (
                  <p className="text-xs text-ink-3">Nothing yet.</p>
                ) : (
                  <ul className="divide-y divide-line">
                    {setup.recent.map((r) => (
                      <li key={r.id} className="py-2">
                        <a href={hrefFor(`/analysis/${r.id}`)} className="block text-sm font-medium text-ink hover:text-primary-ink">
                          <span className="line-clamp-2">{r.objective}</span>
                        </a>
                        <p className="text-2xs text-ink-3">
                          {capabilityLabel(r.capability)} · {r.createdAt ? new Date(r.createdAt).toLocaleString() : ''}
                          {r.version ? ` · version ${r.version}` : ''}
                        </p>
                      </li>
                    ))}
                  </ul>
                )}
              </CardBody>
            </Card>
            {setup.contract && (
              <Card>
                <CardHeader title="What the Agent can do" description={`Capability contract ${setup.contract.contractVersion}`} />
                <CardBody className="pt-0">
                  <ul className="grid gap-2">
                    {setup.contract.capabilities
                      .filter((c) => c.id !== 'INDEPENDENT_PRODUCT_ARCHITECTURE')
                      .map((c) => {
                        const Icon = STATUS_ICON[c.status as keyof typeof STATUS_ICON] ?? CircleDashed;
                        return (
                          <li key={c.id}>
                            <details className="text-xs text-ink-2">
                              <summary className="flex cursor-pointer items-center gap-2">
                                <Icon className={`size-3.5 shrink-0 ${c.status === 'IMPLEMENTED' ? 'text-success' : c.status === 'UNAVAILABLE' ? 'text-danger' : 'text-warning'}`} aria-hidden />
                                <span className="font-medium text-ink">{capabilityLabel(c.id)}</span>
                                <span className="text-ink-3">· {STATUS_TEXT[c.status] ?? c.status}</span>
                              </summary>
                              <p className="mt-1 ml-5 text-ink-3">{c.description}</p>
                              {c.limitations.length > 0 && (
                                <ul className="mt-1 ml-9 list-disc text-ink-3">
                                  {c.limitations.map((l) => (
                                    <li key={l}>{l}</li>
                                  ))}
                                </ul>
                              )}
                            </details>
                          </li>
                        );
                      })}
                  </ul>
                </CardBody>
              </Card>
            )}
            <Notice tone="neutral" title="How to read a result">
              Figures come from Java code with exact decimal arithmetic. If an AI wrote part of the text, every number in it was checked against those figures before it was shown.
            </Notice>
          </div>
        </div>
      )}
    </div>
  );
}
