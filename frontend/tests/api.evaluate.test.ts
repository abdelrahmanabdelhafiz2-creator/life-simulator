import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { API_BASE_URL, ApiError, UNAUTHORIZED_EVENT, api, errorMessage, evaluateBody, isAbortError, toEvaluation } from '../src/lib/api';

const metrics = (over: Record<string, unknown> = {}) => ({
  weeklyCapacityHours: 12.9, committedWeeklyHours: 0, availableWeeklyHours: 12.9, requiredGoalHours: 12.6,
  weeklyTimeBalance: 0.3, highPriorityRequiredHours: 10, monthlyIncome: 0, monthlyExpenses: 0, monthlyBalance: 0,
  savingsTarget: 0, savingsGap: 0, activeGoalBudget: 0, conflictCount: 0, ...over,
});

const deltas = { availableWeeklyHours: 0, requiredGoalHours: 0, weeklyTimeBalance: 0, monthlyIncome: 0, monthlyExpenses: 0, monthlyBalance: 0, savingsGap: 0, conflictCount: 0 };

const payload = (over: Record<string, unknown> = {}) => ({
  scenarioId: null, scenarioName: null, analysisDate: '2026-11-08',
  baseline: metrics(), scenario: metrics(), deltas,
  baselineConflicts: [], scenarioConflicts: [], resolvedConflicts: [], addedConflicts: [], issues: [], ...over,
});

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

interface Call { url: string; init: RequestInit }
let calls: Call[];

function stubFetch(responder: (call: Call, index: number) => Response | Promise<Response>) {
  calls = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit) => {
    const call = { url, init };
    calls.push(call);
    return responder(call, calls.length - 1);
  }));
}

