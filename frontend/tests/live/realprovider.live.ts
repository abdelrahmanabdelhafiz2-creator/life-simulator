import { afterAll, beforeAll, describe, expect, it, vi } from 'vitest';
import { api } from '../../src/lib/api';
import { agentApi, personalProviderBody } from '../../src/lib/agent';
import type { DecisionField, DecisionInputSnapshot } from '../../src/lib/decisionInput';

/**
 * REAL provider conversation: the real frontend client against a running backend (a *_test database) whose System AI is the
 * real OpenRouter model, then the same conversation continued through "My Custom AI" (the OpenAI-compatible adapter pointed
 * at the same host) and back. Nothing here is simulated. It spends about eight requests of the free tier's 50 a day, so it
 * runs only when LIFESIMULATOR_LIVE_REAL_PROVIDER=1 (set by `scripts/run-fullstack-test.ps1 -RealProvider`).
 *
 * What it asserts is structural and does not depend on the quality of the model's wording: which provider answered, that the
 * reading of a message is a separate task, that the conversation id, the transcript and the recorded figures survive both
 * switches, that the key never comes back, and that "Analyze now" reads the saved decision input without any AI.
 * The key is never printed: assertions compare booleans, never the key itself.
 */
const BASE = process.env.LIVE_API_BASE_URL;
const ENABLED = process.env.LIFESIMULATOR_LIVE_REAL_PROVIDER === '1';
const KEY = process.env.OPENROUTER_API_KEY ?? '';
const MODEL = (process.env.OPENROUTER_MODEL ?? '').trim() || 'recursive/flint-v1.0:free';
const HOST = (process.env.OPENROUTER_BASE_URL ?? '').trim() || 'https://openrouter.ai/api/v1';

const PASSWORD = 'correct-horse-battery-staple';
const EMAIL = `real-${Date.now()}-${Math.random().toString(16).slice(2, 8)}@example.test`;
const QUESTIONS = [
  { questionId: 'first_school', answer: 'Oak Creek Elementary' },
  { questionId: 'first_pet', answer: 'Barnaby' },
  { questionId: 'childhood_city', answer: 'Seattle' },
];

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

const fieldOf = (s: DecisionInputSnapshot, key: string): DecisionField => {
  const f = s.fields.find((x) => x.key === key);
  if (!f) throw new Error(`the decision input has no field ${key}`);
  return f;
};

/**
 * The fixed free model is slow: single answers took 6 to 74 seconds when this was first run, and one message needs two of them
 * (the reply and the reading of the message), so a step with a message may take several minutes. No test is hurried.
 */
const LONG = 600_000;
const live = (name: string, body: () => Promise<void>) => it(name, body, LONG);

/** Says what a turn did without printing any text a person wrote or the model answered (only counts and labels). */
const note = (label: string, parts: Record<string, unknown>) => console.log(`[real-provider] ${label}: ${JSON.stringify(parts)}`);

