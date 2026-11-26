import { useEffect, useMemo, useRef, useState } from 'react';
import {
  ArrowUpRight,
  Bot,
  CalendarDays,
  CircleAlert,
  ClipboardList,
  GitCompareArrows,
  Info,
  MessageSquare,
  PlugZap,
  Send,
  Sparkles,
  Target,
  Trash2,
  TrendingDown,
  TrendingUp,
  User,
} from 'lucide-react';
import { Badge, Button, Card, CardBody, CardHeader, cn, Heading, PageHeader } from '@/components/ui/core';
import { useToast } from '@/components/ui/feedback';
import { Field, FormError, Input, Segmented } from '@/components/ui/form';
import { ConfirmDialog } from '@/components/ui/overlay';
import { Tabs, TabPanel } from '@/components/ui/tabs';
import {
  EntryFields,
  entryDraft,
  EventFields,
  eventDraft,
  GoalFields,
  goalDraft,
  validateEntry,
  validateEvent,
  validateGoal,
  type EntryDraft,
  type EventDraft,
  type GoalDraft,
} from '@/components/domain/forms';
import { FIELD_META } from '@/components/domain/scenario';
import { errorMessage } from '@/lib/api';
import { agentApi, describeProvider, providerBanner, type AiStatus } from '@/lib/agent';
import { demoAgentApi } from '@/lib/demoAgent';
import { AgentPanel } from './assistant/AgentPanel';
import { currencyPrefix, DAY_NAMES, dateLabel, hours, LABELS, money, timeRange } from '@/lib/format';
import { EXAMPLE_PROMPTS, parseRequest, type ParseResult } from '@/lib/parser';
import { isBaselineKnown } from '@/lib/plan';
import { SCENARIO_FIELDS, type ScenarioField } from '@/lib/types';
import { hrefFor, useRouter } from '@/router';
import { assistantSlot, memoryKeyFor } from '@/state/assistantMemory';
import { useWorkspace } from '@/state/workspace';
import { answerFor, type Answer } from './assistant/answers';

type FormType = 'goal' | 'event' | 'income' | 'expense' | 'scenario';

type Message =
  | { id: number; role: 'user'; text: string }
  | { id: number; role: 'assistant'; kind: 'draft'; parse: ParseResult; status?: 'created' | 'dismissed'; createdText?: string }
  | { id: number; role: 'assistant'; kind: 'answer'; answer: Answer }
  | { id: number; role: 'assistant'; kind: 'unknown' };

interface Drafts {
  goal: GoalDraft;
  event: EventDraft;
  eventDays: number[];
  income: EntryDraft;
  expense: EntryDraft;
  scenario: { name: string; values: Partial<Record<ScenarioField, string>> };
}

// Session-only memory (see state/assistantMemory.ts): per workspace identity, never written to storage.
interface AssistantMemory {
  messages: Message[];
  drafts?: Drafts;
  formType?: FormType;
  tab?: AssistantTab;
}
type AssistantTab = 'agent' | 'describe' | 'form';
let nextId = 1;

function freshDrafts(): Drafts {
  return { goal: goalDraft(), event: eventDraft(), eventDays: [new Date().getDay()], income: entryDraft(), expense: entryDraft(), scenario: { name: '', values: {} } };
}

function scenarioUrl(name: string, values: Partial<Record<ScenarioField, number>>) {
  const params = new URLSearchParams();
  if (name) params.set('name', name);
  for (const [k, v] of Object.entries(values)) if (v !== undefined && Number.isFinite(v)) params.set(`v_${k}`, String(v));
  const first = Object.keys(values)[0];
  if (first) params.set('preset', first);
  return `/what-if/new?${params.toString()}`;
}

