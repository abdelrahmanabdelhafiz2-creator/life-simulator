/*
 * Demo Workspace storage. Demo data lives only in this browser (localStorage key
 * "life-simulator", same as the original frontend) and is never sent to the backend.
 * Personal-account data is NEVER stored here.
 */
import type { BudgetEntry, Goal, Preferences, Profile, Scenario, ScheduleEvent } from './types';

export const DEMO_STORAGE_KEY = 'life-simulator';
export const SESSION_MODE_KEY = 'life-simulator-session-mode';
export const DEMO_SESSION_KEY = 'life-simulator-demo-session';

// Same migrations the original frontend ran when the product was renamed from "Plan B".
const LEGACY_MIGRATIONS = [
  { oldKey: 'plan-b-life-simulator', newKey: DEMO_STORAGE_KEY, json: true },
  { oldKey: 'plan-b-personal-data', newKey: 'life-simulator-personal-data', json: true },
  { oldKey: 'plan-b-personal-account', newKey: 'life-simulator-personal-account', json: true },
  { oldKey: 'plan-b-demo-session', newKey: DEMO_SESSION_KEY },
  { oldKey: 'plan-b-session-mode', newKey: SESSION_MODE_KEY },
  { oldKey: 'plan-b-onboarding-mode', newKey: 'life-simulator-onboarding-mode' },
];

export interface DemoData {
  schemaVersion: 2;
  profile: Profile;
  preferences: Preferences;
  goals: Goal[];
  events: ScheduleEvent[];
  income: BudgetEntry[];
  expenses: BudgetEntry[];
  scenarios: Scenario[];
}

const SEED_STAMP = '2026-10-01T09:00:00.000Z';

