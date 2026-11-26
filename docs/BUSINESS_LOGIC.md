# Life Simulator: Business Logic Catalog

Verified against the code on 2026-11-08. Each rule names its single authoritative implementation, its inputs and outputs, where it is validated and which tests protect it. "Backend" paths are under `backend/src/main/java/com/novaris/lifesimulator/`, tests under `backend/src/test/java/com/novaris/lifesimulator/`, frontend paths under `frontend/`.

## 0. Conventions that apply to every rule

| Convention | Rule |
|---|---|
| Number type | `BigDecimal` everywhere on the backend. No `float`, `double`, `Float`, `Double`, `intValue()` or `FLOOR` on business values. |
| Published precision | Scale 2, `RoundingMode.HALF_UP`. Hours and money are compared exactly with `compareTo`; there is no epsilon. |
| Weekly -> monthly money | x 52/12, **rounded per entry**, then summed. Only `service/BudgetService.java` does this conversion. |
| Recurrence -> weekly hours | WEEKLY 1, BIWEEKLY 1/2, MONTHLY 12/52 (at scale 10), ONCE 0, null or unknown 1. |
| Hard bounds | Weekly hours at most 168; goal/scenario hours at most 9999.99; money at most 9999999999.99. |
| Frontend arithmetic | Display formatting only (`lib/format.ts`), plus the **demo-workspace engine** `lib/calc.ts`, which works in integer hundredths and must equal the backend (golden vectors, section 9). |

## 1. Weekly time

**Authoritative implementation**: `service/PlanningCalculator.java`. Used by `ConflictDetectionService`, `WhatIfScenarioService`, `AssistantService`.
**Demo mirror**: `frontend/src/lib/calc.ts` (`capacityOf`, `weeklyHours`, `committedHundredths`).

| Quantity | Definition | Notes |
|---|---|---|
| `committed` | Sum over events whose status is not `CANCELLED` of `durationMinutes / 60 x recurrence factor` | `COMPLETED` events still count. |
| `available` | `max(0, capacity - committed)` | Capacity is `user_preferences.weekly_capacity_hours` (default 40). Over-commitment is clamped to 0 and does not raise a conflict by itself. |
| `required` | Sum of `requiredWeeklyHours` of goals whose status is not `COMPLETED` | `ON_HOLD` goals count. |
| `highPriorityRequiredHours` | Same sum restricted to priority `HIGH` | Never exceeds `required`. |
| `weeklyTimeBalance` | `available - required` | |
| `TIME_DEFICIT` | exactly when `required > available` | Exact equality is **not** a deficit. |

Inputs: events, goals, capacity. Output: `PlanningCalculator.Snapshot` / `Inputs` records. Validation: goal hours 0..168 (`GoalRequest`), capacity 0..168 (`PreferencesRequest`), event duration 15..1440 (`ScheduleEventService`).
Tests: `service/PlanningCalculatorTests`, `service/CalculationVectorTests` (vectors `LS01-*`), `frontend/tests/calc.parity.test.ts`, `calc.exact.test.ts`, `calc.regression.test.ts`.

## 2. Money

**Authoritative implementation**: `service/BudgetService.java` (`monthlyAmount`, `summary`). Demo mirror: `lib/calc.ts` `clientBudgetSummary`.

| Quantity | Definition |
|---|---|
| Monthly amount of one entry | MONTHLY: amount. WEEKLY: `amount x 52/12` rounded `HALF_UP` to 2 decimals (the factor is applied at scale 10). |
| `totalMonthlyIncome`, `totalMonthlyExpenses` | Sum of the per-entry monthly amounts. Entry dates do **not** filter the totals. |
| `remainingMonthlyBalance` | income - expenses |
| `budgetUtilizationPercent` | `expenses x 100 / income`, 2 decimals `HALF_UP`; `0.00` when income is 0 |
| Category breakdowns | Grouped by exact category string; share = amount x 100 / total |
| `monthlyTrends` | Per `entryDate` month (entries without a date are counted in the current month). Trend points therefore do not have to add up to the totals. |
| `savingsGap` | `monthlyBalance - savingsTarget` (in `PlanningCalculator`) |
| `activeGoalBudget` | Sum of `estimatedBudget` of goals in `PLANNING` or `IN_PROGRESS` |