export function AssistantPage() {
  const ws = useWorkspace();
  const toast = useToast();
  const { query, navigate } = useRouter();
  const mem = assistantSlot<AssistantMemory>(memoryKeyFor(ws.mode, ws.profile.userId), () => ({ messages: [] }));
  const [tab, setTab] = useState<AssistantTab>(mem.tab ?? 'agent');
  const [messages, setMessages] = useState<Message[]>(mem.messages);
  const [drafts, setDrafts] = useState<Drafts>(mem.drafts ?? freshDrafts());
  const [formType, setFormType] = useState<FormType>(mem.formType ?? 'goal');
  const [input, setInput] = useState('');
  const [agentDraft, setAgentDraft] = useState('');
  const [confirm, setConfirm] = useState<{ msgId: number; parse: ParseResult } | null>(null);
  const [formErrors, setFormErrors] = useState<Record<string, string | undefined>>({});
  const [formError, setFormError] = useState<string>();
  const [submitting, setSubmitting] = useState(false);
  const [aiStatus, setAiStatus] = useState<AiStatus | null>(null);
  useEffect(() => {
    const client = ws.mode === 'demo' ? demoAgentApi : agentApi;
    client.aiStatus().then(setAiStatus).catch(() => undefined);
    // The tab is a dependency so the badge follows a provider switch made in the Agent tab.
  }, [ws.mode, tab]);
  const banner = providerBanner(aiStatus);
  const scrollRef = useRef<HTMLDivElement>(null);
  const handledQ = useRef(false);

  useEffect(() => {
    Object.assign(mem, { messages, drafts, formType, tab });
  }, [mem, messages, drafts, formType, tab]);

  useEffect(() => {
    scrollRef.current?.scrollTo({ top: scrollRef.current.scrollHeight, behavior: 'smooth' });
  }, [messages.length, tab]);

  const send = (text: string) => {
    const t = text.trim();
    if (!t) return;
    const parse = parseRequest(t, { baseline: ws.baseline });
    const user: Message = { id: nextId++, role: 'user', text: t };
    let reply: Message;
    if (parse.intent === 'unknown') reply = { id: nextId++, role: 'assistant', kind: 'unknown' };
    else if (parse.draft) reply = { id: nextId++, role: 'assistant', kind: 'draft', parse };
    else reply = { id: nextId++, role: 'assistant', kind: 'answer', answer: answerFor(parse, ws) };
    setMessages((m) => [...m, user, reply]);
    setInput('');
  };

  useEffect(() => {
    const q = query.get('q');
    if (q && !handledQ.current) {
      handledQ.current = true;
      // The question is placed in the Agent's input box; the person sends it, so nothing is sent unasked.
      setAgentDraft(q);
      setTab('agent');
      navigate('/assistant', { replace: true });
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [query]);

  /** Move a parsed draft into the structured form so it can be edited before saving. */
  const toForm = (parse: ParseResult) => {
    const d = parse.draft!;
    setDrafts((cur) => {
      if (d.kind === 'goal') return { ...cur, goal: goalDraft(d.values) };
      if (d.kind === 'event') return { ...cur, event: eventDraft({ ...d.values, dayOfWeek: d.days[0] }), eventDays: d.days };
      if (d.kind === 'income') return { ...cur, income: entryDraft(d.values) };
      if (d.kind === 'expense') return { ...cur, expense: entryDraft(d.values) };
      if (d.kind !== 'scenario') return cur;
      return { ...cur, scenario: { name: d.name, values: Object.fromEntries(Object.entries(d.values).map(([k, v]) => [k, String(v)])) } };
    });
    setFormType(d.kind === 'scenario' ? 'scenario' : d.kind);
    setFormErrors({});
    setFormError(undefined);
    setTab('form');
  };

  const createFromParse = async (parse: ParseResult): Promise<string> => {
    const d = parse.draft!;
    if (d.kind === 'goal') {
      const r = validateGoal(goalDraft(d.values));
      if (!r.input) throw new Error('Some details are missing. Use "Review in form" to complete them.');
      await ws.createGoal(r.input);
      return `Created goal "${r.input.title}".`;
    }
    if (d.kind === 'event') {
      const inputs = d.days.map((day) => validateEvent(eventDraft({ ...d.values, dayOfWeek: day })).input);
      if (inputs.some((x) => !x)) throw new Error('Some details are missing. Use "Review in form" to complete them.');
      for (const i of inputs) await ws.createEvent(i!);
      return `Added ${d.days.length} commitment${d.days.length === 1 ? '' : 's'} (${d.days.map((x) => DAY_NAMES[x]).join(', ')}).`;
    }
    if (d.kind === 'income' || d.kind === 'expense') {
      const r = validateEntry(entryDraft(d.values));
      if (!r.input) throw new Error('Some details are missing. Use "Review in form" to complete them.');
      await ws.createEntry(d.kind, r.input);
      return `Added ${d.kind} "${r.input.title}".`;
    }
    return '';
  };

  const submitForm = async (e: React.FormEvent) => {
    e.preventDefault();
    setFormError(undefined);
    if (formType === 'scenario') {
      const values: Partial<Record<ScenarioField, number>> = {};
      for (const f of SCENARIO_FIELDS) {
        const raw = drafts.scenario.values[f];
        if (raw !== undefined && raw !== '' && Number(raw) >= 0) values[f] = Number(raw);
      }
      navigate(scenarioUrl(drafts.scenario.name, values));
      return;
    }
    setSubmitting(true);
    try {
      let created = '';
      if (formType === 'goal') {
        const r = validateGoal(drafts.goal);
        setFormErrors(r.errors);
        if (!r.input) return;
        await ws.createGoal(r.input);
        created = `Goal "${r.input.title}" created.`;
        setDrafts((d) => ({ ...d, goal: goalDraft() }));
      } else if (formType === 'event') {
        const r = validateEvent(drafts.event);
        const dayErr = drafts.eventDays.length ? undefined : 'Choose at least one day.';
        setFormErrors({ ...r.errors, days: dayErr });
        if (!r.input || dayErr) return;
        for (const day of drafts.eventDays) await ws.createEvent({ ...r.input, dayOfWeek: day });
        created = `${drafts.eventDays.length} commitment${drafts.eventDays.length === 1 ? '' : 's'} added.`;
        setDrafts((d) => ({ ...d, event: eventDraft(), eventDays: [new Date().getDay()] }));
      } else {
        const r = validateEntry(drafts[formType]);
        setFormErrors(r.errors);
        if (!r.input) return;
        await ws.createEntry(formType, r.input);
        created = `${formType === 'income' ? 'Income' : 'Expense'} "${r.input.title}" added.`;
        setDrafts((d) => ({ ...d, [formType]: entryDraft() }));
      }
      toast({ tone: 'success', title: created, description: ws.mode === 'demo' ? 'Saved to the demo workspace.' : 'Saved to your account.' });
      setMessages((m) => [...m, { id: nextId++, role: 'assistant', kind: 'answer', answer: { title: 'Saved from the structured form', lines: [created], links: [], tone: 'success' } }]);
    } catch (err) {
      setFormError(errorMessage(err));
    } finally {
      setSubmitting(false);
    }
  };

  const suggestions = useMemo(() => {
    const s: string[] = [];
    if (ws.conflicts.items.length) s.push('Explain my conflicts');
    s.push(ws.capacity.balance < 0 ? 'Help me organize my week' : 'Can I fit another 3 hour commitment?');
    s.push('How much can I save each month?');
    return [...s, ...EXAMPLE_PROMPTS.filter((p) => !s.includes(p))].slice(0, 6);
  }, [ws.conflicts.items.length, ws.capacity.balance]);

  const submitLabel =
    formType === 'goal'
      ? 'Create goal'
      : formType === 'event'
        ? `Add commitment${drafts.eventDays.length > 1 ? `s (${drafts.eventDays.length})` : ''}`
        : formType === 'income'
          ? 'Add income'
          : formType === 'expense'
            ? 'Add expense'
            : 'Open in What If?';

  return (
    <div className="flex flex-col gap-6">
      <PageHeader
        eyebrow="Natural language + structured input"
        title="AI Assistant"
        description={
          ws.mode === 'personal'
            ? 'Talk to the Life Simulator Agent, use the built-in request parser, or fill in a structured form. Every number comes from the app\u2019s own calculations.'
            : 'Talk to the demo Agent (a rule-based parser in this browser, or your own Custom AI if you connect one), use the quick parser, or fill in a structured form. Every number comes from the app\u2019s own calculations.'
        }
        meta={
          ws.mode === 'personal' ? (
            <Badge tone={banner.tone === 'danger' ? 'danger' : banner.tone === 'success' ? 'success' : 'warning'} icon={PlugZap} title={banner.detail}>
              {banner.title}
            </Badge>
          ) : (
            <Badge tone="neutral" icon={PlugZap} title={banner.detail}>
              {aiStatus?.selected.source === 'PERSONAL' && aiStatus.selected.state !== 'NOT_CONFIGURED'
                ? `Demo workspace · ${describeProvider(aiStatus.selected)}`
                : 'Demo workspace: rule-based parser, no AI model'}
            </Badge>
          )
        }
      />

      <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_20rem]">
        <Card className="flex min-h-[34rem] min-w-0 flex-col">
          <div className="px-4 pt-2 sm:px-5">
            <Tabs
              idBase="assistant"
              label="Input method"
              value={tab}
              onChange={setTab}
              items={[
                { value: 'agent' as const, label: 'Agent', icon: Bot },
                { value: 'describe', label: 'Quick parser', icon: MessageSquare },
                { value: 'form', label: 'Structured form', icon: ClipboardList },
              ]}
            />
          </div>

          {tab === 'agent' ? (
            <TabPanel idBase="assistant" value="agent" className="flex min-h-0 flex-1 flex-col">
              <AgentPanel key={agentDraft} initialInput={agentDraft} />
            </TabPanel>
          ) : tab === 'describe' ? (
            <TabPanel idBase="assistant" value="describe" className="flex min-h-0 flex-1 flex-col">
              <div ref={scrollRef} className="max-h-[60dvh] min-h-64 flex-1 space-y-4 overflow-y-auto px-4 py-5 sm:px-5" aria-live="polite">
                {messages.length === 0 && (
                  <div className="mx-auto max-w-md py-6 text-center">
                    <span className="mx-auto grid size-11 place-items-center rounded-xl bg-primary-soft text-primary-ink">
                      <Sparkles className="size-5" aria-hidden />
                    </span>
                    <Heading level={2} className="mt-3">
                      What would you like to work on?
                    </Heading>
                    <p className="mt-1 text-xs text-ink-3">I turn requests into drafts you can review, and answer questions with your plan's real numbers.</p>
                  </div>
                )}
                {messages.map((m) =>
                  m.role === 'user' ? (
                    <div key={m.id} className="flex justify-end gap-2.5">
                      <p className="max-w-[85%] rounded-2xl rounded-br-md bg-primary px-3.5 py-2 text-sm text-on-primary">{m.text}</p>
                      <span className="grid size-7 shrink-0 place-items-center rounded-full bg-sunken text-ink-3" aria-hidden>
                        <User className="size-3.5" />
                      </span>
                    </div>
                  ) : (
                    <div key={m.id} className="flex gap-2.5">
                      <span className="grid size-7 shrink-0 place-items-center rounded-full bg-primary-soft text-primary-ink" aria-hidden>
                        <Bot className="size-3.5" />
                      </span>
                      <div className="max-w-[92%] min-w-0 flex-1">
                        {m.kind === 'draft' && (
                          <DraftCard
                            parse={m.parse}
                            status={m.status}
                            createdText={m.createdText}
                            onReview={() => toForm(m.parse)}
                            onCreate={() => setConfirm({ msgId: m.id, parse: m.parse })}
                            onOpenScenario={() => m.parse.draft?.kind === 'scenario' && navigate(scenarioUrl(m.parse.draft.name, m.parse.draft.values))}
                            onDismiss={() => setMessages((list) => list.map((x) => (x.id === m.id ? ({ ...x, status: 'dismissed' } as Message) : x)))}
                          />
                        )}
                        {m.kind === 'answer' && <AnswerCard answer={m.answer} />}
                        {m.kind === 'unknown' && (
                          <div className="rounded-2xl rounded-tl-md border border-line bg-surface p-3.5 text-sm text-ink-2">
                            <p>I couldn't turn that into an action. I can help you:</p>
                            <ul className="mt-1.5 ml-4 list-disc text-xs text-ink-3">
                              <li>create a goal ("I want to save 2,000 by June")</li>
                              <li>add commitments ("work on Monday and Thursday at 2pm for 4 hours")</li>
                              <li>record income or expenses ("I spend 40 a week on groceries")</li>
                              <li>explore a what-if ("What if I reduce expenses by 10%?")</li>
                              <li>check your plan ("Can I fit another commitment?", "Organize my week")</li>
                            </ul>
                          </div>
                        )}
                        <p className="mt-1 text-2xs text-ink-3">Rule-based parser in this browser. No AI model wrote this.</p>
                      </div>
                    </div>
                  ),
                )}
              </div>
              <div className="border-t border-line p-3 sm:p-4">
                <div className="mb-2.5 flex gap-1.5 overflow-x-auto pb-0.5">
                  {suggestions.map((s) => (
                    <button
                      key={s}
                      type="button"
                      onClick={() => send(s)}
                      className="shrink-0 rounded-full border border-line bg-sunken/60 px-2.5 py-1 text-2xs text-ink-2 hover:border-primary/40 hover:bg-primary-soft hover:text-primary-ink"
                    >
                      {s}
                    </button>
                  ))}
                </div>
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    send(input);
                  }}
                  className="flex items-end gap-2"
                >
                  <label htmlFor="assistant-input" className="sr-only">
                    Describe what you want to do
                  </label>
                  <textarea
                    id="assistant-input"
                    rows={1}
                    value={input}
                    onChange={(e) => setInput(e.target.value)}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter' && !e.shiftKey) {
                        e.preventDefault();
                        send(input);
                      }
                    }}
                    placeholder="e.g. I have university commitments on Sunday and Tuesday at 9am for 3 hours"
                    className="max-h-32 min-h-10 flex-1 resize-none rounded-lg border border-line-strong bg-surface px-3.5 py-2.5 text-sm text-ink outline-none placeholder:text-ink-3 focus:border-primary focus:ring-3 focus:ring-primary-soft"
                  />
                  <Button type="submit" variant="primary" size="lg" icon={Send} disabled={!input.trim()} className="h-10!" aria-label="Send">
                    <span className="hidden sm:inline">Send</span>
                  </Button>
                </form>
                <div className="mt-2 flex items-center justify-between gap-2">
                  <p className="text-2xs text-ink-3">Enter to send · Shift+Enter for a new line · Processed in this browser</p>
                  {messages.length > 0 && (
                    <Button variant="ghost" size="sm" icon={Trash2} onClick={() => setMessages([])}>
                      Clear
                    </Button>
                  )}
                </div>
              </div>
            </TabPanel>
          ) : (
            <TabPanel idBase="assistant" value="form" className="flex-1 p-4 sm:p-5">
              <form onSubmit={submitForm} noValidate className="flex flex-col gap-5">
                <Field label="What do you want to add?">
                  <Segmented
                    label="Record type"
                    value={formType}
                    onChange={(v) => {
                      setFormType(v);
                      setFormErrors({});
                      setFormError(undefined);
                    }}
                    options={[
                      { value: 'goal', label: <><Target className="size-3.5" aria-hidden />Goal</> },
                      { value: 'event', label: <><CalendarDays className="size-3.5" aria-hidden />Commitment</> },
                      { value: 'income', label: <><TrendingUp className="size-3.5" aria-hidden />Income</> },
                      { value: 'expense', label: <><TrendingDown className="size-3.5" aria-hidden />Expense</> },
                      { value: 'scenario', label: <><GitCompareArrows className="size-3.5" aria-hidden />Scenario</> },
                    ]}
                  />
                </Field>
                <FormError message={formError} />
                {formType === 'goal' && <GoalFields draft={drafts.goal} onChange={(g) => setDrafts((d) => ({ ...d, goal: g }))} errors={formErrors} />}
                {formType === 'event' && (
                  <EventFields
                    draft={drafts.event}
                    onChange={(ev) => setDrafts((d) => ({ ...d, event: ev }))}
                    errors={formErrors}
                    multiDays={{ days: drafts.eventDays, onChange: (days) => setDrafts((d) => ({ ...d, eventDays: days })), error: formErrors.days }}
                  />
                )}
                {(formType === 'income' || formType === 'expense') && (
                  <EntryFields kind={formType} draft={drafts[formType]} onChange={(en) => setDrafts((d) => ({ ...d, [formType]: en }))} errors={formErrors} />
                )}
                {formType === 'scenario' && (
                  <div className="grid gap-4 sm:grid-cols-2">
                    <Field label="Scenario name" optional className="sm:col-span-2">
                      <Input value={drafts.scenario.name} onChange={(e) => setDrafts((d) => ({ ...d, scenario: { ...d.scenario, name: e.target.value } }))} placeholder="e.g. Take a weekend job" />
                    </Field>
                    {SCENARIO_FIELDS.map((f) => (
                      <Field key={f} label={FIELD_META[f].label} optional hint={`Current: ${!isBaselineKnown(ws.mode === 'demo', ws.plan) ? 'calculating…' : FIELD_META[f].unit === 'money' ? money(ws.baseline[f]) : hours(ws.baseline[f])}. Leave blank to keep it.`}>
                        <Input
                          type="number"
                          min={0}
                          step={FIELD_META[f].step}
                          value={drafts.scenario.values[f] ?? ''}
                          onChange={(e) => setDrafts((d) => ({ ...d, scenario: { ...d.scenario, values: { ...d.scenario.values, [f]: e.target.value } } }))}
                          prefix={FIELD_META[f].unit === 'money' ? currencyPrefix() : undefined}
                          suffix={FIELD_META[f].unit === 'money' ? '/mo' : 'h/wk'}
                        />
                      </Field>
                    ))}
                    <p className="text-xs text-ink-3 sm:col-span-2">Opens in What If? to run the comparison. Nothing is saved until you save it there.</p>
                  </div>
                )}
                <div className="flex flex-wrap justify-end gap-2 border-t border-line pt-4">
                  <Button
                    onClick={() => {
                      setDrafts((d) => {
                        const f = freshDrafts();
                        return formType === 'event' ? { ...d, event: f.event, eventDays: f.eventDays } : { ...d, [formType]: f[formType] };
                      });
                      setFormErrors({});
                    }}
                  >
                    Clear form
                  </Button>
                  <Button type="submit" variant="primary" loading={submitting} icon={formType === 'scenario' ? GitCompareArrows : undefined}>
                    {submitLabel}
                  </Button>
                </div>
              </form>
            </TabPanel>
          )}
        </Card>

        <div className="flex min-w-0 flex-col gap-6">
          <Card className="min-w-0 overflow-hidden">
            <CardHeader icon={PlugZap} title="Integration status" />
            <CardBody className="grid gap-3 pt-0 text-xs text-ink-2">
              <div className="flex min-w-0 flex-col gap-1.5 rounded-lg border border-line px-3 py-2">
                <div className="flex items-center justify-between gap-2">
                  <span className="font-medium text-ink">AI language model</span>
                  <Badge tone={ws.mode === 'demo' ? 'neutral' : banner.tone === 'success' ? 'success' : banner.tone === 'danger' ? 'danger' : 'warning'} dot>
                    {ws.mode === 'demo' && !(aiStatus?.selected.source === 'PERSONAL' && aiStatus.selected.state !== 'NOT_CONFIGURED')
                      ? 'Not used'
                      : aiStatus && aiStatus.selected.state !== 'NOT_CONFIGURED'
                        ? banner.tone === 'success' || aiStatus.selected.state === 'READY'
                          ? 'Active'
                          : 'Configured'
                        : 'Not configured'}
                  </Badge>
                </div>
                {aiStatus && aiStatus.selected.state !== 'NOT_CONFIGURED' && (
                  <p className="break-all text-2xs text-ink-3" title={describeProvider(aiStatus.selected)}>
                    {describeProvider(aiStatus.selected)}
                  </p>
                )}
                {ws.mode === 'demo' && !(aiStatus?.selected.source === 'PERSONAL' && aiStatus.selected.state !== 'NOT_CONFIGURED') && (
                  <p className="text-2xs text-ink-3">Rule-based demo parser</p>
                )}
              </div>
              <div className="flex items-center justify-between rounded-lg border border-line px-3 py-2">
                <span>Built-in request parser</span>
                <Badge tone="success" dot>
                  Active
                </Badge>
              </div>
              <p className="text-ink-3">
                A rule-based parser in your browser reads your requests and only extracts structured drafts. It never invents numbers: every figure comes from the app's own calculations
                {ws.mode === 'personal' ? ' or the server' : ''}.
              </p>
              <p className="text-ink-3">Nothing is created without your confirmation.</p>
            </CardBody>
          </Card>
          <Card>
            <CardHeader icon={Info} title="Good to know" />
            <CardBody className="grid gap-2 pt-0 text-xs text-ink-3">
              <p>
                {ws.mode === 'demo'
                  ? 'In the demo workspace, Agent conversations and a Custom AI key you enter are kept in this browser tab only (the key encrypted in memory) and are gone when you reload. The quick parser history is kept until you close the tab.'
                  : 'Agent conversations and their decision inputs are saved to your account. The quick parser history lasts until you close or reload this tab and is not saved.'}
              </p>
              <p>Switching to the structured form keeps your draft, and so does switching back.</p>
              <p>Time balance, budget and conflicts are always calculated by Life Simulator's own rules, not by AI.</p>
            </CardBody>
          </Card>
        </div>
      </div>

      <ConfirmDialog
        open={Boolean(confirm)}
        onClose={() => setConfirm(null)}
        tone="neutral"
        title="Create from this draft?"
        description={ws.mode === 'demo' ? 'This adds records to the demo workspace.' : 'This saves new records to your account.'}
        confirmLabel="Create"
        onConfirm={async () => {
          if (!confirm) return;
          const text = await createFromParse(confirm.parse);
          setMessages((list) => list.map((x) => (x.id === confirm.msgId ? ({ ...x, status: 'created', createdText: text } as Message) : x)));
          toast({ tone: 'success', title: text });
        }}
      >
        {confirm && <DraftSummary parse={confirm.parse} />}
      </ConfirmDialog>
    </div>
  );
}

