/*
 * Life Simulator API client: session cookies (credentials: include), Spring Security
 * CookieCsrfTokenRepository (XSRF-TOKEN cookie -> X-XSRF-TOKEN header) and RFC 9457 errors.
 * Only endpoints that exist in backend/src/main/java/.../controller are called here.
 */
import type {
  AccountSummary,
  BudgetEntry,
  BudgetEntryInput,
  BudgetSummary,
  Conflict,
  EntryKind,
  EvaluateRequest,
  Goal,
  GoalDependency,
  GoalInput,
  Milestone,
  MilestoneInput,
  PlanDeltas,
  PlanMetrics,
  Preferences,
  Profile,
  Scenario,
  ScenarioEvaluation,
  ScenarioField,
  ScenarioIssue,
  ScenarioValues,
  ScheduleEvent,
  ScheduleEventInput,
  SecurityQuestion,
  SecurityQuestionInput,
} from './types';
import { LANGUAGES, SCENARIO_FIELDS } from './types';
import { round2 } from './format';
import { isAbortError } from './abort';

export const API_BASE_URL: string =
  (import.meta.env.VITE_LIFE_SIMULATOR_API_BASE_URL as string | undefined) ??
  (import.meta.env.PROD ? '/api/v1' : 'http://localhost:8080/api/v1');

export const UNAUTHORIZED_EVENT = 'life-simulator:unauthorized';

export class ApiError extends Error {
  status: number;
  code: string;
  fieldErrors: Record<string, string>;
  constructor(status: number, code: string, message: string, fieldErrors: Record<string, string> = {}) {
    super(message);
    this.status = status;
    this.code = code;
    this.fieldErrors = fieldErrors;
  }
}

export function errorMessage(error: unknown, fallback = 'Something went wrong. Please try again.') {
  if (error instanceof ApiError) {
    if (error.code === 'VALIDATION_FAILED' && Object.keys(error.fieldErrors).length) {
      return `${error.message} ${Object.entries(error.fieldErrors)
        .map(([k, v]) => `${k}: ${v}`)
        .join('; ')}`;
    }
    return error.message || fallback;
  }
  if (error instanceof Error) return error.message || fallback;
  return fallback;
}

function readCookie(name: string) {
  const prefix = `${name}=`;
  const item = document.cookie
    .split(';')
    .map((c) => c.trim())
    .find((c) => c.startsWith(prefix));
  return item ? decodeURIComponent(item.substring(prefix.length)) : null;
}

let csrfRequest: Promise<unknown> | null = null;
function ensureCsrf(force = false) {
  if (!force && readCookie('XSRF-TOKEN')) return Promise.resolve();
  if (!csrfRequest) {
    csrfRequest = request('GET', '/auth/csrf').finally(() => {
      csrfRequest = null;
    });
  }
  return csrfRequest;
}

const SAFE = new Set(['GET', 'HEAD', 'OPTIONS']);

export { isAbortError };