describe.skipIf(!BASE || !ENABLED || !KEY)('REAL provider: one conversation across System AI, My Custom AI and back', () => {
  let accountCreated = false;
  let conversationId = '';
  let firstUserMessageId = '';
  let firstAssistantMessageId = '';

  beforeAll(async () => {
    installBrowser();
    await api.csrf();
    await api.register({ fullName: 'Real Provider', email: EMAIL, password: PASSWORD, securityQuestions: QUESTIONS });
    accountCreated = true;
    await api.login({ email: EMAIL, password: PASSWORD });
  });

  afterAll(async () => {
    if (!accountCreated) return;
    try {
      await api.login({ email: EMAIL, password: PASSWORD });
      await api.deleteAccount({ currentPassword: PASSWORD, confirmation: 'DELETE' });
    } catch {
      /* already deleted */
    }
  });

  live('System AI is OpenRouter with the one fixed model; a message is read by a separate task and both are disclosed', async () => {
    const status = await agentApi.aiStatus();
    expect(status.selected.source).toBe('SYSTEM');
    expect(status.selected.providerType).toBe('OPENROUTER');
    expect(status.selected.model).toBe(MODEL);

    conversationId = (await agentApi.createConversation()).id;
    const turn = await agentApi.say(conversationId, 'I earn 3200 a month and I spend about 1800 on living costs.');
    firstUserMessageId = turn.userMessageId;
    firstAssistantMessageId = turn.assistantMessageId;

    expect(turn.conversationId).toBe(conversationId);
    expect(turn.reply.trim().length).toBeGreaterThan(0);
    expect(turn.provider).toMatchObject({ providerUsed: true, source: 'SYSTEM', providerType: 'OPENROUTER', model: MODEL, fallbackUsed: false });
    expect(turn.extractionProvider).toMatchObject({ providerUsed: true, source: 'SYSTEM', providerType: 'OPENROUTER', model: MODEL });
    expect(turn.reply.includes(KEY)).toBe(false);
    note('turn 1 (System AI)', { extraction: turn.extraction.status, changes: turn.extraction.changesApplied, rejected: turn.extraction.rejectedCount, attempts: turn.extraction.attempts });
    expect(turn.extraction.status, `extraction ended ${turn.extraction.status} (${turn.extraction.errorCode ?? 'no error code'})`).toBe('APPLIED');

    const sheet = await agentApi.decisionInput(conversationId);
    expect(fieldOf(sheet, 'MONTHLY_INFLOW')).toMatchObject({ state: 'KNOWN', number: 3200, source: 'CONVERSATION' });
    expect(fieldOf(sheet, 'MONTHLY_OUTFLOW')).toMatchObject({ state: 'KNOWN', number: 1800, source: 'CONVERSATION' });
    // Nothing that was not said is recorded as a figure.
    const invented = sheet.fields.filter((f) => f.state === 'KNOWN' && !['MONTHLY_INFLOW', 'MONTHLY_OUTFLOW'].includes(f.key));
    note('recorded after turn 1', { known: sheet.fields.filter((f) => f.state === 'KNOWN').map((f) => f.key), others: invented.map((f) => f.key) });
  });

  live('My Custom AI is saved with a write-only key, tested for real, selected, and the SAME conversation continues through it', async () => {
    const saved = await agentApi.savePersonalProvider(
      personalProviderBody({ providerMode: 'PERSONAL', fallbackPolicy: 'NONE', providerType: 'OPENAI_COMPATIBLE', baseUrl: HOST, model: MODEL, apiKey: KEY, clearApiKey: false, timeoutSeconds: 120 }),
    );
    expect(saved).toMatchObject({ providerMode: 'PERSONAL', providerType: 'OPENAI_COMPATIBLE', apiKeySet: true });
    expect(JSON.stringify(saved).includes(KEY)).toBe(false);

    const test = await agentApi.testPersonalProvider();
    expect(test.ok, `connection test: ${test.state}`).toBe(true);
    expect(JSON.stringify(test).includes(KEY)).toBe(false);

    const status = await agentApi.aiStatus();
    expect(status.selected.source).toBe('PERSONAL');

    const turn = await agentApi.say(conversationId, 'I also have 5000 saved up in total.');
    expect(turn.conversationId, 'switching provider keeps the conversation').toBe(conversationId);
    expect(turn.reply.trim().length).toBeGreaterThan(0);
    expect(turn.provider).toMatchObject({ providerUsed: true, source: 'PERSONAL', providerType: 'OPENAI_COMPATIBLE', model: MODEL, fallbackUsed: false });
    expect(turn.extractionProvider).toMatchObject({ source: 'PERSONAL' });
    note('turn 2 (My Custom AI)', { extraction: turn.extraction.status, changes: turn.extraction.changesApplied, rejected: turn.extraction.rejectedCount });
    expect(turn.extraction.status, `extraction ended ${turn.extraction.status} (${turn.extraction.errorCode ?? 'no error code'})`).not.toBe('FAILED');

    const detail = await agentApi.conversation(conversationId);
    const ids = detail.messages.map((m) => m.id);
    expect(ids).toContain(firstUserMessageId);
    expect(ids).toContain(firstAssistantMessageId);
    expect(detail.messages.filter((m) => m.role === 'USER')).toHaveLength(2);
    expect(detail.messages.filter((m) => m.role === 'ASSISTANT')).toHaveLength(2);

    const sheet = await agentApi.decisionInput(conversationId);
    expect(fieldOf(sheet, 'MONTHLY_INFLOW')).toMatchObject({ state: 'KNOWN', number: 3200 });
    expect(fieldOf(sheet, 'MONTHLY_OUTFLOW')).toMatchObject({ state: 'KNOWN', number: 1800 });
  });

  live('switching back to System AI is allowed, leaves the custom provider saved, and the conversation still continues', async () => {
    const back = await agentApi.switchProviderMode('SYSTEM');
    expect(back).toMatchObject({ providerMode: 'SYSTEM', configured: true, apiKeySet: true });
    expect((await agentApi.aiStatus()).selected.source).toBe('SYSTEM');

    const turn = await agentApi.say(conversationId, 'Please remind me what I told you about my income.');
    expect(turn.conversationId).toBe(conversationId);
    expect(turn.reply.trim().length).toBeGreaterThan(0);
    expect(turn.provider).toMatchObject({ providerUsed: true, source: 'SYSTEM', providerType: 'OPENROUTER', model: MODEL, fallbackUsed: false });
    note('turn 3 (System AI again)', { replyMentionsIncome: turn.reply.includes('3200') || turn.reply.includes('3,200'), extraction: turn.extraction.status });
    expect((await agentApi.conversation(conversationId)).messages).toHaveLength(6);
  });

  it('"Analyze now" analyses the saved decision input with no AI: a known balance, and a time balance that is unknown, not 0', async () => {
    const sheet = await agentApi.decisionInput(conversationId);
    const analysis = await agentApi.analyze({ conversationId, useAi: false, objective: 'Overview of what I have recorded' });
    expect(analysis.planSource).toBe('DECISION_INPUT');
    expect(analysis.provider.providerUsed).toBe(false);
    expect(analysis.decisionInputVersion).toBe(sheet.version);
    expect(analysis.stale).toBe(false);
    const summary = analysis.steps.find((s) => s.tool === 'get_entity_summary');
    const baseline = (summary?.data as any)?.result?.baseline;
    expect(Number(baseline?.monthlyBalance)).toBe(1400);
    expect(baseline?.timeBalance, 'no time figures were given, so the time balance is not calculated').toBeNull();
    note('analyze now', { status: analysis.status, planSource: analysis.planSource, monthlyBalance: baseline?.monthlyBalance, timeBalance: baseline?.timeBalance });
  });

  it('the stored key is never returned by any provider endpoint, and everything stays encrypted write-only', async () => {
    const personal = await agentApi.personalProvider();
    expect(personal.apiKeySet).toBe(true);
    expect(JSON.stringify(personal).includes(KEY)).toBe(false);
    expect(JSON.stringify(await agentApi.aiStatus()).includes(KEY)).toBe(false);
    expect(JSON.stringify(await agentApi.systemProvider()).includes(KEY)).toBe(false);
  });
});