function DraftSummary({ parse }: { parse: ParseResult }) {
  const d = parse.draft!;
  const rows: [string, string][] = [];
  if (d.kind === 'goal') {
    const v = d.values;
    rows.push(
      ['Goal', v.title ?? '—'],
      ['Category', v.category ?? '—'],
      ['Priority', LABELS.priority[v.priority ?? 'MEDIUM']],
      ['Target date', v.targetDate ? dateLabel(v.targetDate) : 'Missing'],
      ['Weekly hours', hours(v.requiredWeeklyHours ?? 0)],
      ['Estimated budget', money(v.estimatedBudget ?? 0)],
    );
  } else if (d.kind === 'event') {
    const v = d.values;
    rows.push(
      ['Commitment', v.title ?? '—'],
      ['Days', d.days.map((x) => DAY_NAMES[x]).join(', ')],
      ['Time', timeRange(v.startTime ?? '09:00', v.durationMinutes ?? 60)],
      ['Repeats', LABELS.recurrence[v.recurrence ?? 'WEEKLY']],
      ['Type', LABELS.eventType[v.eventType ?? 'FIXED']],
      ['Category', v.category ?? '—'],
    );
  } else if (d.kind === 'income' || d.kind === 'expense') {
    const v = d.values;
    rows.push([d.kind === 'income' ? 'Income' : 'Expense', v.title ?? '—'], ['Amount', money(v.amount ?? 0, { cents: true })], ['Frequency', LABELS.frequency[v.frequency ?? 'MONTHLY']], ['Category', v.category ?? '—']);
  } else if (d.kind === 'scenario') {
    rows.push(['Scenario', d.name]);
    (Object.keys(d.values) as ScenarioField[]).forEach((f) => rows.push([FIELD_META[f].label, FIELD_META[f].unit === 'money' ? money(d.values[f] ?? 0) : hours(d.values[f] ?? 0)]));
    if (!Object.keys(d.values).length) rows.push(['Values', 'Choose in What If?']);
  }
  return (
    <dl className="grid gap-1.5 rounded-lg border border-line bg-sunken/50 p-3 text-xs">
      {rows.map(([k, v]) => (
        <div key={k} className="flex gap-3">
          <dt className="w-28 shrink-0 text-ink-3">{k}</dt>
          <dd className={cn('min-w-0 text-ink', v === 'Missing' && 'text-danger')}>{v}</dd>
        </div>
      ))}
    </dl>
  );
}

