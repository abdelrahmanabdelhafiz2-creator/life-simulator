import type { Goal, GoalStatus, Priority, Recurrence, EventType, EventStatus, ScheduleEvent } from '../src/lib/types';

export function goal(
  id: string,
  priority: Priority,
  status: GoalStatus,
  requiredWeeklyHours: number,
  extra: Partial<Goal> = {},
): Goal {
  return {
    id,
    title: `Goal ${id}`,
    description: '',
    category: 'Test',
    priority,
    targetDate: '2027-06-30',
    requiredWeeklyHours,
    estimatedBudget: 0,
    status,
    progressPercent: 0,
    ...extra,
  };
}

export function event(
  id: string,
  dayOfWeek: number,
  startTime: string,
  durationMinutes: number,
  recurrence: Recurrence = 'WEEKLY',
  eventType: EventType = 'FLEXIBLE',
  status: EventStatus = 'SCHEDULED',
): ScheduleEvent {
  return { id, title: `Event ${id}`, dayOfWeek, startTime, durationMinutes, recurrence, eventType, category: 'Test', status };
}