Validation: `BudgetEntryRequest` amount 0.01..9999999999.99 with at most 2 decimals, frequency MONTHLY or WEEKLY. Tests: `BudgetIntegrationTests` (including the 209.52 / 20.23 / 189.29 example), `frontend/tests/workspace.rules.test.ts` (the same example in the demo engine, plus utilization rounding).

## 3. Conflict detection

**Authoritative implementation**: `service/ConflictDetectionService.java` (`loadSnapshot`, `detect`), rule predicates in `PlanningCalculator`. Demo mirror: `lib/calc.ts` `detectConflicts`. Exposed by `POST /scenarios/evaluate` (used by the web app), `GET /conflicts` and `POST /conflicts/detect` (compatibility).

| Rule id | Severity | Fires when | Inputs |
|---|---|---|---|
| `TIME_DEFICIT` (`time-deficit`) | HIGH | `required > available` | available, required |
| `COMPETING_PRIORITIES` (`competing-priorities`) | MEDIUM | at least 2 active HIGH goals **and** their hours > available | active HIGH goals, available |
| `BUDGET_CONSTRAINT` (`budget-constraint`) | MEDIUM | `monthlyBalance < savingsTarget` | income, expenses, target |
| `GOAL_BUDGET_EXCEEDS_AVAILABLE` (`goal-budget-exceeds-available`) | MEDIUM | `activeGoalBudget > 0` **and** `activeGoalBudget > monthlyBalance` | goals, balance |
| `PAST_DEADLINE` (`past-deadline-<goalId>`) | HIGH | goal not `COMPLETED` and `targetDate` before the analysis date | goals, date |
| `GOAL_DEPENDENCY` (`goal-dependency-<id>`) | HIGH if the dependent goal is due before its prerequisite, else MEDIUM | neither goal completed and (the dependent is `IN_PROGRESS` or the dates are inverted) | goals, dependencies |
| `SCHEDULE_OVERLAP` (`schedule-overlap-<a>-<b>`) | HIGH | two `FIXED`, non-cancelled events on the same weekday with overlapping times | events |

Known approximations (documented, not changed): the overlap rule ignores recurrence and `eventDate` (a weekly event and a one-off on another date are still compared) and does not wrap past midnight. `GOAL_BUDGET_EXCEEDS_AVAILABLE` compares the whole goal cost with **one month** of balance; this is the approved rule and is a candidate for replacement in the Goal Optimization roadmap.

Tests: `ConflictDetectionDecimalRulesTests`, `LifeGoalAndConflictUnitTests`, `CalculationVectorTests`, `FullStackDomainIntegrationTests`, `frontend/tests/calc.*.test.ts`.

## 4. Scenario evaluation

**Authoritative implementation**: `service/WhatIfScenarioService.java` (`evaluateAdHoc`, `evaluate`, `evaluateSnapshot`). Demo mirror: `lib/calc.ts` `evaluateScenarioLocal`.

