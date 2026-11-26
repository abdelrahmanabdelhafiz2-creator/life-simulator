import fs from 'node:fs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { personalProviderBody } from '../src/lib/agent';
import { baselineFigures } from '../src/lib/analysisView';
import { demoAgentApi, getDemoEncryptedKeyForInspection, resetDemoAgentState } from '../src/lib/demoAgent';
import { currencyPrefix, money } from '../src/lib/format';
import { SECURITY_QUESTIONS } from '../src/lib/types';

/*
 * The demo workspace's Agent (src/lib/demoAgent.ts). It runs in the browser with no server: a rule-based parser, or the
 * person's own Custom AI when they connect one. These tests use no network at all; the Custom AI test stubs fetch with a
 * scripted answer, so it proves the wiring (headers, prompts, parsing, grounding), not that a real model behaves.
 */

beforeEach(() => {
  resetDemoAgentState();
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('demo Agent: dual task per message, null-initialised sheet, incremental updates, Analyze now', () => {
  it('a new conversation starts with an empty sheet: every field not recorded, nothing to analyze', async () => {
    const conv = await demoAgentApi.createConversation(null);
    const sheet = await demoAgentApi.decisionInput(conv.id);
    expect(sheet.version).toBe(0);
    expect(sheet.canAnalyze).toBe(false);
    expect(sheet.items).toEqual([]);
    for (const f of sheet.fields) {
      expect(f.state).toBe('NOT_SUPPLIED');
      expect(f.number).toBeNull();
    }
    // Opening a conversation writes no message: nothing is said for the person.
    expect((await demoAgentApi.conversation(conv.id)).messages).toEqual([]);
  });

  it('the rule-based parser is labelled as such: no AI provider is claimed for its reply or its extraction', async () => {
    const conv = await demoAgentApi.createConversation(null);
    const turn = await demoAgentApi.say(conv.id, 'I earn $500 per month');
    expect(turn.provider.providerUsed).toBe(false);
    expect(turn.provider.providerType).toBeNull();
    expect(turn.provider.model).toBeNull();
    expect(turn.provider.statusMessage).toMatch(/rule-based/i);
    expect(turn.extractionProvider.providerUsed).toBe(false);
    const status = await demoAgentApi.aiStatus();
    expect(status.selected.state).toBe('NOT_CONFIGURED');
    expect(status.systemAvailable).toBe(false);
  });

  it('«أنا بقبض 100 دولار» states no period, so it is never assumed monthly; the period given next records it', async () => {
    const conv = await demoAgentApi.createConversation(null);
    const turn1 = await demoAgentApi.say(conv.id, 'أنا بقبض 100 دولار');
    // Only the currency the person named ("دولار") is recorded; the amount is not, because it has no period.
    expect(turn1.extraction.summaries).toEqual(['Currency = USD.']);
    expect(turn1.extraction.rejectedCount).toBeGreaterThan(0);
    expect(turn1.reply).toMatch(/شهري|أسبوعي|سنوي/);
    const after1 = await demoAgentApi.decisionInput(conv.id);
    expect(after1.fields.find((f) => f.key === 'MONTHLY_INFLOW')).toMatchObject({ state: 'NOT_SUPPLIED', number: null });
    expect(after1.currencyCode).toBe('USD');
    expect(after1.canAnalyze).toBe(false);

    const turn2 = await demoAgentApi.say(conv.id, 'في الشهر');
    expect(turn2.extraction.status).toBe('APPLIED');
    expect(turn2.canAnalyze).toBe(true);
    const after2 = await demoAgentApi.decisionInput(conv.id);
    expect(after2.fields.find((f) => f.key === 'MONTHLY_INFLOW')).toMatchObject({ state: 'KNOWN', number: 100 });
  });

  it('the same guard applies in English: "I earn $100" is not recorded until a period is given', async () => {
    const conv = await demoAgentApi.createConversation(null);
    const turn = await demoAgentApi.say(conv.id, 'I earn $100');
    expect(turn.extraction.summaries).toEqual(['Currency = USD.']);
    const after = await demoAgentApi.decisionInput(conv.id);
    expect(after.fields.find((f) => f.key === 'MONTHLY_INFLOW')).toMatchObject({ state: 'NOT_SUPPLIED', number: null });
    expect(turn.reply).toMatch(/monthly, weekly, or yearly/);
  });

  it('Analyze now runs with ONE recorded figure and keeps every unrecorded figure null, never 0', async () => {
    const conv = await demoAgentApi.createConversation(null);
    const turn = await demoAgentApi.say(conv.id, 'بقبض 100 دولار في الشهر');
    expect(turn.canAnalyze).toBe(true);
    const analysis = await demoAgentApi.analyze({ conversationId: conv.id });
    expect(analysis.status).toBe('PARTIAL');
    expect(analysis.planSource).toBe('DECISION_INPUT');
    expect(analysis.provider.providerUsed).toBe(false);
    const byKey = Object.fromEntries(baselineFigures(analysis)!.map((f) => [f.key, f.value]));
    expect(byKey.monthlyInflow).toBe(100);
    expect(byKey.monthlyOutflow).toBeNull();
    expect(byKey.monthlyBalance).toBeNull();
    expect(byKey.weeklyCapacity).toBeNull();
    expect(byKey.timeBalance).toBeNull();
  });

  it('several messages build the sheet; Arabic digits count; a correction updates only its field; an older analysis turns stale', async () => {
    const conv = await demoAgentApi.createConversation(null);
    await demoAgentApi.say(conv.id, 'بقبض 100 دولار في الشهر');
    await demoAgentApi.say(conv.id, 'مصاريفي 40 دولار في الشهر');
    await demoAgentApi.say(conv.id, 'وقتي المتاح ٢٠ ساعة في الأسبوع');
    let sheet = await demoAgentApi.decisionInput(conv.id);
    expect(sheet.fields.find((f) => f.key === 'MONTHLY_INFLOW')?.number).toBe(100);
    expect(sheet.fields.find((f) => f.key === 'MONTHLY_OUTFLOW')?.number).toBe(40);
    expect(sheet.fields.find((f) => f.key === 'WEEKLY_CAPACITY_HOURS')?.number).toBe(20);

    const first = await demoAgentApi.analyze({ conversationId: conv.id });
    expect(Object.fromEntries(baselineFigures(first)!.map((f) => [f.key, f.value])).monthlyBalance).toBe(60);
    expect((await demoAgentApi.analysis(first.analysisId)).stale).toBe(false);

    await demoAgentApi.say(conv.id, 'لا خلي دخلي 150 دولار في الشهر');
    sheet = await demoAgentApi.decisionInput(conv.id);
    expect(sheet.fields.find((f) => f.key === 'MONTHLY_INFLOW')?.number).toBe(150);
    expect(sheet.fields.find((f) => f.key === 'MONTHLY_OUTFLOW')?.number).toBe(40);
    expect((await demoAgentApi.analysis(first.analysisId)).stale).toBe(true);

    const second = await demoAgentApi.analyze({ conversationId: conv.id });
    expect(Object.fromEntries(baselineFigures(second)!.map((f) => [f.key, f.value])).monthlyBalance).toBe(110);
  });

  it('a manual currency change is a label on the sheet and converts no amount', async () => {
    const conv = await demoAgentApi.createConversation(null);
    await demoAgentApi.say(conv.id, 'I earn 500 per month');
    const before = await demoAgentApi.decisionInput(conv.id);
    const after = await demoAgentApi.updateDecisionInput(conv.id, { expectedVersion: before.version, currencyCode: 'EGP' });
    expect(after.currencyCode).toBe('EGP');
    expect(after.fields.find((f) => f.key === 'MONTHLY_INFLOW')?.number).toBe(500);
  });

  it('a new sheet names no currency, takes the one the person names, and never reinterprets EGP as USD', async () => {
    const conv = await demoAgentApi.createConversation(null);
    expect((await demoAgentApi.decisionInput(conv.id)).currencyCode).toBeNull();
    await demoAgentApi.say(conv.id, 'بقبض 20000 جنيه في الشهر');
    const egp = await demoAgentApi.decisionInput(conv.id);
    expect(egp.currencyCode).toBe('EGP');
    expect(egp.fields.find((f) => f.key === 'MONTHLY_INFLOW')?.number).toBe(20000);
    const turn = await demoAgentApi.say(conv.id, 'I spend $300 a month');
    const after = await demoAgentApi.decisionInput(conv.id);
    expect(after.currencyCode).toBe('EGP');
    expect(after.fields.find((f) => f.key === 'MONTHLY_INFLOW')?.number).toBe(20000);
    expect(JSON.stringify(turn)).toContain('EGP is already recorded');
  });
});

describe('demo Custom AI: three fields, AES-256-GCM key in memory, grounding, continuity (fetch is stubbed)', () => {
  const rawSecret = 'sk-test-demo-private-key-never-shown';
  const saveCustom = () =>
    demoAgentApi.savePersonalProvider(
      personalProviderBody({
        providerMode: 'PERSONAL',
        fallbackPolicy: 'NONE',
        providerType: 'OPENROUTER',
        baseUrl: 'https://openrouter.ai/api/v1',
        model: 'example/model-for-test',
        apiKey: rawSecret,
        clearApiKey: false,
        timeoutSeconds: 60,
      }),
    );
  const scripted = (extraction: object, reply: string, seen: { url: string; auth: string; system: string }[]) =>
    vi.fn(async (url: string, init?: RequestInit) => {
      const headers = (init?.headers ?? {}) as Record<string, string>;
      const body = JSON.parse(String(init?.body ?? '{}'));
      const system = String(body.messages?.[0]?.content ?? '');
      seen.push({ url, auth: headers.Authorization ?? '', system });
      const content = system.includes('# Task: extract decision data') ? JSON.stringify(extraction) : reply;
      return new Response(JSON.stringify({ model: 'example/model-for-test', choices: [{ message: { content } }] }), { status: 200, headers: { 'Content-Type': 'application/json' } });
    });

  it('stores the key encrypted and write-only, sends both tasks to the custom endpoint, and switches back without losing data', async () => {
    const conv = await demoAgentApi.createConversation(null);
    await demoAgentApi.say(conv.id, 'I earn $500 per month');

    const saved = await saveCustom();
    expect(saved.configured).toBe(true);
    expect(saved.apiKeySet).toBe(true);
    expect(JSON.stringify(saved)).not.toContain(rawSecret);
    const encrypted = getDemoEncryptedKeyForInspection();
    expect(encrypted?.startsWith('v1:')).toBe(true);
    expect(encrypted).not.toContain(rawSecret);

    const seen: { url: string; auth: string; system: string }[] = [];
    vi.stubGlobal(
      'fetch',
      scripted(
        {
          schemaVersion: '1.0',
          objective: null,
          decisionType: null,
          changes: [{ scope: 'SHEET', item: null, field: 'MONTHLY_OUTFLOW', action: 'SET', value: 200, period: 'MONTH', certainty: 'CONFIRMED', isCorrection: false, evidence: '$200 a month' }],
          ambiguities: [],
          openQuestions: [],
        },
        'Recorded 200 a month in expenses.',
        seen,
      ),
    );
    const turn = await demoAgentApi.say(conv.id, 'I spend $200 a month');
    expect(seen.map((s) => s.url)).toEqual(['https://openrouter.ai/api/v1/chat/completions', 'https://openrouter.ai/api/v1/chat/completions']);
    expect(seen.map((s) => s.auth)).toEqual([`Bearer ${rawSecret}`, `Bearer ${rawSecret}`]);
    expect(seen[0].system).toContain('# Task: extract decision data');
    expect(seen[1].system).toContain('# Task: reply to the user');
    expect(turn.provider).toMatchObject({ providerUsed: true, source: 'PERSONAL', model: 'example/model-for-test' });
    expect(turn.reply).toBe('Recorded 200 a month in expenses.');
    expect(turn.extraction.status).toBe('APPLIED');

    const sheet = await demoAgentApi.decisionInput(conv.id);
    expect(sheet.fields.find((f) => f.key === 'MONTHLY_INFLOW')?.number).toBe(500);
    expect(sheet.fields.find((f) => f.key === 'MONTHLY_OUTFLOW')?.number).toBe(200);

    const switched = await demoAgentApi.switchProviderMode('SYSTEM');
    expect(switched.providerMode).toBe('SYSTEM');
    expect(switched.apiKeySet).toBe(true);
    expect((await demoAgentApi.conversation(conv.id)).messages.length).toBe(4);
  });

  it('a figure the model returns that the person never wrote is refused, not saved', async () => {
    const conv = await demoAgentApi.createConversation(null);
    await saveCustom();
    vi.stubGlobal(
      'fetch',
      scripted(
        {
          schemaVersion: '1.0',
          changes: [{ scope: 'SHEET', field: 'MONTHLY_OUTFLOW', action: 'SET', value: 999, period: 'MONTH', certainty: 'CONFIRMED', isCorrection: false, evidence: 'invented' }],
          ambiguities: [],
          openQuestions: [],
        },
        'ok',
        [],
      ),
    );
    const turn = await demoAgentApi.say(conv.id, 'I spend 200 a month');
    expect(turn.extraction.changesApplied).toBe(0);
    expect(turn.extraction.rejected.join(' ')).toMatch(/does not appear in what you wrote/);
    expect((await demoAgentApi.decisionInput(conv.id)).fields.find((f) => f.key === 'MONTHLY_OUTFLOW')?.state).toBe('NOT_SUPPLIED');
  });

  it('a provider error is reported as an error, with the key removed from the message, and nothing is invented', async () => {
    const conv = await demoAgentApi.createConversation(null);
    await saveCustom();
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response(JSON.stringify({ error: { message: `invalid key ${rawSecret}` } }), { status: 401, headers: { 'Content-Type': 'application/json' } })),
    );
    const failure = await demoAgentApi.say(conv.id, 'I spend 200 a month').catch((e: unknown) => e);
    expect(failure).toBeInstanceOf(Error);
    expect((failure as Error).message).not.toContain(rawSecret);
    expect((await demoAgentApi.conversation(conv.id)).messages).toEqual([]);
  });
});

describe('currency labels and the registration catalogue', () => {
  it('formats a named currency and never adds a currency nobody chose', () => {
    expect(currencyPrefix('USD')).toBe('$');
    expect(money(100, { currency: 'USD' })).toBe('$100');
    expect(money(100, { cents: true, currency: null })).toBe('100.00');
  });

  it('the frontend offers exactly the security questions the backend accepts', () => {
    const java = fs.readFileSync(new URL('../../backend/src/main/java/com/novaris/lifesimulator/security/SecurityQuestionCatalog.java', import.meta.url), 'utf8');
    const backendIds = [...java.matchAll(/"([a-z_]+)"\s*,\s*"/g)].map((m) => m[1]).sort();
    expect(backendIds.length).toBeGreaterThanOrEqual(3);
    expect(SECURITY_QUESTIONS.map((q) => q.id).sort()).toEqual(backendIds);
  });
});
