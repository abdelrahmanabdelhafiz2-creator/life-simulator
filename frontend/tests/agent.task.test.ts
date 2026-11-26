import { describe, expect, it } from 'vitest';
import { DEFAULT_SLOW_AFTER_MS, nextDelay, SLOW_ANSWER_MESSAGE, TaskWaitAborted, waitForTask } from '../src/lib/agentTask';
import { toTask, toTurn } from '../src/lib/agent';

/**
 * The waiting behaviour for a background answer, with a controllable clock (no test waits for real): the 15-minute
 * threshold is reported once and never cancels anything; only a finished task ends the wait.
 */
function fakeClock() {
  let t = 0;
  return { now: () => t, sleep: async (ms: number) => void (t += ms), advance: (ms: number) => void (t += ms) };
}

describe('waiting for the task that answers a message', () => {
  it('keeps polling after the 15-minute threshold, says so once, and returns the late answer', async () => {
    const clock = fakeClock();
    let reads = 0;
    let slow = 0;
    const doneAt = DEFAULT_SLOW_AFTER_MS + 20 * 60 * 1000; // the answer arrives after 35 minutes
    const task = await waitForTask('t1', {
      fetchTask: async () => {
        reads++;
        return { taskId: 't1', status: clock.now() >= doneAt ? 'COMPLETED' : 'PROCESSING' };
      },
      onSlow: () => slow++,
      now: clock.now,
      sleep: clock.sleep,
    });
    expect(task.status).toBe('COMPLETED');
    expect(slow).toBe(1);
    expect(clock.now()).toBeGreaterThanOrEqual(doneAt);
    expect(reads).toBeGreaterThan(10);
  });

  it('does not report a slow answer before the threshold', async () => {
    const clock = fakeClock();
    let slow = 0;
    await waitForTask('t2', {
      fetchTask: async () => ({ taskId: 't2', status: clock.now() > 14 * 60 * 1000 ? 'COMPLETED' : 'PENDING' }),
      onSlow: () => slow++,
      now: clock.now,
      sleep: clock.sleep,
    });
    expect(slow).toBe(0);
  });

  it('a dropped connection while polling is retried, not turned into a failed answer', async () => {
    const clock = fakeClock();
    let calls = 0;
    const task = await waitForTask('t3', {
      fetchTask: async () => {
        calls++;
        if (calls < 3) throw Object.assign(new Error('network'), { status: 0 });
        return { taskId: 't3', status: 'COMPLETED' };
      },
      now: clock.now,
      sleep: clock.sleep,
    });
    expect(task.status).toBe('COMPLETED');
    expect(calls).toBe(3);
  });

  it('a FAILED task ends the wait with the failure; leaving the page only stops polling', async () => {
    const clock = fakeClock();
    const failed = await waitForTask('t4', { fetchTask: async () => ({ taskId: 't4', status: 'FAILED' }), now: clock.now, sleep: clock.sleep });
    expect(failed.status).toBe('FAILED');

    const controller = new AbortController();
    const pending = waitForTask('t5', {
      fetchTask: async () => {
        controller.abort();
        return { taskId: 't5', status: 'PROCESSING' };
      },
      signal: controller.signal,
      now: clock.now,
      sleep: clock.sleep,
    });
    await expect(pending).rejects.toBeInstanceOf(TaskWaitAborted);
  });

  it('polls gently: 1 s at first, then 2.5 s, 5 s, and 15 s once the answer is late', () => {
    expect(nextDelay(0, DEFAULT_SLOW_AFTER_MS)).toBe(1000);
    expect(nextDelay(30_000, DEFAULT_SLOW_AFTER_MS)).toBe(2500);
    expect(nextDelay(5 * 60_000, DEFAULT_SLOW_AFTER_MS)).toBe(5000);
    expect(nextDelay(DEFAULT_SLOW_AFTER_MS, DEFAULT_SLOW_AFTER_MS)).toBe(15_000);
    expect(SLOW_ANSWER_MESSAGE).toContain('still being processed');
  });
});

describe('the task and turn mappers', () => {
  it('a 202 turn without a reply is a pending task, never a completed answer', () => {
    const t = toTurn({ conversationId: 'c', userMessageId: 'm', taskId: 'x', taskStatus: 'PROCESSING', reply: null });
    expect(t.taskStatus).toBe('PROCESSING');
    expect(t.taskId).toBe('x');
    expect(t.reply).toBe('');
  });

  it('a completed task carries its turn with the server readiness', () => {
    const task = toTask({
      taskId: 'x',
      status: 'COMPLETED',
      retryable: false,
      turn: { reply: 'Hi', taskStatus: 'COMPLETED', understanding: { readiness: 'NEEDS_INFORMATION', missingInformation: [{ field: 'OPENING_BALANCE', severity: 'REQUIRED', question: 'q' }] } },
    });
    expect(task.turn?.reply).toBe('Hi');
    expect(task.turn?.understanding?.readiness).toBe('NEEDS_INFORMATION');
    expect(task.turn?.understanding?.missingInformation[0].field).toBe('OPENING_BALANCE');
  });
});
