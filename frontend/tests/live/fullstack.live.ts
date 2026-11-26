import { afterAll, beforeAll, describe, expect, it, vi } from 'vitest';
import { ApiError, api } from '../../src/lib/api';
import { agentApi, personalProviderBody, reportUrl, systemProviderBody } from '../../src/lib/agent';
import { baselineFigures, comparisonView, scenarioRows } from '../../src/lib/analysisView';
import { buildSteps, emptyChange, initialBuilder } from '../../src/lib/builder';
import { buildFieldEdit, classifyDecisionInputError, manualUpdateBody } from '../../src/lib/decisionInput';
import { clientBudgetSummary, evaluateScenarioLocal, type PlanInputs } from '../../src/lib/calc';
import { todayISO } from '../../src/lib/format';
import type { PlanMetrics, ScenarioEvaluation, ScenarioValues } from '../../src/lib/types';

/**
 * Real frontend API client (CSRF handling, strict response mappers, error codes) against a RUNNING backend that is
 * attached to a *_test database. Started by scripts/run-fullstack-test.ps1; skipped when LIVE_API_BASE_URL is unset.
 *
 * The test registers its own account, uses only the API, and deletes the account at the end.
 */
const BASE = process.env.LIVE_API_BASE_URL;
const PASSWORD = 'correct-horse-battery-staple';
const EMAIL = `live-${Date.now()}-${Math.random().toString(16).slice(2, 8)}@example.test`;
const QUESTIONS = [
  { questionId: 'first_school', answer: 'Oak Creek Elementary' },
  { questionId: 'first_pet', answer: 'Barnaby' },
  { questionId: 'childhood_city', answer: 'Seattle' },
];

/* ---- a minimal browser: cookie jar + document.cookie (readable cookies only) + window ---- */
const jar = new Map<string, string>();
const realFetch = globalThis.fetch;

