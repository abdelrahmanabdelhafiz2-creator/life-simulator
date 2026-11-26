import { writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterAll, beforeAll, describe, expect, it, vi } from 'vitest';
import { api } from '../../src/lib/api';
import { agentApi, type TurnResponse } from '../../src/lib/agent';
import { newClientRequestId, waitForTask } from '../../src/lib/agentTask';
import type { DecisionField, DecisionInputSnapshot } from '../../src/lib/decisionInput';

/**
 * REAL end-to-end run of the savings example: the real frontend client (agent.ts, agentTask.ts) against a running backend on a
 * *_test database whose System AI is the real OpenRouter model. Nothing is simulated. It spends about three to six requests of
 * the free tier, so it runs only with LIFESIMULATOR_LIVE_REAL_PROVIDER=1 and LIFESIMULATOR_LIVE_SAVINGS=1
 * (`scripts/run-fullstack-test.ps1 -RealProvider -LiveFile tests/live/savings.live.ts`).
 *
 * It writes what was actually observed (replies, recorded changes, the decision record, the engine output) to
 * %TEMP%/ls-savings-e2e.json for the engineering report. The API key is never written or printed.
 */
const BASE = process.env.LIVE_API_BASE_URL;
const ENABLED = process.env.LIFESIMULATOR_LIVE_REAL_PROVIDER === '1' && process.env.LIFESIMULATOR_LIVE_SAVINGS === '1';
const KEY = process.env.OPENROUTER_API_KEY ?? '';
const PASSWORD = 'correct-horse-battery-staple';
const EMAIL = `savings-${Date.now()}-${Math.random().toString(16).slice(2, 8)}@example.test`;
const QUESTIONS = [
  { questionId: 'first_school', answer: 'Oak Creek Elementary' },
  { questionId: 'first_pet', answer: 'Barnaby' },
  { questionId: 'childhood_city', answer: 'Seattle' },
];
const FIRST = 'I want to save 20,000 EGP within ten months. My monthly income is 15,000 EGP, and my monthly expenses are 9,000 EGP.';
const SECOND = 'I currently have 5,000 EGP in savings.';
const THIRD = 'My monthly expenses are actually 10,000 EGP, not 9,000 EGP.';
const OUT = join(tmpdir(), 'ls-savings-e2e.json');

const jar = new Map<string, string>();
const realFetch = globalThis.fetch;
function installBrowser() {
  vi.stubGlobal('window', { dispatchEvent: () => true });
  vi.stubGlobal('document', {
    get cookie() {
      return jar.has('XSRF-TOKEN') ? `XSRF-TOKEN=${jar.get('XSRF-TOKEN')}` : '';
    },
  });
  vi.stubGlobal('fetch', async (url: string, init: RequestInit = {}) => {
    const headers = new Headers(init.headers);
    if (jar.size) headers.set('Cookie', [...jar].map(([k, v]) => `${k}=${v}`).join('; '));
    const response = await realFetch(url, { ...init, headers });
    for (const setCookie of response.headers.getSetCookie()) {
      const pair = setCookie.split(';')[0];
      const eq = pair.indexOf('=');
      const name = pair.slice(0, eq).trim();
      const value = pair.slice(eq + 1).trim();
      if (/max-age=0|expires=thu, 01 jan 1970/i.test(setCookie) || value === '') jar.delete(name);
      else jar.set(name, value);
    }
    return response;
  });
}

const record: Record<string, unknown> = { model: process.env.OPENROUTER_MODEL || 'recursive/flint-v1.0:free', startedAt: new Date().toISOString(), steps: [] };
const step = (name: string, data: Record<string, unknown>) => {
  (record.steps as unknown[]).push({ name, at: new Date().toISOString(), ...data });
  writeFileSync(OUT, JSON.stringify(record, null, 2));
};
const field = (s: DecisionInputSnapshot, key: string): DecisionField => {
  const f = s.fields.find((x) => x.key === key);
  if (!f) throw new Error(`no field ${key}`);
  return f;
};
const known = (s: DecisionInputSnapshot) => Object.fromEntries(s.fields.filter((f) => f.state !== 'NOT_SUPPLIED').map((f) => [f.key, `${f.state} ${f.number ?? f.text ?? ''}`.trim()]));

/** Sends one message the way the page does: a request id, a short server wait, then the task is followed until it finishes. */
async function send(conversationId: string, text: string): Promise<{ turn: TurnResponse; ms: number; polled: boolean }> {
  const started = Date.now();
  const first = await agentApi.sendMessage(conversationId, text, newClientRequestId(), 10);
  if (first.taskStatus === 'COMPLETED' || !first.taskId) return { turn: first, ms: Date.now() - started, polled: false };
  const done = await waitForTask(first.taskId, { fetchTask: (id) => agentApi.task(id) });
  if (done.status !== 'COMPLETED' || !done.turn) throw new Error(`task ${done.status}: ${done.errorCode} ${done.errorMessage}`);
  return { turn: done.turn, ms: Date.now() - started, polled: true };
}

