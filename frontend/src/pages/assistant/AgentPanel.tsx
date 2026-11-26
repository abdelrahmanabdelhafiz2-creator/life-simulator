import { useCallback, useEffect, useRef, useState } from 'react';
import { Bot, CircleAlert, FlaskConical, Info, LoaderCircle, MessageSquarePlus, PlugZap, Send, Trash2, User } from 'lucide-react';
import { Badge, Button, cn, Heading } from '@/components/ui/core';
import { LoadingState, Notice, useToast } from '@/components/ui/feedback';
import { Field, Select } from '@/components/ui/form';
import { ConfirmDialog } from '@/components/ui/overlay';
import { DecisionInputPanel } from '@/components/domain/DecisionInputPanel';
import { ExtractionStatus } from '@/components/domain/ExtractionStatus';
import { errorMessage } from '@/lib/api';
import {
  AGENT_TEXT_LIMIT,
  agentApi,
  describeProvider,
  isPending,
  operationStatusLabel,
  operationTone,
  providerBanner,
  type AiStatus,
  type ConversationDetail,
  type MessageView,
  type OperationView,
  type PlanEntity,
  type SelectedProvider,
  type TurnResponse,
} from '@/lib/agent';
import { demoAgentApi } from '@/lib/demoAgent';
import { analyzeNote, turnWasKept, type DecisionInputSnapshot } from '@/lib/decisionInput';
import { newClientRequestId, SLOW_ANSWER_MESSAGE, TaskWaitAborted, waitForTask } from '@/lib/agentTask';
import type { TaskView } from '@/lib/agent';
import { hrefFor, useRouter } from '@/router';
import { useWorkspace } from '@/state/workspace';

// The operation types older conversations may still hold (OperationParser.Type). New messages never create operations.
const OP_LABEL: Record<string, string> = {
  CREATE_GOAL: 'New goal',
  UPDATE_GOAL: 'Change a goal',
  CREATE_EVENT: 'New commitment',
  CREATE_INCOME: 'New income',
  CREATE_EXPENSE: 'New expense',
  SET_PREFERENCES: 'Planning settings',
  CREATE_ENTITY: 'New company or platform',
  CREATE_ENTITY_ITEM: 'New data point',
  UPDATE_ENTITY_ITEM: 'Change a data point',
  DELETE_ENTITY_ITEM: 'Remove a data point',
};
const opLabel = (t: string) => OP_LABEL[t] ?? t.replace(/_/g, ' ').toLowerCase();

interface SheetState {
  snapshot: DecisionInputSnapshot | null;
  loading: boolean;
  error?: string;
}

/**
 * Chat with the Life Simulator Agent (personal accounts). Every message does two separate things on the server: it is
 * answered in the chat, and it is read into the decision inputs shown below the chat (a structured record the person can
 * check and correct). Analyze now runs on those decision inputs, not on the last message. Nothing on this page calculates
 * a plan figure.
 */
