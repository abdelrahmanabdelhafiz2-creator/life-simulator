import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { API_BASE_URL } from '../src/lib/api';
import {
  AGENT_TEXT_LIMIT,
  agentApi,
  findConversationOfAnalysis,
  isModelRouterId,
  isPending,
  itemBody,
  needsKeyForThisAddress,
  operationStatusLabel,
  personalProviderBody,
  PROVIDER_TYPES,
  providerBanner,
  providerLabel,
  providerModeBody,
  reportUrl,
  sourceSummary,
  systemProviderBody,
  toAiStatus,
  toAnalysis,
  toPersonalProvider,
  toSystemProvider,
  toTurn,
  type AiStatus,
} from '../src/lib/agent';

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

interface Call {
  url: string;
  init: RequestInit;
}
let calls: Call[];

function stubFetch(responder: (call: Call) => Response) {
  calls = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string, init: RequestInit) => {
      const call = { url, init };
      calls.push(call);
      return responder(call);
    }),
  );
}

beforeEach(() => {
  vi.stubGlobal('document', { cookie: 'XSRF-TOKEN=token-123' });
});

afterEach(() => {
  vi.unstubAllGlobals();
});

const status = (over: Partial<AiStatus['selected']> = {}, rest: Partial<AiStatus> = {}): AiStatus =>
  toAiStatus({
    selected: { source: 'SYSTEM', providerType: 'GEMINI', protocol: 'GEMINI_GENERATE_CONTENT', model: 'gemini-x', state: 'READY', message: 'The last request succeeded.', ...over },
    fallbackPolicy: 'NONE',
    systemAvailable: true,
    personalConfigured: false,
    secretStorageAvailable: true,
    canEditSystem: false,
    message: '',
    ...rest,
  });

describe('provider settings requests', () => {
  it('a blank key is sent as null, which the server reads as "keep the stored key"', () => {
    const body = personalProviderBody({ providerMode: 'PERSONAL', fallbackPolicy: 'NONE', providerType: 'LM_STUDIO', baseUrl: ' http://localhost:1234/v1 ', model: ' ', apiKey: '   ', clearApiKey: false, timeoutSeconds: 45 });
    expect(body).toEqual({
      providerMode: 'PERSONAL',
      fallbackPolicy: 'NONE',
      providerType: 'LM_STUDIO',
      baseUrl: 'http://localhost:1234/v1',
      model: null,
      apiKey: null,
      clearApiKey: false,
      timeoutSeconds: 45,
    });
  });

  it('a typed key is trimmed and sent once; removing the key is a separate explicit flag', () => {
    const typed = systemProviderBody({ providerType: 'GEMINI', baseUrl: '', model: 'm', apiKey: '  abc123  ', clearApiKey: false, timeoutSeconds: 60 });
    expect(typed.apiKey).toBe('abc123');
    expect(typed.baseUrl).toBeNull();
    const cleared = systemProviderBody({ providerType: 'GEMINI', baseUrl: '', model: 'm', apiKey: '', clearApiKey: true, timeoutSeconds: 60 });
    expect(cleared.apiKey).toBeNull();
    expect(cleared.clearApiKey).toBe(true);
  });

  it('saving the personal provider is a PUT with the CSRF header, and the response never carries a key', async () => {
    stubFetch(() =>
      json({
        providerMode: 'PERSONAL',
        fallbackPolicy: 'SYSTEM',
        configured: true,
        providerType: 'OPENAI_COMPATIBLE',
        protocol: 'OPENAI_CHAT_COMPLETIONS',
        baseUrl: 'https://api.example.test/v1',
        model: 'm',
        apiKeySet: true,
        apiKey: 'SHOULD-NEVER-BE-KEPT',
        timeoutSeconds: 30,
        state: 'UNKNOWN',
        message: '',
        secretStorageAvailable: true,
      }),
    );
    const saved = await agentApi.savePersonalProvider(
      personalProviderBody({ providerMode: 'PERSONAL', fallbackPolicy: 'SYSTEM', providerType: 'OPENAI_COMPATIBLE', baseUrl: 'https://api.example.test/v1', model: 'm', apiKey: 'k-1', clearApiKey: false, timeoutSeconds: 30 }),
    );
    expect(calls[0].url).toBe(`${API_BASE_URL}/ai/personal`);
    expect(calls[0].init.method).toBe('PUT');
    expect((calls[0].init.headers as Record<string, string>)['X-XSRF-TOKEN']).toBe('token-123');
    expect(saved.apiKeySet).toBe(true);
    expect(JSON.stringify(saved)).not.toContain('SHOULD-NEVER-BE-KEPT');
    expect(Object.keys(saved)).not.toContain('apiKey');
  });

  it('the system provider view of an ordinary user has no address, timeout or key flag', () => {
    const view = toSystemProvider({ canEdit: false, managedBy: 'ENVIRONMENT', configured: true, providerType: 'GEMINI', model: 'gemini-x', state: 'READY', message: '', secretStorageAvailable: true });
    expect(view.baseUrl).toBeNull();
    expect(view.timeoutSeconds).toBeNull();
    expect(view.apiKeySet).toBeNull();
  });

  it('testing a draft sends only what was typed and never stores anything', async () => {
    stubFetch(() => json({ ok: true, state: 'READY', message: 'ok', providerType: 'LM_STUDIO', model: 'm', latencyMillis: 12, models: [{ id: 'm', displayName: 'm', supportsGeneration: true }] }));
    const r = await agentApi.testPersonalProvider({ providerType: 'LM_STUDIO', baseUrl: 'http://localhost:1234/v1', apiKey: '' });
    expect(calls[0].url).toBe(`${API_BASE_URL}/ai/personal/test`);
    expect(JSON.parse(calls[0].init.body as string)).toMatchObject({ providerType: 'LM_STUDIO', apiKey: null, model: null });
    expect(r.ok).toBe(true);
    expect(r.models[0].supportsGeneration).toBe(true);
  });
});