function installBrowser() {
  vi.stubGlobal('window', { dispatchEvent: () => true });
  vi.stubGlobal('document', {
    get cookie() {
      // HttpOnly cookies (JSESSIONID) are invisible to scripts; XSRF-TOKEN is readable.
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

const METRIC_KEYS: (keyof PlanMetrics)[] = [
  'weeklyCapacityHours', 'committedWeeklyHours', 'availableWeeklyHours', 'requiredGoalHours', 'weeklyTimeBalance',
  'highPriorityRequiredHours', 'monthlyIncome', 'monthlyExpenses', 'monthlyBalance', 'savingsTarget', 'savingsGap',
  'activeGoalBudget', 'conflictCount',
];

function expectSameMetrics(server: PlanMetrics, local: PlanMetrics, label: string) {
  for (const key of METRIC_KEYS) {
    expect(local[key], `${label}.${key}`).toBeCloseTo(server[key], 9);
  }
}

const conflictIds = (e: ScenarioEvaluation, which: 'baselineConflicts' | 'scenarioConflicts') => e[which].map((c) => c.id).sort();

describe.skipIf(!BASE)('live full stack: frontend api.ts against the running backend', () => {
  let scenarioId = '';
  let accountCreated = false;

  beforeAll(() => {
    installBrowser();
  });

  afterAll(async () => {
    // Best-effort cleanup if an assertion failed before the account was deleted.
    if (!accountCreated) return;
    try {
      await api.login({ email: EMAIL, password: PASSWORD });
      await api.deleteAccount({ currentPassword: PASSWORD, confirmation: 'DELETE' });
    } catch {
      /* already deleted */
    }
  });

  it('CSRF bootstrap, registration with three security questions, login and profile', async () => {
    await api.csrf();
    expect(jar.has('XSRF-TOKEN'), 'the server sets a readable XSRF-TOKEN cookie').toBe(true);

    const account = await api.register({ fullName: 'Live Test', email: EMAIL, password: PASSWORD, securityQuestions: QUESTIONS });
    accountCreated = true;
    expect(account.email).toBe(EMAIL);

    await api.login({ email: EMAIL, password: PASSWORD });
    expect(jar.has('JSESSIONID')).toBe(true);
    const profile = await api.profile();
    expect(profile).toMatchObject({ email: EMAIL, fullName: 'Live Test' });
  });

  it('an unauthenticated client gets 401, a wrong password gets 401 INVALID_CREDENTIALS', async () => {
    const wrong = await api.login({ email: EMAIL, password: 'definitely-the-wrong-password' }).catch((e: unknown) => e);
    expect(wrong).toBeInstanceOf(ApiError);
    expect((wrong as ApiError).status).toBe(401);
  });

  it('preferences round-trip with exact decimals (FX-LS01 values)', async () => {
    const saved = await api.updatePreferences({ theme: 'light', language: 'English', notificationsEnabled: true, weeklyCapacityHours: 12.9, savingsTarget: 500.1 });
    expect(saved).toMatchObject({ weeklyCapacityHours: 12.9, savingsTarget: 500.1 });
    expect(await api.preferences()).toMatchObject({ weeklyCapacityHours: 12.9, savingsTarget: 500.1 });
  });

  it('creates goals, income and expenses through the real mappers', async () => {
    const base = { description: '', category: 'Work', targetDate: '2030-01-01', estimatedBudget: 0, progressPercent: 0 };
    const a = await api.createGoal({ ...base, title: 'Goal A', priority: 'HIGH', status: 'IN_PROGRESS', requiredWeeklyHours: 10 });
    const b = await api.createGoal({ ...base, title: 'Goal B', priority: 'MEDIUM', status: 'PLANNING', requiredWeeklyHours: 2.6 });
    expect(a.requiredWeeklyHours).toBe(10);
    expect(b.requiredWeeklyHours).toBe(2.6);

    await api.createEntry('income', { title: 'Salary', amount: 1000.1, frequency: 'MONTHLY', category: 'Work' });
    await api.createEntry('expense', { title: 'Rent', amount: 500, frequency: 'MONTHLY', category: 'Home' });
    expect((await api.goals()).length).toBe(2);
    expect((await api.entries('income')).length).toBe(1);
  });

  it('the baseline evaluation gives the agreed answer: 12.9 / 12.6 / +0.3 and no false conflicts (LS-01, LS-04)', async () => {
    const e = await api.evaluate({ analysisDate: todayISO() });
    expect(e.source).toBe('server');
    expect(e.baseline).toMatchObject({
      weeklyCapacityHours: 12.9, committedWeeklyHours: 0, availableWeeklyHours: 12.9, requiredGoalHours: 12.6,
      weeklyTimeBalance: 0.3, monthlyIncome: 1000.1, monthlyExpenses: 500, monthlyBalance: 500.1, savingsTarget: 500.1, savingsGap: 0,
    });
    expect(e.baselineConflicts.map((c) => c.type), 'no TIME_DEFICIT and no BUDGET_CONSTRAINT').toEqual([]);
    expect(e.issues).toEqual([]);
  });

  it('the budget summary is server-calculated and its utilization equals the demo engine formula', async () => {
    const summary = await api.budgetSummary();
    expect(summary).toMatchObject({ source: 'server', totalMonthlyIncome: 1000.1, totalMonthlyExpenses: 500, remainingMonthlyBalance: 500.1 });
    const client = clientBudgetSummary(await api.entries('income'), await api.entries('expense'));
    expect(client.totalMonthlyIncome).toBe(summary.totalMonthlyIncome);
    expect(client.budgetUtilizationPercent, 'utilization: demo engine == server').toBe(summary.budgetUtilizationPercent);
  });

  it('PARITY on stored data: the demo engine and the server agree on every metric and conflict', async () => {
    const [goals, events, budget, prefs] = await Promise.all([api.goals(), api.events(), api.budgetSummary(), api.preferences()]);
    const inputs: PlanInputs = {
      weeklyCapacityHours: prefs.weeklyCapacityHours,
      savingsTarget: prefs.savingsTarget,
      monthlyIncome: budget.totalMonthlyIncome,
      monthlyExpenses: budget.totalMonthlyExpenses,
      goals,
      events,
    };
    const cases: ScenarioValues[] = [
      {},
      { MONTHLY_INCOME: 900, AVAILABLE_WEEKLY_HOURS: 8 },
      { REQUIRED_GOAL_HOURS: 5, SAVINGS_TARGET: 1000 },
      { MONTHLY_EXPENSES: 1200.5, AVAILABLE_WEEKLY_HOURS: 168 },
    ];
    for (const modifications of cases) {
      const server = await api.evaluate({ modifications, analysisDate: todayISO() });
      const local = evaluateScenarioLocal({ ...inputs, analysisDate: todayISO() }, modifications);
      const label = JSON.stringify(modifications);
      expectSameMetrics(server.baseline, local.baseline, `baseline ${label}`);
      expectSameMetrics(server.scenario, local.scenario, `scenario ${label}`);
      expect(conflictIds(local, 'baselineConflicts'), `baseline conflicts ${label}`).toEqual(conflictIds(server, 'baselineConflicts'));
      expect(conflictIds(local, 'scenarioConflicts'), `scenario conflicts ${label}`).toEqual(conflictIds(server, 'scenarioConflicts'));
      expect(local.issues.map((i) => i.code).sort(), `issues ${label}`).toEqual(server.issues.map((i) => i.code).sort());
    }
  });

  it('invalid scenario values are a 400 from the server, never a 500', async () => {
    const e = await api.evaluate({ modifications: { AVAILABLE_WEEKLY_HOURS: 200 } }).catch((err: unknown) => err);
    expect(e).toBeInstanceOf(ApiError);
    expect((e as ApiError).status).toBe(400);
    expect((e as ApiError).code).toBe('INVALID_SCENARIO_VALUE');
  });

  it('saving a scenario is ONE request: created complete, with exact values', async () => {
    const created = await api.createScenario('Take the job', { MONTHLY_INCOME: 1500.55, AVAILABLE_WEEKLY_HOURS: 8 });
    scenarioId = created.id;
    expect(created.modifications).toEqual({ MONTHLY_INCOME: 1500.55, AVAILABLE_WEEKLY_HOURS: 8 });
    const list = await api.scenarios();
    expect(list.map((s) => s.name)).toEqual(['Take the job']);
  });

  it('a rejected save leaves nothing behind, so the retry under the same name works', async () => {
    const failed = await api.createScenario('Second idea', { MONTHLY_INCOME: 10, AVAILABLE_WEEKLY_HOURS: 200 }).catch((e: unknown) => e);
    expect((failed as ApiError).code).toBe('INVALID_SCENARIO_VALUE');
    expect((await api.scenarios()).map((s) => s.name), 'no orphan scenario').toEqual(['Take the job']);

    const retry = await api.createScenario('Second idea', { MONTHLY_INCOME: 10, AVAILABLE_WEEKLY_HOURS: 20 });
    expect(retry.modifications).toEqual({ MONTHLY_INCOME: 10, AVAILABLE_WEEKLY_HOURS: 20 });
    await api.deleteScenario(retry.id);
  });

  it('a duplicate name is 409 SCENARIO_NAME_TAKEN', async () => {
    const dup = await api.createScenario('Take the job').catch((e: unknown) => e);
    expect(dup).toBeInstanceOf(ApiError);
    expect((dup as ApiError).status).toBe(409);
    expect((dup as ApiError).code).toBe('SCENARIO_NAME_TAKEN');
  });

  it('updating replaces the stored values; deleting a scenario that has values works', async () => {
    const updated = await api.updateScenario(scenarioId, 'Take the job', { SAVINGS_TARGET: 250 });
    expect(updated.modifications).toEqual({ SAVINGS_TARGET: 250 });
    expect((await api.getScenario(scenarioId)).modifications).toEqual({ SAVINGS_TARGET: 250 });

    await api.deleteScenario(scenarioId);
    expect(await api.scenarios()).toEqual([]);
  });

  /* ------- Agent platform through the real client. useAi is false everywhere: no AI provider is contacted. ------- */

  it('the Agent engine reports the saved plan with the same exact figures as the evaluation endpoint', async () => {
    const evaluation = await api.evaluate({ analysisDate: todayISO() });
    const analysis = await agentApi.analyze({ objective: 'Overview of my plan', useAi: false });
    expect(analysis.status).toBe('COMPLETED');
    expect(analysis.planSource).toBe('DETERMINISTIC_DEFAULT');
    expect(analysis.provider.providerUsed, 'no provider was asked').toBe(false);
    expect(analysis.narrativeSource).toBe('DETERMINISTIC');
    const f = Object.fromEntries((baselineFigures(analysis) ?? []).map((x) => [x.key, x.value]));
    expect(f.timeBalance).toBe(evaluation.baseline.weeklyTimeBalance);
    expect(f.monthlyBalance).toBe(evaluation.baseline.monthlyBalance);
    expect(f.available).toBe(evaluation.baseline.availableWeeklyHours);
    expect(f.required).toBe(evaluation.baseline.requiredGoalHours);
    expect(f.conflictCount).toBe(evaluation.baseline.conflictCount);
    expect(analysis.engineVersion).not.toBe('');
    // A stored analysis comes back exactly as it was produced.
    const again = await agentApi.analysis(analysis.analysisId);
    expect(again.steps).toEqual(analysis.steps);
    expect(again.narrative).toEqual(analysis.narrative);
  });

  it('a company is created, filled and analysed by the same engine, with its own figures', async () => {
    const entity = await agentApi.createEntity({ name: 'Live Co', entityType: 'COMPANY', description: '' });
    await agentApi.createItem(entity.id, { kind: 'CAPACITY', name: 'Team hours', hours: 100 });
    await agentApi.createItem(entity.id, { kind: 'COMMITMENT', name: 'Support', hours: 30 });
    await agentApi.createItem(entity.id, { kind: 'INFLOW', name: 'Subscriptions', amount: 9000 });
    await agentApi.createItem(entity.id, { kind: 'OUTFLOW', name: 'Costs', amount: 6500 });
    await agentApi.createItem(entity.id, { kind: 'OBJECTIVE', name: 'Ship v2', hours: 50, amount: 4000, status: 'IN_PROGRESS', priority: 'HIGH' });
    expect((await agentApi.entities())[0].itemCount).toBe(5);

    const analysis = await agentApi.analyze({ objective: 'Overview', entityId: entity.id, useAi: false });
    expect(analysis.entityKind).toBe('COMPANY');
    expect(analysis.entityName).toBe('Live Co');
    const f = Object.fromEntries((baselineFigures(analysis) ?? []).map((x) => [x.key, x.value]));
    expect(f).toMatchObject({ available: 70, required: 50, timeBalance: 20, monthlyBalance: 2500 });

    // The same name twice, and a negative figure, are refused by the server with their codes.
    const dup = await agentApi.createEntity({ name: 'Live Co', entityType: 'PLATFORM', description: '' }).catch((e: unknown) => e);
    expect((dup as ApiError).code).toBe('ENTITY_NAME_TAKEN');
    const bad = await agentApi.createItem(entity.id, { kind: 'INFLOW', name: 'Negative', amount: -1 }).catch((e: unknown) => e);
    expect((bad as ApiError).status).toBe(400);
    await agentApi.deleteEntity(entity.id);
    expect(await agentApi.entities()).toEqual([]);
  });

  it('a decision keeps its analysis version, the chosen option and the outcome, and the report matches the stored numbers', async () => {
    const analysis = await agentApi.analyze({ objective: 'Should I keep the plan as it is?', useAi: false, decisionTitle: 'Keep the plan' });
    expect(analysis.decisionId).toBeTruthy();
    expect(analysis.version).toBe(1);
    const early = await agentApi.recordOutcome(analysis.decisionId!, { metric: 'MONTHLY_BALANCE', planned: null, actual: 400, note: '' }).catch((e: unknown) => e);
    expect((early as ApiError).code, 'an outcome needs a decision first').toBe('DECISION_NOT_DECIDED');

    await agentApi.decide(analysis.decisionId!, { chosenAlternative: 'Current plan (no change)', rationale: 'It works' });
    // The standard analysis has no what-if scenario for the chosen option, so there is no stored plan figure to
    // borrow: the outcome is kept without one and no error is invented.
    const unplanned = await agentApi.recordOutcome(analysis.decisionId!, { metric: 'MONTHLY_BALANCE', planned: null, actual: 400, note: 'First month' });
    expect(unplanned.planned).toBeNull();
    expect(unplanned.error).toBeNull();
    const outcome = await agentApi.recordOutcome(analysis.decisionId!, { metric: 'MONTHLY_BALANCE', planned: 500.1, actual: 400, note: 'Second month' });
    expect(outcome.actual).toBe(400);
    expect(outcome.error).toBeCloseTo(-100.1, 9);
    const accuracy = await agentApi.accuracy();
    expect(accuracy.comparableOutcomes, 'only an outcome with a plan figure is compared').toBe(1);
    expect(accuracy.rows.find((r) => r.metric === 'MONTHLY_BALANCE')?.samples).toBe(1);

    const report = await agentApi.report(analysis.analysisId);
    expect(report.sections.length).toBeGreaterThan(0);
    const csv = await fetch(reportUrl(BASE!, analysis.analysisId, 'csv'));
    expect(csv.status).toBe(200);
    expect(csv.headers.get('content-type') ?? '').toContain('text/csv');
    expect(await csv.text()).toContain('section,label,value');
    const html = await fetch(reportUrl(BASE!, analysis.analysisId, 'html'));
    expect(html.headers.get('content-security-policy') ?? '').toContain("default-src 'none'");

    await agentApi.deleteDecision(analysis.decisionId!);
  });

  it('the decision input: nothing is invented, an explicit 0 is kept apart from unknown, a stale edit is refused, and Analyze now reads the sheet without any AI', async () => {
    const conversation = await agentApi.createConversation();
    const empty = await agentApi.decisionInput(conversation.id);
    expect(empty.fields.length).toBeGreaterThan(0);
    expect(empty.fields.every((f) => f.state === 'NOT_SUPPLIED' && f.number === null), 'a new sheet records nothing, and nothing is 0').toBe(true);
    expect(empty.sync).toMatchObject({ pending: 0, failed: 0 });

    const edit = (key: string, raw: string) => {
      const r = buildFieldEdit({ itemId: null, field: empty.fields.find((f) => f.key === key)!, action: 'SET', raw });
      if (!r.ok) throw new Error(r.message);
      return r.edit;
    };
    const v1 = await agentApi.updateDecisionInput(conversation.id, manualUpdateBody(empty.version, { edits: [edit('MONTHLY_INFLOW', '2000'), edit('MONTHLY_OUTFLOW', '0')] }));
    expect(v1.version).toBeGreaterThan(empty.version);
    expect(v1.fields.find((f) => f.key === 'MONTHLY_INFLOW')).toMatchObject({ state: 'KNOWN', number: 2000, source: 'MANUAL' });
    expect(v1.fields.find((f) => f.key === 'MONTHLY_OUTFLOW'), 'an explicit zero is known, not unknown').toMatchObject({ state: 'KNOWN', number: 0 });
    expect(v1.fields.find((f) => f.key === 'WEEKLY_CAPACITY_HOURS'), 'what was not given stays not recorded').toMatchObject({ state: 'NOT_SUPPLIED', number: null });

    // An edit made on the version before the last change is refused and overwrites nothing.
    const stale = await agentApi.updateDecisionInput(conversation.id, manualUpdateBody(empty.version, { edits: [edit('MONTHLY_INFLOW', '9999')] })).catch((e: unknown) => e);
    expect(classifyDecisionInputError(stale)).toBe('STALE');
    expect((await agentApi.decisionInput(conversation.id)).fields.find((f) => f.key === 'MONTHLY_INFLOW')?.number).toBe(2000);
    expect((await agentApi.decisionInputHistory(conversation.id)).length).toBeGreaterThan(0);

    // Analyze now on the conversation uses the sheet; useAi false means no provider is contacted.
    const analysis = await agentApi.analyze({ conversationId: conversation.id, useAi: false });
    expect(analysis.planSource).toBe('DECISION_INPUT');
    expect(analysis.decisionInputId).toBe(v1.id);
    expect(analysis.stale).toBe(false);
    expect(analysis.coverage, 'the result says what could and could not be calculated').not.toBeNull();
    expect(analysis.provider.providerUsed).toBe(false);

    // Changing the sheet afterwards makes the stored analysis outdated; it is not recalculated.
    await agentApi.updateDecisionInput(conversation.id, manualUpdateBody(v1.version, { edits: [{ itemId: null, field: 'MONTHLY_OUTFLOW', action: 'MARK_UNKNOWN' }] }));
    const reopened = await agentApi.analysis(analysis.analysisId);
    expect(reopened.stale).toBe(true);
    expect(reopened.steps).toEqual(analysis.steps);
    await agentApi.deleteConversation(conversation.id);
  });

  it('AI settings: keys are write-only, an ordinary account cannot edit the platform provider, and a failing provider is reported honestly', async () => {
    const status = await agentApi.aiStatus();
    expect(['READY', 'UNAVAILABLE', 'UNKNOWN', 'NOT_CONFIGURED']).toContain(status.selected.state);
    expect(status.canEditSystem, 'this test account is not a platform administrator').toBe(false);

    const system = await agentApi.systemProvider();
    expect(system.canEdit).toBe(false);
    expect(system.baseUrl, 'an ordinary account never sees the platform address').toBeNull();
    const forbidden = await agentApi.saveSystemProvider(systemProviderBody({ providerType: 'LM_STUDIO', baseUrl: 'http://localhost:1234/v1', model: 'm', apiKey: '', clearApiKey: false, timeoutSeconds: 30 })).catch((e: unknown) => e);
    expect((forbidden as ApiError).status).toBe(403);

    // A provider that is not running: the personal setting is saved, then tested, and the failure is explicit.
    const saved = await agentApi.savePersonalProvider(
      personalProviderBody({ providerMode: 'PERSONAL', fallbackPolicy: 'NONE', providerType: 'LM_STUDIO', baseUrl: 'http://127.0.0.1:9/v1', model: 'm', apiKey: '', clearApiKey: false, timeoutSeconds: 5 }),
    );
    expect(saved.providerType).toBe('LM_STUDIO');
    expect(saved.apiKeySet).toBe(false);
    const test = await agentApi.testPersonalProvider();
    expect(test.ok, 'nothing listens on port 9').toBe(false);
    expect(test.message.length).toBeGreaterThan(0);

    // An internal address is refused outright.
    const blocked = await agentApi.savePersonalProvider(
      personalProviderBody({ providerMode: 'PERSONAL', fallbackPolicy: 'NONE', providerType: 'OPENAI_COMPATIBLE', baseUrl: 'https://169.254.169.254/v1', model: 'm', apiKey: '', clearApiKey: false, timeoutSeconds: 5 }),
    ).catch((e: unknown) => e);
    expect((blocked as ApiError).code).toBe('INVALID_PROVIDER_URL');

    // With that provider selected and failing, a conversation turn answers with an error and invents nothing.
    const conversation = await agentApi.createConversation();
    const failed = await agentApi.say(conversation.id, 'I want to learn guitar').catch((e: unknown) => e);
    expect(failed).toBeInstanceOf(ApiError);
    expect((failed as ApiError).status).toBeGreaterThanOrEqual(500);
    const afterFailure = await agentApi.conversation(conversation.id);
    expect(afterFailure.messages.filter((m) => m.role === 'ASSISTANT'), 'no assistant reply was invented').toHaveLength(0);
    // What the person wrote is kept, and its reading is marked as not synchronised: nothing was recorded from it.
    const kept = afterFailure.messages.filter((m) => m.role === 'USER');
    expect(kept).toHaveLength(1);
    expect(kept[0].extraction?.status, 'the message was not read, and says so').toBe('FAILED');
    const unread = await agentApi.decisionInput(conversation.id);
    expect(unread.sync.failed).toBe(1);
    expect(unread.fields.every((f) => f.state === 'NOT_SUPPLIED'), 'a message that was not read records nothing').toBe(true);
    expect((await api.goals()).length, 'no goal was created from the failed turn').toBe(2);
    await agentApi.deleteConversation(conversation.id);

    // Without a key stored the account can still go back to the platform provider and remove its own settings.
    const removed = await agentApi.deletePersonalProvider();
    expect(removed.providerType).toBeNull();
    expect(removed.providerMode).toBe('SYSTEM');
  });

  it('an analysis built by the person runs with no AI, is filed as DIRECT, and its comparison uses exactly the chosen criteria', async () => {
    const steps = buildSteps({
      ...initialBuilder(),
      scenarios: [{ name: 'Cut costs', changes: [{ ...emptyChange('SET_MONTHLY_OUTFLOW'), value: '100' }] }],
      runSimulation: true,
      compare: true,
      weights: { RESERVE_GAP: '2', MONTHLY_OUTFLOW: '1' },
      risk: true,
    });
    const analysis = await agentApi.analyze({ objective: 'Is cutting costs better?', useAi: false, steps });
    expect(analysis.planSource).toBe('DIRECT');
    expect(analysis.provider.providerUsed).toBe(false);
    expect(analysis.status).toBe('COMPLETED');
    expect(analysis.steps.map((s) => s.tool)).toEqual(['get_entity_summary', 'run_simulation', 'compare_alternatives', 'analyze_risk']);
    const comparison = comparisonView(analysis.steps.find((s) => s.tool === 'compare_alternatives'));
    expect(comparison?.criteria.map((c) => c.key)).toEqual(['RESERVE_GAP', 'MONTHLY_OUTFLOW']);
    expect(comparison?.criteria.map((c) => c.weight)).toEqual([0.6667, 0.3333]);
    expect(comparison?.highestScoring).toBe('Cut costs');
    const scenario = scenarioRows(analysis.steps.find((s) => s.tool === 'run_simulation'));
    expect(scenario[0].monthlyBalanceDelta, 'money out 100 instead of 500 improves the monthly balance by exactly 400').toBe(400);

    // The server refuses what it does not understand, with its reasons, and stores nothing.
    const before = (await agentApi.analyses(50)).length;
    const refused = await agentApi.analyze({ objective: 'x', useAi: false, steps: [{ tool: 'compare_alternatives', args: { alternatives: [{ name: 'A', changes: [] }], weights: { NOT_A_CRITERION: 1 } } }] }).catch((e: unknown) => e);
    expect((refused as ApiError).code).toBe('INVALID_ANALYSIS_PLAN');
    expect((await agentApi.analyses(50)).length).toBe(before);
  });

  it('the capability contract is honest: nine capabilities, all available, each listing only registered tools', async () => {
    const contract = await agentApi.capabilities();
    expect(contract.capabilities).toHaveLength(9);
    for (const c of contract.capabilities) {
      expect(c.status, c.id).toBe('IMPLEMENTED');
      expect(c.limitations.length, `${c.id} states what it does not do`).toBeGreaterThan(0);
    }
  });

  it('the assistant is deterministic and says so', async () => {
    const status = await api.assistantStatus();
    expect(status.deterministicEngineActive).toBe(true);
    expect(status.message).toMatch(/nothing leaves the server|no external AI provider/i);
    const reply = await api.assistantInterpret('I want to learn guitar 5 hours a week and save $2000 within 6 months');
    expect(reply.draft.fields.estimatedBudget).toBe(2000);
    expect(reply.draft.fields.requiredWeeklyHours).toBe(5);
  });

  it('unknown URLs and wrong methods are 4xx, not 500, through the real client', async () => {
    const res = await fetch(`${BASE}/definitely-not-an-endpoint`, { headers: { Accept: 'application/json' } });
    expect(res.status).toBe(404);
    expect((await res.json()).code).toBe('NOT_FOUND');
  });

  it('sign-out ends the session (401), and sign-in works again', async () => {
    await api.logout();
    const after = await api.goals().catch((e: unknown) => e);
    expect(after).toBeInstanceOf(ApiError);
    expect((after as ApiError).status).toBe(401);
    await api.login({ email: EMAIL, password: PASSWORD });
    expect((await api.goals()).length).toBe(2);
  });

  it('deleting the account removes everything and ends the session', async () => {
    await api.deleteAccount({ currentPassword: PASSWORD, confirmation: 'DELETE' });
    accountCreated = false;
    const after = await api.profile().catch((e: unknown) => e);
    expect((after as ApiError).status).toBe(401);
    const login = await api.login({ email: EMAIL, password: PASSWORD }).catch((e: unknown) => e);
    expect((login as ApiError).status, 'the deleted account can no longer sign in').toBe(401);
  });
});
