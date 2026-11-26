// Domain types mirror the Spring Boot DTOs (backend/src/main/java/.../dto) and the
// CHECK constraints in database/schema.sql. Do not add values the backend rejects.

export type Mode = 'demo' | 'personal';

export const PRIORITIES = ['HIGH', 'MEDIUM', 'LOW'] as const;
export type Priority = (typeof PRIORITIES)[number];

export const GOAL_STATUSES = ['PLANNING', 'IN_PROGRESS', 'ON_HOLD', 'COMPLETED'] as const;
export type GoalStatus = (typeof GOAL_STATUSES)[number];

export interface Milestone {
  id: string;
  goalId: string;
  title: string;
  targetDate?: string;
  completed: boolean;
  sortOrder: number;
  createdAt?: string;
  updatedAt?: string;
}
export interface MilestoneInput {
  title: string;
  targetDate?: string;
  completed?: boolean;
  sortOrder?: number;
}

export interface GoalDependency {
  id: string;
  goalId: string;
  dependsOnGoalId: string;
  dependsOnTitle: string;
  dependsOnStatus: GoalStatus | string;
  dependsOnTargetDate?: string;
  createdAt?: string;
}

export interface Goal {
  id: string;
  title: string;
  description: string;
  category: string;
  priority: Priority;
  /** ISO date, YYYY-MM-DD */
  targetDate: string;
  requiredWeeklyHours: number;
  estimatedBudget: number;
  status: GoalStatus;
  progressPercent: number;
  milestones?: Milestone[];
  dependencies?: GoalDependency[];
  createdAt?: string;
  updatedAt?: string;
}
export type GoalInput = Omit<Goal, 'id' | 'milestones' | 'dependencies' | 'createdAt' | 'updatedAt'>;

export const RECURRENCES = ['WEEKLY', 'BIWEEKLY', 'MONTHLY', 'ONCE'] as const;
export type Recurrence = (typeof RECURRENCES)[number];
export const EVENT_TYPES = ['FIXED', 'FLEXIBLE'] as const;
export type EventType = (typeof EVENT_TYPES)[number];

export const EVENT_STATUSES = ['SCHEDULED', 'COMPLETED', 'CANCELLED'] as const;
export type EventStatus = (typeof EVENT_STATUSES)[number];

export interface ScheduleEvent {
  id: string;
  title: string;
  /** 0 = Sunday … 6 = Saturday (schema.sql schedule_events_day_chk) */
  dayOfWeek: number;
  /** HH:mm */
  startTime: string;
  /** 15 – 1440 */
  durationMinutes: number;
  recurrence: Recurrence;
  eventType: EventType;
  category: string;
  eventDate?: string;
  priority?: Priority;
  status?: EventStatus;
  createdAt?: string;
  updatedAt?: string;
}
export type ScheduleEventInput = Omit<ScheduleEvent, 'id' | 'createdAt' | 'updatedAt'>;

export const FREQUENCIES = ['MONTHLY', 'WEEKLY'] as const;
export type Frequency = (typeof FREQUENCIES)[number];
export type EntryKind = 'income' | 'expense';

export interface BudgetEntry {
  id: string;
  title: string;
  amount: number;
  frequency: Frequency;
  category: string;
  entryDate?: string;
  createdAt?: string;
  updatedAt?: string;
}
export type BudgetEntryInput = Omit<BudgetEntry, 'id' | 'createdAt' | 'updatedAt'>;

export interface CategoryBreakdownItem {
  category: string;
  monthlyAmount: number;
  sharePercent: number;
}
export interface MonthlyTrendPoint {
  period: string;
  income: number;
  expenses: number;
  balance: number;
}

export interface BudgetSummary {
  totalMonthlyIncome: number;
  totalMonthlyExpenses: number;
  remainingMonthlyBalance: number;
  incomeEntriesCount: number;
  expenseEntriesCount: number;
  savingsTarget?: number;
  budgetUtilizationPercent?: number;
  expenseCategories?: CategoryBreakdownItem[];
  incomeCategories?: CategoryBreakdownItem[];
  monthlyTrends?: MonthlyTrendPoint[];
  /**
   * server = GET /budget/summary; client = calculated in the browser (demo workspace only);
   * unavailable = personal mode and the server summary could not be loaded. The numbers are then placeholders
   * (all zero) and must be shown as "unavailable", never as results.
   */
  source: 'server' | 'client' | 'unavailable';
}

export interface Profile {
  userId?: string;
  email: string;
  fullName: string;
  planningFocus: string;
  createdAt?: string;
}

export const THEMES = ['light', 'dark'] as const;
export type Theme = (typeof THEMES)[number];
export const LANGUAGES = ['English'] as const;
export type Language = (typeof LANGUAGES)[number];

export interface Preferences {
  theme: Theme;
  language: Language;
  notificationsEnabled: boolean;
  weeklyCapacityHours: number;
  savingsTarget: number;
  /** ISO 4217 code of the account's amounts; null or absent = not chosen (amounts are shown without a currency). */
  currencyCode?: string | null;
}