const LONG = 1_200_000;

describe.skipIf(!BASE || !ENABLED || !KEY)('REAL provider: the savings example end to end', () => {
  let created = false;
  let conversationId = '';

  beforeAll(async () => {
    installBrowser();
    await api.csrf();
    await api.register({ fullName: 'Savings Demo', email: EMAIL, password: PASSWORD, securityQuestions: QUESTIONS });
    created = true;
    await api.login({ email: EMAIL, password: PASSWORD });
  }, 60_000);

  afterAll(async () => {
    record.finishedAt = new Date().toISOString();
    writeFileSync(OUT, JSON.stringify(record, null, 2));
    if (!created) return;
    try {
      await api.login({ email: EMAIL, password: PASSWORD });
      await api.deleteAccount({ currentPassword: PASSWORD, confirmation: 'DELETE' });
    } catch {
      /* already deleted */
    }
  }, 60_000);

  it('the whole lifecycle: first message, missing savings, second message, Analyze now, correction and reanalysis', async () => {
    const status = await agentApi.aiStatus();
    step('provider', { source: status.selected.source, providerType: status.selected.providerType, model: status.selected.model });
    expect(status.selected.providerType).toBe('OPENROUTER');

    conversationId = (await agentApi.createConversation()).id;
    const empty = await agentApi.decisionInput(conversationId);
    step('conversation created', { recorded: known(empty), readiness: empty.readiness?.status });

    // Stage B: the first message.
    const t1 = await send(conversationId, FIRST);
    const s1 = await agentApi.decisionInput(conversationId);
    step('first message', {
      userMessage: FIRST,
      ms: t1.ms,
      polledTask: t1.polled,
      reply: t1.turn.reply,
      provider: t1.turn.provider,
      extraction: { status: t1.turn.extraction.status, applied: t1.turn.extraction.changesApplied, summaries: t1.turn.extraction.summaries, rejected: t1.turn.extraction.rejected, notes: t1.turn.extraction.notes },
      understanding: t1.turn.understanding,
      record: known(s1),
      decisionType: s1.decisionType,
      currency: s1.currencyCode,
      objective: s1.objective,
      readiness: s1.readiness,
    });
    expect(t1.turn.reply.length).toBeGreaterThan(0);
    expect(t1.turn.reply.includes(KEY)).toBe(false);
    expect(field(s1, 'OPENING_BALANCE').state, 'current savings were never stated and must not be invented').toBe('NOT_SUPPLIED');

    // Analyze now before the savings are known.
    let early: unknown = null;
    try {
      await agentApi.analyze({ conversationId, useAi: false, clientRequestId: newClientRequestId() });
    } catch (e) {
      early = { status: (e as { status?: number }).status, code: (e as { code?: string }).code, message: (e as Error).message };
    }
    step('analyze before savings are known', { result: early });

    // Stage C: the missing information.
    const t2 = await send(conversationId, SECOND);
    const s2 = await agentApi.decisionInput(conversationId);
    step('second message', {
      userMessage: SECOND,
      ms: t2.ms,
      polledTask: t2.polled,
      reply: t2.turn.reply,
      extraction: { status: t2.turn.extraction.status, applied: t2.turn.extraction.changesApplied, summaries: t2.turn.extraction.summaries, rejected: t2.turn.extraction.rejected },
      understanding: t2.turn.understanding,
      record: known(s2),
      readiness: s2.readiness,
    });

    // Analyze now: the Java engine on the record.
    const a1 = await agentApi.analyze({ conversationId, useAi: false, clientRequestId: newClientRequestId() });
    const goal1 = a1.steps.find((s) => s.tool === 'evaluate_savings_goal');
    step('analyze now', { analysisId: a1.analysisId, status: a1.status, planSource: a1.planSource, decisionInputVersion: a1.decisionInputVersion, steps: a1.steps.map((s) => `${s.tool}:${s.status}`), savingsGoal: goal1?.data ?? null, keyFindings: a1.narrative.keyFindings });

    // Stage E: a correction, then the earlier result is outdated and a new analysis runs on the latest record.
    const t3 = await send(conversationId, THIRD);
    const s3 = await agentApi.decisionInput(conversationId);
    const old = await agentApi.analysis(a1.analysisId);
    const a2 = await agentApi.analyze({ conversationId, useAi: false, clientRequestId: newClientRequestId() });
    step('correction and reanalysis', {
      userMessage: THIRD,
      ms: t3.ms,
      reply: t3.turn.reply,
      extraction: { status: t3.turn.extraction.status, applied: t3.turn.extraction.changesApplied, conflicts: t3.turn.extraction.conflictsOpened, summaries: t3.turn.extraction.summaries, rejected: t3.turn.extraction.rejected },
      record: known(s3),
      earlierAnalysisStale: old.stale,
      newAnalysisId: a2.analysisId,
      newSavingsGoal: a2.steps.find((s) => s.tool === 'evaluate_savings_goal')?.data ?? null,
    });
  }, LONG);
});
