import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { api, errorMessage } from '@/lib/api';
import {
  clientBudgetSummary,
  evaluateScenarioLocal,
  UNAVAILABLE_BUDGET,
  type Baseline,
  type Capacity,
  type PlanInputs,
} from '@/lib/calc';
import { clearDemo, demoId, demoSeed, loadDemo, saveDemo, type DemoData } from '@/lib/demo';
import { setDisplayCurrency, todayISO } from '@/lib/format';
import { derivePlanView, schedulePlanRequest, type ConflictState, type PlanState } from '@/lib/plan';
import { clearDemoAssistantMemory, clearPersonalAssistantMemory } from '@/state/assistantMemory';
import type {
  BudgetEntry,
  BudgetEntryInput,
  BudgetSummary,
  EntryKind,
  Goal,
  GoalDependency,
  GoalInput,
  Milestone,
  MilestoneInput,
  Mode,
  Preferences,
  Profile,
  Scenario,
  ScenarioEvaluation,
  ScenarioValues,
  ScheduleEvent,
  ScheduleEventInput,
} from '@/lib/types';
import type { AccountSummary } from '@/lib/types';

export type { ConflictState } from '@/lib/plan';

export type Section = 'profile' | 'preferences' | 'goals' | 'events' | 'budget' | 'scenarios';

export interface WorkspaceCtx {
  mode: Mode;
  status: 'loading' | 'ready' | 'error';
  loadError?: string;
  sectionErrors: Partial<Record<Section, string>>;
  profile: Profile;
  preferences: Preferences;
  goals: Goal[];
  events: ScheduleEvent[];
  income: BudgetEntry[];
  expenses: BudgetEntry[];
  scenarios: Scenario[];
  budget: BudgetSummary;
  /** Weekly time. Personal mode: backend result only (see lib/plan.ts). Demo: calculated in this browser. */
  capacity: Capacity;
  /** The five What If inputs of the stored plan, taken from the same result as `capacity` and `conflicts`. */
  baseline: Baseline;
  conflicts: ConflictState;
  /** Latest baseline evaluation (status, metrics, conflicts). Metrics are exact to two decimals. */
  plan: PlanState;
  reload: () => Promise<void>;
  /** Re-reads the account's data in the background (no loading screen). The demo workspace has nothing to re-read. */
  refresh: () => Promise<void>;
  refreshConflicts: () => void;
  createGoal: (input: GoalInput) => Promise<Goal>;
  updateGoal: (id: string, input: GoalInput) => Promise<Goal>;
  deleteGoal: (id: string) => Promise<void>;
  createMilestone: (goalId: string, input: MilestoneInput) => Promise<Milestone>;
  updateMilestone: (goalId: string, milestoneId: string, input: MilestoneInput) => Promise<Milestone>;
  deleteMilestone: (goalId: string, milestoneId: string) => Promise<void>;
  addDependency: (goalId: string, dependsOnGoalId: string) => Promise<GoalDependency>;
  removeDependency: (goalId: string, dependencyId: string) => Promise<void>;
  createEvent: (input: ScheduleEventInput) => Promise<ScheduleEvent>;
  updateEvent: (id: string, input: ScheduleEventInput) => Promise<ScheduleEvent>;
  deleteEvent: (id: string) => Promise<void>;
  createEntry: (kind: EntryKind, input: BudgetEntryInput) => Promise<BudgetEntry>;
  updateEntry: (kind: EntryKind, id: string, input: BudgetEntryInput) => Promise<BudgetEntry>;
  deleteEntry: (kind: EntryKind, id: string) => Promise<void>;
  saveProfile: (input: { fullName: string; planningFocus: string }) => Promise<Profile>;
  savePreferences: (input: Preferences) => Promise<Preferences>;
  saveScenario: (input: { id?: string; name: string; values: ScenarioValues }) => Promise<Scenario>;
  deleteScenario: (id: string) => Promise<void>;
  /** Evaluates a what-if against the stored plan: the backend in personal mode, the demo engine in demo mode. */
  evaluate: (modifications: ScenarioValues, signal?: AbortSignal) => Promise<ScenarioEvaluation>;
  resetDemo: () => void;
}