export const SCENARIO_FIELDS = [
  'AVAILABLE_WEEKLY_HOURS',
  'REQUIRED_GOAL_HOURS',
  'MONTHLY_INCOME',
  'MONTHLY_EXPENSES',
  'SAVINGS_TARGET',
] as const;
export type ScenarioField = (typeof SCENARIO_FIELDS)[number];
export type ScenarioValues = Partial<Record<ScenarioField, number>>;

export interface Scenario {
  id: string;
  name: string;
  modifications: ScenarioValues;
  createdAt?: string;
  updatedAt?: string;
}

export type ConflictSeverity = 'HIGH' | 'MEDIUM' | 'LOW';
export type ConflictType =
  | 'TIME_DEFICIT'
  | 'COMPETING_PRIORITIES'
  | 'BUDGET_CONSTRAINT'
  | 'GOAL_BUDGET_EXCEEDS_AVAILABLE'
  | 'PAST_DEADLINE'
  | 'GOAL_DEPENDENCY'
  | 'SCHEDULE_OVERLAP';

export interface Conflict {
  id: string;
  type: ConflictType | string;
  title: string;
  severity: ConflictSeverity | string;
  explanation: string;
  /** e.g. "goals", "schedule", "goal:<id>", "schedule:<id>" */
  affectedItems: string[];
  relevantDates?: string[];
  suggestedSolution: string;
}

/**
 * Planning figures for one plan variant, as computed by the backend PlanningCalculator (personal mode) or by the
 * demo engine in calc.ts. All hours and money are exact to two decimals.
 * `weeklyCapacityHours`, `committedWeeklyHours`, `highPriorityRequiredHours` and `activeGoalBudget` always come
 * from the stored plan; a scenario only overrides available hours, required hours, income, expenses and savings.
 */
export interface PlanMetrics {
  weeklyCapacityHours: number;
  committedWeeklyHours: number;
  availableWeeklyHours: number;
  requiredGoalHours: number;
  /** available − required; negative means a weekly time deficit */
  weeklyTimeBalance: number;
  highPriorityRequiredHours: number;
  monthlyIncome: number;
  monthlyExpenses: number;
  monthlyBalance: number;
  savingsTarget: number;
  /** monthlyBalance − savingsTarget; negative means the savings target is not met */
  savingsGap: number;
  activeGoalBudget: number;
  conflictCount: number;
}

export interface PlanDeltas {
  availableWeeklyHours: number;
  requiredGoalHours: number;
  weeklyTimeBalance: number;
  monthlyIncome: number;
  monthlyExpenses: number;
  monthlyBalance: number;
  savingsGap: number;
  conflictCount: number;
}

/** A logically contradictory scenario input. Issues are warnings; the scenario is still evaluated. */
export interface ScenarioIssue {
  code: 'SCENARIO_AVAILABLE_EXCEEDS_CAPACITY' | 'SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY' | string;
  severity: 'WARNING' | string;
  fields: string[];
  message: string;
}

/** Result of POST /api/v1/scenarios/evaluate (server) or evaluateScenarioLocal (demo workspace). */
export interface ScenarioEvaluation {
  analysisDate: string;
  baseline: PlanMetrics;
  scenario: PlanMetrics;
  deltas: PlanDeltas;
  baselineConflicts: Conflict[];
  scenarioConflicts: Conflict[];
  resolvedConflicts: Conflict[];
  addedConflicts: Conflict[];
  issues: ScenarioIssue[];
  /** server = calculated by the backend; client = calculated in this browser (demo workspace only) */
  source: 'server' | 'client';
}

/** Body of POST /api/v1/scenarios/evaluate. An empty request evaluates the stored plan (baseline). */
export interface EvaluateRequest {
  modifications?: ScenarioValues;
  analysisDate?: string;
}

export interface AccountSummary {
  userId: string;
  email: string;
  fullName: string;
}

export interface SecurityQuestion {
  id: string;
  text: string;
}

export interface SecurityQuestionInput {
  questionId: string;
  answer: string;
}

/** Catalog of accepted security question IDs and their display text.
 *  Must match SecurityQuestionCatalog.java on the backend. */
export const SECURITY_QUESTIONS: SecurityQuestion[] = [
  { id: 'first_school', text: 'What was the name of your first school?' },
  { id: 'favorite_teacher', text: 'What was the name of your favorite teacher?' },
  { id: 'childhood_city', text: 'What city did you grow up in?' },
  { id: 'first_job', text: 'What was the name of your first job?' },
  { id: 'favorite_book', text: 'What is your favorite book?' },
  { id: 'mother_maiden_name', text: "What is your mother's maiden name?" },
  { id: 'first_pet', text: 'What was the name of your first pet?' },
  { id: 'favorite_restaurant', text: 'What is your favorite restaurant?' },
  { id: 'childhood_friend', text: 'What is the name of your childhood best friend?' },
  { id: 'dream_job', text: 'What did you want to be when you grew up?' },
];