describe('what the page may say about the AI provider', () => {
  it('says nothing is set up and that the engine still answers', () => {
    const b = providerBanner(status({ state: 'NOT_CONFIGURED', providerType: null, model: null, message: 'No provider.' }));
    expect(b.tone).toBe('warning');
    expect(b.detail).toContain('deterministic engine');
  });

  it('reports a failing provider as failing, and mentions the fallback only when it is allowed', () => {
    const none = providerBanner(status({ state: 'UNAVAILABLE', message: 'Connection refused' }));
    expect(none.tone).toBe('danger');
    expect(none.detail).toContain('Connection refused');
    expect(none.detail).not.toContain('System AI is used instead');
    const allowed = providerBanner(status({ state: 'UNAVAILABLE', source: 'PERSONAL', message: 'Timed out' }, { fallbackPolicy: 'SYSTEM' }));
    expect(allowed.detail).toContain('System AI is used instead');
  });

  it('names which provider (System AI or My Custom AI) and which model is meant, also when it fails', () => {
    const ok = providerBanner(status({ state: 'READY', source: 'PERSONAL', providerType: 'OPENROUTER', model: 'vendor/fixed-model' }));
    expect(ok.title).toContain('My Custom AI');
    expect(ok.detail).toBe('My Custom AI: OpenRouter · vendor/fixed-model');
    const system = providerBanner(status({ state: 'READY', source: 'SYSTEM', providerType: 'GEMINI', model: 'gemini-x' }));
    expect(system.detail).toBe('System AI: Google Gemini · gemini-x');
    const failed = providerBanner(status({ state: 'UNAVAILABLE', source: 'SYSTEM', providerType: 'GEMINI', model: 'gemini-x', message: 'HTTP 429' }));
    expect(failed.title).toBe('Google Gemini (System AI) is not answering');
    expect(failed.detail).toContain('gemini-x');
    expect(failed.detail).toContain('HTTP 429');
    const unset = providerBanner(status({ state: 'NOT_CONFIGURED', source: 'PERSONAL', providerType: null, model: null }));
    expect(unset.title).toBe('My Custom AI is not set up');
  });

  it('only a provider that answered counts as working; an untried one is neutral', () => {
    expect(providerBanner(status({ state: 'READY' })).tone).toBe('success');
    expect(providerBanner(status({ state: 'UNKNOWN' })).tone).toBe('neutral');
    expect(providerBanner(null).title).toContain('Checking');
  });

  it('describes where an analysis came from without implying AI when there was none', () => {
    const a = toAnalysis({ planSource: 'DETERMINISTIC_DEFAULT', narrative: { source: 'DETERMINISTIC', content: { summary: 's' } }, provider: { providerUsed: false } });
    const text = sourceSummary(a);
    expect(text).toContain('built-in plan (no AI)');
    expect(text).toContain('deterministic explanation');
    expect(text).toContain('no AI provider answered');
  });

  it('says an analysis the person built was not planned by AI', () => {
    const a = toAnalysis({ planSource: 'DIRECT', narrative: { source: 'DETERMINISTIC', content: { summary: 's' } }, provider: { providerUsed: false } });
    expect(sourceSummary(a)).toContain('analysis you built yourself (no AI planned it)');
    expect(sourceSummary(a)).not.toContain('built-in plan');
  });

  it('sends the steps of a built analysis, and null when there are none', async () => {
    stubFetch(() => json({ analysisId: 'a-2', steps: [], narrative: { source: 'DETERMINISTIC', content: { summary: 'x' } }, provider: { providerUsed: false } }));
    await agentApi.analyze({ objective: 'Mine', useAi: false, steps: [{ tool: 'analyze_risk', args: {} }] });
    expect(JSON.parse(calls[0].init.body as string).steps).toEqual([{ tool: 'analyze_risk', args: {} }]);
    await agentApi.analyze({ objective: 'Mine', steps: [] });
    expect(JSON.parse(calls[1].init.body as string).steps).toBeNull();
  });

  it('names the provider and a fallback when AI was used', () => {
    const a = toAnalysis({
      planSource: 'AI',
      narrative: { source: 'AI', content: { summary: 's' } },
      provider: { providerUsed: true, providerType: 'GEMINI', model: 'gemini-x', fallbackUsed: true, fallbackReason: 'timed out' },
    });
    const text = sourceSummary(a);
    expect(text).toContain('AI-proposed plan, checked by the backend');
    expect(text).toContain('Google Gemini · gemini-x');
    expect(text).toContain('fallback');
  });
});

