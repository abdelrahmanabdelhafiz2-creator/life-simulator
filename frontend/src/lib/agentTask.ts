/**
 * Waiting for the background task that answers a chat message.
 *
 * The server answers every message with a durable task (PENDING, PROCESSING, COMPLETED or FAILED). This module polls it
 * with a gentle back-off. After `slowAfterMs` (15 minutes by default) it reports once that the answer is late, but it
 * keeps polling: reaching the waiting threshold never cancels anything, on the server or here. Only the caller's abort
 * signal (the person leaving the page) stops the polling, and even then the server keeps working; the answer is shown
 * when the conversation is opened again.
 */

export type TaskStatus = 'PENDING' | 'PROCESSING' | 'COMPLETED' | 'FAILED';

export interface TaskLike {
  taskId: string;
  status: string;
}

export const DEFAULT_SLOW_AFTER_MS = 15 * 60 * 1000;

export const SLOW_ANSWER_MESSAGE =
  'Your AI response has not arrived yet. Your request is still being processed. You can continue waiting, and the completed response will appear when it becomes available.';

export interface WaitOptions<T extends TaskLike> {
  /** Reads the task once. */
  fetchTask: (taskId: string) => Promise<T>;
  /** Called once when the waiting threshold is reached; the polling goes on. */
  onSlow?: () => void;
  /** Called after every read (to show PENDING versus PROCESSING). */
  onUpdate?: (task: T) => void;
  slowAfterMs?: number;
  signal?: AbortSignal;
  /** Injectable for tests: the current time and the pause between reads. */
  now?: () => number;
  sleep?: (ms: number) => Promise<void>;
  /** Started at (ms), for a task resumed after a reload. Defaults to now. */
  startedAt?: number;
}

export const isFinished = (status: string) => status === 'COMPLETED' || status === 'FAILED';

const defaultSleep = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms));

/** The pause before the next read: 1 s at first, growing to 5 s, and 15 s once the answer is late. */
export function nextDelay(elapsedMs: number, slowAfterMs: number): number {
  if (elapsedMs >= slowAfterMs) return 15_000;
  if (elapsedMs < 10_000) return 1_000;
  if (elapsedMs < 60_000) return 2_500;
  return 5_000;
}

export class TaskWaitAborted extends Error {
  constructor() {
    super('Stopped waiting for the answer (it keeps being prepared on the server).');
    this.name = 'TaskWaitAborted';
  }
}

/**
 * Polls until the task is COMPLETED or FAILED and returns it. Read errors (a dropped connection) are retried; they never
 * turn into a failed answer. Rejects only with {@link TaskWaitAborted} when the signal aborts.
 */
export async function waitForTask<T extends TaskLike>(taskId: string, opts: WaitOptions<T>): Promise<T> {
  const now = opts.now ?? (() => Date.now());
  const sleep = opts.sleep ?? defaultSleep;
  const slowAfter = opts.slowAfterMs ?? DEFAULT_SLOW_AFTER_MS;
  const started = opts.startedAt ?? now();
  let warned = false;
  for (;;) {
    if (opts.signal?.aborted) throw new TaskWaitAborted();
    try {
      const task = await opts.fetchTask(taskId);
      opts.onUpdate?.(task);
      if (isFinished(task.status)) return task;
    } catch (e) {
      if (opts.signal?.aborted) throw new TaskWaitAborted();
      // A failed read is not a failed answer: try again after the pause.
      if (e && typeof e === 'object' && 'status' in e && (e as { status: number }).status === 404) throw e;
    }
    const elapsed = now() - started;
    if (!warned && elapsed >= slowAfter) {
      warned = true;
      opts.onSlow?.();
    }
    await sleep(nextDelay(elapsed, slowAfter));
  }
}

/** A fresh id for one send: the server returns the same task if the same message is delivered twice. */
export function newClientRequestId(): string {
  const c = (globalThis as { crypto?: Crypto }).crypto;
  if (c && typeof c.randomUUID === 'function') return c.randomUUID();
  const hex = () => Math.floor(Math.random() * 0x10000).toString(16).padStart(4, '0');
  return `${hex()}${hex()}-${hex()}-4${hex().slice(1)}-a${hex().slice(1)}-${hex()}${hex()}${hex()}`;
}
