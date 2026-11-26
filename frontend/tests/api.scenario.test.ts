import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { API_BASE_URL, ApiError, api, scenarioBody } from '../src/lib/api';

const saved = (over: Record<string, unknown> = {}) => ({
  id: 's-1',
  name: 'Part-time job',
  modifications: [
    { id: 'm-1', scenarioId: 's-1', fieldName: 'MONTHLY_INCOME', newValue: 1200.1 },
    { id: 'm-2', scenarioId: 's-1', fieldName: 'AVAILABLE_WEEKLY_HOURS', newValue: 22.5 },
  ],
  createdAt: '2026-11-08T10:00:00Z',
  updatedAt: '2026-11-08T10:00:00Z',
  ...over,
});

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

describe('scenario save is a single request', () => {
  it('creating a scenario sends the name and every value in one POST and returns the saved scenario', async () => {
    stubFetch(() => json(saved(), 201));

    const scenario = await api.createScenario('  Part-time job ', { MONTHLY_INCOME: 1200.1, AVAILABLE_WEEKLY_HOURS: 22.5 });

    expect(calls).toHaveLength(1);
    expect(calls[0].url).toBe(`${API_BASE_URL}/scenarios`);
    expect(calls[0].init.method).toBe('POST');
    expect((calls[0].init.headers as Record<string, string>)['X-XSRF-TOKEN']).toBe('token-123');
    expect(JSON.parse(calls[0].init.body as string)).toEqual({
      name: 'Part-time job',
      modifications: { MONTHLY_INCOME: 1200.1, AVAILABLE_WEEKLY_HOURS: 22.5 },
    });
    expect(scenario).toMatchObject({ id: 's-1', name: 'Part-time job', modifications: { MONTHLY_INCOME: 1200.1, AVAILABLE_WEEKLY_HOURS: 22.5 } });
  });

  it('updating sends one PUT to the scenario with the full replacement set', async () => {
    stubFetch(() => json(saved({ name: 'Renamed' })));

    await api.updateScenario('s-1', 'Renamed', { SAVINGS_TARGET: 250 });

    expect(calls).toHaveLength(1);
    expect(calls[0].url).toBe(`${API_BASE_URL}/scenarios/s-1`);
    expect(calls[0].init.method).toBe('PUT');
    expect(JSON.parse(calls[0].init.body as string)).toEqual({ name: 'Renamed', modifications: { SAVINGS_TARGET: 250 } });
  });

  it('a scenario with no values still sends an empty set, so values cleared in the editor are removed', async () => {
    stubFetch(() => json(saved({ modifications: [] })));
    await api.updateScenario('s-1', 'Empty', {});
    expect(JSON.parse(calls[0].init.body as string)).toEqual({ name: 'Empty', modifications: {} });
  });

  it('a rejected save is exactly one failed request: no follow-up writes, and the error code reaches the caller', async () => {
    stubFetch(() => json({ status: 409, code: 'SCENARIO_NAME_TAKEN', detail: 'You already have a scenario named "Plan A".' }, 409));

    const failure = await api.createScenario('Plan A', { MONTHLY_INCOME: 100 }).catch((e: unknown) => e);

    expect(failure).toBeInstanceOf(ApiError);
    expect((failure as ApiError).code).toBe('SCENARIO_NAME_TAKEN');
    expect((failure as ApiError).status).toBe(409);
    expect(calls).toHaveLength(1);
  });

  it('a validation failure from the server is also a single failed request', async () => {
    stubFetch(() => json({ status: 400, code: 'INVALID_SCENARIO_VALUE', detail: 'Invalid value for AVAILABLE_WEEKLY_HOURS: a week has only 168 hours.' }, 400));

    const failure = await api.updateScenario('s-1', 'x', { AVAILABLE_WEEKLY_HOURS: 200 }).catch((e: unknown) => e);

    expect((failure as ApiError).code).toBe('INVALID_SCENARIO_VALUE');
    expect(calls).toHaveLength(1);
  });
});

describe('scenarioBody', () => {
  it('trims the name, rounds to two decimals, clamps below zero and drops undefined or non-finite values', () => {
    expect(
      scenarioBody('  Plan  ', { MONTHLY_INCOME: 1000.105, MONTHLY_EXPENSES: -4, SAVINGS_TARGET: Number.NaN, REQUIRED_GOAL_HOURS: undefined, AVAILABLE_WEEKLY_HOURS: 8 }),
    ).toEqual({ name: 'Plan', modifications: { MONTHLY_INCOME: 1000.11, MONTHLY_EXPENSES: 0, AVAILABLE_WEEKLY_HOURS: 8 } });
  });

  it('without values it replaces with the empty set', () => {
    expect(scenarioBody('Plan', undefined)).toEqual({ name: 'Plan', modifications: {} });
  });
});
