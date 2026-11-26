import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createLatestRunner, schedulePlanRequest, type PlanRequestHandlers } from '../src/lib/plan';
import type { ScenarioEvaluation } from '../src/lib/types';

function evaluation(tag: number): ScenarioEvaluation {
  const m = { weeklyCapacityHours: tag, committedWeeklyHours: 0, availableWeeklyHours: tag, requiredGoalHours: 0, weeklyTimeBalance: tag, highPriorityRequiredHours: 0, monthlyIncome: 0, monthlyExpenses: 0, monthlyBalance: 0, savingsTarget: 0, savingsGap: 0, activeGoalBudget: 0, conflictCount: 0 };
  return { analysisDate: '2026-11-08', baseline: m, scenario: m, deltas: { availableWeeklyHours: 0, requiredGoalHours: 0, weeklyTimeBalance: 0, monthlyIncome: 0, monthlyExpenses: 0, monthlyBalance: 0, savingsGap: 0, conflictCount: 0 }, baselineConflicts: [], scenarioConflicts: [], resolvedConflicts: [], addedConflicts: [], issues: [], source: 'server' };
}

interface Deferred<T> { promise: Promise<T>; resolve: (v: T) => void; reject: (e: unknown) => void }
function deferred<T>(): Deferred<T> {
  let resolve!: (v: T) => void;
  let reject!: (e: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

const flush = () => new Promise<void>((r) => setImmediate(r));

describe('schedulePlanRequest (debounce, abort, stale responses)', () => {
  beforeEach(() => vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] }));
  afterEach(() => vi.useRealTimers());

  function harness(load: PlanRequestHandlers['load']) {
    const log: string[] = [];
    const state: { current?: ScenarioEvaluation; error?: string } = {};
    const handlers: PlanRequestHandlers = {
      delayMs: 250,
      load,
      onLoading: () => log.push('loading'),
      onReady: (e) => {
        state.current = e;
        log.push(`ready:${e.baseline.weeklyCapacityHours}`);
      },
      onError: (m) => {
        state.error = m;
        log.push(`error:${m}`);
      },
    };
    return { log, state, handlers };
  }

  it('reports loading at once and sends exactly one request after the quiet period', async () => {
    const load = vi.fn(async () => evaluation(1));
    const { log, handlers } = harness(load);
    schedulePlanRequest(handlers);
    expect(log).toEqual(['loading']);
    expect(load).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(249);
    expect(load).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(1);
    expect(load).toHaveBeenCalledTimes(1);
    await flush();
    expect(log).toEqual(['loading', 'ready:1']);
  });

  it('a burst of edits (effect re-runs) produces a single request for the last state', async () => {
    const load = vi.fn(async () => evaluation(3));
    let cancel = schedulePlanRequest(harness(load).handlers);
    for (let i = 0; i < 4; i += 1) {
      await vi.advanceTimersByTimeAsync(100);
      cancel();
      cancel = schedulePlanRequest(harness(load).handlers);
    }
    await vi.advanceTimersByTimeAsync(300);
    expect(load).toHaveBeenCalledTimes(1);
  });

  it('cancelling before the timer fires sends nothing', async () => {
    const load = vi.fn(async () => evaluation(1));
    const cancel = schedulePlanRequest(harness(load).handlers);
    cancel();
    await vi.advanceTimersByTimeAsync(1000);
    expect(load).not.toHaveBeenCalled();
  });

  it('cancelling an in-flight request aborts it and ignores its late response', async () => {
    const pending = deferred<ScenarioEvaluation>();
    let signal!: AbortSignal;
    const { log, handlers } = harness((s) => {
      signal = s;
      return pending.promise;
    });
    const cancel = schedulePlanRequest(handlers);
    await vi.advanceTimersByTimeAsync(250);
    expect(signal.aborted).toBe(false);
    cancel();
    expect(signal.aborted).toBe(true);
    pending.resolve(evaluation(99));
    await flush();
    expect(log).toEqual(['loading']);
  });

  it('an older response that arrives after a newer one cannot overwrite it', async () => {
    const first = deferred<ScenarioEvaluation>();
    const second = deferred<ScenarioEvaluation>();
    const shared: { current?: ScenarioEvaluation } = {};
    const make = (d: Deferred<ScenarioEvaluation>): PlanRequestHandlers => ({
      delayMs: 250,
      load: () => d.promise,
      onLoading: () => undefined,
      onReady: (e) => {
        shared.current = e;
      },
      onError: () => undefined,
    });
    const cancelFirst = schedulePlanRequest(make(first));
    await vi.advanceTimersByTimeAsync(250); // first request is now in flight
    cancelFirst(); // data changed again
    schedulePlanRequest(make(second));
    await vi.advanceTimersByTimeAsync(250);
    second.resolve(evaluation(2));
    await flush();
    first.resolve(evaluation(1)); // arrives late
    await flush();
    expect(shared.current?.baseline.weeklyCapacityHours).toBe(2);
  });

  it('reports a failure once, with the described message', async () => {
    const { log, handlers } = harness(async () => {
      throw new Error('boom');
    });
    handlers.describeError = (e) => `described: ${(e as Error).message}`;
    schedulePlanRequest(handlers);
    await vi.advanceTimersByTimeAsync(250);
    await flush();
    expect(log).toEqual(['loading', 'error:described: boom']);
  });

  it('ignores abort errors and failures that arrive after cancellation', async () => {
    const aborted = harness(async () => {
      throw new DOMException('Aborted', 'AbortError');
    });
    schedulePlanRequest(aborted.handlers);
    await vi.advanceTimersByTimeAsync(250);
    await flush();
    expect(aborted.log).toEqual(['loading']);

    const late = deferred<ScenarioEvaluation>();
    const slow = harness(() => late.promise);
    const cancel = schedulePlanRequest(slow.handlers);
    await vi.advanceTimersByTimeAsync(250);
    cancel();
    late.reject(new Error('network down'));
    await flush();
    expect(slow.log).toEqual(['loading']);
  });
});