const INTENT_LABEL: Record<string, { label: string; icon: typeof Target }> = {
  'create-goal': { label: 'New goal', icon: Target },
  'create-event': { label: 'New commitment', icon: CalendarDays },
  'create-income': { label: 'New income', icon: TrendingUp },
  'create-expense': { label: 'New expense', icon: TrendingDown },
  'what-if': { label: 'What-if scenario', icon: GitCompareArrows },
};

function DraftCard({
  parse,
  status,
  createdText,
  onReview,
  onCreate,
  onOpenScenario,
  onDismiss,
}: {
  parse: ParseResult;
  status?: 'created' | 'dismissed';
  createdText?: string;
  onReview: () => void;
  onCreate: () => void;
  onOpenScenario: () => void;
  onDismiss: () => void;
}) {
  const meta = INTENT_LABEL[parse.intent] ?? INTENT_LABEL['create-goal'];
  const blocking = parse.missing.filter((m) => m === 'Target date');
  const isScenario = parse.draft?.kind === 'scenario';
  return (
    <div className="rounded-2xl rounded-tl-md border border-line bg-surface">
      <div className="flex items-center justify-between gap-2 border-b border-line px-3.5 py-2.5">
        <span className="flex items-center gap-2 text-xs font-medium text-ink">
          <meta.icon className="size-3.5 text-primary-ink" aria-hidden />
          I understood this as: {meta.label}
        </span>
        {status === 'created' && <Badge tone="success">Created</Badge>}
        {status === 'dismissed' && <Badge>Dismissed</Badge>}
      </div>
      <div className="grid gap-3 p-3.5">
        <DraftSummary parse={parse} />
        {parse.notes.map((n) => (
          <p key={n} className="flex gap-1.5 text-xs text-ink-3">
            <Info className="mt-0.5 size-3.5 shrink-0" aria-hidden />
            {n}
          </p>
        ))}
        {parse.missing.length > 0 && (
          <p className="flex gap-1.5 text-xs text-warning">
            <CircleAlert className="mt-0.5 size-3.5 shrink-0" aria-hidden />
            Not found in your message: {parse.missing.join(', ')}. {blocking.length ? 'Fill it in using the form.' : isScenario ? 'Set it in What If?.' : 'Defaults were used. Review before creating.'}
          </p>
        )}
        {status === 'created' ? (
          <p className="text-xs text-success">{createdText}</p>
        ) : status === 'dismissed' ? null : (
          <div className="flex flex-wrap gap-2">
            {isScenario ? (
              <Button size="sm" variant="primary" icon={GitCompareArrows} onClick={onOpenScenario}>
                Open in What If?
              </Button>
            ) : (
              <Button size="sm" variant="primary" onClick={onCreate} disabled={blocking.length > 0} title={blocking.length ? 'Complete missing details in the form first' : undefined}>
                Create…
              </Button>
            )}
            <Button size="sm" icon={ClipboardList} onClick={onReview}>
              Review in form
            </Button>
            <Button size="sm" variant="ghost" onClick={onDismiss}>
              Dismiss
            </Button>
          </div>
        )}
      </div>
    </div>
  );
}

function AnswerCard({ answer }: { answer: Answer }) {
  return (
    <div className="rounded-2xl rounded-tl-md border border-line bg-surface p-3.5">
      <div className="mb-1.5 flex flex-wrap items-center gap-2">
        <span className="text-sm font-medium text-ink">{answer.title}</span>
        <Badge tone="neutral">Calculated from your plan</Badge>
      </div>
      <ul className="grid gap-1 text-sm text-ink-2">
        {answer.lines.map((l) => (
          <li key={l}>{l}</li>
        ))}
      </ul>
      {answer.links.length > 0 && (
        <div className="mt-3 flex flex-wrap gap-2">
          {answer.links.map((l) => (
            <a key={l.to} href={hrefFor(l.to)} className="inline-flex items-center gap-1 rounded-md border border-line px-2.5 py-1.5 text-xs font-medium text-ink-2 hover:border-primary/40 hover:text-primary-ink">
              {l.label}
              <ArrowUpRight className="size-3" aria-hidden />
            </a>
          ))}
        </div>
      )}
    </div>
  );
}