async function request<T = unknown>(method: string, path: string, body?: unknown, retried = false, signal?: AbortSignal): Promise<T> {
  const safe = SAFE.has(method);
  if (!safe) await ensureCsrf();
  const headers: Record<string, string> = { 'Content-Type': 'application/json', Accept: 'application/json' };
  const token = readCookie('XSRF-TOKEN');
  if (!safe && token) headers['X-XSRF-TOKEN'] = token;

  let response: Response;
  try {
    response = await fetch(API_BASE_URL + path, {
      method,
      credentials: 'include',
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      signal,
    });
  } catch (e) {
    if (isAbortError(e)) throw e;
    throw new ApiError(
      0,
      'NETWORK',
      'Unable to connect to the server. Please check your internet connection and try again.',
    );
  }

  const text = await response.text();
  let payload: any = null;
  if (text) {
    try {
      payload = JSON.parse(text);
    } catch {
      payload = null;
    }
  }

  if (!response.ok) {
    // A stale or missing CSRF token yields 403; refresh the token once and retry.
    if (response.status === 403 && !safe && !retried && payload?.code !== 'FORBIDDEN_RESOURCE') {
      await ensureCsrf(true).catch(() => undefined);
      return request<T>(method, path, body, true, signal);
    }
    const code: string = payload?.code ?? (response.status >= 500 ? 'SERVER_ERROR' : 'REQUEST_FAILED');
    let message: string = payload?.detail ?? payload?.message ?? '';
    if (response.status >= 500 && !payload?.detail) message = 'The server ran into a problem. Please try again shortly.';
    if (!message) message = `Request failed (${response.status}).`;
    const error = new ApiError(response.status, code, message, payload?.errors ?? {});
    // A wrong current password on any re-authenticated action (change password, saving security questions,
    // deleting the account) is a 401 with code INVALID_PASSWORD. It must not be mistaken for an expired
    // session: a genuinely expired session returns UNAUTHORIZED / SESSION_EXPIRED instead.
    const isAuthAttempt =
      path === '/auth/login' || path === '/auth/change-password' || path.startsWith('/auth/recovery') || code === 'INVALID_PASSWORD';
    if (response.status === 401 && !isAuthAttempt) {
      window.dispatchEvent(new CustomEvent(UNAUTHORIZED_EVENT));
    }
    throw error;
  }
  return payload as T;
}

/* ---------- response mappers (backend DTO -> UI model) ---------- */

const num = (v: unknown) => (v === null || v === undefined ? 0 : Number(v));

function toPreferences(r: any): Preferences {
  return {
    theme: r.theme,
    language: (LANGUAGES as readonly string[]).includes(r.language) ? r.language : 'English',
    notificationsEnabled: Boolean(r.notificationsEnabled),
    weeklyCapacityHours: num(r.weeklyCapacityHours),
    savingsTarget: num(r.savingsTarget),
    currencyCode: typeof r.currencyCode === 'string' && r.currencyCode ? r.currencyCode : null,
  };
}

function normalizeTime(v: unknown): string {
  if (Array.isArray(v)) return `${String(v[0] ?? 0).padStart(2, '0')}:${String(v[1] ?? 0).padStart(2, '0')}`;
  return String(v ?? '00:00').slice(0, 5);
}

function normalizeDate(v: any): string {
  if (!v) return '';
  if (Array.isArray(v)) return `${v[0]}-${String(v[1]).padStart(2, '0')}-${String(v[2]).padStart(2, '0')}`;
  return String(v);
}

function toMilestone(r: any): Milestone {
  return {
    id: String(r.id),
    goalId: String(r.goalId),
    title: r.title ?? '',
    targetDate: normalizeDate(r.targetDate) || undefined,
    completed: Boolean(r.completed),
    sortOrder: num(r.sortOrder),
    createdAt: r.createdAt,
    updatedAt: r.updatedAt,
  };
}

function toDependency(r: any): GoalDependency {
  return {
    id: String(r.id),
    goalId: String(r.goalId),
    dependsOnGoalId: String(r.dependsOnGoalId),
    dependsOnTitle: r.dependsOnTitle ?? '',
    dependsOnStatus: r.dependsOnStatus ?? 'PLANNING',
    dependsOnTargetDate: normalizeDate(r.dependsOnTargetDate) || undefined,
    createdAt: r.createdAt,
  };
}

function toGoal(r: any): Goal {
  return {
    id: String(r.id),
    title: r.title ?? '',
    description: r.description ?? '',
    category: r.category ?? '',
    priority: r.priority,
    targetDate: normalizeDate(r.targetDate),
    requiredWeeklyHours: num(r.requiredWeeklyHours),
    estimatedBudget: num(r.estimatedBudget),
    status: r.status,
    progressPercent: num(r.progressPercent),
    milestones: Array.isArray(r.milestones) ? r.milestones.map(toMilestone) : [],
    dependencies: Array.isArray(r.dependencies) ? r.dependencies.map(toDependency) : [],
    createdAt: r.createdAt,
    updatedAt: r.updatedAt,
  };
}