describe('agent requests and mappers', () => {
  it('analyze trims the objective, asks for AI by default and sends no entity for the own plan', async () => {
    stubFetch(() => json({ analysisId: 'a-1', steps: [], narrative: { source: 'DETERMINISTIC', content: { summary: 'x' } }, provider: { providerUsed: false } }));
    await agentApi.analyze({ objective: '  What if?  ' });
    expect(calls[0].url).toBe(`${API_BASE_URL}/agent/analyze`);
    expect(JSON.parse(calls[0].init.body as string)).toEqual({
      objective: 'What if?',
      entityId: null,
      conversationId: null,
      decisionId: null,
      decisionTitle: null,
      useAi: true,
      steps: null,
      clientRequestId: null,
    });
    await agentApi.analyze({ objective: 'x', clientRequestId: 'click-1' });
    expect(JSON.parse(calls[1].init.body as string).clientRequestId).toBe('click-1');
  });

  it('analyze from a conversation sends the conversation and no objective unless the person typed one', async () => {
    stubFetch(() => json({ analysisId: 'a-1', steps: [], narrative: { source: 'DETERMINISTIC', content: { summary: 'x' } }, provider: { providerUsed: false } }));
    await agentApi.analyze({ conversationId: 'c-1', entityId: null });
    const body = JSON.parse(calls[0].init.body as string);
    expect(body).toMatchObject({ conversationId: 'c-1', entityId: null, objective: null });
    await agentApi.analyze({ conversationId: 'c-1', entityId: 'e-1', objective: '   ' });
    expect(JSON.parse(calls[1].init.body as string)).toMatchObject({ conversationId: 'c-1', entityId: 'e-1', objective: null });
    await agentApi.analyze({ conversationId: 'c-1', objective: '  Is the job worth it?  ' });
    expect(JSON.parse(calls[2].init.body as string).objective).toBe('Is the job worth it?');
  });

  it('a long objective is passed on as typed (the server limit is 4000 characters)', async () => {
    stubFetch(() => json({ analysisId: 'a-1', steps: [], narrative: { source: 'DETERMINISTIC', content: { summary: 'x' } }, provider: { providerUsed: false } }));
    const long = 'x'.repeat(3500);
    await agentApi.analyze({ conversationId: 'c-1', objective: long });
    expect(JSON.parse(calls[0].init.body as string).objective).toHaveLength(3500);
  });

  it('a malformed or empty analysis becomes safe defaults instead of throwing', () => {
    const a = toAnalysis({});
    expect(a.steps).toEqual([]);
    expect(a.narrative.keyFindings).toEqual([]);
    expect(a.provider.providerUsed).toBe(false);
    expect(a.status).toBe('COMPLETED');
  });

  it('maps a turn: the reply, who wrote it, what reading the message did and who did that', () => {
    const t = toTurn({
      conversationId: 'c',
      userMessageId: 'u',
      assistantMessageId: 'a',
      reply: 'Noted.',
      provider: { providerUsed: true, source: 'SYSTEM', providerType: 'LM_STUDIO', model: 'm' },
      extraction: { runId: 'r', messageId: 'u', status: 'APPLIED', attempts: 1, changesApplied: 2, conflictsOpened: 1, rejectedCount: 1, summaries: ['Monthly income set to 1800'], rejected: ['Rent: must be a number'], notes: [] },
      extractionProvider: { providerUsed: true, source: 'PERSONAL', providerType: 'GEMINI', model: 'g' },
      decisionInputVersion: 7,
      canAnalyze: true,
      warnings: ['careful', 7],
    });
    expect(t.reply).toBe('Noted.');
    expect(t.provider.source).toBe('SYSTEM');
    expect(t.extraction).toMatchObject({ status: 'APPLIED', changesApplied: 2, conflictsOpened: 1, rejectedCount: 1, summaries: ['Monthly income set to 1800'], rejected: ['Rent: must be a number'] });
    expect(t.extractionProvider.source).toBe('PERSONAL');
    expect(t.decisionInputVersion).toBe(7);
    expect(t.canAnalyze).toBe(true);
    expect(t.warnings).toEqual(['careful']);
    // New turns have no operations, questions or readiness flag any more.
    expect(Object.keys(t)).not.toContain('operations');
    expect(Object.keys(t)).not.toContain('questions');
    expect(Object.keys(t)).not.toContain('readyToAnalyze');
  });

  it('a turn without an extraction is "not synchronised", never "understood"', () => {
    const t = toTurn({ conversationId: 'c', userMessageId: 'u', reply: 'Hi' });
    expect(t.extraction.status).toBe('PENDING');
    expect(t.extraction.changesApplied).toBe(0);
    expect(t.canAnalyze).toBe(false);
  });

  it('sending a message posts the text with a fresh request id and returns the turn shape', async () => {
    stubFetch(() =>
      json({
        conversationId: 'c-1',
        userMessageId: 'u-1',
        assistantMessageId: 'a-1',
        reply: 'Got it.',
        provider: { providerUsed: true, source: 'SYSTEM', providerType: 'GEMINI', model: 'gemini-x' },
        extraction: { status: 'FAILED', attempts: 1, errorCode: 'AI_UNAVAILABLE', errorMessage: 'The provider did not answer.' },
        extractionProvider: { providerUsed: false },
        decisionInputVersion: 3,
        canAnalyze: false,
        warnings: [],
      }),
    );
    const turn = await agentApi.say('c-1', 'I earn 1800 a month');
    expect(calls[0].url).toBe(`${API_BASE_URL}/agent/conversations/c-1/messages`);
    expect(calls[0].init.method).toBe('POST');
    const sent = JSON.parse(calls[0].init.body as string);
    expect(Object.keys(sent).sort()).toEqual(['clientRequestId', 'message']);
    expect(sent.message).toBe('I earn 1800 a month');
    expect(sent.clientRequestId).toMatch(/^[0-9a-f-]{36}$/);
    expect(turn.extraction).toMatchObject({ status: 'FAILED', errorMessage: 'The provider did not answer.' });
    expect(turn.decisionInputVersion).toBe(3);
    expect(turn.taskStatus).toBe('COMPLETED');
  });

  it('a slow answer is followed through the task until it is completed', async () => {
    let n = 0;
    stubFetch((call) => {
      n++;
      if (call.url.includes('/messages')) return json({ conversationId: 'c-1', userMessageId: 'u-1', taskId: 't-1', taskStatus: 'PENDING' }, 202);
      return json(n < 3 ? { taskId: 't-1', status: 'PROCESSING' } : { taskId: 't-1', status: 'COMPLETED', turn: { reply: 'Late but here.', taskStatus: 'COMPLETED' } });
    });
    vi.useFakeTimers();
    const pending = agentApi.say('c-1', 'hello');
    await vi.runAllTimersAsync();
    const turn = await pending;
    vi.useRealTimers();
    expect(turn.reply).toBe('Late but here.');
    expect(calls.some((c) => c.url.endsWith('/agent/tasks/t-1'))).toBe(true);
  });

  it('an older message keeps its operations and has no extraction; a newer one carries its extraction', async () => {
    stubFetch(() =>
      json({
        conversation: { id: 'c-1', title: 'x' },
        messages: [
          { id: 'm1', role: 'ASSISTANT', content: 'old', operations: [{ id: 'o1', opType: 'CREATE_GOAL', status: 'PENDING_CONFIRMATION', certainty: 'CONFIRMED', summary: 's' }], questions: [] },
          { id: 'm2', role: 'USER', content: 'new', operations: [], questions: [], extraction: { status: 'NO_CHANGE' } },
        ],
        pendingOperations: [{ id: 'o1', opType: 'CREATE_GOAL', status: 'PENDING_CONFIRMATION', certainty: 'CONFIRMED', summary: 's' }],
      }),
    );
    const detail = await agentApi.conversation('c-1');
    expect(detail.messages[0].extraction).toBeNull();
    expect(detail.messages[0].operations.map(isPending)).toEqual([true]);
    expect(detail.pendingOperations.map(isPending)).toEqual([true]);
    expect(detail.messages[1].extraction?.status).toBe('NO_CHANGE');
    expect(operationStatusLabel('SKIPPED_DUPLICATE')).toContain('Already saved');
  });

  it('confirming an operation posts to its own confirm endpoint', async () => {
    stubFetch(() => json({ id: 'op-9', opType: 'DELETE_GOAL', status: 'APPLIED', certainty: 'CONFIRMED', summary: 's' }));
    const op = await agentApi.confirmOperation('op-9');
    expect(calls[0].url).toBe(`${API_BASE_URL}/agent/operations/op-9/confirm`);
    expect(calls[0].init.method).toBe('POST');
    expect(op.status).toBe('APPLIED');
  });

  it('a report is requested in the format asked for', () => {
    expect(reportUrl('http://x/api/v1', 'a b', 'csv')).toBe('http://x/api/v1/agent/analyses/a%20b/report?format=csv');
  });
});