export function AgentPanel({ initialInput = '' }: { initialInput?: string } = {}) {
  const ws = useWorkspace();
  // The demo workspace runs the same screen against the in-browser demo agent; personal accounts use the server.
  const client = ws.mode === 'demo' ? demoAgentApi : agentApi;
  const toast = useToast();
  const { navigate } = useRouter();
  const [ai, setAi] = useState<AiStatus | null>(null);
  const [entities, setEntities] = useState<PlanEntity[]>([]);
  const [entityId, setEntityId] = useState('');
  const [state, setState] = useState<{ status: 'loading' | 'ready' | 'error'; error?: string }>({ status: 'loading' });
  const [detail, setDetail] = useState<ConversationDetail | null>(null);
  const [sheet, setSheet] = useState<SheetState>({ snapshot: null, loading: false });
  // A question typed elsewhere (the Overview) is placed in the box; the person sends it, so no AI request is made unasked.
  const [input, setInput] = useState(initialInput);
  const [objective, setObjective] = useState('');
  const [sending, setSending] = useState<string | null>(null);
  const [analyzing, setAnalyzing] = useState(false);
  const [retrying, setRetrying] = useState<string | null>(null);
  const [lastTurn, setLastTurn] = useState<TurnResponse | null>(null);
  const [error, setError] = useState<string>();
  const [busyOp, setBusyOp] = useState<string | null>(null);
  const [deleting, setDeleting] = useState(false);
  // The background task answering the last message: polled until it finishes. Waiting never cancels it.
  const [waiting, setWaiting] = useState<{ taskId: string; status: string } | null>(null);
  const [slow, setSlow] = useState(false);
  const [failedTask, setFailedTask] = useState<TaskView | null>(null);
  const followRef = useRef<AbortController | null>(null);
  const scrollRef = useRef<HTMLDivElement>(null);
  const sheetRequest = useRef(0);

  // Leaving the page stops the polling only; the server keeps preparing the answer, and it is shown when the page is opened again.
  useEffect(() => () => followRef.current?.abort(), []);

  /** Loads the decision input of a conversation. A slower, older answer never replaces a newer one. */
  const loadSheet = useCallback(async (conversationId: string | null) => {
    const ticket = ++sheetRequest.current;
    if (!conversationId) {
      setSheet({ snapshot: null, loading: false });
      return;
    }
    setSheet((s) => ({ snapshot: s.snapshot, loading: true }));
    try {
      const snapshot = await client.decisionInput(conversationId);
      if (ticket === sheetRequest.current) setSheet({ snapshot, loading: false });
    } catch (e) {
      if (ticket === sheetRequest.current) setSheet((s) => ({ snapshot: s.snapshot, loading: false, error: errorMessage(e) }));
    }
  }, []);

  /**
   * Follows the task answering a message until it is COMPLETED or FAILED. After 15 minutes it says the answer is late and
   * keeps waiting; it never gives up on its own and never reports a running task as failed.
   */
  const follow = useCallback(
    async (conversationId: string, taskId: string, startedAt: number) => {
      followRef.current?.abort();
      const controller = new AbortController();
      followRef.current = controller;
      setWaiting({ taskId, status: 'PENDING' });
      setSlow(false);
      setFailedTask(null);
      try {
        const done = await waitForTask(taskId, {
          fetchTask: (id) => client.task(id),
          onUpdate: (t) => setWaiting((w) => (w && w.taskId === t.taskId ? { taskId, status: t.status } : w)),
          onSlow: () => setSlow(true),
          signal: controller.signal,
          startedAt,
        });
        if (done.status === 'COMPLETED' && done.turn) {
          setLastTurn(done.turn);
        } else {
          setFailedTask(done);
          setError(done.errorMessage ?? 'The answer could not be completed. Your message is kept; you can retry.');
        }
        const [fresh] = await Promise.all([client.conversation(conversationId), loadSheet(conversationId)]);
        setDetail(fresh);
        client.aiStatus().then(setAi).catch(() => undefined);
      } catch (e) {
        if (!(e instanceof TaskWaitAborted)) setError(errorMessage(e));
      } finally {
        if (followRef.current === controller) {
          setWaiting(null);
          setSlow(false);
        }
      }
    },
    [client, loadSheet],
  );

  const openLatest = useCallback(
    async (forEntity: string) => {
      const all = await client.conversations();
      const mine = all.find((c) => (c.entityId ?? '') === forEntity);
      const opened = mine ? await client.conversation(mine.id) : null;
      followRef.current?.abort();
      setDetail(opened);
      setLastTurn(null);
      setFailedTask(null);
      setSheet({ snapshot: null, loading: Boolean(opened) });
      void loadSheet(opened?.conversation.id ?? null);
      // A message answered while the page was closed is picked up again: still running, or failed and retryable.
      const active = opened?.activeTask;
      if (opened && active) {
        if (active.status === 'PENDING' || active.status === 'PROCESSING') {
          void follow(opened.conversation.id, active.taskId, active.createdAt ? Date.parse(active.createdAt) : Date.now());
        } else if (active.status === 'FAILED') {
          setFailedTask(active);
        }
      }
    },
    [client, loadSheet, follow],
  );

  useEffect(() => {
    let alive = true;
    (async () => {
      try {
        const [status, list] = await Promise.all([client.aiStatus().catch(() => null), client.entities()]);
        if (!alive) return;
        setAi(status);
        setEntities(list);
        await openLatest('');
        if (alive) setState({ status: 'ready' });
      } catch (e) {
        if (alive) setState({ status: 'error', error: errorMessage(e) });
      }
    })();
    return () => {
      alive = false;
    };
  }, [openLatest]);

  useEffect(() => {
    scrollRef.current?.scrollTo({ top: scrollRef.current.scrollHeight, behavior: 'smooth' });
  }, [detail?.messages.length, sending]);

  const changeEntity = async (value: string) => {
    setEntityId(value);
    setError(undefined);
    try {
      await openLatest(value);
    } catch (e) {
      setError(errorMessage(e));
    }
  };

  const reloadDetail = async (id: string) => setDetail(await client.conversation(id));
  const conversationId = detail?.conversation.id ?? null;

  const send = async () => {
    const text = input.trim();
    if (!text || sending || waiting) return;
    setError(undefined);
    setFailedTask(null);
    setSending(text);
    setInput('');
    const before = detail?.messages ?? [];
    let current = detail?.conversation.id;
    // One id per message: if the connection drops and the same message is sent again, the server returns the same task.
    const requestId = newClientRequestId();
    try {
      if (!current) current = (await client.createConversation(entityId || null)).id;
      const turn = await client.sendMessage(current, text, requestId);
      if (turn.taskStatus === 'COMPLETED' || !turn.taskId) {
        setLastTurn(turn);
        await Promise.all([reloadDetail(current), loadSheet(current)]);
        client.aiStatus().then(setAi).catch(() => undefined);
      } else {
        // The answer takes longer: the message is stored, and the task keeps running whatever happens to this page.
        await reloadDetail(current);
        setSending(null);
        void follow(current, turn.taskId, Date.now());
      }
    } catch (e) {
      // The server stores a message before it answers it. If the answer failed, the message may already be in the
      // conversation (and already read into the decision inputs): show it there instead of putting it back to be sent twice.
      let kept = false;
      if (current) {
        try {
          const fresh = await client.conversation(current);
          setDetail(fresh);
          kept = turnWasKept(before, fresh.messages, text);
          if (fresh.activeTask?.status === 'FAILED') setFailedTask(fresh.activeTask);
        } catch {
          /* the original error is shown below */
        }
        void loadSheet(current);
      }
      setError(kept ? `${errorMessage(e)} Your message was saved in the conversation, so you do not need to send it again.` : errorMessage(e));
      if (!kept) setInput(text);
      client.aiStatus().then(setAi).catch(() => undefined);
    } finally {
      setSending(null);
    }
  };

  /** Starts a failed answer again: the same stored message (never a duplicate), followed like a new one. */
  const retryTask = async () => {
    if (!conversationId || !failedTask) return;
    setError(undefined);
    try {
      const t = await client.retryTask(failedTask.taskId);
      setFailedTask(null);
      if (t.status === 'COMPLETED' && t.turn) {
        setLastTurn(t.turn);
        await Promise.all([reloadDetail(conversationId), loadSheet(conversationId)]);
      } else {
        void follow(conversationId, t.taskId, Date.now());
      }
    } catch (e) {
      setError(errorMessage(e));
    }
  };

  /** Reads messages into the decision inputs again: one message, or every message that is not synchronised. */
  const retry = async (target: string | 'all') => {
    if (!conversationId) return;
    setRetrying(target);
    setError(undefined);
    try {
      const result = target === 'all' ? await client.retryExtractions(conversationId) : await client.retryExtraction(conversationId, target);
      sheetRequest.current += 1;
      setSheet({ snapshot: result.decisionInput, loading: false });
      await reloadDetail(conversationId);
      const stillBroken = result.extractions.filter((x) => x.status === 'FAILED' || x.status === 'PENDING');
      if (stillBroken.length > 0) {
        toast({ tone: 'danger', title: 'Still not synchronised', description: stillBroken[0].errorMessage ?? 'The message could not be understood yet.' });
      } else if (result.extractions.length > 0) {
        toast({ tone: 'success', title: 'Read into the decision inputs' });
      }
      client.aiStatus().then(setAi).catch(() => undefined);
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setRetrying(null);
    }
  };

  const decide = async (op: OperationView, accept: boolean) => {
    setBusyOp(op.id);
    setError(undefined);
    try {
      const result = accept ? await client.confirmOperation(op.id) : await client.rejectOperation(op.id);
      if (detail) await reloadDetail(detail.conversation.id);
      if (accept && result.status === 'APPLIED') {
        await ws.refresh();
        toast({ tone: 'success', title: 'Saved', description: result.summary });
      } else if (result.status === 'FAILED') {
        toast({ tone: 'danger', title: 'Not saved', description: result.message ?? undefined });
      }
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusyOp(null);
    }
  };

  /**
   * Runs the backend analysis on the latest decision input of this conversation: what is recorded right now, not the last
   * message. The question is optional; when it is empty the server uses the decision objective of the decision inputs.
   */
  const analyzeNow = async () => {
    if (!detail || analyzing || sending) return;
    setAnalyzing(true);
    setError(undefined);
    try {
      const analysis = await client.analyze({
        conversationId: detail.conversation.id,
        entityId: detail.conversation.entityId,
        objective: objective.trim() || undefined,
        // One id per click: a repeated request (double click, retried connection) returns the same analysis.
        clientRequestId: newClientRequestId(),
      });
      setObjective('');
      navigate(`/analysis/${analysis.analysisId}?conversation=${detail.conversation.id}`);
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setAnalyzing(false);
    }
  };

  const openFresh = async () => {
    setError(undefined);
    try {
      const c = await client.createConversation(entityId || null);
      setDetail(await client.conversation(c.id));
      setLastTurn(null);
      void loadSheet(c.id);
    } catch (e) {
      setError(errorMessage(e));
    }
  };

  if (state.status === 'loading') return <LoadingState label="Opening the Agent" />;
  if (state.status === 'error') return <Notice tone="danger" title="The Agent could not be opened">{state.error}</Notice>;

  const banner = providerBanner(ai);
  const messages = detail?.messages ?? [];
  const pending = detail?.pendingOperations ?? [];
  const sparse = analyzeNote(sheet.snapshot);

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <div className="grid gap-3 border-b border-line px-4 py-3 sm:px-5">
        <Notice tone={banner.tone} icon={PlugZap} title={banner.title}>
          {banner.detail}{' '}
          <a className="font-medium text-primary-ink underline-offset-4 hover:underline" href={hrefFor('/settings/ai')}>
            AI provider settings
          </a>
        </Notice>
        <div className="flex flex-wrap items-end gap-3">
          <Field label="I am planning for" className="min-w-52 flex-1">
            <Select
              value={entityId}
              onChange={(e) => void changeEntity(e.target.value)}
              options={[{ value: '', label: 'My own plan' }, ...entities.map((en) => ({ value: en.id, label: `${en.name} (${en.entityType === 'COMPANY' ? 'company' : 'platform'})` }))]}
            />
          </Field>
          <Button icon={MessageSquarePlus} onClick={() => void openFresh()}>
            New conversation
          </Button>
          {detail && (
            <Button variant="ghost" icon={Trash2} onClick={() => setDeleting(true)}>
              Delete
            </Button>
          )}
        </div>
      </div>

      <div ref={scrollRef} className="max-h-[56dvh] min-h-64 flex-1 space-y-4 overflow-y-auto px-4 py-5 sm:px-5" aria-live="polite">
        {messages.length === 0 && !sending && (
          <div className="mx-auto max-w-md py-6 text-center">
            <span className="mx-auto grid size-11 place-items-center rounded-xl bg-primary-soft text-primary-ink">
              <Bot className="size-5" aria-hidden />
            </span>
            <Heading level={2} className="mt-3">
              Tell the Agent about your situation
            </Heading>
            <p className="mt-1 text-xs text-ink-3">
              For example: “I work 20 hours a week and earn 1,800 a month. Rent is 700 a month. I want to finish my thesis by June 30 and need 6 hours a week for it.” (Arabic works too: «بقبض 1800 في الشهر».) What you say is read into the
              Decision inputs below, where you can check and correct every figure. Say the period of each amount (per month, week or year): an amount without one is not recorded. Anything you do not say stays unknown; nothing is
              guessed. Analyze now works as soon as one thing is recorded.
            </p>
          </div>
        )}
        {messages.map((m) => (
          <Bubble key={m.id} message={m} busyOp={busyOp} onDecide={decide} retrying={retrying === m.id || retrying === 'all'} onRetry={() => void retry(m.id)} />
        ))}
        {sending && (
          <>
            <Bubble message={{ id: 'sending', role: 'USER', content: sending, createdAt: '', operations: [], questions: [], extraction: null }} busyOp={null} onDecide={decide} retrying={false} onRetry={() => undefined} />
            <p className="flex items-center gap-2 pl-9 text-xs text-ink-3" role="status">
              <LoaderCircle className="size-3.5 animate-spin" aria-hidden />
              The Agent is reading your message…
            </p>
          </>
        )}
        {waiting && !sending && (
          <p className="flex items-center gap-2 pl-9 text-xs text-ink-3" role="status" data-testid="agent-waiting">
            <LoaderCircle className="size-3.5 animate-spin" aria-hidden />
            {waiting.status === 'PROCESSING' ? 'The Agent is preparing its answer…' : 'Your message is queued for an answer…'} It keeps running on the
            server even if you leave this page.
          </p>
        )}
        {slow && (
          <Notice tone="warning" title="Still waiting for the answer">
            {SLOW_ANSWER_MESSAGE}
          </Notice>
        )}
        {failedTask && !waiting && (
          <Notice tone="danger" title="The answer could not be completed">
            {failedTask.errorMessage ?? 'The AI could not answer this message.'} Your message is kept and nothing was recorded from it.{' '}
            {failedTask.retryable && (
              <Button size="sm" variant="secondary" onClick={() => void retryTask()}>
                Retry this answer
              </Button>
            )}
          </Notice>
        )}
      </div>

      <div className="grid gap-3 border-t border-line p-3 sm:p-4">
        {error && (
          <Notice tone="danger" title="That did not work">
            {error}
          </Notice>
        )}
        {lastTurn && <TurnInfo turn={lastTurn} selected={ai?.selected ?? null} />}
        {pending.length > 0 && (
          <p className="flex items-center gap-1.5 text-xs text-warning">
            <CircleAlert className="size-3.5" aria-hidden />
            {pending.length} change{pending.length === 1 ? ' is' : 's are'} waiting for your confirmation above.
          </p>
        )}
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void send();
          }}
          className="flex items-end gap-2"
        >
          <label htmlFor="agent-input" className="sr-only">
            Message to the Agent
          </label>
          <textarea
            id="agent-input"
            rows={2}
            value={input}
            maxLength={AGENT_TEXT_LIMIT}
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && !e.shiftKey) {
                e.preventDefault();
                void send();
              }
            }}
            placeholder="Describe your situation or the decision you are facing, or ask about your plan"
            className="max-h-40 min-h-12 flex-1 resize-none rounded-lg border border-line-strong bg-surface px-3.5 py-2.5 text-sm text-ink outline-none placeholder:text-ink-3 focus:border-primary focus:ring-3 focus:ring-primary-soft"
          />
          <Button type="submit" variant="primary" size="lg" icon={Send} loading={Boolean(sending) || Boolean(waiting)} disabled={!input.trim() || analyzing || Boolean(waiting)} aria-label="Send" className="h-10!">
            <span className="hidden sm:inline">Send</span>
          </Button>
        </form>
        <p className="text-2xs text-ink-3">Enter to send · Shift+Enter for a new line · Each message is answered here and read into the Decision inputs below.</p>

        <div className="grid gap-2 rounded-lg border border-line bg-sunken/40 p-3">
          <div className="flex flex-wrap items-end gap-2">
            <div className="grid min-w-52 flex-1 gap-1">
              <label htmlFor="agent-objective" className="text-xs font-medium text-ink-2">
                What do you want to know? <span className="font-normal text-ink-3">(optional)</span>
              </label>
              <input
                id="agent-objective"
                type="text"
                value={objective}
                maxLength={AGENT_TEXT_LIMIT}
                disabled={analyzing}
                onChange={(e) => setObjective(e.target.value)}
                placeholder={sheet.snapshot?.objective ? 'Empty: uses the decision objective recorded below' : 'Empty: analyses what is recorded below'}
                className="h-9 w-full rounded-md border border-line-strong bg-surface px-3 text-sm text-ink outline-none placeholder:text-ink-3 hover:border-ink-3 focus:border-primary focus:ring-3 focus:ring-primary-soft disabled:bg-sunken"
              />
            </div>
            <Button
              size="lg"
              variant="primary"
              icon={FlaskConical}
              loading={analyzing}
              disabled={Boolean(sending) || !detail || !sheet.snapshot?.canAnalyze}
              onClick={() => void analyzeNow()}
              aria-label="Analyze now"
              title={
                !sheet.snapshot?.canAnalyze
                  ? 'Record at least one thing (in the chat or in the table below) to analyze it'
                  : sheet.snapshot.readiness && !sheet.snapshot.readiness.ready
                    ? sheet.snapshot.readiness.message
                    : 'Analyze the decision inputs recorded so far with the deterministic engine.'
              }
              className="h-10!"
            >
              Analyze now
            </Button>
          </div>
          <p className="text-2xs text-ink-3">Analyze now uses the Decision inputs as they are recorded right now. It does not use your last message.</p>
          {sheet.snapshot?.readiness?.status === 'NEEDS_INFORMATION' && (
            <div className="grid gap-1 text-xs text-warning" role="status" data-testid="analysis-readiness">
              <p className="flex items-start gap-1.5">
                <CircleAlert className="mt-0.5 size-3.5 shrink-0" aria-hidden />
                Still needed before the {sheet.snapshot.readiness.contract === 'SAVINGS_GOAL' ? 'savings evaluation' : 'analysis'} can run:
              </p>
              <ul className="list-disc pl-9">
                {sheet.snapshot.readiness.missing.map((m) => (
                  <li key={m.key}>
                    {m.label} <span className="text-ink-3">({m.why})</span>
                  </li>
                ))}
              </ul>
            </div>
          )}
          {waiting && (
            <p className="text-2xs text-ink-3">Your latest message is still being answered; an analysis now uses what is recorded so far.</p>
          )}
          {sparse && (
            <p className="flex items-start gap-1.5 text-xs text-warning" role="status">
              <CircleAlert className="mt-0.5 size-3.5 shrink-0" aria-hidden />
              {sparse}
            </p>
          )}
        </div>
      </div>

      <DecisionInputPanel
        conversationId={conversationId}
        snapshot={sheet.snapshot}
        loading={sheet.loading}
        loadError={sheet.error}
        onSnapshot={(snapshot) => {
          // A newer sheet from an edit: an older load that is still on its way must not replace it.
          sheetRequest.current += 1;
          setSheet({ snapshot, loading: false });
        }}
        onReload={async () => {
          if (conversationId) await loadSheet(conversationId);
        }}
        onRetryAll={() => void retry('all')}
        retryingAll={retrying === 'all'}
      />

      <ConfirmDialog
        open={deleting}
        onClose={() => setDeleting(false)}
        title="Delete this conversation?"
        description="The messages and the decision inputs of this conversation are removed. Anything already saved to your plan stays."
        confirmLabel="Delete"
        onConfirm={async () => {
          if (!detail) return;
          await client.deleteConversation(detail.conversation.id);
          setDetail(null);
          setLastTurn(null);
          void loadSheet(null);
        }}
      />
    </div>
  );
}