function toEvent(r: any): ScheduleEvent {
  return {
    id: String(r.id),
    title: r.title ?? '',
    dayOfWeek: num(r.dayOfWeek),
    startTime: normalizeTime(r.startTime),
    durationMinutes: num(r.durationMinutes),
    recurrence: r.recurrence,
    eventType: r.eventType,
    category: r.category ?? '',
    eventDate: normalizeDate(r.eventDate) || undefined,
    priority: r.priority ?? 'MEDIUM',
    status: r.status ?? 'SCHEDULED',
    createdAt: r.createdAt,
    updatedAt: r.updatedAt,
  };
}

function toEntry(r: any): BudgetEntry {
  return {
    id: String(r.id),
    title: r.title ?? '',
    amount: num(r.amount),
    frequency: r.frequency,
    category: r.category ?? '',
    entryDate: normalizeDate(r.entryDate) || undefined,
    createdAt: r.createdAt,
    updatedAt: r.updatedAt,
  };
}

function toScenario(r: any): Scenario {
  const modifications: Scenario['modifications'] = {};
  for (const m of r.modifications ?? []) modifications[m.fieldName as ScenarioField] = num(m.newValue);
  return { id: String(r.id), name: r.name ?? '', modifications, createdAt: r.createdAt, updatedAt: r.updatedAt };
}

/* ---------- scenario evaluation (POST /scenarios/evaluate) ---------- */

function invalidResponse(what: string) {
  return new ApiError(0, 'INVALID_RESPONSE', `The server sent an unexpected response (${what}). Please try again.`);
}

function finite(value: unknown, label: string): number {
  const n = typeof value === 'number' ? value : typeof value === 'string' && value.trim() !== '' ? Number(value) : Number.NaN;
  if (!Number.isFinite(n)) throw invalidResponse(label);
  return n;
}

function toMetrics(r: any, which: string): PlanMetrics {
  if (!r || typeof r !== 'object') throw invalidResponse(which);
  const n = (key: string) => finite(r[key], `${which}.${key}`);
  return {
    weeklyCapacityHours: n('weeklyCapacityHours'),
    committedWeeklyHours: n('committedWeeklyHours'),
    availableWeeklyHours: n('availableWeeklyHours'),
    requiredGoalHours: n('requiredGoalHours'),
    weeklyTimeBalance: n('weeklyTimeBalance'),
    highPriorityRequiredHours: n('highPriorityRequiredHours'),
    monthlyIncome: n('monthlyIncome'),
    monthlyExpenses: n('monthlyExpenses'),
    monthlyBalance: n('monthlyBalance'),
    savingsTarget: n('savingsTarget'),
    savingsGap: n('savingsGap'),
    activeGoalBudget: n('activeGoalBudget'),
    conflictCount: n('conflictCount'),
  };
}

function toDeltas(r: any): PlanDeltas {
  if (!r || typeof r !== 'object') throw invalidResponse('deltas');
  const n = (key: string) => finite(r[key], `deltas.${key}`);
  return {
    availableWeeklyHours: n('availableWeeklyHours'),
    requiredGoalHours: n('requiredGoalHours'),
    weeklyTimeBalance: n('weeklyTimeBalance'),
    monthlyIncome: n('monthlyIncome'),
    monthlyExpenses: n('monthlyExpenses'),
    monthlyBalance: n('monthlyBalance'),
    savingsGap: n('savingsGap'),
    conflictCount: n('conflictCount'),
  };
}

function toConflict(r: any): Conflict {
  if (!r || typeof r !== 'object' || typeof r.id !== 'string' || typeof r.type !== 'string') throw invalidResponse('conflict');
  return {
    id: r.id,
    type: r.type,
    title: r.title ?? '',
    severity: r.severity ?? 'MEDIUM',
    explanation: r.explanation ?? '',
    affectedItems: Array.isArray(r.affectedItems) ? r.affectedItems.map(String) : [],
    relevantDates: Array.isArray(r.relevantDates) ? r.relevantDates.map(String) : [],
    suggestedSolution: r.suggestedSolution ?? '',
  };
}

function toConflicts(list: unknown, label: string): Conflict[] {
  if (!Array.isArray(list)) throw invalidResponse(label);
  return list.map(toConflict);
}