* A scenario overrides up to five values: `AVAILABLE_WEEKLY_HOURS`, `REQUIRED_GOAL_HOURS`, `MONTHLY_INCOME`, `MONTHLY_EXPENSES`, `SAVINGS_TARGET`. Everything else (capacity, committed hours, high-priority hours, active goal budget) comes from the stored plan.
* Baseline and scenario are computed from **one** `Snapshot`, so they cannot disagree because data changed in between. The snapshot's SQL reads run in one `REPEATABLE_READ` read-only transaction, so a write that commits halfway through the reads is not mixed in (`SnapshotConsistencyIntegrationTests`). With no overrides the scenario equals the baseline and conflict detection runs once.
* The result carries `baseline`, `scenario`, `deltas`, the four conflict lists (`baseline`, `scenario`, `resolved`, `added`) and `issues`.
* **Hard validation (HTTP 400)**: unknown field `INVALID_SCENARIO_FIELD`; negative value or value above its bound `INVALID_SCENARIO_VALUE`. More than two decimals are rounded half up.
* **Warnings (HTTP 200, `issues`)**: `SCENARIO_AVAILABLE_EXCEEDS_CAPACITY` and `SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY`. The scenario is still evaluated.
* Evaluation is read-only and never writes goals, schedule or budget.

Tests: `ScenarioEvaluationServiceTests`, `ScenarioRequestValidationTests`, `WhatIfScenarioControllerTests`, `CalculationVectorTests`, `ScenarioPersistenceIntegrationTests` (saved evaluation equals the equivalent unsaved request), `frontend/tests/api.evaluate.test.ts`, `calc.parity.test.ts`.

## 5. Scenario persistence

**Implementation**: `WhatIfScenarioService.create/update` (+ `addModification`, `deleteModification`, `delete`).

* `POST /scenarios` and `PUT /scenarios/{id}` accept `{ name, modifications? }`. `modifications` absent = values untouched; present = **replace** (listed fields set, others removed, `{}` clears).
* Everything is validated before the first write and written in one transaction under a row lock. A rejected value or name leaves the previous state unchanged.
* The name is unique per user (case-sensitive, trimmed). A duplicate returns `409 SCENARIO_NAME_TAKEN` and is detected both by a pre-check and, for races, from the database constraint.
* Changing only the values refreshes `updated_at` (`WhatIfScenario.touch()`).
* Deleting a scenario removes its values through `ON DELETE CASCADE`.

Tests: `ScenarioPersistenceIntegrationTests` (14 cases: atomic create/update/rollback, duplicates, replace semantics, isolation, `updatedAt`, delete).

## 6. Goals, milestones, dependencies

**Implementation**: `service/LifeGoalService.java`.

| Rule | Definition |
|---|---|
| Goal state | priority in HIGH/MEDIUM/LOW; status in PLANNING/IN_PROGRESS/ON_HOLD/COMPLETED. A goal saved as COMPLETED has progress forced to 100.00. |
| Progress from milestones | When a goal has milestones, `progress = completed x 100 / total` (2 decimals). All done -> status COMPLETED. PLANNING with some done -> IN_PROGRESS. COMPLETED with an incomplete milestone -> IN_PROGRESS. With no milestones, nothing is derived. |
| Dependencies | No self-dependency (`400 SELF_DEPENDENCY`), no duplicate (`409 DUPLICATE_DEPENDENCY`), no cycle (`409 CIRCULAR_DEPENDENCY`, breadth-first search under a per-user row lock). |
| Ownership | Every id lookup is filtered by the authenticated user; foreign ids answer 404. |

Known behaviour to be aware of: a goal manually saved as COMPLETED reverts to IN_PROGRESS the next time one of its milestones changes while any milestone is incomplete; deleting the last milestone leaves the derived progress and status as they were. Tests: `LifeGoalAndConflictUnitTests`, `FullStackDomainIntegrationTests`.

## 7. Account deletion