/** Which provider wrote the reply and which one read the message into the decision inputs, and what the person should know about it. */
function TurnInfo({ turn, selected }: { turn: TurnResponse; selected: SelectedProvider | null }) {
  const p = turn.provider;
  const ep = turn.extractionProvider;
  const ex = turn.extraction;
  const failed = ex.status === 'FAILED' || ex.status === 'PENDING';
  return (
    <div className="grid gap-1.5 text-xs text-ink-3">
      <p className="flex flex-wrap items-center gap-1.5">
        <Info className="size-3.5" aria-hidden />
        {p.providerUsed ? (
          <>
            Answered by {describeProvider(p)}
            {p.fallbackUsed && (
              <Badge tone="warning" title={p.fallbackReason ?? undefined}>
                fallback used
              </Badge>
            )}
          </>
        ) : (
          <>No AI provider answered this message. {p.statusMessage ?? ''}</>
        )}
      </p>
      {ep.providerUsed && !failed && (
        <p className="pl-5">
          Read into the decision inputs by {describeProvider(ep)}
          {ep.fallbackUsed && (
            <>
              {' '}
              <Badge tone="warning" title={ep.fallbackReason ?? undefined}>
                fallback used
              </Badge>
            </>
          )}
        </p>
      )}
      {failed && (
        <p className="pl-5 text-danger" role="alert">
          This message was not read into the decision inputs
          {selected && selected.providerType ? ` (provider in use: ${describeProvider(selected)})` : ''}
          {ex.errorMessage ? `: ${ex.errorMessage}` : '.'} Nothing from it was saved. Use Retry next to the message.
        </p>
      )}
      {(p.fallbackUsed || ep.fallbackUsed) && (p.fallbackReason || ep.fallbackReason) && (
        <p>My Custom AI did not answer ({p.fallbackReason ?? ep.fallbackReason}). System AI was used because you allowed that.</p>
      )}
      {turn.warnings.map((w) => (
        <p key={w} className="text-warning">
          {w}
        </p>
      ))}
    </div>
  );
}