function toIssue(r: any): ScenarioIssue {
  if (!r || typeof r !== 'object' || typeof r.code !== 'string') throw invalidResponse('issue');
  return { code: r.code, severity: r.severity ?? 'WARNING', fields: Array.isArray(r.fields) ? r.fields.map(String) : [], message: r.message ?? '' };
}

/** Maps and validates the response of POST /scenarios/evaluate. Throws ApiError(INVALID_RESPONSE) on a malformed body. */
export function toEvaluation(r: any): ScenarioEvaluation {
  if (!r || typeof r !== 'object') throw invalidResponse('empty body');
  return {
    analysisDate: normalizeDate(r.analysisDate),
    baseline: toMetrics(r.baseline, 'baseline'),
    scenario: toMetrics(r.scenario, 'scenario'),
    deltas: toDeltas(r.deltas),
    baselineConflicts: toConflicts(r.baselineConflicts, 'baselineConflicts'),
    scenarioConflicts: toConflicts(r.scenarioConflicts, 'scenarioConflicts'),
    resolvedConflicts: toConflicts(r.resolvedConflicts, 'resolvedConflicts'),
    addedConflicts: toConflicts(r.addedConflicts, 'addedConflicts'),
    issues: Array.isArray(r.issues) ? r.issues.map(toIssue) : [],
    source: 'server',
  };
}

/** Only finite overrides of known fields, clamped at 0 and rounded to two decimals (the server rounds the same way). */
function cleanModifications(values: EvaluateRequest['modifications']) {
  const modifications: Partial<Record<ScenarioField, number>> = {};
  for (const field of SCENARIO_FIELDS) {
    const value = values?.[field];
    if (value === undefined || !Number.isFinite(value)) continue;
    modifications[field] = round2(Math.max(0, value));
  }
  return modifications;
}

/** Request body for POST /scenarios/evaluate. */
export function evaluateBody(req: EvaluateRequest) {
  return { modifications: cleanModifications(req.modifications), ...(req.analysisDate ? { analysisDate: req.analysisDate } : {}) };
}

/**
 * Request body for POST /scenarios and PUT /scenarios/{id}. Name and values travel together and are stored in one
 * transaction, so the server either saves everything or nothing. `modifications` replaces the stored set: a field
 * that is not listed is removed.
 */
export function scenarioBody(name: string, values: EvaluateRequest['modifications']) {
  return { name: name.trim(), modifications: cleanModifications(values) };
}

const eventBody = (e: ScheduleEventInput) => ({
  title: e.title.trim(),
  dayOfWeek: e.dayOfWeek,
  startTime: `${e.startTime}:00`,
  durationMinutes: Math.round(e.durationMinutes),
  recurrence: e.recurrence,
  eventType: e.eventType,
  category: e.category.trim(),
  eventDate: e.eventDate || null,
  priority: e.priority ?? 'MEDIUM',
  status: e.status ?? 'SCHEDULED',
});

const goalBody = (g: GoalInput) => ({
  title: g.title.trim(),
  description: g.description,
  category: g.category.trim(),
  priority: g.priority,
  targetDate: g.targetDate,
  requiredWeeklyHours: g.requiredWeeklyHours,
  estimatedBudget: g.estimatedBudget,
  status: g.status,
  progressPercent: g.progressPercent,
});

const entryBody = (e: BudgetEntryInput) => ({
  title: e.title.trim(),
  amount: e.amount,
  frequency: e.frequency,
  category: e.category.trim(),
  entryDate: e.entryDate || null,
});

const entryPath = (kind: EntryKind) => (kind === 'income' ? '/income' : '/expenses');

/* ---------- endpoints ---------- */