const Ctx = createContext<WorkspaceCtx | null>(null);

const DEFAULT_PREFS: Preferences = { theme: 'light', language: 'English', notificationsEnabled: true, weeklyCapacityHours: 40, savingsTarget: 0, currencyCode: null };

interface Data {
  profile: Profile;
  preferences: Preferences;
  goals: Goal[];
  events: ScheduleEvent[];
  income: BudgetEntry[];
  expenses: BudgetEntry[];
  scenarios: Scenario[];
  serverBudget?: BudgetSummary;
}

function emptyData(account?: AccountSummary): Data {
  return {
    profile: { email: account?.email ?? '', fullName: account?.fullName ?? '', planningFocus: '', userId: account?.userId },
    preferences: DEFAULT_PREFS,
    goals: [],
    events: [],
    income: [],
    expenses: [],
    scenarios: [],
  };
}

const delay = <T,>(value: T) => new Promise<T>((resolve) => setTimeout(() => resolve(value), 120));

export function WorkspaceProvider({ mode, account, children }: { mode: Mode; account?: AccountSummary; children: ReactNode }) {
  const isDemo = mode === 'demo';
  const [status, setStatus] = useState<WorkspaceCtx['status']>(isDemo ? 'ready' : 'loading');
  const [loadError, setLoadError] = useState<string>();
  const [sectionErrors, setSectionErrors] = useState<WorkspaceCtx['sectionErrors']>({});
  const [data, setData] = useState<Data>(() => (isDemo ? (({ schemaVersion, ...rest }: DemoData) => rest)(loadDemo()) : emptyData(account)));
  const [serverPlan, setServerPlan] = useState<PlanState>({ status: 'loading' });
  const [conflictNonce, setConflictNonce] = useState(0);
  // Bumped after every successful income / expense change. The plan is recalculated by the server from its own
  // data, so it must refresh whether or not the separate budget-summary refresh succeeds.
  const [budgetVersion, setBudgetVersion] = useState(0);

  // Persist demo data only. Personal data is never written to localStorage.
  useEffect(() => {
    if (!isDemo) return;
    const { serverBudget: _ignored, ...rest } = data;
    saveDemo({ schemaVersion: 2, ...rest });
  }, [data, isDemo]);

  // `silent` re-reads the server's data without replacing the page with a loading screen (used after the Agent saved
  // something, so the conversation on screen is not thrown away). A failed silent refresh changes nothing.
  const loadPersonal = useCallback(async (silent = false) => {
    if (!silent) {
      setStatus('loading');
      setLoadError(undefined);
    }
    const results = await Promise.allSettled([
      api.profile(),
      api.preferences(),
      api.goals(),
      api.events(),
      api.entries('income'),
      api.entries('expense'),
      api.budgetSummary(),
      api.scenarios(),
    ]);
    const [profile, prefs, goals, events, income, expenses, summary, scenarios] = results;
    if (results.every((r) => r.status === 'rejected')) {
      if (silent) return;
      setLoadError(errorMessage((results[0] as PromiseRejectedResult).reason, 'Unable to load your workspace.'));
      setStatus('error');
      return;
    }
    const errs: WorkspaceCtx['sectionErrors'] = {};
    const val = <T,>(r: PromiseSettledResult<T>, section: Section, fallback: T): T => {
      if (r.status === 'fulfilled') return r.value;
      errs[section] = errorMessage(r.reason);
      return fallback;
    };
    setData((prev) => ({
      profile: val(profile, 'profile', prev.profile),
      preferences: val(prefs, 'preferences', prev.preferences),
      goals: val(goals, 'goals', []),
      events: val(events, 'events', []),
      income: val(income, 'budget', []),
      expenses: val(expenses, 'budget', []),
      serverBudget: val(summary, 'budget', undefined as BudgetSummary | undefined),
      scenarios: val(scenarios, 'scenarios', []),
    }));
    setSectionErrors(errs);
    setStatus('ready');
    if (silent) setBudgetVersion((v) => v + 1);
  }, []);

  useEffect(() => {
    if (!isDemo) void loadPersonal();
  }, [isDemo, loadPersonal]);

  // Leaving a personal workspace (sign-out, or another user signing in) forgets its assistant conversation.
  useEffect(() => {
    if (isDemo) return;
    return () => clearPersonalAssistantMemory();
  }, [isDemo]);

  // Apply theme preference to the document.
  useEffect(() => {
    document.documentElement.classList.toggle('dark', data.preferences.theme === 'dark');
  }, [data.preferences.theme]);
  useEffect(() => () => document.documentElement.classList.remove('dark'), []);

  // The account's currency is the default for every amount shown in this workspace. It is a label, never a conversion.
  // Set during render (not in an effect) so the very first paint already uses it; cleared when the workspace closes.
  setDisplayCurrency(data.preferences.currencyCode);
  useEffect(() => () => setDisplayCurrency(null), []);

  // Demo: totals come from the offline engine. Personal: only the server's summary; when it could not be loaded the
  // placeholder says so (source 'unavailable') instead of presenting browser-computed totals as if they were results.
  const clientBudget = useMemo(() => clientBudgetSummary(data.income, data.expenses), [data.income, data.expenses]);
  const budget = isDemo ? clientBudget : data.serverBudget ?? UNAVAILABLE_BUDGET;

  // Inputs for the demo engine, and the money / capacity inputs shown while a personal result is pending.
  const localInputs: PlanInputs = useMemo(
    () => ({
      weeklyCapacityHours: data.preferences.weeklyCapacityHours,
      savingsTarget: data.preferences.savingsTarget,
      monthlyIncome: budget.totalMonthlyIncome,
      monthlyExpenses: budget.totalMonthlyExpenses,
      goals: data.goals,
      events: data.events,
    }),
    [data.preferences.weeklyCapacityHours, data.preferences.savingsTarget, budget, data.goals, data.events],
  );

  // Personal mode: the backend is the only source of weekly time, conflicts and What If numbers. One debounced
  // request per burst of edits; a superseded request is aborted and its response ignored (lib/plan.ts).
  useEffect(() => {
    if (isDemo || status !== 'ready') return;
    return schedulePlanRequest({
      delayMs: 250,
      load: (signal) => api.evaluate({ analysisDate: todayISO() }, signal),
      onLoading: () => setServerPlan((p) => ({ status: 'loading', evaluation: p.evaluation })),
      onReady: (evaluation) => setServerPlan({ status: 'ready', evaluation, checkedAt: new Date() }),
      onError: (message) => setServerPlan({ status: 'error', error: message }),
      describeError: errorMessage,
    });
    // Only the inputs the server calculation reads. Theme, language and notification changes must not trigger it.
  }, [isDemo, status, data.goals, data.events, budgetVersion, data.preferences.weeklyCapacityHours, data.preferences.savingsTarget, conflictNonce]);

  const view = useMemo(
    () => derivePlanView({ isDemo, plan: serverPlan, local: localInputs }),
    // conflictNonce re-runs the demo engine when the user presses "Re-run detection"
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [isDemo, serverPlan, localInputs, conflictNonce],
  );
  const { capacity, baseline } = view;

  const refreshServerBudget = useCallback(async () => {
    try {
      const summary = await api.budgetSummary();
      setData((d) => ({ ...d, serverBudget: summary }));
      setSectionErrors((e) => ({ ...e, budget: undefined }));
    } catch (e) {
      setSectionErrors((s) => ({ ...s, budget: errorMessage(e) }));
    }
  }, []);

  /* ---------- mutations ---------- */

  const createGoal = useCallback(async (input: GoalInput) => {
    const goal = isDemo ? await delay({ ...input, id: demoId('g'), createdAt: new Date().toISOString() }) : await api.createGoal(input);
    setData((d) => ({ ...d, goals: [...d.goals, goal] }));
    return goal;
  }, [isDemo]);

  const updateGoal = useCallback(async (id: string, input: GoalInput) => {
    const goal = isDemo ? await delay({ ...input, id, updatedAt: new Date().toISOString() }) : await api.updateGoal(id, input);
    setData((d) => ({ ...d, goals: d.goals.map((g) => (g.id === id ? { ...g, ...goal } : g)) }));
    return goal;
  }, [isDemo]);

  const deleteGoal = useCallback(async (id: string) => {
    if (isDemo) await delay(null);
    else await api.deleteGoal(id);
    setData((d) => ({
      ...d,
      goals: d.goals
        .filter((g) => g.id !== id)
        .map((g) => ({ ...g, dependencies: (g.dependencies ?? []).filter((dep) => dep.dependsOnGoalId !== id) })),
    }));
  }, [isDemo]);

  const recomputeDemoGoalFromMilestones = (goal: Goal, milestones: Milestone[]): Goal => {
    if (!milestones.length) return { ...goal, milestones };
    const done = milestones.filter((m) => m.completed).length;
    const pct = Math.round((done * 100) / milestones.length);
    const status = done === milestones.length ? 'COMPLETED' : goal.status === 'PLANNING' && done > 0 ? 'IN_PROGRESS' : goal.status === 'COMPLETED' && done < milestones.length ? 'IN_PROGRESS' : goal.status;
    return { ...goal, milestones, progressPercent: pct, status };
  };

  const createMilestone = useCallback(async (goalId: string, input: MilestoneInput) => {
    if (isDemo) {
      const m: Milestone = await delay({ id: demoId('ms'), goalId, title: input.title.trim(), targetDate: input.targetDate, completed: Boolean(input.completed), sortOrder: input.sortOrder ?? 0 });
      setData((d) => ({
        ...d,
        goals: d.goals.map((g) => (g.id === goalId ? recomputeDemoGoalFromMilestones(g, [...(g.milestones ?? []), m]) : g)),
      }));
      return m;
    }
    const m = await api.createMilestone(goalId, input);
    const freshGoals = await api.goals();
    setData((d) => ({ ...d, goals: freshGoals }));
    return m;
  }, [isDemo]);

  const updateMilestone = useCallback(async (goalId: string, milestoneId: string, input: MilestoneInput) => {
    if (isDemo) {
      const m: Milestone = await delay({ id: milestoneId, goalId, title: input.title.trim(), targetDate: input.targetDate, completed: Boolean(input.completed), sortOrder: input.sortOrder ?? 0 });
      setData((d) => ({
        ...d,
        goals: d.goals.map((g) => (g.id === goalId ? recomputeDemoGoalFromMilestones(g, (g.milestones ?? []).map((x) => (x.id === milestoneId ? m : x))) : g)),
      }));
      return m;
    }
    const m = await api.updateMilestone(goalId, milestoneId, input);
    const freshGoals = await api.goals();
    setData((d) => ({ ...d, goals: freshGoals }));
    return m;
  }, [isDemo]);

  const deleteMilestone = useCallback(async (goalId: string, milestoneId: string) => {
    if (isDemo) {
      await delay(null);
      setData((d) => ({
        ...d,
        goals: d.goals.map((g) => (g.id === goalId ? recomputeDemoGoalFromMilestones(g, (g.milestones ?? []).filter((x) => x.id !== milestoneId)) : g)),
      }));
      return;
    }
    await api.deleteMilestone(goalId, milestoneId);
    const freshGoals = await api.goals();
    setData((d) => ({ ...d, goals: freshGoals }));
  }, [isDemo]);

  const addDependency = useCallback(async (goalId: string, dependsOnGoalId: string) => {
    if (isDemo) {
      if (goalId === dependsOnGoalId) throw new Error('A goal cannot depend on itself.');
      const target = data.goals.find((g) => g.id === dependsOnGoalId);
      const source = data.goals.find((g) => g.id === goalId);
      if (!target || !source) throw new Error('Goal not found.');
      if ((source.dependencies ?? []).some((d) => d.dependsOnGoalId === dependsOnGoalId)) throw new Error('This dependency already exists.');
      // Cycle check (BFS from dependsOnGoalId)
      const queue = [dependsOnGoalId];
      const seen = new Set<string>(queue);
      while (queue.length) {
        const cur = queue.shift()!;
        if (cur === goalId) throw new Error('Adding this dependency would create a circular goal dependency.');
        const g = data.goals.find((x) => x.id === cur);
        for (const dep of g?.dependencies ?? []) {
          if (!seen.has(dep.dependsOnGoalId)) {
            seen.add(dep.dependsOnGoalId);
            queue.push(dep.dependsOnGoalId);
          }
        }
      }
      const dep: GoalDependency = await delay({
        id: demoId('dep'),
        goalId,
        dependsOnGoalId,
        dependsOnTitle: target.title,
        dependsOnStatus: target.status,
        dependsOnTargetDate: target.targetDate,
      });
      setData((d) => ({
        ...d,
        goals: d.goals.map((g) => (g.id === goalId ? { ...g, dependencies: [...(g.dependencies ?? []), dep] } : g)),
      }));
      return dep;
    }
    const dep = await api.addDependency(goalId, dependsOnGoalId);
    const freshGoals = await api.goals();
    setData((d) => ({ ...d, goals: freshGoals }));
    return dep;
  }, [isDemo, data.goals]);

  const removeDependency = useCallback(async (goalId: string, dependencyId: string) => {
    if (isDemo) {
      await delay(null);
      setData((d) => ({
        ...d,
        goals: d.goals.map((g) => (g.id === goalId ? { ...g, dependencies: (g.dependencies ?? []).filter((dep) => dep.id !== dependencyId) } : g)),
      }));
      return;
    }
    await api.removeDependency(goalId, dependencyId);
    const freshGoals = await api.goals();
    setData((d) => ({ ...d, goals: freshGoals }));
  }, [isDemo]);

  const createEvent = useCallback(async (input: ScheduleEventInput) => {
    const ev = isDemo ? await delay({ ...input, id: demoId('c') }) : await api.createEvent(input);
    setData((d) => ({ ...d, events: [...d.events, ev] }));
    return ev;
  }, [isDemo]);

  const updateEvent = useCallback(async (id: string, input: ScheduleEventInput) => {
    const ev = isDemo ? await delay({ ...input, id }) : await api.updateEvent(id, input);
    setData((d) => ({ ...d, events: d.events.map((e) => (e.id === id ? ev : e)) }));
    return ev;
  }, [isDemo]);

  const deleteEvent = useCallback(async (id: string) => {
    if (isDemo) await delay(null);
    else await api.deleteEvent(id);
    setData((d) => ({ ...d, events: d.events.filter((e) => e.id !== id) }));
  }, [isDemo]);

  const listKey = (kind: EntryKind) => (kind === 'income' ? 'income' : 'expenses') as 'income' | 'expenses';

  const createEntry = useCallback(async (kind: EntryKind, input: BudgetEntryInput) => {
    const entry = isDemo ? await delay({ ...input, id: demoId(kind[0]) }) : await api.createEntry(kind, input);
    setData((d) => ({ ...d, [listKey(kind)]: [...d[listKey(kind)], entry] }));
    if (!isDemo) {
      setBudgetVersion((v) => v + 1);
      void refreshServerBudget();
    }
    return entry;
  }, [isDemo, refreshServerBudget]);

  const updateEntry = useCallback(async (kind: EntryKind, id: string, input: BudgetEntryInput) => {
    const entry = isDemo ? await delay({ ...input, id }) : await api.updateEntry(kind, id, input);
    setData((d) => ({ ...d, [listKey(kind)]: d[listKey(kind)].map((e) => (e.id === id ? entry : e)) }));
    if (!isDemo) {
      setBudgetVersion((v) => v + 1);
      void refreshServerBudget();
    }
    return entry;
  }, [isDemo, refreshServerBudget]);

  const deleteEntry = useCallback(async (kind: EntryKind, id: string) => {
    if (isDemo) await delay(null);
    else await api.deleteEntry(kind, id);
    setData((d) => ({ ...d, [listKey(kind)]: d[listKey(kind)].filter((e) => e.id !== id) }));
    if (!isDemo) {
      setBudgetVersion((v) => v + 1);
      void refreshServerBudget();
    }
  }, [isDemo, refreshServerBudget]);

  const saveProfile = useCallback(async (input: { fullName: string; planningFocus: string }) => {
    const profile = isDemo
      ? await delay({ ...data.profile, fullName: input.fullName.trim(), planningFocus: input.planningFocus })
      : await api.updateProfile(input);
    setData((d) => ({ ...d, profile }));
    setSectionErrors((e) => ({ ...e, profile: undefined }));
    return profile;
  }, [isDemo, data.profile]);

  const savePreferences = useCallback(async (input: Preferences) => {
    const prefs = isDemo ? await delay(input) : await api.updatePreferences(input);
    setData((d) => ({ ...d, preferences: prefs }));
    setSectionErrors((e) => ({ ...e, preferences: undefined }));
    return prefs;
  }, [isDemo]);

  const saveScenario = useCallback(
    async ({ id, name, values }: { id?: string; name: string; values: ScenarioValues }) => {
      if (isDemo) {
        const now = new Date().toISOString();
        const existing = data.scenarios.find((s) => s.id === id);
        const scenario: Scenario = existing
          ? { ...existing, name: name.trim(), modifications: { ...values }, updatedAt: now }
          : { id: demoId('s'), name: name.trim(), modifications: { ...values }, createdAt: now, updatedAt: now };
        await delay(null);
        setData((d) => ({ ...d, scenarios: existing ? d.scenarios.map((s) => (s.id === scenario.id ? scenario : s)) : [scenario, ...d.scenarios] }));
        return scenario;
      }
      // Backend: ONE request saves the name and every value in one transaction. If the server rejects any part
      // (a value out of range, a name already in use) nothing is stored, so a retry always starts from a clean state.
      const existing = data.scenarios.find((s) => s.id === id);
      const fresh = existing ? await api.updateScenario(existing.id, name, values) : await api.createScenario(name, values);
      setData((d) => ({
        ...d,
        scenarios: existing ? d.scenarios.map((s) => (s.id === fresh.id ? fresh : s)) : [fresh, ...d.scenarios],
      }));
      return fresh;
    },
    [isDemo, data.scenarios],
  );

  const deleteScenario = useCallback(async (id: string) => {
    if (isDemo) await delay(null);
    else await api.deleteScenario(id);
    setData((d) => ({ ...d, scenarios: d.scenarios.filter((s) => s.id !== id) }));
  }, [isDemo]);

  const evaluate = useCallback(
    async (modifications: ScenarioValues, signal?: AbortSignal) => {
      if (!isDemo) return api.evaluate({ modifications, analysisDate: todayISO() }, signal);
      await delay(null);
      return evaluateScenarioLocal({ ...localInputs, analysisDate: todayISO() }, modifications);
    },
    [isDemo, localInputs],
  );

  const resetDemo = useCallback(() => {
    if (!isDemo) return;
    clearDemo();
    clearDemoAssistantMemory();
    const { schemaVersion: _v, ...seed } = demoSeed();
    setData((d) => ({ ...seed, preferences: { ...seed.preferences, theme: d.preferences.theme } }));
  }, [isDemo]);

  const refreshConflicts = useCallback(() => setConflictNonce((n) => n + 1), []);

  const value: WorkspaceCtx = {
    mode,
    status,
    loadError,
    sectionErrors,
    ...data,
    budget,
    capacity,
    baseline,
    conflicts: view.conflicts,
    plan: view.plan,
    reload: isDemo ? async () => undefined : () => loadPersonal(),
    refresh: isDemo ? async () => undefined : () => loadPersonal(true),
    refreshConflicts,
    createGoal,
    updateGoal,
    deleteGoal,
    createMilestone,
    updateMilestone,
    deleteMilestone,
    addDependency,
    removeDependency,
    createEvent,
    updateEvent,
    deleteEvent,
    createEntry,
    updateEntry,
    deleteEntry,
    saveProfile,
    savePreferences,
    saveScenario,
    deleteScenario,
    evaluate,
    resetDemo,
  };

  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useWorkspace() {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error('useWorkspace must be used inside WorkspaceProvider');
  return ctx;
}