function Bubble({
  message,
  busyOp,
  onDecide,
  retrying,
  onRetry,
}: {
  message: MessageView;
  busyOp: string | null;
  onDecide: (op: OperationView, accept: boolean) => void;
  retrying: boolean;
  onRetry: () => void;
}) {
  const user = message.role === 'USER';
  if (user) {
    return (
      <div className="grid justify-items-end gap-1">
        <div className="flex max-w-full justify-end gap-2.5">
          <p className="max-w-[85%] rounded-2xl rounded-br-md bg-primary px-3.5 py-2 text-sm whitespace-pre-wrap text-on-primary">{message.content}</p>
          <span className="grid size-7 shrink-0 place-items-center rounded-full bg-sunken text-ink-3" aria-hidden>
            <User className="size-3.5" />
          </span>
        </div>
        <ExtractionStatus extraction={message.extraction} onRetry={onRetry} retrying={retrying} className="mr-9.5 max-w-[85%]" />
      </div>
    );
  }
  return (
    <div className="flex gap-2.5">
      <span className="grid size-7 shrink-0 place-items-center rounded-full bg-primary-soft text-primary-ink" aria-hidden>
        <Bot className="size-3.5" />
      </span>
      <div className="grid max-w-[92%] min-w-0 flex-1 gap-2.5">
        <p className="rounded-2xl rounded-tl-md border border-line bg-surface px-3.5 py-2.5 text-sm whitespace-pre-wrap text-ink-2">{message.content}</p>
        {message.operations.map((op) => (
          <OperationCard key={op.id} op={op} busy={busyOp === op.id} onDecide={onDecide} />
        ))}
        {message.questions.length > 0 && (
          <ul className="grid gap-1 rounded-lg border border-line bg-sunken/50 px-3.5 py-2.5 text-xs text-ink-2">
            {message.questions.map((q) => (
              <li key={`${q.field}-${q.question}`} className="flex items-start gap-2">
                <Badge tone={q.severity === 'REQUIRED' ? 'warning' : 'neutral'}>{q.severity === 'REQUIRED' ? 'needed' : q.severity === 'QUALITY' ? 'sharpens the result' : 'optional'}</Badge>
                <span>{q.question}</span>
              </li>
            ))}
          </ul>
        )}
      </div>
    </div>
  );
}