export const api = {
  // AuthController
  csrf: () => ensureCsrf(true),
  register: (b: { fullName: string; email: string; password: string; securityQuestions: SecurityQuestionInput[] }) => request<AccountSummary>('POST', '/auth/register', b),
  login: (b: { email: string; password: string }) => request<AccountSummary>('POST', '/auth/login', b),
  logout: () => request<void>('POST', '/auth/logout'),
  changePassword: (b: { currentPassword: string; newPassword: string }) =>
    request<{ message: string }>('POST', '/auth/change-password', b),

  // PasswordRecoveryController (security-question based)
  recoveryStart: (accountIdentifier: string) =>
    request<{ recoverySession: string | null; questions: SecurityQuestion[] }>('POST', '/auth/recovery/start', { accountIdentifier }),
  recoveryVerify: (recoverySession: string, answers: { questionId: string; answer: string }[]) =>
    request<{ resetToken: string }>('POST', '/auth/recovery/verify', { recoverySession, answers }),
  recoveryReset: (resetToken: string, newPassword: string) =>
    request<{ message: string }>('POST', '/auth/recovery/reset-password', { resetToken, newPassword }),

  // SecurityQuestionController
  securityQuestions: () => request<SecurityQuestion[]>('GET', '/security-questions'),
  saveSecurityQuestions: (b: { currentPassword: string; questions: { questionId: string; answer: string }[] }) =>
    request<{ message: string }>('POST', '/security-questions', b),

  // UserController
  profile: async (): Promise<Profile> => {
    const r: any = await request('GET', '/users/me');
    return { userId: r.userId, email: r.email, fullName: r.fullName ?? '', planningFocus: r.planningFocus ?? '', createdAt: r.createdAt };
  },
  updateProfile: async (b: { fullName: string; planningFocus: string }): Promise<Profile> => {
    const r: any = await request('PUT', '/users/me', { fullName: b.fullName.trim(), planningFocus: b.planningFocus || null });
    return { userId: r.userId, email: r.email, fullName: r.fullName ?? '', planningFocus: r.planningFocus ?? '', createdAt: r.createdAt };
  },
  preferences: async (): Promise<Preferences> => toPreferences(await request('GET', '/users/me/preferences')),
  /** An empty currencyCode removes the account currency on the server; null would keep it, so it is always sent explicitly. */
  updatePreferences: async (p: Preferences): Promise<Preferences> =>
    toPreferences(await request('PUT', '/users/me/preferences', { ...p, currencyCode: p.currencyCode ?? '' })),

  // LifeGoalController
  goals: async () => ((await request<any[]>('GET', '/goals')) ?? []).map(toGoal),
  createGoal: async (g: GoalInput) => toGoal(await request('POST', '/goals', goalBody(g))),
  updateGoal: async (id: string, g: GoalInput) => toGoal(await request('PUT', `/goals/${id}`, goalBody(g))),
  deleteGoal: (id: string) => request<void>('DELETE', `/goals/${id}`),
  createMilestone: async (goalId: string, m: MilestoneInput) =>
    toMilestone(await request('POST', `/goals/${goalId}/milestones`, { title: m.title.trim(), targetDate: m.targetDate || null, completed: Boolean(m.completed), sortOrder: m.sortOrder ?? 0 })),
  updateMilestone: async (goalId: string, milestoneId: string, m: MilestoneInput) =>
    toMilestone(await request('PUT', `/goals/${goalId}/milestones/${milestoneId}`, { title: m.title.trim(), targetDate: m.targetDate || null, completed: Boolean(m.completed), sortOrder: m.sortOrder ?? 0 })),
  deleteMilestone: (goalId: string, milestoneId: string) => request<void>('DELETE', `/goals/${goalId}/milestones/${milestoneId}`),
  addDependency: async (goalId: string, dependsOnGoalId: string) =>
    toDependency(await request('POST', `/goals/${goalId}/dependencies`, { dependsOnGoalId })),
  removeDependency: (goalId: string, dependencyId: string) => request<void>('DELETE', `/goals/${goalId}/dependencies/${dependencyId}`),

  // ScheduleEventController
  events: async () => ((await request<any[]>('GET', '/schedule-events')) ?? []).map(toEvent),
  createEvent: async (e: ScheduleEventInput) => toEvent(await request('POST', '/schedule-events', eventBody(e))),
  updateEvent: async (id: string, e: ScheduleEventInput) => toEvent(await request('PUT', `/schedule-events/${id}`, eventBody(e))),
  deleteEvent: (id: string) => request<void>('DELETE', `/schedule-events/${id}`),

  // IncomeController / ExpenseController
  entries: async (kind: EntryKind) => ((await request<any[]>('GET', entryPath(kind))) ?? []).map(toEntry),
  createEntry: async (kind: EntryKind, e: BudgetEntryInput) => toEntry(await request('POST', entryPath(kind), entryBody(e))),
  updateEntry: async (kind: EntryKind, id: string, e: BudgetEntryInput) =>
    toEntry(await request('PUT', `${entryPath(kind)}/${id}`, entryBody(e))),
  deleteEntry: (kind: EntryKind, id: string) => request<void>('DELETE', `${entryPath(kind)}/${id}`),

  // BudgetController
  budgetSummary: async (): Promise<BudgetSummary> => {
    const r: any = await request('GET', '/budget/summary');
    return {
      totalMonthlyIncome: num(r.totalMonthlyIncome),
      totalMonthlyExpenses: num(r.totalMonthlyExpenses),
      remainingMonthlyBalance: num(r.remainingMonthlyBalance),
      incomeEntriesCount: num(r.incomeEntriesCount),
      expenseEntriesCount: num(r.expenseEntriesCount),
      savingsTarget: r.savingsTarget !== undefined ? num(r.savingsTarget) : undefined,
      budgetUtilizationPercent: r.budgetUtilizationPercent !== undefined ? num(r.budgetUtilizationPercent) : undefined,
      expenseCategories: Array.isArray(r.expenseCategories) ? r.expenseCategories.map((c: any) => ({ category: c.category, monthlyAmount: num(c.monthlyAmount), sharePercent: num(c.sharePercent) })) : undefined,
      incomeCategories: Array.isArray(r.incomeCategories) ? r.incomeCategories.map((c: any) => ({ category: c.category, monthlyAmount: num(c.monthlyAmount), sharePercent: num(c.sharePercent) })) : undefined,
      monthlyTrends: Array.isArray(r.monthlyTrends) ? r.monthlyTrends.map((p: any) => ({ period: String(p.period), income: num(p.income), expenses: num(p.expenses), balance: num(p.balance) })) : undefined,
      source: 'server',
    };
  },

  // WhatIfScenarioController.evaluate: the single authoritative source of weekly time, money metrics, conflicts
  // and scenario results in personal mode. An empty request evaluates the stored plan (baseline).
  // POST /conflicts/detect remains on the server for compatibility but is no longer used by this client.
  evaluate: async (req: EvaluateRequest = {}, signal?: AbortSignal): Promise<ScenarioEvaluation> =>
    toEvaluation(await request('POST', '/scenarios/evaluate', evaluateBody(req), false, signal)),

  // WhatIfScenarioController
  scenarios: async () => ((await request<any[]>('GET', '/scenarios')) ?? []).map(toScenario),
  getScenario: async (id: string) => toScenario(await request('GET', `/scenarios/${id}`)),
  // Create / update save the name and every value in ONE request (one server transaction). The response is the saved
  // scenario, so no follow-up read is needed. A rejected value or a taken name (409 SCENARIO_NAME_TAKEN) saves nothing.
  createScenario: async (name: string, values: ScenarioValues = {}) => toScenario(await request('POST', '/scenarios', scenarioBody(name, values))),
  updateScenario: async (id: string, name: string, values: ScenarioValues = {}) => toScenario(await request('PUT', `/scenarios/${id}`, scenarioBody(name, values))),
  deleteScenario: (id: string) => request<void>('DELETE', `/scenarios/${id}`),

  // AssistantController
  assistantStatus: () => request<{ providerConfigured: boolean; providerName: string; model: string; deterministicEngineActive: boolean; message: string }>('GET', '/assistant/status'),
  assistantInterpret: (message: string) => request<any>('POST', '/assistant/interpret', { message }),

  // UserController account deletion
  deleteAccount: (b: { currentPassword: string; confirmation: string }) =>
    request<{ message: string }>('POST', '/users/me/delete', b),
};

/** The shared request function (session cookie, CSRF, RFC 9457 errors) for the Agent API client in `agent.ts`. */
export const apiRequest = request;