`UserService.deleteCurrentAccount`: requires the exact confirmation `DELETE` and the current password; writes an anonymous audit row (`USER_ACCOUNT_DELETED`, `metadata.deletedAccountId`); deletes the user row (database cascade removes everything owned); and, after commit, expires **every** session of that email (not only the caller's). Tests: `AccountDeletionIntegrationTests` (row counts before and after, anonymised audit, other-device session rejected even after the email is registered again).

## 8. Assistant (deterministic parser)

`service/AssistantService.java`. A keyword/regex parser that proposes a draft (goal, event, scenario) or answers from stored data. **No external AI service is called**; `GET /assistant/status` states this. Time figures use `PlanningCalculator`. Amount, hours, time and relative-date extraction are exact (`BigDecimal`), bounded, and ignore numbers that belong to a duration or clock time. The frontend has its own local parser (`lib/parser.ts`) used by the Assistant page. Tests: `AssistantCapacityTextTests`, `AssistantParsingTests`.

## 9. Shared golden vectors

`backend/src/test/resources/calculation-vectors/plan-vectors.json` (22 vectors, expectations derived by hand) is read by **both** `CalculationVectorTests` (Java, through `WhatIfScenarioService`) and `frontend/tests/calc.parity.test.ts` (through `evaluateScenarioLocal`). A change to a formula must change the vector file and both implementations, or one of the two suites fails. This is what keeps the demo engine from drifting.

## 10. Intentionally local frontend logic

| Logic | Where | Why it is local |
|---|---|---|
| Demo workspace calculations | `lib/calc.ts` | Demo mode works offline by design (product principle). |
| Weekly load per event row, day-by-day bars, "busiest day" | `pages/Schedule.tsx`, `lib/calc.ts` `dayLoads` | Presentation of schedule rows; there is no server equivalent. Day bars count full minutes and do not sum to `committed`. |
| Goal health (on-track / at-risk / overdue) | `lib/calc.ts` `goalHealth` | Display classification from progress and dates. |
| Share of a goal in available time / balance | `pages/LifeMap.tsx` | A hint; shown only when the server result is ready. |
| Saved-scenario one-line summary (`scenarioDeltas`) | `components/domain/scenario.ts` | A list summary using exact hundredths; shown only once the baseline is known. The comparison itself is always the server result. |
| Assistant answers | `pages/assistant/answers.ts` | Text from state; budget answer refuses to quote placeholders. |

Everything else a user sees as a plan figure in personal mode (weekly time, conflicts, scenario metrics, budget totals, utilization) is a server value.

## 11. Unknown inputs in the simulation engine and the decision input

**Authoritative implementation**: `service/simulation/InputKnowledge`, `SimulationEngine`, `CoverageAssessor` (rules and figures), `service/decision/DecisionModelAssembler` (what counts as known). Full table and lifecycle: [DECISION_INPUT.md](DECISION_INPUT.md). Applies to the Agent and the Decision Lab only: the plan figures of the personal pages (section 1 to 4) are unchanged and the demo engine still mirrors them.

| Rule | Behaviour |
|------|-----------|
| An input that was never supplied | The figures that depend on it are `null` (never 0); a finding whose inputs are not all known is not evaluated. |
| An explicit zero | A known value of 0 (income 0 and expenses 1800 give a balance of -1800). |
| `NOT_APPLICABLE` | A known 0, listed in the assumptions. |
| A goal without hours or cost | Counted as 0 in the sum, which is therefore labelled a lower bound (the coverage says `PARTIAL` and names the goals). A time deficit that is certain even so is reported "at least". |
| No savings target | The balance is measured against 0 and the assumptions say so. |
| A relative change to an unknown figure | Not applied; the scenario warns. |
| Coverage | `AVAILABLE`, `PARTIAL` or `UNAVAILABLE` per figure and finding, with the reason and the need. Counts only; there is no confidence percentage. |
| Analysis status | `COMPLETED` only when the six core figures are calculated and every step ran, otherwise `PARTIAL`. |
| Staleness | An analysis stores a fingerprint of the model, what is known, the alternatives and the projection settings; it is outdated when today's fingerprint differs. The wording of the objective is not part of it. |

Tests: `KnownInputsEngineTests`, `CoverageAndFingerprintTests`, `DecisionModelAssemblerTests`, `AnalyzeNowIntegrationTests`; `SimulationEngineParityTests` pins `InputKnowledge.FULL` to the unchanged behaviour.
