import { describe, expect, it } from 'vitest';
import { capacityOf, dayLoads, detectConflicts } from '../src/lib/calc';
import { event, goal } from './helpers';

/**
 * Regression tests for the demo-mode engine. FX-LS01 is a RECONSTRUCTED fixture (not original user data):
 * capacity 12.90, goals 10.00 + 2.60, no commitments.
 */
const FX_LS01_GOALS = [goal('g1', 'HIGH', 'IN_PROGRESS', 10), goal('g2', 'MEDIUM', 'PLANNING', 2.6)];

const noMoney = { monthlyIncome: 0, monthlyExpenses: 0, savingsTarget: 0, analysisDate: '2026-11-08' };

describe('LS-01: weekly time uses exact decimals', () => {
  it('shows +0.3 spare for FX-LS01', () => {
    const cap = capacityOf(12.9, [], FX_LS01_GOALS);
    expect(cap.available).toBe(12.9);
    expect(cap.required).toBe(12.6);
    expect(cap.balance).toBe(0.3);
  });

  it('does not report a time deficit for FX-LS01 (it used to compare floor(12.9) with 12.6)', () => {
    const cap = capacityOf(12.9, [], FX_LS01_GOALS);
    const conflicts = detectConflicts({
      goals: FX_LS01_GOALS,
      events: [],
      availableWeeklyHours: cap.available,
      goalRequiredHours: cap.required,
      ...noMoney,
    });
    expect(conflicts.map((c) => c.type)).toEqual([]);
  });
});

describe('cancelled events', () => {
  const first = event('f1', 1, '09:00', 240, 'WEEKLY', 'FIXED', 'SCHEDULED');
  const cancelled = event('f2', 1, '10:00', 120, 'WEEKLY', 'FIXED', 'CANCELLED');
  const second = event('f2', 1, '10:00', 120, 'WEEKLY', 'FIXED', 'SCHEDULED');

  it('a cancelled fixed event does not overlap another fixed event', () => {
    const base = { goals: [], availableWeeklyHours: 40, goalRequiredHours: 0, ...noMoney };
    expect(detectConflicts({ ...base, events: [first, cancelled] }).map((c) => c.type)).toEqual([]);
    expect(detectConflicts({ ...base, events: [first, second] }).map((c) => c.type)).toEqual(['SCHEDULE_OVERLAP']);
  });

  it('day load ignores cancelled events for minutes, overlaps and the overload flag', () => {
    const monday = dayLoads([first, cancelled])[1];
    expect(monday.minutes).toBe(240);
    expect(monday.overlaps).toHaveLength(0);
    expect(monday.overloaded).toBe(false);
    expect(monday.events).toHaveLength(2); // still listed so the UI can show it as cancelled

    const crowded = dayLoads([first, second])[1];
    expect(crowded.minutes).toBe(360);
    expect(crowded.overlaps).toHaveLength(1);
    expect(crowded.overloaded).toBe(true);
  });
});