describe('entity item requests', () => {
  it('sends only the figures that belong to the kind and never turns a blank into 0', () => {
    const inflow = itemBody({ kind: 'INFLOW', name: ' Subscriptions ', amount: 5000, hours: 12, priority: 'HIGH', probability: 0.5 });
    expect(inflow).toMatchObject({ kind: 'INFLOW', name: 'Subscriptions', amount: 5000, hours: null, priority: null, probability: null });
    const risk = itemBody({ kind: 'RISK', name: 'Churn', amount: null, hours: undefined, probability: null });
    expect(risk.probability).toBeNull();
    expect(risk.amount).toBeNull();
    expect(risk.hours).toBeNull();
  });

  it('keeps a dependency only for objectives', () => {
    expect(itemBody({ kind: 'OBJECTIVE', name: 'B', dependsOnItemId: 'x' }).dependsOnItemId).toBe('x');
    expect(itemBody({ kind: 'COMMITMENT', name: 'B', hours: 3, dependsOnItemId: 'x' }).dependsOnItemId).toBeNull();
  });
});

describe('personal provider defaults', () => {
  it('an account that never configured anything is on the platform provider with no fallback', () => {
    const p = toPersonalProvider({});
    expect(p.providerMode).toBe('SYSTEM');
    expect(p.fallbackPolicy).toBe('NONE');
    expect(p.apiKeySet).toBe(false);
    expect(p.timeoutSeconds).toBe(60);
  });
});

