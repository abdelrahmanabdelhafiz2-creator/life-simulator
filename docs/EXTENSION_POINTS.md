# Life Simulator: Extension Points

Where future features can attach to the existing code, what each point does today, and what constrains a change. Every item names a class or file that exists in the repository (verified 2026-11-08). "Proposed" items do not exist.

Format per point: **Existing component** -> current responsibility -> potential use -> constraints -> recommended approach.

## Backend

### E1. `PlanningCalculator` and its records (`service/PlanningCalculator.java`)

* **Does today**: all shared planning formulas as pure static methods over `BigDecimal` (`committedWeeklyHours`, `availableWeeklyHours`, `requiredWeeklyHours`, `highPriorityRequiredHours`, `weeklyTimeBalance`, `monthlyBalance`, `savingsGap`, `activeGoalBudget`, `isTimeDeficit`, ...), the `Inputs` record (five overridable values) and the `Snapshot` record (one consistent read of the user's plan).
* **Use for**: any new quantity that must agree everywhere: projections over time, sensitivity analysis, goal scoring, report totals.
* **Constraints**: no I/O, no Spring, no floating point; scale 2 `HALF_UP`. Every new formula needs (a) a unit test in `PlanningCalculatorTests`, (b) a vector in `plan-vectors.json` if it reaches the API, and (c) the same formula in `frontend/src/lib/calc.ts` if demo mode must show it.
* **Approach**: add new static methods here, or a sibling pure class in the same package (for example a time-stepper) that takes a `Snapshot`; do not put arithmetic in controllers, services that persist, or the frontend.

### E2. Snapshot loading and rule evaluation (`ConflictDetectionService.loadSnapshot` / `detect`)

* **Does today**: `loadSnapshot()` reads events, goals, dependencies, budget summary, capacity and savings target for the authenticated user (one transaction); `detect(snapshot, inputs, date)` applies seven rules over the in-memory snapshot and returns `ConflictResponse` objects.
* **Use for**: running the same plan under many alternative inputs without re-reading (scenario comparison, risk sampling, trajectory steps); adding new conflict rules.
* **Constraints**: a new rule needs an id, type, severity, wording, a `PlanningCalculator` predicate, a counterpart in `calc.ts` `detectRules` and `CONFLICT_META`, and vectors. The snapshot is several SQL reads, so every outermost entry method that calls `loadSnapshot()` declares `@Transactional(readOnly = true, isolation = REPEATABLE_READ)` (`ConflictDetectionService.detectConflicts`/`loadSnapshot`, `WhatIfScenarioService.evaluate`/`evaluateAdHoc`/`evaluateWithModifications`, `AssistantService.interpret`). A transaction that is already running keeps the isolation it started with, so a **new** entry method must declare it too. `SnapshotConsistencyIntegrationTests` commits a concurrent write between two reads of the snapshot and fails if the isolation is removed (checked by mutation: without it the test sees 12 h instead of 5 h).
* **Approach**: keep `detect` pure over `Snapshot`; add rule groups as private methods next to the existing four; keep the rule ids stable (the frontend links to them).

### E3. Scenario evaluation (`WhatIfScenarioService.evaluateSnapshot`, `ScenarioEvaluationResponse`)

* **Does today**: baseline and scenario from the same snapshot, deltas, resolved / added conflicts, contradiction `issues`. Stateless endpoint `POST /scenarios/evaluate`; saved variant `GET /scenarios/{id}/evaluate`.
* **Use for**: decision simulation (compare alternatives), the base of comparison reports.
* **Constraints**: the override set is **closed to five fields** and enforced in three places: `ALLOWED_FIELDS` (service), `scenario_modifications_field_chk` (database CHECK), and `SCENARIO_FIELDS` / `FIELD_META` (frontend). Adding a sixth field is a coordinated change in all three plus `Inputs`, `Metrics` and the vectors.
* **Approach**: for decisions that are more than five numbers (for example "take job B at date D"), add a **new** model next to scenarios rather than widening the CHECK constraint (see ROADMAP, capability 3).

### E4. Scenario persistence (`WhatIfScenario`, `ScenarioModification`, `WhatIfScenarioService.create/update`)

* **Does today**: named scenarios per user with up to five numeric values; atomic replace-all save under a row lock; unique name per user; cascade delete.
* **Use for**: storing alternatives, snapshots of a decision, scenario sets for comparison.
* **Constraints**: no description, no status, no version, no parent/child relation, values are numeric only. `what_if_scenarios` has no `@Version`; concurrent edits are serialized by the row lock instead.
* **Approach**: extend with new nullable columns through a numbered migration plus the same change in `schema.sql`; keep the replace-all contract.

### E5. Goal graph (`LifeGoalService`, `GoalDependency`, `GoalMilestone`)

* **Does today**: goals with priority/status/progress, milestones that drive progress, dependency edges with cycle detection (BFS under a per-user row lock).
* **Use for**: prioritisation and optimisation (topological order, critical path, resource allocation), long-term projections (milestone dates).
* **Constraints**: goals carry weekly hours and a single estimated budget, no start date, no per-period cost; `findOwned*` helpers must be used for every id lookup.
* **Approach**: read goals through the repositories inside a service method and pass them to a pure optimiser class; persist results (if any) in a new table, never by overwriting goal fields.

### E6. Budget aggregation (`BudgetService.summary`)

* **Does today**: authoritative monthly totals, category shares, monthly trends, utilization.
* **Use for**: reports, trajectories (monthly cash-flow base), risk (income / expense variability).
* **Constraints**: totals ignore entry dates (every entry counts as a monthly figure); trends bucket by entry date. A time-based projection needs an explicit rule for entries without a date or end.
* **Approach**: add read-only aggregation methods here; keep the 52/12 conversion in this class only.

### E7. Assistant seam (`AssistantService`, `AssistantController`, `lifesimulator.ai.*`)

* **Does today**: a deterministic regex/keyword parser. `AssistantResponse` already has `providerUsed`, `requiresConfirmation`, a structured `draft` (kind, fields) and a `DeterministicAnalysis`. Configuration keys `lifesimulator.ai.provider|base-url|api-key|model|timeout-seconds` exist; **only `api-key`, `provider` and `model` are read, and no outbound call exists**.
* **Use for**: a provider abstraction for the AI Reasoning Copilot: a `ReasoningProvider` interface with the deterministic parser as the default implementation and an external one behind the key.
* **Constraints**: AI output must stay a *draft the user confirms* (`requiresConfirmation = true`) and must never replace a deterministic number: every figure in an answer comes from `PlanningCalculator`. Before any real provider is added, a data-minimisation review is required (what leaves the server).
* **Approach**: introduce the interface inside `service`, keep the controller and DTOs, add contract tests with a fake provider; no change to calculation classes.

### E8. Audit trail (`AuditLogService`, `audit_logs`)

* **Does today**: writes security/account events with JSON metadata; `user_id` is set to NULL when the account is deleted.
* **Use for**: an activity trail. **Not** suitable as decision history: it is anonymised on deletion by design, has no outcome fields and no retention policy.
* **Approach**: decision history gets its own tables owned by the user with `ON DELETE CASCADE` (see ROADMAP, capability 8).

### E9. Error contract (`ApiException`, `GlobalExceptionHandler`)

* New modules throw `ApiException(status, CODE, message)`; the handler produces the RFC 9457 body with `code` and `requestId`. Framework client errors keep their status. Add the new codes to `docs/API_CONTRACTS.md`.

### E10. Executor (`ConcurrencyConfig.analysisTaskExecutor` / `analysisExecutorService`)

* **Does today**: a bounded pool (cores to 2 x cores, queue 128, caller-runs on overflow) that copies the `SecurityContext` and MDC to worker threads; used by `ConflictDetectionService.detect`.
* **Use for**: CPU-bound simulations (many samples) with a time budget.
* **Constraints**: workers must not touch the database (they run outside the caller's transaction), results must be deterministic for a given seed, and a timeout currently surfaces as a `500` (the `orTimeout(5 s)` becomes a `CompletionException`). Add explicit handling before relying on long computations.

### E11. Transactions and ownership conventions

* Services are `@Transactional` per method (`readOnly = true` for reads); controllers are not transactional; open-in-view is off. Every id lookup is owner-scoped (`CurrentUserService.requireUserId()`), a foreign id is `404`. Writers that must serialize use `PESSIMISTIC_WRITE` with an owner-scoped query (`findByIdAndOwnerIdForUpdate`).

## Database

### E12. Schema and migrations

* `database/schema.sql` creates a new database; numbered files in `database/migrations/` upgrade older ones; both must describe the same schema (verified identical on 2026-11-08, see ENGINEERING_REPORT.md). Convention for a new table: `uuid` primary key with `gen_random_uuid()`, `owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE`, `timestamptz` columns, `CHECK` constraints for enum-like columns, an index on the owner column, an entity under `entity/` (Hibernate `validate` enforces the match at start-up), a repository, and a migration file that is safe to re-run.
* `jsonb` is already used (`audit_logs.metadata`) and is the natural carrier for versioned decision snapshots.

## Frontend

### E13. API client (`frontend/src/lib/api.ts`)

* One `request()` function (CSRF, credentials, error mapping, 403 refresh-and-retry, abort support) and per-endpoint mappers; evaluation responses are validated strictly (`toEvaluation`). New endpoints follow the pattern: add the types to `lib/types.ts`, a mapper (strict if the data drives calculations), the method on `api`, and a test with a stubbed `fetch` (see `tests/api.scenario.test.ts`).

### E14. Plan lifecycle (`lib/plan.ts`: `schedulePlanRequest`, `createLatestRunner`, `derivePlanView`)

* Debounced, abortable, stale-safe request helpers with no React dependency. Reuse `createLatestRunner` for any user-triggered computation (simulation runs, report generation) and `schedulePlanRequest` for derived data that must follow edits.

### E15. Workspace context (`state/workspace.tsx`)

* The only place that owns server data. New domains add a section of state, a loader entry in `loadPersonal`, mutations, and (if they affect plan figures) a version counter that retriggers the plan request. Keep personal and demo branches side by side, as the existing mutations do.

### E16. Demo engine (`lib/calc.ts`) and golden vectors

* Anything the backend calculates and the demo must show has to exist in both, proven equal by `plan-vectors.json` read from both test suites. If a capability is **server-only** (for example AI), say so in the UI and hide it in demo mode instead of faking it.

### E17. Pages, navigation and UI kit

* Pages in `pages/`, routes in `router.tsx`, navigation in `components/shell/nav.ts`, presentational components in `components/ui` (including `charts.tsx`), domain widgets in `components/domain`. A new capability normally adds one page, one nav entry and its own components.

## Test foundation to reuse

| Asset | Use |
|---|---|
| `plan-vectors.json` + `CalculationVectorTests` + `calc.parity.test.ts` | Pin any new calculation in both tiers |
| `testsupport/TestAccounts` | Isolated, self-cleaning database-backed API tests |
| `testsupport/TestDatabaseGuard*` | Keeps every test off the protected database |
| `ArchitectureRulesTests` | Fails the build on layer violations or on a dependency on the Codegeist / Business Teams / Jira project |
| `ScenarioPersistenceIntegrationTests` | Template for an atomic, owner-isolated, replace-semantics resource |