export function demoSeed(): DemoData {
  return {
    schemaVersion: 2,
    profile: { email: 'demo@lifesimulator.local', fullName: 'Demo User', planningFocus: 'Balancing university, work and savings' },
    // The sample figures were written in US dollars; the demo says so explicitly instead of relying on a default.
    preferences: { theme: 'light', language: 'English', notificationsEnabled: true, weeklyCapacityHours: 40, savingsTarget: 250, currencyCode: 'USD' },
    goals: [
      {
        id: 'g1', title: 'Complete University Studies', description: 'Finish the current degree with strong grades.', category: 'Education', priority: 'HIGH', targetDate: '2027-06-30', requiredWeeklyHours: 10, estimatedBudget: 0, status: 'IN_PROGRESS', progressPercent: 65, createdAt: SEED_STAMP,
        milestones: [
          { id: 'm1', goalId: 'g1', title: 'Complete core systems courses', targetDate: '2026-12-20', completed: true, sortOrder: 0 },
          { id: 'm2', goalId: 'g1', title: 'Submit graduation project proposal', targetDate: '2027-02-15', completed: true, sortOrder: 1 },
          { id: 'm3', goalId: 'g1', title: 'Final semester exams', targetDate: '2027-06-15', completed: false, sortOrder: 2 },
        ],
        dependencies: [],
      },
      {
        id: 'g2', title: 'Build Software Project', description: 'Create a portfolio project to show employers.', category: 'Career', priority: 'HIGH', targetDate: '2027-03-31', requiredWeeklyHours: 5, estimatedBudget: 150, status: 'IN_PROGRESS', progressPercent: 35, createdAt: SEED_STAMP,
        milestones: [
          { id: 'm4', goalId: 'g2', title: 'Design schema & REST API', targetDate: '2026-11-30', completed: true, sortOrder: 0 },
          { id: 'm5', goalId: 'g2', title: 'Complete frontend & integration tests', targetDate: '2027-02-28', completed: false, sortOrder: 1 },
        ],
        dependencies: [
          { id: 'dep1', goalId: 'g2', dependsOnGoalId: 'g3', dependsOnTitle: 'Save for a New Laptop', dependsOnStatus: 'PLANNING', dependsOnTargetDate: '2026-12-15' },
        ],
      },
      { id: 'g3', title: 'Save for a New Laptop', description: 'Build a laptop fund before the next semester.', category: 'Financial', priority: 'MEDIUM', targetDate: '2026-12-15', requiredWeeklyHours: 1, estimatedBudget: 400, status: 'PLANNING', progressPercent: 40, createdAt: SEED_STAMP },
      { id: 'g4', title: 'Learn a New Technology', description: 'Develop a new technical skill.', category: 'Personal', priority: 'LOW', targetDate: '2027-05-31', requiredWeeklyHours: 3, estimatedBudget: 0, status: 'ON_HOLD', progressPercent: 20, createdAt: SEED_STAMP },
    ],
    events: [
      { id: 'c1', title: 'University classes', dayOfWeek: 1, startTime: '09:00', durationMinutes: 240, recurrence: 'WEEKLY', eventType: 'FIXED', category: 'Education' },
      { id: 'c2', title: 'University classes', dayOfWeek: 3, startTime: '09:00', durationMinutes: 240, recurrence: 'WEEKLY', eventType: 'FIXED', category: 'Education' },
      { id: 'c3', title: 'Lab session', dayOfWeek: 4, startTime: '10:00', durationMinutes: 240, recurrence: 'WEEKLY', eventType: 'FIXED', category: 'Education' },
      { id: 'c4', title: 'Part-time work', dayOfWeek: 2, startTime: '14:00', durationMinutes: 360, recurrence: 'WEEKLY', eventType: 'FIXED', category: 'Work' },
      { id: 'c5', title: 'Part-time work', dayOfWeek: 4, startTime: '13:00', durationMinutes: 180, recurrence: 'WEEKLY', eventType: 'FIXED', category: 'Work' },
      { id: 'c6', title: 'Gym', dayOfWeek: 5, startTime: '18:00', durationMinutes: 90, recurrence: 'WEEKLY', eventType: 'FLEXIBLE', category: 'Health' },
      { id: 'c7', title: 'Family time', dayOfWeek: 6, startTime: '11:00', durationMinutes: 240, recurrence: 'WEEKLY', eventType: 'FLEXIBLE', category: 'Personal' },
      { id: 'c8', title: 'Study group', dayOfWeek: 0, startTime: '16:00', durationMinutes: 120, recurrence: 'BIWEEKLY', eventType: 'FLEXIBLE', category: 'Education' },
    ],
    income: [
      { id: 'i1', title: 'Part-time salary', amount: 800, frequency: 'MONTHLY', category: 'Work', entryDate: '2026-09-01' },
      { id: 'i2', title: 'Freelance design', amount: 60, frequency: 'WEEKLY', category: 'Freelance', entryDate: '2026-10-05' },
    ],
    expenses: [
      { id: 'e1', title: 'Rent & living', amount: 300, frequency: 'MONTHLY', category: 'Housing', entryDate: '2026-09-01' },
      { id: 'e2', title: 'Transport', amount: 150, frequency: 'MONTHLY', category: 'Transport', entryDate: '2026-09-10' },
      { id: 'e3', title: 'Groceries', amount: 45, frequency: 'WEEKLY', category: 'Food', entryDate: '2026-10-02' },
      { id: 'e4', title: 'Subscriptions', amount: 25, frequency: 'MONTHLY', category: 'Lifestyle', entryDate: '2026-10-15' },
    ],
    scenarios: [
      { id: 's1', name: 'Trim monthly expenses', modifications: { MONTHLY_EXPENSES: 560 }, createdAt: SEED_STAMP, updatedAt: SEED_STAMP },
    ],
  };
}

export function runLegacyMigrations() {
  for (const m of LEGACY_MIGRATIONS) {
    try {
      const old = localStorage.getItem(m.oldKey);
      if (old === null || localStorage.getItem(m.newKey) !== null) continue;
      if (m.json) {
        const parsed = JSON.parse(old);
        if (!parsed || typeof parsed !== 'object') continue;
      }
      localStorage.setItem(m.newKey, old);
      if (localStorage.getItem(m.newKey) === old) localStorage.removeItem(m.oldKey);
    } catch {
      /* storage unavailable; keep going */
    }
  }
}

const DAY_INDEX: Record<string, number> = { sunday: 0, monday: 1, tuesday: 2, wednesday: 3, thursday: 4, friday: 5, saturday: 6 };
const upper = (v: unknown, allowed: string[], fallback: string) => {
  const s = String(v ?? '').trim().toUpperCase().replace(/\s+/g, '_');
  return allowed.includes(s) ? s : fallback;
};