describe('choosing System AI or My Custom AI', () => {
  it('the switch sends only the chosen mode, so the saved custom provider is neither re-checked nor changed', () => {
    expect(providerModeBody('PERSONAL')).toEqual({ providerMode: 'PERSONAL' });
    expect(Object.keys(providerModeBody('SYSTEM'))).toEqual(['providerMode']);
    // The fallback choice is the only other thing that may travel with it.
    expect(Object.keys(providerModeBody('PERSONAL', 'SYSTEM')).sort()).toEqual(['fallbackPolicy', 'providerMode']);
    for (const key of ['providerType', 'baseUrl', 'model', 'apiKey', 'clearApiKey', 'timeoutSeconds']) {
      expect(Object.keys(providerModeBody('PERSONAL', 'NONE'))).not.toContain(key);
    }
  });

  it('switching is a PUT to /ai/personal whose body has exactly the mode', async () => {
    stubFetch(() =>
      json({ providerMode: 'PERSONAL', fallbackPolicy: 'NONE', configured: true, providerType: 'GEMINI', protocol: 'GEMINI_GENERATE_CONTENT', baseUrl: null, model: 'g', apiKeySet: true, timeoutSeconds: 60, state: 'UNKNOWN', message: '', secretStorageAvailable: true }),
    );
    const saved = await agentApi.switchProviderMode('PERSONAL');
    expect(calls[0].url).toBe(`${API_BASE_URL}/ai/personal`);
    expect(calls[0].init.method).toBe('PUT');
    expect(Object.keys(JSON.parse(calls[0].init.body as string))).toEqual(['providerMode']);
    expect(saved.providerMode).toBe('PERSONAL');
    expect(saved.apiKeySet).toBe(true);
  });

  it('choosing My Custom AI before one was saved is refused by the server and the message reaches the caller', async () => {
    stubFetch(() => json({ status: 400, code: 'PROVIDER_TYPE_REQUIRED', detail: 'Choose a provider type before selecting your personal provider.' }, 400));
    const failure = await agentApi.switchProviderMode('PERSONAL').catch((e: unknown) => e);
    expect((failure as { code: string }).code).toBe('PROVIDER_TYPE_REQUIRED');
    expect((failure as Error).message).toBe('Choose a provider type before selecting your personal provider.');
  });

  it('the fallback choice can be sent with the mode and nothing else', async () => {
    stubFetch(() => json({ providerMode: 'SYSTEM', fallbackPolicy: 'SYSTEM' }));
    await agentApi.switchProviderMode('SYSTEM', 'SYSTEM');
    expect(JSON.parse(calls[0].init.body as string)).toEqual({ providerMode: 'SYSTEM', fallbackPolicy: 'SYSTEM' });
  });
});