/** A change an older conversation proposed. New messages never create these, but a pending one can still be confirmed or rejected. */
function OperationCard({ op, busy, onDecide }: { op: OperationView; busy: boolean; onDecide: (op: OperationView, accept: boolean) => void }) {
  return (
    <div className={cn('rounded-xl border bg-surface', isPending(op) ? 'border-warning/40' : 'border-line')}>
      <div className="flex flex-wrap items-center justify-between gap-2 px-3.5 py-2">
        <span className="text-xs font-medium text-ink">{opLabel(op.opType)}</span>
        <Badge tone={operationTone(op.status)} dot>
          {operationStatusLabel(op.status)}
        </Badge>
      </div>
      <div className="grid gap-2 border-t border-line px-3.5 py-2.5 text-xs text-ink-2">
        <p>{op.summary}</p>
        {op.message && <p className={op.status === 'FAILED' ? 'text-danger' : 'text-ink-3'}>{op.message}</p>}
        {op.certainty === 'ASSUMPTION' && <p className="text-warning">The Agent assumed this. It was not clearly stated, so it needs your confirmation.</p>}
        {isPending(op) && (
          <div className="flex flex-wrap gap-2">
            <Button size="sm" variant="primary" loading={busy} onClick={() => onDecide(op, true)}>
              Confirm and save
            </Button>
            <Button size="sm" disabled={busy} onClick={() => onDecide(op, false)}>
              Reject
            </Button>
          </div>
        )}
      </div>
    </div>
  );
}