/** Convert the original frontend's demo shape (schema v1) to the current model without losing records. */
function migrateV1(old: any): DemoData {
  const seed = demoSeed();
  const s = old.settings ?? {};
  return {
    schemaVersion: 2,
    profile: {
      email: s.email || seed.profile.email,
      fullName: !s.name || s.name === 'Your Workspace' ? seed.profile.fullName : s.name,
      planningFocus: '',
    },
    preferences: {
      theme: s.theme === 'dark' ? 'dark' : 'light',
      language: ['English'].includes(s.language) ? (s.language as any) : 'English',
      notificationsEnabled: s.notifications !== false,
      weeklyCapacityHours: Number(s.weeklyCapacity ?? 40) || 0,
      savingsTarget: Number(s.savingsTarget ?? 0) || 0,
      // The legacy demo always displayed its amounts in US dollars.
      currencyCode: 'USD',
    },
    goals: (old.goals ?? []).map((g: any, i: number) => ({
      id: String(g.id ?? `g-m${i}`),
      title: String(g.title ?? 'Untitled goal'),
      description: String(g.description ?? ''),
      category: String(g.category ?? 'Personal'),
      priority: upper(g.priority, ['HIGH', 'MEDIUM', 'LOW'], 'MEDIUM'),
      targetDate: String(g.targetDate ?? ''),
      requiredWeeklyHours: Number(g.hours ?? g.requiredWeeklyHours ?? 0) || 0,
      estimatedBudget: Number(g.budget ?? g.estimatedBudget ?? 0) || 0,
      status: upper(g.status === 'On Track' ? 'IN_PROGRESS' : g.status, ['PLANNING', 'IN_PROGRESS', 'ON_HOLD', 'COMPLETED'], 'PLANNING'),
      progressPercent: Math.min(100, Math.max(0, Number(g.progress ?? g.progressPercent ?? 0) || 0)),
    })),
    events: (old.commitments ?? []).map((c: any, i: number) => ({
      id: String(c.id ?? `c-m${i}`),
      title: String(c.title ?? 'Commitment'),
      dayOfWeek: DAY_INDEX[String(c.day ?? '').toLowerCase()] ?? 1,
      startTime: /^\d{2}:\d{2}/.test(String(c.time)) ? String(c.time).slice(0, 5) : '09:00',
      durationMinutes: Math.min(1440, Math.max(15, Math.round((Number(c.duration) || 1) * 60))),
      recurrence: upper(c.recurrence, ['WEEKLY', 'BIWEEKLY', 'MONTHLY', 'ONCE'], 'WEEKLY'),
      eventType: upper(c.type, ['FIXED', 'FLEXIBLE'], 'FIXED'),
      category: String(c.category ?? 'Personal'),
    })),
    income: (old.income ?? []).map((e: any, i: number) => ({
      id: String(e.id ?? `i-m${i}`),
      title: String(e.title ?? 'Income'),
      amount: Number(e.amount) || 0,
      frequency: upper(e.frequency, ['MONTHLY', 'WEEKLY'], 'MONTHLY'),
      category: String(e.category ?? 'Other'),
    })),
    expenses: (old.expenses ?? []).map((e: any, i: number) => ({
      id: String(e.id ?? `e-m${i}`),
      title: String(e.title ?? 'Expense'),
      amount: Number(e.amount) || 0,
      frequency: upper(e.frequency, ['MONTHLY', 'WEEKLY'], 'MONTHLY'),
      category: String(e.category ?? 'Other'),
    })),
    scenarios: [],
  } as DemoData;
}

export function loadDemo(): DemoData {
  try {
    const raw = localStorage.getItem(DEMO_STORAGE_KEY);
    if (!raw) return demoSeed();
    const parsed = JSON.parse(raw);
    if (parsed?.schemaVersion === 2) {
      const seed = demoSeed();
      return {
        ...seed,
        ...parsed,
        profile: { ...seed.profile, ...parsed.profile },
        preferences: { ...seed.preferences, ...parsed.preferences },
      };
    }
    return migrateV1(parsed ?? {});
  } catch {
    return demoSeed();
  }
}

export function saveDemo(data: DemoData) {
  try {
    localStorage.setItem(DEMO_STORAGE_KEY, JSON.stringify(data));
  } catch {
    /* quota or privacy mode: the demo keeps working in memory */
  }
}

export function clearDemo() {
  localStorage.removeItem(DEMO_STORAGE_KEY);
}

let idCounter = 0;
export function demoId(prefix: string) {
  idCounter += 1;
  return `${prefix}-${Date.now().toString(36)}${idCounter.toString(36)}`;
}
