/*
 * Plan state and request lifecycle, kept free of React so it can be unit-tested.
 *
 *  - derivePlanView: where the time / budget / conflict figures shown by every page come from.
 *      personal mode -> ONLY the backend result (POST /scenarios/evaluate). Nothing is recomputed in the browser,
 *                       and a failed or pending request never falls back to locally calculated numbers.
 *      demo mode     -> the demo engine in calc.ts (offline by design).
 *  - schedulePlanRequest: debounced, cancellable request. Cancelling aborts the HTTP call and guarantees that a
 *      late response can never overwrite newer state.
 *  - createLatestRunner: "latest call wins" for user-triggered runs such as What If comparisons.
 */
import { isAbortError } from './abort';
import {
  baselineFrom,
  evaluateScenarioLocal,
  type Baseline,
  type Capacity,
  type PlanInputs,
  type PlanStatus,
} from './calc';
import type { Conflict, ScenarioEvaluation } from './types';

export interface ConflictState {
  status: PlanStatus;
  items: Conflict[];
  /** server = backend result; client = demo workspace */
  source: 'server' | 'client';
  error?: string;
  checkedAt?: Date;
}

/** Latest baseline evaluation of the stored plan (personal mode). */
export interface PlanState {
  status: PlanStatus;
  /**
   * Last successful result. It is kept while a refresh is running (status `loading`) so What If can keep its
   * context, but it is dropped on error so stale numbers are never presented as a result.
   */
  evaluation?: ScenarioEvaluation;
  error?: string;
  checkedAt?: Date;
}

export interface PlanView {
  plan: PlanState;
  capacity: Capacity;
  baseline: Baseline;
  conflicts: ConflictState;
}

/**
 * Whether the stored plan's figures are known. Always true in the demo workspace; in personal mode only once the
 * server has answered at least once. Before that the baseline's weekly-hour figures are 0 placeholders, so anything
 * that compares a saved scenario with the baseline (for example "Available time 0 h to 20 h") must wait for this.
 */
export function isBaselineKnown(isDemo: boolean, plan: PlanState): boolean {
  return isDemo || plan.evaluation !== undefined;
}

export function derivePlanView(args: { isDemo: boolean; plan: PlanState; local: PlanInputs; now?: Date }): PlanView {
  const { isDemo, local } = args;

  if (isDemo) {
    const evaluation = evaluateScenarioLocal(local, {});
    const checkedAt = args.now ?? new Date();
    return {
      plan: { status: 'ready', evaluation, checkedAt },
      capacity: capacityFromMetrics(evaluation.baseline, 'ready', 'client'),
      baseline: baselineFrom(evaluation.baseline),
      conflicts: { status: 'ready', items: evaluation.baselineConflicts, source: 'client', checkedAt },
    };
  }

  const { plan } = args;
  const metrics = plan.evaluation?.baseline;
  const fresh = plan.status === 'ready' && plan.evaluation !== undefined;
  const capacity: Capacity = metrics
    ? capacityFromMetrics(metrics, plan.status, 'server')
    : {
        capacity: local.weeklyCapacityHours,
        committed: 0,
        available: 0,
        required: 0,
        balance: 0,
        overCommitted: false,
        state: plan.status,
        source: 'server',
      };
  const baseline: Baseline = metrics
    ? baselineFrom(metrics)
    : baselineFrom({
        availableWeeklyHours: 0,
        requiredGoalHours: 0,
        monthlyIncome: local.monthlyIncome,
        monthlyExpenses: local.monthlyExpenses,
        savingsTarget: local.savingsTarget,
      });
  return {
    plan,
    capacity,
    baseline,
    conflicts: {
      status: plan.status,
      items: fresh ? plan.evaluation!.baselineConflicts : [],
      source: 'server',
      error: plan.error,
      checkedAt: plan.checkedAt,
    },
  };
}

function capacityFromMetrics(m: ScenarioEvaluation['baseline'], state: PlanStatus, source: 'server' | 'client'): Capacity {
  return {
    capacity: m.weeklyCapacityHours,
    committed: m.committedWeeklyHours,
    available: m.availableWeeklyHours,
    required: m.requiredGoalHours,
    balance: m.weeklyTimeBalance,
    overCommitted: m.committedWeeklyHours > m.weeklyCapacityHours,
    state,
    source,
  };
}

export interface PlanRequestHandlers {
  /** Quiet period before the request is sent, so a burst of edits produces one request. */
  delayMs: number;
  load: (signal: AbortSignal) => Promise<ScenarioEvaluation>;
  onLoading: () => void;
  onReady: (evaluation: ScenarioEvaluation) => void;
  onError: (message: string) => void;
  describeError?: (error: unknown) => string;
}

/**
 * Starts a debounced request and returns its cancel function. Use it as a React effect:
 * `useEffect(() => schedulePlanRequest({...}), deps)`. Cancelling (dependency change or unmount) aborts the
 * HTTP call and ignores any response that still arrives.
 */
export function schedulePlanRequest(handlers: PlanRequestHandlers): () => void {
  const controller = new AbortController();
  handlers.onLoading();
  const timer = setTimeout(() => {
    handlers.load(controller.signal).then(
      (evaluation) => {
        if (!controller.signal.aborted) handlers.onReady(evaluation);
      },
      (error) => {
        if (controller.signal.aborted || isAbortError(error)) return;
        handlers.onError(handlers.describeError ? handlers.describeError(error) : error instanceof Error ? error.message : 'Something went wrong. Please try again.');
      },
    );
  }, handlers.delayMs);
  return () => {
    controller.abort();
    clearTimeout(timer);
  };
}

export type LatestResult<T> = { stale: true } | { stale: false; value: T };

/**
 * "Latest call wins". Starting a new run aborts the previous one; a run that was superseded (or cancelled)
 * resolves as `{ stale: true }` instead of delivering its value or its error.
 */
export function createLatestRunner() {
  let sequence = 0;
  let controller: AbortController | undefined;
  return {
    async run<T>(task: (signal: AbortSignal) => Promise<T>): Promise<LatestResult<T>> {
      controller?.abort();
      const mine = ++sequence;
      const own = new AbortController();
      controller = own;
      try {
        const value = await task(own.signal);
        return mine === sequence ? { stale: false, value } : { stale: true };
      } catch (error) {
        if (mine !== sequence || isAbortError(error)) return { stale: true };
        throw error;
      }
    },
    /** Invalidates the current run (for example on unmount). */
    cancel() {
      sequence += 1;
      controller?.abort();
    },
  };
}