describe('createLatestRunner (latest What If run wins)', () => {
  it('delivers the value of a single run', async () => {
    const runner = createLatestRunner();
    expect(await runner.run(async () => 'a')).toEqual({ stale: false, value: 'a' });
  });

  it('a superseded run resolves as stale even when it finishes last, and its signal is aborted', async () => {
    const runner = createLatestRunner();
    const slow = deferred<string>();
    let firstSignal!: AbortSignal;
    const first = runner.run((s) => {
      firstSignal = s;
      return slow.promise;
    });
    const second = runner.run(async () => 'newer');
    expect(firstSignal.aborted).toBe(true);
    expect(await second).toEqual({ stale: false, value: 'newer' });
    slow.resolve('older');
    expect(await first).toEqual({ stale: true });
  });

  it('a superseded run that fails is not reported, but the latest run failure is', async () => {
    const runner = createLatestRunner();
    const slow = deferred<string>();
    const first = runner.run(() => slow.promise);
    const second = runner.run(async () => {
      throw new Error('latest failed');
    });
    slow.reject(new Error('old failure'));
    expect(await first).toEqual({ stale: true });
    await expect(second).rejects.toThrow('latest failed');
  });

  it('aborted runs are stale, not errors', async () => {
    const runner = createLatestRunner();
    const result = await runner.run(async () => {
      throw new DOMException('Aborted', 'AbortError');
    });
    expect(result).toEqual({ stale: true });
  });

  it('cancel() invalidates the run in flight (component unmount)', async () => {
    const runner = createLatestRunner();
    const pending = deferred<string>();
    let signal!: AbortSignal;
    const run = runner.run((s) => {
      signal = s;
      return pending.promise;
    });
    runner.cancel();
    expect(signal.aborted).toBe(true);
    pending.resolve('too late');
    expect(await run).toEqual({ stale: true });
  });
});