describe('provider types', () => {
  it('OpenRouter is offered: a key and a fixed model are required and its address defaults to openrouter.ai', () => {
    const t = PROVIDER_TYPES.find((p) => p.value === 'OPENROUTER')!;
    expect(t.label).toBe('OpenRouter');
    expect(t.needsKey).toBe(true);
    expect(t.needsModel).toBe(true);
    expect(t.defaultUrl).toBe('https://openrouter.ai/api/v1');
    expect(t.modelHint).toContain('openrouter/');
    expect(providerLabel('OPENROUTER')).toBe('OpenRouter');
  });

  it('OpenAI-compatible needs a key and its model hint does not promise a default model', () => {
    const t = PROVIDER_TYPES.find((p) => p.value === 'OPENAI_COMPATIBLE')!;
    expect(t.needsKey).toBe(true);
    expect(t.needsModel).toBe(true);
    expect(t.modelHint).not.toMatch(/empty uses|first chat model|provider's default/i);
    // Only Gemini has a default model; LM Studio lets the server choose.
    expect(PROVIDER_TYPES.filter((p) => !p.needsModel).map((p) => p.value)).toEqual(['GEMINI', 'LM_STUDIO']);
    expect(PROVIDER_TYPES.map((p) => p.value)).toEqual(['GEMINI', 'LM_STUDIO', 'OPENAI_COMPATIBLE', 'OPENROUTER']);
  });

  it('a router model id (openrouter/...) is recognised', () => {
    expect(isModelRouterId('openrouter/free')).toBe(true);
    expect(isModelRouterId('  OpenRouter/auto ')).toBe(true);
    expect(isModelRouterId('anthropic/claude-x')).toBe(false);
    expect(isModelRouterId(null)).toBe(false);
  });

  it('asks for the key again when the address (or type) changed, because the server will not reuse the saved key for it', () => {
    const saved = { savedType: 'OPENAI_COMPATIBLE', savedBaseUrl: 'https://api.example.test/v1', savedKeySet: true };
    const base = { type: 'OPENAI_COMPATIBLE', baseUrl: 'https://api.example.test/v1', apiKey: '', ...saved };
    expect(needsKeyForThisAddress(base)).toBe(false); // same address: the saved key is used
    expect(needsKeyForThisAddress({ ...base, baseUrl: '' })).toBe(false); // blank keeps the saved address
    expect(needsKeyForThisAddress({ ...base, baseUrl: 'https://other.example.test/v1' })).toBe(true);
    expect(needsKeyForThisAddress({ ...base, baseUrl: 'https://other.example.test/v1', apiKey: 'typed' })).toBe(false);
    expect(needsKeyForThisAddress({ ...base, type: 'OPENROUTER', baseUrl: '' })).toBe(true); // another type
    expect(needsKeyForThisAddress({ ...base, savedKeySet: false })).toBe(true); // no key was ever saved
    expect(needsKeyForThisAddress({ ...base, type: 'LM_STUDIO', baseUrl: 'http://localhost:1234/v1' })).toBe(false); // needs no key
    // A saved address of null means the type's default address.
    expect(needsKeyForThisAddress({ ...base, savedBaseUrl: null, baseUrl: 'https://api.openai.com/v1' })).toBe(false);
    expect(needsKeyForThisAddress({ ...base, savedBaseUrl: null, baseUrl: 'https://elsewhere.test/v1' })).toBe(true);
  });
});

describe('analysis from a decision input', () => {
  it('reads coverage, the decision input it used and whether it is outdated', () => {
    const a = toAnalysis({
      analysisId: 'a-1',
      planSource: 'DECISION_INPUT',
      status: 'PARTIAL',
      narrative: { source: 'DETERMINISTIC', content: { summary: 's' } },
      provider: { providerUsed: false },
      coverage: {
        metrics: [{ key: 'MONTHLY_BALANCE', label: 'Monthly balance', status: 'UNAVAILABLE', reason: 'Needs both sides', needs: ['Monthly expenses'] }],
        unknownInputs: ['Monthly expenses'],
        assumptions: ['No savings target recorded'],
        available: 3,
        partial: 1,
        unavailable: 2,
      },
      decisionInputId: 'sheet-1',
      decisionInputVersion: 7,
      stale: true,
      staleReason: 'The decision inputs changed after this analysis ran.',
    });
    expect(a.coverage?.available).toBe(3);
    expect(a.coverage?.metrics[0]).toMatchObject({ key: 'MONTHLY_BALANCE', status: 'UNAVAILABLE', needs: ['Monthly expenses'] });
    expect(a.decisionInputId).toBe('sheet-1');
    expect(a.decisionInputVersion).toBe(7);
    expect(a.stale).toBe(true);
    expect(a.staleReason).toContain('changed');
    expect(sourceSummary(a)).toContain('Built from your decision inputs');
    expect(sourceSummary(a)).not.toContain('built-in plan');
  });

  it('an analysis stored before coverage and staleness existed has none of them, and "unknown" is not "not outdated"', () => {
    const a = toAnalysis({ analysisId: 'a-0', steps: [], narrative: { source: 'DETERMINISTIC', content: { summary: 's' } }, provider: { providerUsed: false } });
    expect(a.coverage).toBeNull();
    expect(a.decisionInputId).toBeNull();
    expect(a.decisionInputVersion).toBeNull();
    expect(a.stale).toBeNull();
    expect(a.staleReason).toBeNull();
  });

  it('finds the conversation an analysis was made from by comparing the decision input ids of the same subject', async () => {
    stubFetch(({ url }) => {
      if (url.endsWith('/agent/conversations')) {
        return json([
          { id: 'c-old', entityId: null, title: 'Old', updatedAt: '2026-01-01T00:00:00Z' },
          { id: 'c-company', entityId: 'e-1', title: 'Company', updatedAt: '2026-03-01T00:00:00Z' },
          { id: 'c-new', entityId: null, title: 'New', updatedAt: '2026-02-01T00:00:00Z' },
        ]);
      }
      const id = /conversations\/([^/]+)\/decision-input$/.exec(url)?.[1];
      return json({ id: id === 'c-old' ? 'sheet-wanted' : `sheet-${id}`, conversationId: id, version: 1 });
    });
    expect(await findConversationOfAnalysis({ decisionInputId: 'sheet-wanted', entityId: null })).toBe('c-old');
    // The company conversation is never even asked about for an analysis of the own plan.
    expect(calls.some((c) => c.url.includes('/c-company/'))).toBe(false);
    expect(await findConversationOfAnalysis({ decisionInputId: 'sheet-nothing-matches', entityId: null })).toBeNull();
    expect(await findConversationOfAnalysis({ decisionInputId: null, entityId: null })).toBeNull();
  });
});

describe('naming the provider in words', () => {
  it('says System AI or My Custom AI only when the server said which one answered', () => {
    const personal = toAnalysis({ planSource: 'AI', narrative: { source: 'AI', content: { summary: 's' } }, provider: { providerUsed: true, source: 'PERSONAL', providerType: 'GEMINI', model: 'gemini-x' } });
    expect(sourceSummary(personal)).toContain('My Custom AI: Google Gemini · gemini-x');
    const unspecified = toAnalysis({ planSource: 'AI', narrative: { source: 'AI', content: { summary: 's' } }, provider: { providerUsed: true, providerType: 'GEMINI', model: 'gemini-x' } });
    expect(sourceSummary(unspecified)).toContain('Google Gemini · gemini-x');
    expect(sourceSummary(unspecified)).not.toMatch(/System AI|My Custom AI/);
  });
});

describe('the length limit of the chat and of "Analyze now"', () => {
  it('is one constant, equal to the server limit (AgentDtos.MAX_TEXT_LENGTH), so the two can no longer disagree', () => {
    expect(AGENT_TEXT_LIMIT).toBe(4000);
  });
});