beforeEach(() => {
  vi.stubGlobal('document', { cookie: 'XSRF-TOKEN=token-123' });
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('POST /scenarios/evaluate request', () => {
  it('sends a CSRF-protected JSON POST with rounded, non-negative overrides only', async () => {
    stubFetch(() => json(payload()));
    await api.evaluate({ modifications: { MONTHLY_INCOME: 1000.1, MONTHLY_EXPENSES: -5, REQUIRED_GOAL_HOURS: 12.346, SAVINGS_TARGET: Number.NaN }, analysisDate: '2026-11-08' });

    expect(calls).toHaveLength(1);
    expect(calls[0].url).toBe(`${API_BASE_URL}/scenarios/evaluate`);
    expect(calls[0].init.method).toBe('POST');
    expect(calls[0].init.credentials).toBe('include');
    expect((calls[0].init.headers as Record<string, string>)['X-XSRF-TOKEN']).toBe('token-123');
    const body = JSON.parse(calls[0].init.body as string);
    expect(body).toEqual({ modifications: { MONTHLY_INCOME: 1000.1, MONTHLY_EXPENSES: 0, REQUIRED_GOAL_HOURS: 12.35 }, analysisDate: '2026-11-08' });
    expect(calls[0].init.body).toContain('"MONTHLY_INCOME":1000.1');
  });

  it('an empty request evaluates the baseline: no overrides, no date', async () => {
    stubFetch(() => json(payload()));
    await api.evaluate();
    expect(JSON.parse(calls[0].init.body as string)).toEqual({ modifications: {} });
    expect(evaluateBody({})).toEqual({ modifications: {} });
  });

  it('never sends unknown or undefined fields', () => {
    expect(evaluateBody({ modifications: { MONTHLY_INCOME: undefined, AVAILABLE_WEEKLY_HOURS: 10.5 } })).toEqual({ modifications: { AVAILABLE_WEEKLY_HOURS: 10.5 } });
  });
});

describe('POST /scenarios/evaluate response', () => {
  it('maps the server result to numbers and marks it as server-calculated', async () => {
    stubFetch(() => json(payload({
      baseline: metrics({ weeklyTimeBalance: '0.30' }),
      baselineConflicts: [{ id: 'time-deficit', type: 'TIME_DEFICIT', title: 'Weekly time deficit', severity: 'HIGH', explanation: 'x', affectedItems: ['goals'], relevantDates: ['Every week'], suggestedSolution: 's' }],
      issues: [{ code: 'SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY', severity: 'WARNING', fields: ['REQUIRED_GOAL_HOURS'], message: 'm' }],
    })));
    const result = await api.evaluate();
    expect(result.source).toBe('server');
    expect(result.analysisDate).toBe('2026-11-08');
    expect(result.baseline.weeklyTimeBalance).toBe(0.3);
    expect(result.baseline.requiredGoalHours).toBe(12.6);
    expect(result.baselineConflicts[0]).toMatchObject({ id: 'time-deficit', type: 'TIME_DEFICIT', affectedItems: ['goals'] });
    expect(result.issues).toEqual([{ code: 'SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY', severity: 'WARNING', fields: ['REQUIRED_GOAL_HOURS'], message: 'm' }]);
  });

  it('accepts a date sent as an array (Jackson timestamp style)', () => {
    expect(toEvaluation(payload({ analysisDate: [2026, 11, 8] })).analysisDate).toBe('2026-11-08');
  });

  it('fills missing optional conflict fields with safe defaults', () => {
    const r = toEvaluation(payload({ baselineConflicts: [{ id: 'c', type: 'PAST_DEADLINE' }] }));
    expect(r.baselineConflicts[0]).toMatchObject({ id: 'c', type: 'PAST_DEADLINE', affectedItems: [], relevantDates: [], title: '' });
  });

  it('rejects malformed bodies instead of showing guesses', () => {
    const invalid = (p: unknown) => {
      try {
        toEvaluation(p);
      } catch (e) {
        expect(e).toBeInstanceOf(ApiError);
        expect((e as ApiError).code).toBe('INVALID_RESPONSE');
        return;
      }
      throw new Error('expected INVALID_RESPONSE');
    };
    invalid(null);
    invalid({});
    invalid(payload({ baseline: null }));
    invalid(payload({ baseline: metrics({ weeklyTimeBalance: 'abc' }) }));
    invalid(payload({ baseline: metrics({ availableWeeklyHours: undefined }) }));
    invalid(payload({ deltas: null }));
    invalid(payload({ baselineConflicts: 'none' }));
    invalid(payload({ scenarioConflicts: [{ type: 'X' }] }));
  });
});

describe('errors and request lifecycle', () => {
  it('turns a 400 Problem Detail into an ApiError with the server code and message', async () => {
    stubFetch(() => json({ code: 'INVALID_SCENARIO_VALUE', detail: 'Invalid value for AVAILABLE_WEEKLY_HOURS: a week has only 168 hours.' }, 400));
    const error = await api.evaluate({ modifications: { AVAILABLE_WEEKLY_HOURS: 200 } }).catch((e) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(error.status).toBe(400);
    expect(error.code).toBe('INVALID_SCENARIO_VALUE');
    expect(errorMessage(error)).toBe('Invalid value for AVAILABLE_WEEKLY_HOURS: a week has only 168 hours.');
  });

  it('refreshes the CSRF token once after a 403 and retries with the same body', async () => {
    stubFetch((call, index) => {
      if (index === 0) return json({ code: 'FORBIDDEN', detail: 'Access denied.' }, 403);
      if (call.url.endsWith('/auth/csrf')) return json({});
      return json(payload());
    });
    const controller = new AbortController();
    const result = await api.evaluate({ modifications: { MONTHLY_INCOME: 5 } }, controller.signal);
    expect(result.source).toBe('server');
    expect(calls.map((c) => `${c.init.method} ${c.url.replace(API_BASE_URL, '')}`)).toEqual([
      'POST /scenarios/evaluate',
      'GET /auth/csrf',
      'POST /scenarios/evaluate',
    ]);
    expect(calls[2].init.body).toBe(calls[0].init.body);
    expect(calls[2].init.signal).toBe(controller.signal);
  });

  it('reports an unreachable server as NETWORK, not as a result', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => {
      throw new TypeError('Failed to fetch');
    }));
    const error = await api.evaluate().catch((e) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(error.code).toBe('NETWORK');
    expect(error.status).toBe(0);
  });

  it('a cancelled request rejects with an abort error, which callers can ignore', async () => {
    // Like the real fetch: reject at once if the signal is already aborted, otherwise when it aborts.
    vi.stubGlobal('fetch', vi.fn((_url: string, init: RequestInit) => new Promise((_resolve, reject) => {
      const abort = () => reject(new DOMException('Aborted', 'AbortError'));
      if (init.signal?.aborted) abort();
      else init.signal?.addEventListener('abort', abort);
    })));
    const controller = new AbortController();
    const pending = api.evaluate({}, controller.signal);
    controller.abort();
    const error = await pending.catch((e) => e);
    expect(isAbortError(error)).toBe(true);
    expect(error).not.toBeInstanceOf(ApiError);
  });

  it('aborting while the request is in flight also rejects with an ignorable abort error', async () => {
    const fetchStub = vi.fn((_url: string, init: RequestInit) => new Promise((_resolve, reject) => {
      init.signal?.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')));
    }));
    vi.stubGlobal('fetch', fetchStub);
    const controller = new AbortController();
    const pending = api.evaluate({ modifications: { MONTHLY_INCOME: 1 } }, controller.signal);
    await vi.waitFor(() => expect(fetchStub).toHaveBeenCalledTimes(1));
    controller.abort();
    const error = await pending.catch((e) => e);
    expect(isAbortError(error)).toBe(true);
  });

  it('signals an expired session on 401', async () => {
    const dispatched: string[] = [];
    vi.stubGlobal('window', { dispatchEvent: (e: Event) => dispatched.push(e.type) });
    stubFetch(() => json({ code: 'UNAUTHORIZED', detail: 'Authentication is required.' }, 401));
    await api.evaluate().catch(() => undefined);
    expect(dispatched).toEqual([UNAUTHORIZED_EVENT]);
  });
});
