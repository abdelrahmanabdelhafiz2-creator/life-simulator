# Shared Calculation Engine: Implementation Specification and Change Impact Analysis

> **STATUS: DRAFT (original analysis, written read-only).**
> **UPDATE 2026-11-08: the in-scope parts of this specification were then implemented under a separate authorization. Appendix C records what was actually built, where the implementation differs from this text, and how it was verified. Where Appendix C and an earlier section disagree, Appendix C describes the shipped behaviour.**
> The original analysis made no source, schema, configuration, steering, hook, or test changes.

| Item | Value |
|---|---|
| Project | Life Simulator (modular monolith: Spring Boot 4.0.9 / Java 25 backend, React 19 + Vite 8 + TypeScript frontend, PostgreSQL) |
| Scope | Phase 1: one deterministic calculation definition shared by Overview, Conflict Center, What-If, and the other views |
| Analysis date | 2026-11-08 |
| Analysis basis | Git HEAD `6e59a93` plus the working tree, which already holds 89 uncommitted changes made before this analysis (for example `SecurityConfig.java`, several controllers, `README.md`, `BACKEND_API.md`). Line numbers below refer to the working tree as read. Re-check them before implementing. |
| Method | Static code reading only. One numeric check of 32-bit float values was run in Node (no database, no project code). Java was **not** compiled or executed. Behaviour attributed to the JVM follows the Java language specification and is marked as such. |
| Not found in the repo | The "previous code audit" that reported LS-01 to LS-05. Its original input data is unavailable, so exact figures are reconstructed (see 3.1). |

**Evidence labels used for every finding**

| Label | Meaning |
|---|---|
| **[C]** | Confirmed by code inspection (file and line cited) |
| **[P]** | Partially confirmed |
| **[N]** | Not reproduced or not supported by evidence |
| **[D]** | Requires a business decision (see section 13) |

---

## 1. Executive summary

**What is wrong.** Weekly time, savings and goal-funding figures are computed in at least five places with different numeric rules. The backend truncates each goal's hours to whole numbers (`intValue()`), floors available hours, and passes money through `Float`. The frontend keeps decimals in some views and uses `Math.floor` or `Math.round` in others. The same stored data therefore produces different answers on different screens.

**What already exists and should be reused**

- `BudgetService` already produces correct `BigDecimal` monthly totals and is the authoritative money source.
- `ConflictDetectionService` already contains the seven conflict rules and is the authoritative rule source.
- `WhatIfScenarioService.evaluateWithModifications` and `GET /api/v1/scenarios/{id}/evaluate` already implement a backend scenario evaluator. **The frontend never calls it** (`api.evaluateScenario` has zero call sites).
- The database already stores everything needed.

**Smallest design that meets the goal**

1. Add **one** small, pure, package-private backend class, `PlanningCalculator`, holding the canonical time and money formulas. `ConflictDetectionService`, `WhatIfScenarioService` and `AssistantService` delegate to it. No second engine is created; the duplicated formulas in `WhatIfScenarioService` and `AssistantService` are removed.
2. Make the backend rule input types exact: `ConflictDetectionRequest` changes from `Float`/`Integer` to `BigDecimal` (wire compatible).
3. Add **one** stateless endpoint, `POST /api/v1/scenarios/evaluate`, that calls the existing `evaluateWithModifications`. It exists because the UI evaluates unsaved scenarios and the current endpoint requires a persisted one. Its response also provides the baseline snapshot (empty modifications) for Overview, Schedule, Life Map and Conflict Center.
4. In personal mode the frontend consumes the backend result and stops computing shared metrics. `calc.ts` remains **only** as the Demo Workspace engine (the product requires offline demo), guarded by a shared golden-vector file that both Java and TypeScript tests must satisfy.
5. Add scenario input validation: hard bounds (HTTP 400) and "contradictory scenario" warnings returned as `issues` in the response (LS-03).

**Database impact: Class A (no schema, entity or repository change).**

**New dependencies:** none for the backend. One optional frontend dev dependency (`vitest`) is proposed for approval (BD-08) because the current frontend test is a text-presence check and cannot run `calc.ts`.

**Most important findings**

| ID | Verdict |
|---|---|
| LS-01 | **[C]** mechanism confirmed. Five code paths disagree on the same data. A reconstructed fixture reproduces the three reported symptoms exactly (3.1). |
| LS-02 | **[P]**. In personal mode the conflict rules already run on the backend, but baseline numbers, comparison metrics, deltas and the verdict are computed in the browser. The backend evaluator exists and is unused. |
| LS-03 | **[C]**. No cross-field scenario validation exists. `COMPETING_PRIORITIES` uses persisted goal hours and ignores the scenario's `REQUIRED_GOAL_HOURS`, so contradictory results are possible. There is no allocation engine to unify. |
| LS-04 | **[C]**. `Float` in `ConflictDetectionRequest` and `.floatValue()` in `WhatIfScenarioService` create false `BUDGET_CONSTRAINT` / `GOAL_BUDGET_EXCEEDS_AVAILABLE` conflicts when values are exactly equal. Hours are truncated, not rounded. |
| LS-05 | **[C]** behaviour, **[D]** correctness. Total goal cost is compared with one month of balance. All three implementations agree, so it is not a computation bug. It compares a one-time total with a monthly flow and ignores the savings target. A decision is needed. |

**Decisions needed from you before the affected tasks start** are listed in section 13 (BD-01 to BD-13). Defaults are chosen so that no decision blocks the start of work.

---

## 2. Verified existing architecture and data flow

### 2.1 What the code actually is (differs from the steering documents)

| Topic | Steering says (`.kiro/steering`) | Code shows |
|---|---|---|
| Frontend | Vanilla ES5 IIFE, no build toolchain | React 19 + TypeScript + Vite 8 + Tailwind 4 (`frontend/package.json`). `frontend/index.html` loads `/src/main.tsx`. |
| Legacy frontend | not mentioned | `frontend/index.legacy.html` + `frontend/js/app.js` + `frontend/js/api-client.js` is a third, divergent implementation. It is not loaded by `index.html`. |
| Schedule events backend | "not implemented" | `ScheduleEventController`, `ScheduleEventService`, entity and repository exist. |
| What-If backend | "not implemented" | `WhatIfScenarioController`, `WhatIfScenarioService`, entities exist, including `GET /scenarios/{id}/evaluate`. |
| Conflict detection | "client-side" | `ConflictDetectionService` plus `/api/v1/conflicts` exist and are the personal-mode authority. |
| Password recovery, security questions | "not implemented" | Controllers and services exist (out of scope here, untouched). |

This spec follows the code, not the steering text. The stale steering is itself a risk (R-06) and must not be edited in this phase.

### 2.2 Components that take part in calculations

```
PERSISTED INPUTS (PostgreSQL)                    Demo mode: same shapes in localStorage key "life-simulator"
 user_preferences(weekly_capacity_hours, savings_target)
 schedule_events  life_goals  income_entries  expense_entries
 what_if_scenarios / scenario_modifications(field_name, numeric_value)

BACKEND (personal mode, authoritative)
 BudgetService ............ monthly totals, balance, utilization, categories   (BigDecimal, HALF_UP)
 ConflictDetectionService . committed hours, goal hours, 7 conflict rules      (double/int/Float mix)
 WhatIfScenarioService .... evaluate / evaluateWithModifications               (int/Float mix)
 AssistantService ......... own copy of available/required/balance for text    (int mix)

HTTP /api/v1:  /budget/summary   /conflicts, /conflicts/detect   /scenarios/{id}/evaluate (unused by UI)

FRONTEND (React)
 state/workspace.tsx ...... loads data; computes capacity, baseline, budget (demo); calls detect
 lib/calc.ts .............. capacityOf, detectConflicts, scenarioOverrides, monthlyAmount, dayLoads
 pages: Overview, Schedule, LifeMap, Conflicts, WhatIf, Budget, Assistant(answers.ts)
```

### 2.3 Data flow for the three views named in the task (personal mode)

1. **Overview / Schedule / Life Map / Assistant answers**: `workspace.tsx` L181-185 calls `capacityOf(weeklyCapacityHours, events, goals)` (`calc.ts` L66-78) in the browser. Decimal arithmetic, `round2`. Result: `ws.capacity`.
2. **Conflict Center / Overview conflict count**: `workspace.tsx` L220-238 sends `POST /conflicts/detect` with only `availableWeeklyHours = Math.floor(capacity.available)` and `analysisDate`. Backend fills the rest: `requiredHours = calculateGoalHours(goals)` (per-goal `intValue()` truncation), money from `BudgetService.summary()` (exact).
3. **What-If run**: `WhatIf.tsx` L155 calls `ws.evaluate(scenarioOverrides(...))` twice (baseline and scenario). `scenarioOverrides` (`calc.ts` L254-263) sends `Math.floor(available)` and `Math.round(required)` plus money as JS doubles. Backend converts money through `Float`. The comparison table, deltas and verdict (`WhatIf.tsx` L345-363) are then computed in the browser from `ws.baseline`.
4. **Demo mode**: everything is computed in `calc.ts` (`detectConflicts`, `capacityOf`, `clientBudgetSummary`). This is a product requirement (offline demo, localStorage).

---

## 3. Findings

### 3.1 LS-01: Inconsistent weekly time balance. **[C] mechanism; [P] exact numbers; [D] domain definition**

**Reported:** Overview 0.3 h spare; Conflict Center no deficit; What-If "13 versus 12 hours deficit".

**Original data:** not in the repository **[N]**. The following fixture is reconstructed; it reproduces all three reported symptoms and is used throughout this spec as `FX-LS01`.

> `FX-LS01`: weekly capacity 12.90 h, no schedule events (equivalent: capacity 40.00 h and recurring commitments totalling 27.10 h/week). Goal A: HIGH, IN_PROGRESS, 10.00 h/week. Goal B: MEDIUM, PLANNING, 2.60 h/week. No budget entries, savings target 0.

Any input with `available >= required`, `sum of per-goal truncated hours <= floor(available)` and `floor(available) < round(required)` reproduces the same pattern; this is one such input.

**What each code path produces for `FX-LS01` today (personal mode unless stated)**

| Surface | Code path | Available | Required | Balance | TIME_DEFICIT |
|---|---|---|---|---|---|
| Overview, Schedule, Life Map, Assistant page | `capacityOf` `calc.ts` L66-78 | 12.9 | 12.6 | **+0.3** | n/a (shown as "0.3 h spare") |
| Conflict Center | `workspace.tsx` L229 sends `floor(12.9)=12`; backend `calculateGoalHours` L137-143 gives `10 + trunc(2.6) = 12`; rule `12 > 12` at `ConflictDetectionService` L147 | 12 | 12 | 0 | **none** |
| What-If run (baseline and scenario) | `scenarioOverrides` L257-258: `floor(12.9)=12`, `round(12.6)=13`; message "require 13 ... only 12" | 12 | 13 | -1 | **yes** |
| Conflict Center in **demo** mode | `calc.ts` L124-128: `floor(12.9)=12`, `round1(12.6)=12.6` | 12 | 12.6 | -0.6 | **yes** |
| `GET /scenarios/{id}/evaluate` baseline (unused by UI) | `WhatIfScenarioService` L151-152: available 12.90, required `calculateGoalHours` = 12.00 | 12.90 | 12.00 | **+0.90** | none |
| Backend `AssistantService` "can I fit" text | L96-97, L119 | 12.90 | 12 | **+0.90** | n/a |

One data set yields five different time balances. The legacy app (`frontend/js/app.js`) is a sixth: it sums `duration` without the recurrence factor.

**Root causes (all [C])**

| # | Cause | Location |
|---|---|---|
| RC-1 | Goal hours truncated per goal (`BigDecimal.intValue()`) | `ConflictDetectionService.calculateGoalHours` L140 and L162 (high-priority subset) |
| RC-2 | Available hours floored to whole hours | L64 (backend default); `workspace.tsx` L229 and `calc.ts` L257 and L124 (frontend) |
| RC-3 | Required hours rounded in different ways: `Math.round(x)` (What-If), `Math.round(x*10)/10` (demo conflicts), `trunc` (backend), none (Overview) | `calc.ts` L258, L125; backend L140 |
| RC-4 | Server evaluator builds its baseline from the truncated required hours | `WhatIfScenarioService` L152 |
| RC-5 | `AssistantService` keeps its own copy | `AssistantService` L95-97, L119 |
| RC-6 | Comment in `calc.ts` L1-8 states the client "mirrors the backend" but the two use different rounding | `calc.ts` |

**Domain definition (what is agreed vs. ambiguous)**

Agreed by every implementation at the decimal level (so safe to canonize): available = max(0, capacity − committed); required = Σ hours of goals with status ≠ COMPLETED; balance = available − required; recurrence factors WEEKLY 1, BIWEEKLY ½, MONTHLY 12/52, ONCE 0, CANCELLED events 0.

Ambiguous, so a decision is requested **[D]** (details and defaults in section 13):

- BD-01: compare exact decimals (recommended) or whole hours.
- BD-02: do ON_HOLD goals consume weekly time (they do today; they do not consume money, see A-03).
- BD-03: what happens when commitments exceed capacity (today `available` is clamped to 0 and no conflict is raised unless goals need hours).

**Correct result after the change:** `FX-LS01` gives available 12.90, required 12.60, balance **+0.30**, no TIME_DEFICIT in every view (section 10.2, vector `LS01-A`).

### 3.2 LS-02: Frontend-only What-If evaluation. **[P]**

| Question | Answer | Evidence |
|---|---|---|
| Does a backend scenario evaluator exist? | **Yes** [C] | `WhatIfScenarioService.evaluate` L136-142 and `evaluateWithModifications` L144-190 (public, takes `Map<String,BigDecimal>`) |
| Is there a suitable endpoint? | **Partly** [C] | `GET /api/v1/scenarios/{id}/evaluate` (`WhatIfScenarioController` L84-87), documented in `BACKEND_API.md`, covered by `FullStackDomainIntegrationTests` L90-93. It needs a **saved** scenario. The What-If page also runs unsaved and edited values (`WhatIf.tsx` L151-160). |
| Does the frontend call it? | **No** [C] | `api.evaluateScenario` (`api.ts` L384) has no call site anywhere in `frontend/src` |
| What does the frontend do in personal mode? | Two `POST /conflicts/detect` calls with overrides (`WhatIf.tsx` L155 → `workspace.tsx` L485 → `api.ts` L372), then builds the metric table, deltas, "resolved/added/remaining" and verdict locally (`WhatIf.tsx` L345-363) | [C] |
| Demo mode | Everything local (`workspace.tsx` L487+). Intended by product principle ("Demo-first", works offline). | [C] |
| Can the existing backend support What-If with limited change? | **Yes**, with: (1) a stateless POST wrapper, (2) removal of the int/Float defects (LS-01, LS-04), (3) four additive metric fields, (4) an `issues` list (LS-03) | [C] |
| New service needed? | **No**. Only a controller method and a request DTO. | |

The audit statement is accurate for the metrics table and the demo mode. It is not accurate that conflicts are never evaluated by the backend in personal mode.

### 3.3 LS-03: Internally contradictory scenarios. **[C]**

**Where validation happens today**

| Layer | Check | Location |
|---|---|---|
| Service | Field name must be one of five | `WhatIfScenarioService` L36-41, L99-103 |
| DTO | `newValue` not null, `>= 0.0` (no upper bound) | `ScenarioModificationRequest` |
| Database | `numeric_value >= 0`, `numeric(12,2)` | `schema.sql` `scenario_modifications_value_chk` |
| Frontend | clamps to `>= 0` | `WhatIf.tsx`, `VariableRow` |
| Conflict overrides | **none**. `ConflictDetectionController` uses `@Valid` but `ConflictDetectionRequest` has no constraints; negatives and huge values are accepted. | `ConflictDetectionRequest` |
| Cross-field | **none** | , |

**Resource allocation: does not exist [C].** A repository-wide search finds no allocation logic. Goal priority is used only by (a) the `COMPETING_PRIORITIES` rule (`ConflictDetectionService` L160-164, `calc.ts` L140-143) and (b) display ordering (`Overview.tsx` `PRIORITY_RANK`, `answers.ts` `rank`). Phase 1 must not invent an allocator.

**How contradictions arise [C]**

- `COMPETING_PRIORITIES` sums the **persisted** HIGH-priority goals' hours and ignores the scenario's `REQUIRED_GOAL_HOURS`. A scenario can therefore say "all goals need 5 h" while a conflict says "2 High goals alone need 15 h".
- `AVAILABLE_WEEKLY_HOURS` can exceed capacity (slider max is `max(80, ceil(2×available))` in `components/domain/scenario.ts`), which is impossible because available = capacity − committed.
- A single HIGH goal that needs more than the scenario provides is not flagged: the rule needs at least 2 HIGH goals.

**Fixture `FX-LS03`:** capacity 40.00; commitments 30.00 h/week (available 10.00); goals G1 HIGH 8.00, G2 HIGH 7.00, G3 MEDIUM 2.00 (required 17.00, high-priority subtotal 15.00). Scenario: `REQUIRED_GOAL_HOURS = 5`.

| | Today | Proposed |
|---|---|---|
| Baseline | TIME_DEFICIT (17 > 10) and COMPETING_PRIORITIES (15 > 10) | same |
| Scenario | TIME_DEFICIT resolved; COMPETING_PRIORITIES **still raised** with text "2 high-priority goals alone require 15 hours" while the scenario total is 5. UI verdict: "resolves 1 conflict". | Same conflicts (rule unchanged, BD-05 default) **plus** issue `SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY` (warning) explaining the contradiction |

**Minimum required validation (proposed)**

| Level | Rule | Result |
|---|---|---|
| Hard (HTTP 400, code `INVALID_SCENARIO_VALUE`) | value present, finite, `>= 0`; money `<= 9,999,999,999.99`; hours `<= 9,999.99`; `AVAILABLE_WEEKLY_HOURS <= 168` | request rejected, never 500/409 |
| Hard (existing, HTTP 400, `INVALID_SCENARIO_FIELD`) | unknown field name | unchanged |
| Warning (`issues`, HTTP 200) | `SCENARIO_AVAILABLE_EXCEEDS_CAPACITY`: scenario available > weekly capacity | shown, result still computed |
| Warning (`issues`, HTTP 200) | `SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY`: scenario required < Σ hours of active HIGH goals | shown, result still computed |

**Representation to the user:** two different ideas are kept separate. *Infeasible* means coherent inputs that produce HIGH-severity conflicts (shown as conflicts, as today). *Contradictory* means inputs that cannot all be true; shown as a warning notice above the comparison with the field names, plus a badge on the result header. The verdict sentence ("resolves N conflicts") is suffixed with "Inputs conflict with your current plan" whenever any warning exists. Copy is specified in 9.3. Whether contradictions warn or block is BD-05.

### 3.4 LS-04: Financial precision. **[C]**

**Representation by layer**

| Layer | Money | Hours | Verdict |
|---|---|---|---|
| Database | `numeric(12,2)` | `numeric(6,2)`; scenario values `numeric(12,2)` | OK |
| Entities / most DTOs | `BigDecimal` | `BigDecimal` | OK |
| `BudgetService` | `BigDecimal`, `HALF_UP`, scale 2; weekly factor `52/12` at scale 10 (`4.3333333333`), rounded per entry then summed (L37-39, L293-295, L307-309) | n/a | OK (authoritative) |
| `ConflictDetectionRequest` | **`Float`** ×3 | **`Integer`** ×2 | defect |
| `ConflictDetectionService` | `BigDecimal.valueOf(Float)` L75-83 | `double` accumulation L121-134; `FLOOR` to `int` L64; `intValue()` L140, L162 | defect |
| `WhatIfScenarioService` | `.floatValue()` L165, L168 | `.intValue()` L164, L167 | defect |
| `ScenarioModificationRequest` / `addModification` | `Double newValue`, `BigDecimal.valueOf(double)` L106, L112 | same | acceptable but should be `BigDecimal` |
| Frontend | JS `number` (double); `round2 = Math.round(n*100)/100`; `toFixed(2)` in `forms.tsx` L540 | `Math.floor`, `Math.round` | see below |

**Floating-point false conflicts [C by code; values from Node `Math.fround`]**

`BigDecimal.valueOf(Float)` widens the float to a double. The exact decimal then differs from what the user typed:

| Typed | Becomes |
|---|---|
| 1000.10 | 1000.0999755859375 |
| 500.10 | 500.1000061035156 |
| 1234.56 | 1234.56005859375 |
| 2599.99 | 2599.989990234375 |
| 3466.67 | 3466.669921875 |

Consequences, reachable today through the What-If run and through `evaluateWithModifications`:

1. **False BUDGET_CONSTRAINT.** Income 1000.10, expenses 500.00, savings target 500.10. Exact balance equals the target, so no conflict. With floats, balance = 500.0999755859375 < target 500.1000061035156, so a conflict is raised whose text reads "balance is $500.10, below the $500.10 savings target".
2. **False GOAL_BUDGET_EXCEEDS_AVAILABLE.** Income 2599.99, expenses 0, active goal budget 2599.99. The goal total is exact `BigDecimal` (2599.99) but the balance is 2599.98999..., so `total > balance`.
3. **Inconsistent response.** `ScenarioEvaluationResponse` metrics are exact `BigDecimal` (`savingsGap = 0.00`) while its conflict list was computed from floats, so one response can disagree with itself.
4. Float has a 24-bit significand. From 131,072 the spacing between representable values is 1/64 (error up to about 0.008), and from 1,048,576 it is 1/8 (error up to about 0.06), so cents are not representable for large amounts.

Not affected: the default Conflict Center path, because null overrides make the backend use the exact `BudgetService.summary()` values.

**Other rounding behaviours (inventory)**

| Behaviour | Where | Effect |
|---|---|---|
| Truncation toward zero | `calculateGoalHours` L140 | 2.6 h counts as 2 h (LS-01) |
| `FLOOR` of available | L64, `calc.ts` L124 | 12.9 h counts as 12 h |
| `Math.round` half-up toward +∞ | `calc.ts` L258, `round2` | differs from Java `HALF_UP` only for ties on negatives |
| `HALF_UP` | `BudgetService`, `WhatIfScenarioService.scale2` | exact on decimal input |
| `toFixed(2)` | `forms.tsx` L540 | display hint only |
| Double accumulation order | `calculateCommittedWeeklyHours` L121-134, `weeklyHours` | order dependent, low risk |

**Rounding-boundary analysis [C by derivation]**

- 52/12 conversion: for a 2-decimal amount `n/100`, the converted value is `13n/300`. Its distance to any half-cent boundary is at least 1/600 ≈ 0.00167. The backend constant `4.3333333333` (error 3.3e-11 per unit) therefore cannot change a rounded cent for amounts under about 50,000,000. Frontend double and backend `BigDecimal` agree for all realistic entries. No exact ties occur, so `Math.round` (half toward +∞) and `HALF_UP` differ only for user input with 3+ decimals (for example 1.005: JS gives 1.00, Java 1.01). `BudgetEntryRequest` already restricts amounts to two decimals (`@Digits(integer=10, fraction=2)`).
- Per-entry rounding then summing is used by both backend and frontend (consistent; BD-10 keeps it).

**Recommended strategy (no new dependency)**

1. Backend: `BigDecimal` for every money and hour value in the calculation path; no `float`, `double`, `Float`, `Double`, `intValue()`, or `FLOOR` on business values. Published scale 2, `RoundingMode.HALF_UP`. Intermediate scale 10 only for the 52/12 and 12/52 factors. Compare with `compareTo` on scale-2 values; no epsilon needed because all inputs are 2-decimal values.
2. Wire: JSON numbers (decimal text) both ways. Jackson binds JSON numbers to `BigDecimal` from the decimal text, so the DTO type change is wire compatible.
3. Frontend (demo engine only): compare shared money and hours as integer hundredths (`Math.round(x*100)`), which is the same arithmetic as `BigDecimal` scale 2. Display rounding stays in `format.ts`.
4. No money library: single implicit currency, no conversion. Adding `javax.money`/`joda-money` or a JS decimal library is **not** technically necessary.

### 3.5 LS-05: Goal budget versus monthly savings. **[C] behaviour; [D] correctness**

**What the code does [C].** `GOAL_BUDGET_EXCEEDS_AVAILABLE` fires when `Σ estimatedBudget` of goals in PLANNING or IN_PROGRESS is greater than `monthlyBalance = income − expenses`.

| Implementation | Location |
|---|---|
| Backend | `ConflictDetectionService` L200-204 |
| Frontend demo | `calc.ts` L169-171 |
| Life Map panel | `LifeMap.tsx` L457-459 and L626-627 (`budgetShare`) |
| Documented rule text | `calc.ts` `CONFLICT_META` ("more than one month of remaining balance") |

So the comparison of whole goal cost against one month's balance is **deliberate and consistent**. It is not an arithmetic bug.

**Is it logically correct? Partly. [D]**

- It compares a one-time total (currency) with a monthly flow (currency per month). It answers only "could you pay for all active goals out of a single month's surplus".
- False positive: balance 300/month, one goal costing 900 due in 12 months (75/month needed) is flagged.
- False negative: balance 1000, savings target 900, one goal costing 800 due next month is **not** flagged, but only 100 is free after the savings target.
- The savings target is ignored by this rule, and a goal such as "Save for a New Laptop" can double count with the savings target.
- Goal progress is not used, and there is no stored "money already saved" value, so a stock-based comparison cannot be built without schema changes.

**Alternatives for approval (BD-04)**

| Option | Rule | Data needed | Note |
|---|---|---|---|
| **A (default for Phase 1)** | Keep as is; centralize `activeGoalBudget` in `PlanningCalculator`; relabel wording only if you ask | none | No behaviour change |
| B | For each active goal with budget > 0: `monthsRemaining = max(1, calendar months to targetDate)`; compare `Σ(estimatedBudget / monthsRemaining)` with `balance − savingsTarget` | existing fields | Adds a time dimension; needs a month-counting convention |
| C | Cumulative: sort goals by targetDate and require `Σ budgets due by date d <= (balance − savingsTarget) × months to d` for every d | existing fields | Most accurate, most complex |
| D | Compare against accumulated savings | new data (not in schema) | Out of scope |

Phase 1 does not change the rule under the default; it only makes sure there is one definition so a later change touches one place.

### 3.6 Additional findings discovered during tracing (not in the audit)

| ID | Finding | Label | Evidence |
|---|---|---|---|
| A-01 | Time metrics are derived in three backend places (`ConflictDetectionService`, `WhatIfScenarioService`, `AssistantService`), plus `calc.ts` and the legacy `app.js`. (`BudgetService` is the single, correct source for money.) | [C] | see section 4 |
| A-02 | Demo engine differs from the backend: fixed-event overlap does not exclude CANCELLED events (`calc.ts` L222-225 vs backend `evaluateScheduleRules` filter `!"CANCELLED".equals(status)`); `dayLoads` (L98+) also counts cancelled events; explanation money formatting differs (`$1,234.56` vs `$1234.56`) | [C] | |
| A-03 | ON_HOLD goals count toward weekly hours (status ≠ COMPLETED) but not toward goal budget (PLANNING/IN_PROGRESS only) | [C] [D] | `calc.ts` L52-55 vs L170 |
| A-04 | Over-commitment is invisible: `available` clamps at 0, no conflict when goals need 0 h | [C] [D] | `calc.ts` L69, backend L64 |
| A-05 | Stale comments and docs: `workspace.tsx` L220-221 cites a non-existent `BACKEND_GAPS.md` and a backend fallback that now computes available hours correctly; `api.ts` L370-372 says `GET /conflicts` dereferences a null request, but `ConflictDetectionService` L68-84 is null-safe | [C] | |
| A-06 | Missing DTO bounds: `GoalRequest.requiredWeeklyHours` has no max or `@Digits` (frontend enforces 0-168); `PreferencesRequest.weeklyCapacityHours` has no max (frontend enforces 168). Overflow of `numeric(6,2)` surfaces as `DataIntegrityViolationException`, which `GlobalExceptionHandler` maps to a misleading 409 "CONFLICT" | [C] | |
| A-07 | `frontend/tests/domain.test.mjs` only checks that strings exist in source files and prints a hard-coded "30/30" (36 assertions actually run). It cannot detect calculation errors | [C] | |
| A-08 | `evaluateWithModifications` reads the same data again inside each `detectConflicts` call (two detection passes, each re-querying) | [C] | L144-168; acceptable at current data sizes |
| A-09 | Overview `utilization` (L68) and Budget page (L36) recompute a value the server already returns as `budgetUtilizationPercent` | [C] | |

---

## 4. Current formulas and exact source locations

Legend: **BE** backend, **FE** frontend. "Persisted?" is **No (dynamic)** for every derived value; only inputs are stored. Demo inputs live in localStorage (`life-simulator`).

### 4.1 Weekly time

| ID | Calculation | Tier | Location (file : symbol : lines) | Inputs | Formula | Output | Consumers |
|---|---|---|---|---|---|---|---|
| TM-1 | Weekly load of one event | FE | `frontend/src/lib/calc.ts : weeklyHours : L47-51` | `durationMinutes`, `recurrence`, `status` | `minutes/60 × {WEEKLY 1, BIWEEKLY 0.5, MONTHLY 12/52, ONCE 0, other 1}`; CANCELLED → 0 | double hours | `capacityOf`, `Schedule.tsx` "Weekly load" column |
| TM-2 | Committed weekly hours | FE | `calc.ts : capacityOf : L66-78` | events | `round2(Σ weeklyHours)` | `Capacity.committed` | Overview, Schedule, Life Map, `answers.ts` |
| TM-2 | | BE | `backend/.../service/ConflictDetectionService.java : calculateCommittedWeeklyHours : L120-136` | `ScheduleEvent` list | same factors, `double` sum → `BigDecimal.valueOf` → scale 2 `HALF_UP`; null recurrence = WEEKLY | `BigDecimal` | `detectConflicts` L64, `WhatIfScenarioService` L151, `AssistantService` L95 |
| TM-3 | Available weekly hours | FE | `calc.ts : capacityOf : L66-78` | capacity, committed | `round2(max(0, capacity − committed))` | `Capacity.available` | all FE time views; Life Map `timeShare` L626 |
| TM-3 | | BE | `ConflictDetectionService.detectConflicts : L64` | capacity (`BudgetService.getUserWeeklyCapacityHours`, default 40.00), committed | `max(0, FLOOR(capacity − committed))` as `int` | `int` | rule TM-6 |
| TM-3 | | BE | `WhatIfScenarioService.evaluateWithModifications : L151`; `AssistantService : L96` | same | `max(capacity − committed, 0)` scale 2 | `BigDecimal` | metrics, assistant text |
| TM-3 | | FE→BE | `workspace.tsx : L229` | `capacity.available` | `Math.floor` sent as override | int | backend rule |
| TM-4 | Required goal hours | FE | `calc.ts : capacityOf : L66-78` | goals | `round2(Σ requiredWeeklyHours where status ≠ COMPLETED)` | `Capacity.required` | same as TM-3 |
| TM-4 | | BE | `ConflictDetectionService.calculateGoalHours : L137-143` | goals | `Σ requiredWeeklyHours.intValue()` (per-goal truncation), status ≠ COMPLETED | `int` | `detectConflicts` L65, `WhatIfScenarioService` L152, `AssistantService` L97 |
| TM-5 | Weekly time balance | FE | `capacityOf` | | `round2(available − required)` | `Capacity.balance` | Overview L160-161, Schedule, Life Map, `answers.ts` |
| TM-5 | | BE | `WhatIfScenarioService.buildMetrics : L192-` ; `AssistantService : L119` | | `scale2(available − required)` | `Metrics.weeklyTimeBalance` | server evaluate (unused by UI), assistant text |
| TM-6 | TIME_DEFICIT rule | BE | `ConflictDetectionService.evaluateTimeAndPriorityRules : L147` | ints | `requiredHours > availableHours` | conflict `time-deficit` (HIGH) | Conflict Center, Overview count, assistant |
| TM-6 | | FE | `calc.ts : detectConflicts : L124-128` | doubles | `round1(required) > floor(available)` | same | demo mode |
| TM-6 | | FE | `calc.ts : scenarioOverrides : L257-258` | baseline, values | `floor(available)`, `round(required)` | overrides | What-If |
| TM-7 | COMPETING_PRIORITIES | BE | `ConflictDetectionService : L160-164` | goals | active HIGH goals, `count >= 2 && Σ intValue(hours) > availableHours`; **uses persisted goals even in a scenario** | conflict (MEDIUM) | as TM-6 |
| TM-7 | | FE | `calc.ts : L140-143` | | `count >= 2 && Σ floor(hours) > floor(available)` | | demo |
| TM-8 | Overlap / day load (display) | FE | `calc.ts : eventsOverlap L80`, `dayLoads L98` | events | overlap and `> 10 h/day` flags; counts cancelled and flexible events | `DayLoad[]` | Overview chart, Schedule |
| TM-8 | SCHEDULE_OVERLAP rule | BE | `ConflictDetectionService.evaluateScheduleRules / doTimesOverlap` | FIXED, non-CANCELLED events | `startA < endB && startB < endA` same weekday | conflict (HIGH) | Conflict Center |

### 4.2 Money

| ID | Calculation | Tier | Location | Formula | Consumers |
|---|---|---|---|---|---|
| MN-1 | Monthly equivalent of an entry | BE | `BudgetService.monthlyAmount : L293-295`, constant L37-39 | `HALF_UP scale 2 of amount × 4.3333333333` for WEEKLY | all budget outputs |
| MN-1 | | FE | `calc.ts : monthlyAmount : L24-27` | `round2(amount × 52/12)` | demo budget, `answers.ts`, `Budget.tsx` fallbacks |
| MN-1 | (display only) | FE | `forms.tsx : L540` (`toFixed(2)`), `Budget.tsx : FACTOR` | `×52/12`, `×12/52`, `×12` | form hint, period toggle |
| MN-1 | (legacy) | FE | `frontend/js/app.js : monthlyValue` | `×4.33` | legacy page only |
| MN-2 | Monthly income, expenses, balance | BE | `BudgetService.summary : L138-153` | `Σ monthlyAmount`; `balance = money(income − expenses)` | `GET /budget/summary` → `ws.budget`, `ConflictDetectionService`, `WhatIfScenarioService` |
| MN-2 | | FE | `calc.ts : clientBudgetSummary : L28-` | same with doubles | demo only (`workspace.tsx` L186-187) |
| MN-3 | Budget utilization | BE | `BudgetService.summary : L157-160` | `expenses×100/income`, scale 2 | returned but unused by UI |
| MN-3 | | FE | `Overview.tsx : L68`, `Budget.tsx : L36` | `expenses/income×100` | recomputed locally |
| MN-4 | Savings comparison (BUDGET_CONSTRAINT) | BE | `ConflictDetectionService.evaluateBudgetRules : L187-188` | `(income − expenses) < savingsTarget`; inputs from `Float` overrides or exact summary | Conflict Center; What-If |
| MN-4 | | FE | `calc.ts : L156`; `WhatIf.tsx : L352-353`; `Overview.tsx` Stat tone and `Meter` | `round2(income−expenses) < target`; table row `income − expenses − savings` | demo; What-If table; Overview |
| MN-4 | | BE | `WhatIfScenarioService.buildMetrics : L192-` | `savingsGap = monthlyBalance − savings` (exact) | server evaluate |
| MN-5 | Goal budget vs balance | BE | `ConflictDetectionService : L200-204` | `Σ estimatedBudget (PLANNING, IN_PROGRESS) > monthlyBalance` | Conflict Center |
| MN-5 | | FE | `calc.ts : L169-171`; `LifeMap.tsx : L457-459, L626-627` | same | demo; Life Map panel and goal detail |

### 4.3 Scenarios, prioritization, progress

| ID | Calculation | Tier | Location | Notes |
|---|---|---|---|---|
| SC-1 | Scenario value persistence | BE | `WhatIfScenarioService.addModification : L98-115` | `BigDecimal.valueOf(double)` → scale 2 `HALF_UP`; table `scenario_modifications` (`numeric(12,2)`, `>= 0`). FE rounds with `round2` in `workspace.tsx : L464`. Persisted. |
| SC-2 | Scenario evaluation (server) | BE | `WhatIfScenarioService.evaluate L136-142`, `evaluateWithModifications L144-190`, `GET /scenarios/{id}/evaluate` | Returns baseline, scenario, deltas, resolved/added conflicts. **Unused by FE.** Not persisted. |
| SC-3 | Scenario evaluation (FE, personal) | FE | `WhatIf.tsx : L151-160` → `workspace.tsx : L483-485` → `api.ts : L372` | two `POST /conflicts/detect` calls; table/deltas/verdict computed in `Comparison` L342-363 |
| SC-4 | Scenario evaluation (FE, demo) | FE | `workspace.tsx : L487-` | `detectConflicts` with overrides |
| SC-5 | Scenario deltas for lists | FE | `components/domain/scenario.ts : scenarioDeltas L59-`, `scenarioChanges` (0.004 threshold) | consumed by Overview "Scenarios" card and scenario list labels |
| GP-1 | Goal prioritization / allocation | n/a | **none exists** | priority only in TM-7 and display ordering (`Overview.tsx` `PRIORITY_RANK`, `answers.ts` `rank`) |
| GP-2 | Goal health | FE | `calc.ts : goalHealth L274` | UI-only (60 days, 75 percent) |
| GP-3 | Goal progress from milestones | BE | `LifeGoalService.recalculateProgressFromMilestones : L214-230` | `completed×100.0/size` scale 2. FE demo uses `Math.round` (`workspace.tsx`). Not in scope. |

---

## 5. Proposed shared calculation engine and canonical definitions

### 5.1 Design principle

There is exactly one definition per formula:

- **Personal mode:** the backend is authoritative. Formulas live in `PlanningCalculator`; rules stay in `ConflictDetectionService`; orchestration and metrics stay in `WhatIfScenarioService.evaluateWithModifications`.
- **Demo mode:** `calc.ts` is retained as the offline mirror (product principle). It is not a second engine in personal mode, and it is held to the backend by a **single shared golden-vector file** (10.1) executed by both Java and TypeScript tests.
- Everything else (pages) displays values; it does not recompute shared metrics.

Why one new class is genuinely needed: today `WhatIfScenarioService` and `AssistantService` call calculation methods that live on `ConflictDetectionService` (a rule-evaluation service that needs six collaborators to construct), and both then re-derive available hours and balances themselves with different rounding. A dependency-free class lets the formulas be unit-tested without Mockito, Spring or PostgreSQL and gives one place for the rounding policy. If you prefer zero new classes (BD-14), the same methods can live on `ConflictDetectionService` at the cost of mock-based tests.

### 5.2 Responsibility split

| Responsibility | Backend | Frontend |
|---|---|---|
| Weekly time metrics, money metrics, conflict rules, scenario metrics and deltas, scenario issues, validation | **Yes (personal mode)** | Demo mode only (`calc.ts`) |
| Persisting inputs | Yes | localStorage in demo only |
| Formatting (`hours()`, `money()`, `percent()`), colours, ordering, charts, goal health, day-load chart | No | Yes (UI only) |
| Request orchestration (debounce, loading, errors) | n/a | Yes (`workspace.tsx`) |

### 5.3 How each view obtains its numbers after the change

| View | Source (personal mode) |
|---|---|
| Overview time KPI, Schedule stats, Life Map stats, Assistant answers | `ws.capacity`, now mapped from `plan.baseline` returned by `POST /scenarios/evaluate` with empty modifications |
| Conflict Center, Overview conflict count, nav badge | `plan.baselineConflicts` (same response, same snapshot) |
| What-If page | `POST /scenarios/evaluate` with the edited values; table, deltas, resolved/added, issues all taken from the response |
| Monthly money stats | `GET /budget/summary` (already server) and the same figures inside `plan.baseline` |
| Life Map "Competing for money" | `plan.baseline.activeGoalBudget` and `monthlyBalance` |
| Backend `AssistantService` text | `PlanningCalculator` |
| Demo mode, all of the above | `calc.ts`, aligned to the same definitions |

Because Conflict Center and the time KPIs come from the same response, they cannot disagree.

### 5.4 Canonical definitions (all values `BigDecimal`, published scale 2, `HALF_UP`)

Inputs are only persisted values (events, goals, preferences, entries) plus optional scenario overrides. `analysisDate` defaults to the server date.

| Symbol | Definition | Notes |
|---|---|---|
| `factor(recurrence)` | WEEKLY 1; BIWEEKLY 1/2; MONTHLY 12/52 (scale 10); ONCE 0; null or unknown 1 | unchanged from today |
| `eventHours(e)` | 0 if status = CANCELLED, else `durationMinutes/60 × factor` | COMPLETED events still count (BD-11) |
| `committed` | `round2(Σ eventHours)` computed once at the end, exact decimal accumulation | not `double` |
| `capacity` | `user_preferences.weekly_capacity_hours` (default 40.00 if no row) | unchanged |
| `available` | `max(0, capacity − committed)` | clamp kept (BD-03) |
| `required` | `Σ requiredWeeklyHours` of goals with status ≠ COMPLETED (null counts as 0), **no truncation** | ON_HOLD counted (BD-02) |
| `weeklyTimeBalance` | `available − required` | deficit exactly when `< 0` |
| `highRequired` | `Σ requiredWeeklyHours` of active goals with priority HIGH | decimal |
| `monthlyAmount(entry)` | `round2(amount × (WEEKLY ? 52/12 : 1))` per entry; 52/12 constant at scale 10 | unchanged from `BudgetService` |
| `monthlyIncome`, `monthlyExpenses` | `round2(Σ monthlyAmount)` | unchanged |
| `monthlyBalance` | `monthlyIncome − monthlyExpenses` | |
| `savingsGap` | `monthlyBalance − savingsTarget` | `BUDGET_CONSTRAINT` exactly when `< 0` |
| `activeGoalBudget` | `Σ estimatedBudget` of goals in PLANNING or IN_PROGRESS | `GOAL_BUDGET_EXCEEDS_AVAILABLE` when `> monthlyBalance` (BD-04 default A) |
| TIME_DEFICIT | `required > available` using scale-2 values and `compareTo` | no floor, round, or truncate |
| COMPETING_PRIORITIES | count(active HIGH) `>= 2` and `highRequired > available` | rule shape unchanged (BD-05) |
| Display | hours shown to 1 decimal, money to whole or cents, by `format.ts` only | never fed back into comparisons |

Explanation text prints hours with trailing zeros removed (12.6, 12) and money with two decimals, from the exact values.

### 5.5 Scenario evaluation semantics

- A scenario is the baseline with up to five overridden values (`AVAILABLE_WEEKLY_HOURS`, `REQUIRED_GOAL_HOURS`, `MONTHLY_INCOME`, `MONTHLY_EXPENSES`, `SAVINGS_TARGET`).
- Empty modifications equal the baseline: the second detection pass is skipped, deltas are zero, resolved/added are empty.
- The rule pass receives the scenario's values as `BigDecimal` (no conversion to float or int).
- `weeklyCapacityHours` and `committedWeeklyHours` are informational and identical in both blocks (a scenario cannot change them; overriding available hours does not recompute committed).
- Validation and contradiction issues are produced by a private method of `WhatIfScenarioService`, with no new class.

### 5.6 Testing independence

- `PlanningCalculator`: plain JUnit, no Spring, no mocks, no database.
- Rules and evaluation: Mockito-based tests of `ConflictDetectionService` and `WhatIfScenarioService` (the pattern already used by `LifeGoalAndConflictUnitTests`; it does not touch PostgreSQL).
- Request validation: `jakarta.validation.Validator` built manually (hibernate-validator is already on the classpath via `spring-boot-starter-validation`).
- Cross-tier parity: shared JSON vectors.

---

## 6. Frontend change map

Type column: **LOGIC** changes business calculation; **UI** presentation only; **TEST/TOOL** test or build tooling. "Required" means needed to meet the acceptance criteria.

| # | File | Current responsibility and problem | Required modification | Consumes | Reuse | Type | Req. |
|---|---|---|---|---|---|---|---|
| F1 | `frontend/src/lib/api.ts` | HTTP client. `detectConflicts(overrides)` L372 posts money overrides; `evaluateScenario(id)` L384 is unused; stale comment L370-372 | Add `evaluate(body)` → `POST /scenarios/evaluate` with a mapper `toEvaluation` (string/number → number, like existing mappers). Remove the override argument from the live call path (function may stay without a body). Delete the stale comment. Keep the GET variant only if you want it for saved scenarios. | new endpoint (9.2) | `request()`, `num()`, `errorMessage` | LOGIC (contract) | Yes |
| F2 | `frontend/src/lib/types.ts` | Domain types; `ConflictOverrides` L191 | Add `PlanMetrics` (12 fields), `ScenarioIssue`, `ScenarioEvaluation`; mark `ConflictOverrides` demo-internal | 9.2 | existing `Conflict` type | LOGIC (types) | Yes |
| F3 | `frontend/src/lib/calc.ts` | Mixed duties: demo engine, display helpers, scenario helpers. Uses `floor`/`round`, counts cancelled fixed events, `scenarioOverrides` is asymmetric | (a) Add integer-hundredths helpers. (b) Align `capacityOf` and `detectConflicts` to 5.4: no `Math.floor/round` on shared metrics, decimal `required`/`available`, high-priority hours decimal, exclude CANCELLED from fixed overlaps. (c) Replace `scenarioOverrides` with `evaluateScenarioLocal(inputs, modifications)` returning the same `ScenarioEvaluation` shape as the server (metrics, deltas, resolved/added, issues). (d) Update the header comment: demo mirror, parity vectors. Keep `weeklyHours`, `dayLoads`, `goalHealth`, `CONFLICT_META` (UI). | canonical 5.4 | existing functions | LOGIC (demo engine) | Yes |
| F4 | `frontend/src/state/workspace.tsx` | Computes `capacity` (L181-185), `baseline` (L189-200) in the browser; separate conflict effect (L220-238) with `availableRef`; `evaluate` (L483-500) | Personal mode: add the first `api.evaluate({})` to `loadPersonal` and replace the conflict effect with a debounced plan effect on the same dependencies. Derive `ws.capacity`, `ws.baseline`, `ws.conflicts` from `plan.baseline`/`plan.baselineConflicts`. Keep `ConflictState` shape so consumers need no change; add `metrics`. `evaluate(modifications)` returns `ScenarioEvaluation` (server in personal, `evaluateScenarioLocal` in demo). Remove `availableRef` and the stale comment. If the plan call fails, keep the error state in `conflicts` and fall back to `capacityOf` labelled as "estimated locally" (no silent mismatch). Demo mode unchanged apart from calling aligned `calc.ts`. | 9.2 | `Capacity`, `Baseline` interfaces; existing debounce/cancel pattern | LOGIC | Yes |
| F5 | `frontend/src/pages/WhatIf.tsx` | `execute` L151-160 calls evaluate twice; `Comparison` L342-363 recomputes rows, balances, verdict from `ws.baseline` | `execute` calls `ws.evaluate(values)` once. `Comparison` renders `baseline`, `scenario`, `deltas`, `resolvedConflicts`, `addedConflicts` from the response; remove arithmetic on `b.*`. Render `issues` as a warning `Notice` and a header badge; qualify the verdict when warnings exist (copy in 9.3). Keep `stale` detection and the 0.004 threshold only for UI "changed" markers. | `ScenarioEvaluation` | `Notice`, `Badge`, `SeverityBadge`, `ConflictColumn` | LOGIC + UI | Yes |
| F6 | `frontend/src/pages/LifeMap.tsx` | Recomputes `goalBudget`/`moneyShort` L457-459 and shares L626-627 | Read `activeGoalBudget` and `monthlyBalance` from plan metrics; keep list sorting. Time stats (L163-167, L468-475) read `ws.capacity` unchanged. | plan metrics | `ResourceGroup` | LOGIC (small) | Yes |
| F7 | `frontend/src/pages/Overview.tsx` | Time KPI uses `ws.capacity` (L157-164) | No logic change if `ws.capacity` keeps its shape. Optional: use `savingsGap` for the tone and `budgetUtilizationPercent` for L68. | `ws.capacity` | , | UI | Optional |
| F8 | `frontend/src/pages/Schedule.tsx`, `pages/assistant/answers.ts`, `pages/Assistant.tsx` | Read `ws.capacity`/`ws.baseline` | None if shapes are kept | , | , | none | No |
| F9 | `frontend/src/pages/Conflicts.tsx` | Renders `ws.conflicts`; builds its own "relevant dates" list (L119-131) duplicating `relevantDates` from the API | None required. Optional cleanup to use `relevantDates`. | `ws.conflicts` | , | UI | Optional |
| F10 | `frontend/src/components/domain/scenario.ts` | `scenarioDeltas` L59- does float subtraction for Overview scenario cards | Optional: use hundredths helper; values come from the server baseline so they stay consistent. | `ws.baseline` | , | LOGIC (tiny) | Optional |
| F11 | `frontend/src/pages/Budget.tsx` L36, `components/domain/forms.tsx` L540 | local utilization and `toFixed(2)` hint | Optional: reuse `monthlyAmount` and server `budgetUtilizationPercent` | , | , | UI | Optional |
| F12 | `frontend/src/lib/format.ts` | `round2`, display formatters | Keep. Add nothing unless hundredths helpers are placed here instead of `calc.ts`. | , | , | UI | No |
| F13 | `frontend/package.json`, `frontend/pnpm-lock.yaml`, new `frontend/vitest.config.ts`, new `frontend/tests/calc.parity.test.ts` | `npm test` runs a text-presence script only | If BD-08 approved: add `vitest` devDependency (Vitest 4.1 added Vite 8 support, [Vitest 4.1 release notes](https://main.vitest.dev/blog/vitest-4-1)), a separate `vitest.config.ts` (so the Figma plugins in `vite.config.ts` are not loaded), script `test:unit`, and parity tests that read the shared vectors | shared vectors | existing `tsconfig` alias | TEST/TOOL | Yes if BD-08 approved |
| F14 | `frontend/tests/domain.test.mjs` | text-presence test with hard-coded "30/30" | Leave unchanged in Phase 1 (optionally fix the message later) | , | , | TEST | No |

**Consumers that need no source change** but are affected by data: `Schedule.tsx`, `Assistant.tsx`, `answers.ts`, `AppShell.tsx` (nav conflict badge), `Conflicts.tsx`.

---

## 7. Backend change map

All backend paths are under `backend/src/main/java/com/novaris/lifesimulator/`; tests under `backend/src/test/java/com/novaris/lifesimulator/`.

| # | File | Existing class and method | Current responsibility | Required modification | Reuse | New? | Unit tests |
|---|---|---|---|---|---|---|---|
| B1 | `service/PlanningCalculator.java` | **new** | n/a | Package-private final class, static pure methods: `eventWeeklyHours`, `committedWeeklyHours(List<ScheduleEvent>)`, `availableWeeklyHours`, `requiredWeeklyHours(List<LifeGoal>)`, `highPriorityRequiredHours`, `activeGoalBudget`, `formatHours`. Logic moved from `ConflictDetectionService` L120-143 with the defects removed. `BudgetService.monthlyAmount` stays where it is (authoritative, correct). | existing entities, `BigDecimal` | **Yes, genuinely necessary (5.1)** | `PlanningCalculatorTests` (pure) |
| B2 | `dto/conflict/ConflictDetectionRequest.java` | record | `Integer`×2, `Float`×3, `LocalDate` | Change to `BigDecimal`×5 + `LocalDate`; add `@DecimalMin("0.00")` and `@Digits(integer=10,fraction=2)` (hours `@DecimalMax("9999.99")`); nullable preserved | , | no | `ConflictDetectionRequestValidationTests` (Validator) |
| B3 | `service/ConflictDetectionService.java` | `detectConflicts` L56-119 | Resolves overrides, parallel rule groups | L64-65, L67-72: default available/required from `PlanningCalculator` (decimal, no FLOOR/int); L75-83: use request `BigDecimal` directly (no `BigDecimal.valueOf(Float)`); rule methods take `BigDecimal available/required` and use `compareTo`; L160-164 high-priority hours decimal; explanation text via `formatHours`. Remove `calculateCommittedWeeklyHours`, `calculateGoalHours` (callers updated). Rule ids, types, severities unchanged. Null `estimatedBudget`/hours treated as 0. | existing rule structure, executor | no | extend `LifeGoalAndConflictUnitTests` (unchanged assertions must still pass) and add `ConflictDetectionDecimalRulesTests` |
| B4 | `service/WhatIfScenarioService.java` | `evaluateWithModifications` L144-190, `buildMetrics` L192-, `addModification` L98-115 | Server evaluator; builds `ConflictDetectionRequest` via `.intValue()`/`.floatValue()` | Replace with `PlanningCalculator` and pass `BigDecimal` into the request (L163-168). Skip the second pass when `mods` is empty. Add metric fields (`weeklyCapacityHours`, `committedWeeklyHours`, `highPriorityRequiredHours`, `activeGoalBudget`). Add private `validateModifications` (hard 400) and `buildIssues` (warnings). `addModification(UUID,String,double)` → `BigDecimal` with the same validation. Add `analysisDate` parameter (default today). | existing public `evaluateWithModifications`, `scale2`, `findOwned` | no | `WhatIfEvaluationTests` (Mockito, LS-01/03/04 vectors) |
| B5 | `dto/scenario/ScenarioEvaluationResponse.java` | record + `Metrics`, `Deltas` | Evaluation payload | Additive: four `Metrics` fields, `analysisDate`, `issues` (`List<ScenarioIssue>`), nested `record ScenarioIssue(String code, String severity, List<String> fields, String message)`. Existing field names and order for old fields unchanged. | , | nested record only | JSON shape test |
| B6 | `dto/scenario/ScenarioEvaluationRequest.java` | **new** | n/a | `record ScenarioEvaluationRequest(Map<String, @DecimalMin("0.00") @Digits(integer=10,fraction=2) BigDecimal> modifications, LocalDate analysisDate)`; all optional | , | **Yes** (request DTO) | validation tests |
| B7 | `controller/WhatIfScenarioController.java` | class (after `evaluate` L84-87) | REST for scenarios | Add `@PostMapping("/evaluate") ScenarioEvaluationResponse evaluateAdHoc(@Valid @RequestBody(required=false) ScenarioEvaluationRequest r)` calling `service.evaluateWithModifications(null, null, mods)`. Existing `GET /{id}/evaluate` unchanged. No path clash with `POST /scenarios` or `POST /{id}/modifications`. `SecurityConfig` needs no change (`anyRequest().authenticated()`, CSRF applies to POST). | existing service method | one method | integration test (needs DB) |
| B8 | `dto/scenario/ScenarioModificationRequest.java`, same controller `addModification` L65-72 | record `Double newValue` | Persist a scenario value | `Double` → `BigDecimal` with `@Digits(integer=10,fraction=2)`; service signature follows. Wire compatible. Response `double newValue` unchanged (display value, 12 significant digits fit a double). | , | no | validation tests |
| B9 | `service/AssistantService.java` | `interpret` L95-97, L119-124 | Own available/required/balance for "can I fit" text | Use `PlanningCalculator`; print decimals (`0.30`, `12.6`). No AI behaviour change. The React UI does not call `/assistant/interpret` today (only `/assistant/status`), so no visible UI change. | , | no | small test on the produced line |
| B10 | `controller/ConflictDetectionController.java` | `detectConflicts`, `listConflicts` | `POST /detect` takes overrides | No change. Frontend stops sending overrides; fields stay for compatibility (BD-13). | , | no | , |
| B11 | `service/BudgetService.java` | `summary`, `monthlyAmount` | Authoritative money | **No change required.** Optional: nothing. | , | no | existing |
| B12 | `dto/goal/GoalRequest.java`, `dto/user/PreferencesRequest.java` | records | Missing bounds (A-06) | **Optional (BD-06):** `@Digits(integer=4,fraction=2)` + `@DecimalMax("168.00")` on hours and capacity; `@Digits(integer=10,fraction=2)` on budget | , | no | validation tests |
| B13 | `exception/GlobalExceptionHandler.java` | , | maps overflow to 409 | No change. Validation prevents overflow reaching the database. | , | no | , |
| B14 | `src/test/resources/calculation-vectors/plan-vectors.json` | **new test resource** | n/a | Shared golden vectors (10.1), read by Java and TypeScript tests | Jackson (present) | **Yes** | `CalculationVectorTests` |

**Layer placement:** formulas in `service` (pure helper), rules and orchestration in `service`, transport and validation annotations in `dto`, HTTP in `controller`. No change to package structure, no new module, no microservice.

**Caller impact of removing the two public methods:** only `WhatIfScenarioService` (L150-152) and `AssistantService` (L95, L97), both in the same package (verified by search).

---

## 8. Database impact assessment

**Classification: A. No database changes required** (and no entity or repository changes either).

| Need | Existing support | Verdict |
|---|---|---|
| Scenario inputs | `what_if_scenarios`, `scenario_modifications(field_name CHECK in 5 names, numeric_value numeric(12,2) CHECK >= 0, UNIQUE(scenario_id, field_name))`; entities `WhatIfScenario`, `ScenarioModification` | sufficient |
| Scenario persistence | same, owner-scoped (`UNIQUE(owner_user_id, name)`) | sufficient |
| Goal allocations | none, and none needed (no allocator exists or is proposed) | n/a |
| Financial values | `numeric(12,2)` money, `numeric(6,2)` hours; `BigDecimal` entities | sufficient |
| Evaluation results | **deliberately not persisted**: derived values are computed on demand (consistent with `DATABASE_GAP_ANALYSIS.md`: "do not persist derived facts") | sufficient |
| Bounds not enforced by CHECK (upper limits) | enforced in the application (B2, B4, B6, B12) | no schema change |

`ddl-auto: validate` is unaffected because no mapping changes. Do **not** modify `database/schema.sql` or `database/migrations/*`. Note: `schema.sql` is headed "proposed ... Design only" while the tech steering calls it authoritative; the entities and migrations 001-004 are what the application runs against. Reconcile separately.

---

## 9. API contract proposal

### 9.1 Why a new endpoint is needed (and nothing else)

`GET /api/v1/scenarios/{id}/evaluate` requires a saved scenario, but the page evaluates unsaved and edited values, and the baseline snapshot has no scenario at all. `evaluateWithModifications` already accepts a modifications map, so the new endpoint is a thin wrapper. No new service.

### 9.2 `POST /api/v1/scenarios/evaluate`

Authentication: session cookie. CSRF: `X-XSRF-TOKEN` header required (same as other POSTs). Read-only: the handler is `@Transactional(readOnly = true)` and writes nothing.

**Request** (all fields optional; `{}` or empty body means "baseline only")

```json
{
  "modifications": {
    "AVAILABLE_WEEKLY_HOURS": 10.50,
    "REQUIRED_GOAL_HOURS": 12.60,
    "MONTHLY_INCOME": 1000.10,
    "MONTHLY_EXPENSES": 500.00,
    "SAVINGS_TARGET": 500.10
  },
  "analysisDate": "2026-11-08"
}
```

**Response 200** (existing `ScenarioEvaluationResponse`, additive fields marked +). Example for `FX-LS01` with no modifications:

```json
{
  "scenarioId": null,
  "scenarioName": null,
  "analysisDate": "2026-11-08",
  "baseline": {
    "weeklyCapacityHours": 12.90,
    "committedWeeklyHours": 0.00,
    "availableWeeklyHours": 12.90,
    "requiredGoalHours": 12.60,
    "weeklyTimeBalance": 0.30,
    "highPriorityRequiredHours": 10.00,
    "monthlyIncome": 0.00,
    "monthlyExpenses": 0.00,
    "monthlyBalance": 0.00,
    "savingsTarget": 0.00,
    "savingsGap": 0.00,
    "activeGoalBudget": 0.00,
    "conflictCount": 0
  },
  "scenario": { "...": "same shape; equals baseline when modifications is empty" },
  "deltas": { "availableWeeklyHours": 0.00, "requiredGoalHours": 0.00, "weeklyTimeBalance": 0.00,
              "monthlyIncome": 0.00, "monthlyExpenses": 0.00, "monthlyBalance": 0.00,
              "savingsGap": 0.00, "conflictCount": 0 },
  "baselineConflicts": [],
  "scenarioConflicts": [],
  "resolvedConflicts": [],
  "addedConflicts": [],
  "issues": []
}
```

New (+) fields: `analysisDate`, `issues`, and in each metrics block `weeklyCapacityHours`, `committedWeeklyHours`, `highPriorityRequiredHours`, `activeGoalBudget`. Existing consumers of `GET /{id}/evaluate` keep working.

**Issue object**

```json
{ "code": "SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY",
  "severity": "WARNING",
  "fields": ["REQUIRED_GOAL_HOURS"],
  "message": "Required goal hours (5) are lower than the 15 hours needed by your 2 active High-priority goals." }
```

**Errors** (RFC 9457 `ProblemDetail`, existing `GlobalExceptionHandler` format with `code`)

| HTTP | `code` | When |
|---|---|---|
| 400 | `INVALID_SCENARIO_FIELD` | unknown key in `modifications` (existing code) |
| 400 | `INVALID_SCENARIO_VALUE` | value negative, over a hard bound, or `AVAILABLE_WEEKLY_HOURS > 168` |
| 400 | `VALIDATION_FAILED` | bean-validation failure (`errors` map) |
| 400 | `BAD_REQUEST` | malformed JSON |
| 401 | existing | not authenticated |
| 403 | existing | missing CSRF token |

### 9.3 Frontend wording for contradictions (proposed copy)

- Notice title: "Some inputs conflict with your current plan".
- `SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY`: "Required goal hours (5 h) are lower than what your High-priority goals need (15 h). Edit those goals in Life Map to model this change; time results may not be meaningful."
- `SCENARIO_AVAILABLE_EXCEEDS_CAPACITY`: "Available hours (45 h) are higher than your weekly capacity (40 h). Change weekly capacity in Settings, or lower this value."
- Verdict suffix when any warning exists: " (inputs conflict with your current plan)".

### 9.4 Existing endpoints

| Endpoint | Change |
|---|---|
| `POST /api/v1/conflicts/detect` | Request fields change type to `BigDecimal`; JSON unchanged on the wire; frontend stops sending overrides (BD-13) |
| `GET /api/v1/conflicts` | none |
| `GET /api/v1/scenarios/{id}/evaluate` | additive response fields only |
| `POST /api/v1/scenarios/{id}/modifications` | `newValue` becomes `BigDecimal` internally; same JSON; stricter upper bound (400 `INVALID_SCENARIO_VALUE`) |
| `GET /api/v1/budget/summary` | none |

`BACKEND_API.md` and `README.md` must list the new endpoint when implemented (documentation task REG-4). `BACKEND_API.md` already lists `GET /{id}/evaluate`, while `README.md` omits it; fix both.

---

## 10. Test strategy

**No test was executed while preparing this spec.** Tests are designed first and are written before the fixes (task REG-1). Pure tests need no database and do not read `LIFESIMULATOR_DB_*`.

### 10.1 Shared golden vectors

One file, read by both tiers, so the demo engine cannot drift from the backend:

`backend/src/test/resources/calculation-vectors/plan-vectors.json` (the frontend test reads it by relative path `../backend/src/test/resources/...`).

Shape (decimals are strings, so no tier parses them as binary floats):

```json
{ "id": "LS01-A", "description": "...",
  "input": { "analysisDate": "2026-11-08",
             "preferences": { "weeklyCapacityHours": "12.90", "savingsTarget": "0.00" },
             "events": [ { "id":"e1", "dayOfWeek":1, "startTime":"09:00", "durationMinutes":240,
                           "recurrence":"WEEKLY", "eventType":"FIXED", "status":"SCHEDULED" } ],
             "goals":  [ { "id":"g1", "priority":"HIGH", "status":"IN_PROGRESS",
                           "requiredWeeklyHours":"10.00", "estimatedBudget":"0.00", "targetDate":"2027-06-30" } ],
             "income": [], "expenses": [], "modifications": {} },
  "expected": { "baseline": { "availableWeeklyHours":"12.90", "requiredGoalHours":"12.60", "weeklyTimeBalance":"0.30" },
                "scenario": {}, "baselineConflictIds": [], "scenarioConflictIds": [], "issueCodes": [] } }
```

Comparison rules: metrics exact on scale 2; conflict `id`, `type`, `severity`, `affectedItems` exact; `explanation` compared after removing thousands separators and the currency symbol (backend prints `$1234.56`, frontend `$1,234.56`).

| Vector | Purpose | Key expected values (hand-derived from 5.4) |
|---|---|---|
| `LS01-A` | `FX-LS01` baseline | available 12.90, required 12.60, balance **0.30**, no conflicts |
| `LS01-B` | same data via capacity 40.00 and commitments 1,626 min/week (five 300-min events + one 126-min event) | committed 27.10, available 12.90, balance 0.30 |
| `LS01-C` | boundary pair | required 12.60 vs available 12.60 → balance 0.00, no TIME_DEFICIT; required 12.61 → balance -0.01, TIME_DEFICIT |
| `LS01-D` | over-commitment | capacity 10.00, committed 12.00 → available 0.00 (pins BD-03 default) |
| `TM-A` | recurrence factors | WEEKLY 60 min = 1.00; BIWEEKLY 90 min = 0.75; MONTHLY 240 min = 0.923077; ONCE 120 min = 0; CANCELLED WEEKLY 600 min = 0; total committed **2.67** |
| `MN-A` | 52/12 near rounding boundaries | weekly 2.77 → 12.00; weekly 0.23 → 1.00; weekly 60.00 → 260.00; weekly 45.00 → 195.00; monthly 800.00 + weekly 60.00 → 1,060.00 |
| `LS04-A` | exact equality, savings | income 1000.10, expenses 500.00, target 500.10 → savingsGap 0.00, **no** BUDGET_CONSTRAINT |
| `LS04-B` | exact equality, goal budget | income 2599.99, PLANNING goal budget 2599.99 → **no** GOAL_BUDGET_EXCEEDS_AVAILABLE; with 2600.00 → raised |
| `LS04-C` | one cent short | balance 500.09, target 500.10 → BUDGET_CONSTRAINT, savingsGap -0.01 |
| `LS05-A` | pins current rule (BD-04 default A) | balance 300.00, PLANNING goal 900.00 due in 12 months → GOAL_BUDGET_EXCEEDS_AVAILABLE raised. Revisit if BD-04 changes. |
| `LS03-A` | `FX-LS03`, scenario `REQUIRED_GOAL_HOURS=5` | baseline conflicts `time-deficit`, `competing-priorities`; scenario conflicts `competing-priorities`; resolved `time-deficit`; issue `SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY` |
| `LS03-B` | single HIGH goal 15.00, available 10.00, scenario required 5 | scenario conflicts none; issue `SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY` |
| `LS03-C` | capacity 40.00, scenario available 45 | issue `SCENARIO_AVAILABLE_EXCEEDS_CAPACITY` |
| `EV-A` | two overlapping FIXED events, one CANCELLED | no SCHEDULE_OVERLAP (both tiers) |
| `EV-B` | ON_HOLD goal 3.00 h | counted in required (pins BD-02 default) |
| `EV-C` | missing inputs | no preferences row → capacity 40.00, savings 0.00; goal with null hours → 0 |
| `SC-A` | empty modifications | scenario equals baseline, all deltas 0, resolved and added empty |

### 10.2 Pure unit tests (no PostgreSQL)

**Backend (JUnit 5, Mockito where noted)**

| Test class (new unless stated) | Cases |
|---|---|
| `PlanningCalculatorTests` (no mocks) | factors for all recurrences, null recurrence, CANCELLED, COMPLETED event; committed sum with no `double` drift (order independence over permutations of 8 events); clamp at zero; required hours keep decimals; null hours = 0; high-priority subset; active goal budget statuses; `formatHours` (12.6, 12, 0.3); vectors `LS01-*`, `TM-A`, `EV-*` |
| `ConflictDetectionDecimalRulesTests` (Mockito, same style as `LifeGoalAndConflictUnitTests`) | each of the seven rule ids and severities unchanged; TIME_DEFICIT boundary at 0.01; override of each field with `BigDecimal`; default path equals override path for the same numbers; `LS04-*` equality cases; cancelled fixed events; null request (GET path) |
| `LifeGoalAndConflictUnitTests` (existing) | **must pass unchanged** (it passes `null` for the five overrides, which still compiles) |
| `WhatIfEvaluationTests` (Mockito) | baseline equals `ConflictDetectionService` default path for the same data (LS-01); empty modifications → single detection pass (`verify` count) and zero deltas; each field override; resolved/added computation; metrics and conflict list agree (`savingsGap = 0.00` implies no BUDGET_CONSTRAINT); `LS03-*` issues; hard validation errors |
| `ScenarioRequestValidationTests` (manual `Validator`) | `ScenarioModificationRequest`, `ScenarioEvaluationRequest`, `ConflictDetectionRequest`: negative, >2 decimals, over `9,999,999,999.99`, null, unknown field; JSON → `BigDecimal` exactness for `1000.10` and `2599.99` |
| `AssistantCapacityTextTests` (Mockito) | "can I fit" text prints 12.90 / 12.60 / 0.30 for `FX-LS01` |
| `CalculationVectorTests` | loads `plan-vectors.json`, drives `PlanningCalculator`, `ConflictDetectionService` and `WhatIfScenarioService` with mocked repositories, compares to `expected` |

**Frontend (Vitest, pending BD-08)**

| Test | Cases |
|---|---|
| `calc.parity.test.ts` | runs every vector through `capacityOf`, `detectConflicts` and `evaluateScenarioLocal`; same expected values as Java |
| `calc.cents.test.ts` | hundredths helpers: 1000.10 − 500.00 vs 500.10 equals 0; 0.1 + 0.2 handled; negative values; 3-decimal input behaviour (1.005) documented |
| `api.mapping.test.ts` | `toEvaluation` maps decimals, empty `issues`, missing optional fields |

### 10.3 Integration tests (need the local PostgreSQL; run by developers only)

| Test | Purpose |
|---|---|
| `ScenarioEvaluateEndpointIntegrationTests` (new, `@SpringBootTest` + MockMvc, `csrf()`) | `POST /scenarios/evaluate` returns baseline metrics equal to `GET /budget/summary` plus time metrics; CSRF required; 401 when anonymous; other users' data never used (two users); 400 bodies carry `code` |
| `FullStackDomainIntegrationTests` (existing) | stays green; add one assertion that `GET /scenarios/{id}/evaluate` equals `POST /scenarios/evaluate` with the same modifications |
| Persistence round trip | modifications `0.00` and `9999999999.99` persist; a value at the application bound never produces 409 |

### 10.4 LS-01: how all views obtain the same result

For `FX-LS01` every surface reads from the same pure formulas.

| Surface (after change) | Value |
|---|---|
| `PlanningCalculator` | available 12.90, required 12.60, balance 0.30 |
| `ConflictDetectionService.detectConflicts(null)` and `(request with no overrides)` | no `time-deficit` |
| `POST /scenarios/evaluate` `{}` | `baseline.weeklyTimeBalance = 0.30`, `baselineConflicts = []` |
| `GET /scenarios/{id}/evaluate` | same numbers |
| `AssistantService` text | "12.90 h available ... 12.6 h/week ... balance 0.30 h" |
| Overview / Conflict Center / What-If / Schedule / Life Map (personal) | all render values from the same `plan` response: "0.3 h spare", no deficit conflict, What-If baseline column equals Overview |
| Demo mode via `calc.ts` | same, proven by `calc.parity.test.ts` |

### 10.5 LS-03: detecting and showing an infeasible or contradictory scenario

`LS03-A` response (abridged):

```json
{ "baselineConflicts":[{"id":"time-deficit"},{"id":"competing-priorities"}],
  "scenarioConflicts":[{"id":"competing-priorities"}],
  "resolvedConflicts":[{"id":"time-deficit"}], "addedConflicts":[],
  "issues":[{"code":"SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY","severity":"WARNING",
             "fields":["REQUIRED_GOAL_HOURS"],
             "message":"Required goal hours (5) are lower than the 15 hours needed by your 2 active High-priority goals."}] }
```

The page shows the warning notice from 9.3 above the table and the qualified verdict. Hard-invalid input (`AVAILABLE_WEEKLY_HOURS = 200`) returns 400 `INVALID_SCENARIO_VALUE`; the form shows the message under the field using the existing `FormError`/`errorMessage` path.

### 10.6 Regression coverage per defect

| Defect | Pure test | Integration test | Manual |
|---|---|---|---|
| LS-01 | `LS01-A..D`, `AssistantCapacityTextTests`, `WhatIfEvaluationTests`, `calc.parity.test.ts` | evaluate vs summary | REG-3 steps 1-4 |
| LS-02 | `WhatIfEvaluationTests` (single pass), controller wiring test via Mockito service, `api.mapping.test.ts` | `ScenarioEvaluateEndpointIntegrationTests` | REG-3 step 5: browser network tab shows exactly one `POST /scenarios/evaluate` per run, no `/conflicts/detect` with money overrides |
| LS-03 | `LS03-A..C`, validation tests | 400 shape | REG-3 step 6 |
| LS-04 | `LS04-A..C`, `MN-A`, request validation, `calc.cents.test.ts` | persistence round trip | REG-3 step 7 (enter income 1000.10, expenses 500, target 500.10 in What-If) |
| LS-05 | `LS05-A` pins current rule | none | decision outcome recorded under BD-04 |

### 10.7 Commands for later (not run now)

- Backend pure tests: `.\mvnw.cmd test -Dtest=PlanningCalculatorTests,ConflictDetectionDecimalRulesTests,WhatIfEvaluationTests,ScenarioRequestValidationTests,AssistantCapacityTextTests,CalculationVectorTests,LifeGoalAndConflictUnitTests` from `backend/`.
- Frontend: `pnpm test:unit` (after BD-08), `pnpm typecheck`, `pnpm build`.
- DB-backed tests: only with `LIFESIMULATOR_DB_*` set to a local development database.

---

## 11. Implementation roadmap

Tasks are small and reviewable, in dependency order. Each Java or TypeScript behaviour change comes after its failing test (REG-1). Tasks marked *optional* are not required for the acceptance criteria. Nothing is included that the investigation showed to be unnecessary (see 11.3).

### 11.1 Task list

**Group 1: Calculation definitions and agreed domain rules**

- **DEF-1 Approve decisions.** Objective: resolve BD-01 to BD-14 (section 13). Files: this spec only. Depends on: none. Tests: none. Acceptance: BD-01, BD-05, BD-08, BD-09 have recorded answers; others accept the stated defaults. Risk: Low.
- **DEF-2 Golden vectors.** Objective: create the vector file (10.1) with values derived by hand from section 5.4, not from running code. Files: `backend/src/test/resources/calculation-vectors/plan-vectors.json`. Depends on: DEF-1 (BD-01, BD-02, BD-03). Tests: `CalculationVectorTests` loads it. Acceptance: every vector reviewed by a second person. Risk: Low.

**Group 6 (first part): Regression tests before fixes**

- **REG-1 Write failing tests.** Objective: encode LS-01 to LS-05 as tests that fail on today's code. Files: `PlanningCalculatorTests`, `ConflictDetectionDecimalRulesTests`, `WhatIfEvaluationTests`, `ScenarioRequestValidationTests`, `AssistantCapacityTextTests`, `CalculationVectorTests` (all new under `backend/src/test/java/.../service/`). Depends on: DEF-2. Acceptance: tests compile against the planned signatures and fail for the right reasons. Risk: Low.

**Group 5: Financial precision corrections**

- **FIN-1 Exact request type.** Objective: `ConflictDetectionRequest` to `BigDecimal` plus bounds (B2). Files: `dto/conflict/ConflictDetectionRequest.java`. Depends on: REG-1. Tests: `ScenarioRequestValidationTests`, existing `LifeGoalAndConflictUnitTests` still compiles. Acceptance: JSON `1000.10` binds to exactly `1000.10`; negatives rejected with 400. Risk: Low (wire compatible).
- **FIN-2 Exact modification type.** Objective: `Double` to `BigDecimal` for scenario values (B8). Files: `dto/scenario/ScenarioModificationRequest.java`, `controller/WhatIfScenarioController.java` (addModification only), `service/WhatIfScenarioService.java` (addModification only). Depends on: FIN-1. Tests: validation tests; existing `FullStackDomainIntegrationTests` unchanged. Acceptance: same JSON accepted; over-bound values return 400, not 409. Risk: Low.

**Group 2: Backend calculation unification**

- **BE-1 `PlanningCalculator`.** Files: `service/PlanningCalculator.java` (new). Depends on: REG-1. Tests: `PlanningCalculatorTests`, vectors. Acceptance: all `LS01-*`, `TM-A`, `EV-*` pass. Risk: Low.
- **BE-2 Rules on exact decimals.** Files: `service/ConflictDetectionService.java`. Depends on: BE-1, FIN-1, BD-01. Tests: `ConflictDetectionDecimalRulesTests`, existing unit test. Acceptance: no `FLOOR`, `intValue()`, `Float`, or `double` on business values in the class; rule ids, types, severities unchanged; `LS04-*` pass. Risk: **Medium** (behaviour change: see R-01).
- **BE-3 Server evaluator on shared definitions.** Files: `service/WhatIfScenarioService.java` (evaluateWithModifications, buildMetrics), `dto/scenario/ScenarioEvaluationResponse.java`. Depends on: BE-2. Tests: `WhatIfEvaluationTests`. Acceptance: baseline equals the Conflict Center default path for the same data; empty modifications give one detection pass; response JSON as in 9.2. Risk: Medium.
- **BE-4 Assistant text.** Files: `service/AssistantService.java` (L95-97, L119-124 only). Depends on: BE-1. Tests: `AssistantCapacityTextTests`. Acceptance: no calculation left in the class. Risk: Low.
- **BE-5 Stateless evaluate endpoint.** Files: `controller/WhatIfScenarioController.java`, `dto/scenario/ScenarioEvaluationRequest.java` (new). Depends on: BE-3, VAL-1, BD-09. Tests: controller wiring, integration test. Acceptance: contract in 9.2; CSRF enforced; no `SecurityConfig` change. Risk: Low.

**Group 4: Scenario validation**

- **VAL-1 Hard validation.** Files: `WhatIfScenarioService.java` (`validateModifications`), request DTOs. Depends on: FIN-2. Tests: validation tests. Acceptance: table in 3.3; 400 with `INVALID_SCENARIO_VALUE`; never 409/500. Risk: Low.
- **VAL-2 Contradiction issues.** Files: `WhatIfScenarioService.java` (`buildIssues`), `ScenarioEvaluationResponse.java`. Depends on: BE-3, BD-05. Tests: `LS03-A..C`. Acceptance: same issue codes from the backend and from `evaluateScenarioLocal`. Risk: Low.
- **VAL-3 Server-side DTO bounds (optional).** Files: `dto/goal/GoalRequest.java`, `dto/user/PreferencesRequest.java`. Depends on: BD-06. Tests: validation tests. Acceptance: overflow of `numeric(6,2)` impossible via the API. Risk: Low-Medium (rejects previously accepted API input).

**Group 3: Frontend integration**

- **FE-1 Contract.** Files: `frontend/src/lib/types.ts`, `frontend/src/lib/api.ts`. Depends on: contract 9.2 (can precede BE-5). Tests: `api.mapping.test.ts`. Acceptance: typecheck passes. Risk: Low.
- **FE-2 Test tooling.** Files: `frontend/package.json`, `frontend/pnpm-lock.yaml`, `frontend/vitest.config.ts`. Depends on: BD-08. Acceptance: `pnpm test:unit` runs. Risk: Low (dev dependency only).
- **FE-3 Demo engine alignment.** Files: `frontend/src/lib/calc.ts`. Depends on: DEF-2, FE-2. Tests: `calc.parity.test.ts`, `calc.cents.test.ts`. Acceptance: all vectors identical to Java; header comment states demo-only. Risk: Medium (demo behaviour changes with BD-01).
- **FE-4 Plan state.** Files: `frontend/src/state/workspace.tsx`. Depends on: FE-1, FE-3, BE-5. Tests: manual (REG-3). Acceptance: `ws.capacity`, `ws.baseline`, `ws.conflicts` come from one response in personal mode; fallback labelled; no `availableRef`. Risk: Medium.
- **FE-5 What-If page.** Files: `frontend/src/pages/WhatIf.tsx`. Depends on: FE-4, VAL-2. Acceptance: one POST per run; no arithmetic on baseline in `Comparison`; warnings displayed. Risk: Medium.
- **FE-6 Life Map and tidy-ups.** Files: `frontend/src/pages/LifeMap.tsx` (required); `Overview.tsx`, `Conflicts.tsx`, `scenario.ts`, `Budget.tsx`, `forms.tsx` (optional). Depends on: FE-4. Acceptance: Life Map money panel reads plan metrics. Risk: Low.

**Group 6 (second part): Verification**

- **REG-2 DB-backed tests.** Files: new `ScenarioEvaluateEndpointIntegrationTests`; one assertion added to `FullStackDomainIntegrationTests`. Depends on: BE-5. Risk: Low.
- **REG-3 Manual checklist.** Steps: (1) load `FX-LS01` in personal mode; (2) Overview shows "0.3 h spare"; (3) Conflict Center shows no time deficit; (4) What-If baseline column shows 12.9/12.6/+0.3 with no deficit; (5) network tab shows one `POST /scenarios/evaluate`; (6) set required hours below High-priority hours and see the warning; (7) enter income 1000.10, expenses 500, target 500.10 and see no budget conflict; (8) repeat 1-4 in demo mode with the same data. Risk: Low.
- **REG-4 Documentation.** Files: `BACKEND_API.md`, `README.md` (new endpoint, response fields). A separate request is recommended to refresh `.kiro/steering` (not edited here). Risk: Low.

### 11.2 Implementation order

`DEF-1 → DEF-2 → REG-1 → FIN-1 → FIN-2 → BE-1 → BE-2 → BE-3 → VAL-1 → VAL-2 → BE-4 → BE-5 → FE-1 → FE-2 → FE-3 → FE-4 → FE-5 → FE-6 → VAL-3 (optional) → REG-2 → REG-3 → REG-4`

### 11.3 Deliberately not included

No database or migration task; no new service or evaluator; no goal allocation engine; no `GET /planning/summary` endpoint (BD-09); no change to `BudgetService`; no money library; no AI or authentication changes; no steering, hook, or legacy-frontend edits; no change to the `GET /conflicts` endpoints.

### 11.4 Suggested agent assignment (per `kiro-crew` steering, for transparency)

| Agent | Work |
|---|---|
| `context-gatherer` | Before BE-3 and FE-4: re-read the files at the then-current line numbers (the working tree has uncommitted changes) |
| `general-task-execution` (parallel) | Vector file DEF-2 and Java pure tests (REG-1) in one stream; FE-1 and FE-2 in another |
| Main agent | BE-2, BE-3, FE-3, FE-4 (cross-cutting, order-sensitive) |

---

## 12. Acceptance criteria

All are measurable and checked by test, search, or review. "Search" means a text search of the named files.

| ID | Criterion | How verified |
|---|---|---|
| AC-01 | **One authoritative result per shared metric.** For every vector, `capacity, committed, available, required, weeklyTimeBalance, monthlyIncome, monthlyExpenses, monthlyBalance, savingsGap, activeGoalBudget, highPriorityRequiredHours, conflictCount` are identical across `PlanningCalculator`, `ConflictDetectionService` default path, `WhatIfScenarioService` (saved and ad hoc), and `AssistantService` text | `CalculationVectorTests`, `WhatIfEvaluationTests` |
| AC-02 | **No conflicting weekly time balance.** `FX-LS01` yields 12.90 / 12.60 / +0.30 and no TIME_DEFICIT on Overview, Conflict Center, What-If baseline, Schedule, Life Map and Assistant, in personal and demo mode | `LS01-A..D`, `calc.parity.test.ts`, REG-3 |
| AC-03 | **What-If uses backend evaluation.** In personal mode one `POST /scenarios/evaluate` per run; zero client arithmetic on baseline or scenario metrics; no `/conflicts/detect` call carrying money overrides | search `WhatIf.tsx` and `workspace.tsx` for `scenarioOverrides` and `b.MONTHLY_` arithmetic (none in the personal path); network trace |
| AC-04 | **Contradictory scenarios detected consistently.** `LS03-A..C` return the expected issue codes from the backend and from `evaluateScenarioLocal`; hard-invalid input returns 400 `INVALID_SCENARIO_VALUE`, never 409/500 | tests |
| AC-05 | **No avoidable precision error.** `LS04-A..B` produce no budget conflicts; `LS04-C` produces one. Search finds no `Float`, `float`, `Double`, `double`, `intValue()`, `FLOOR` on business values in `ConflictDetectionRequest`, `ConflictDetectionService`, `WhatIfScenarioService`, `PlanningCalculator`, or the available/required/balance lines of `AssistantService` (L95-97, L119). Frontend shared comparisons use hundredths | tests + search |
| AC-06 | **Existing functionality preserved.** `LifeGoalAndConflictUnitTests` and `FullStackDomainIntegrationTests` pass unmodified; the seven conflict ids, types and severities are unchanged; no existing JSON field is renamed or removed; demo mode works with the network disabled | test runs, JSON snapshot test, REG-3 |
| AC-07 | **No duplicate engine.** Exactly one new class contains calculation logic (`PlanningCalculator`); no second evaluator service; the two public calculation methods on `ConflictDetectionService` are gone; `calc.ts` is documented demo-only and bound to the shared vectors | review + search |
| AC-08 | **No unnecessary database change or dependency.** `git diff` shows no change under `database/`, `backend/.../entity/`, `backend/.../repository/`, or `backend/pom.xml`; the only possible new dependency is `vitest` (dev, frontend), and only if BD-08 is approved | `git diff --stat` |
| AC-09 | **Bounded cost.** `POST /scenarios/evaluate` runs at most two conflict-detection passes, and one when modifications are empty | `verify(times(n))` in Mockito test |
| AC-10 | **Documentation current.** `BACKEND_API.md` and `README.md` list the endpoint and new fields | review |

---

## 13. Risks and unresolved business decisions

### 13.1 Business decisions requiring your approval

"Default" is what the roadmap assumes if you do not decide; every default preserves today's behaviour except BD-01, which is the point of LS-01.

| ID | Decision | Options | Recommended / default | Blocks | Effect |
|---|---|---|---|---|---|
| **BD-01** | Precision of time comparisons (LS-01) | (a) exact decimals at scale 2; (b) whole hours (floor available, ceil required) everywhere; (c) leave | **(a)** | BE-2, DEF-2 | Under (a) users with fractional hours may see new or removed TIME_DEFICIT conflicts compared with truncation. Under (b) Overview would show -1 instead of +0.3 for `FX-LS01`. |
| BD-02 | Do ON_HOLD goals consume weekly time? | (a) yes (today); (b) no | **(a)** for Phase 1 | none | One predicate in `PlanningCalculator` and `calc.ts` if changed later |
| BD-03 | Commitments exceed capacity | (a) clamp, no conflict (today); (b) also expose `overCommittedHours` metric; (c) new conflict type | **(a)** | none | (c) is a new rule and out of scope |
| **BD-04** | Goal funding rule (LS-05) | A keep; B per-goal monthly need over horizon vs surplus after savings; C cumulative; D needs new data | **A** now, decide B/C later | none | B or C change when GOAL_BUDGET_EXCEEDS_AVAILABLE fires |
| **BD-05** | Contradictory scenarios (LS-03) | (a) warn, rule unchanged; (b) warn and cap `highRequired` at the scenario's required hours; (c) reject with 400 | **(a)** | VAL-2 | (b) hides the contradiction in the numbers; (c) blocks legitimate "postpone one High goal" experiments, because the scenario cannot say which goal changed |
| BD-06 | Server-side hour bounds | hard max 168 for `AVAILABLE_WEEKLY_HOURS` (proposed); optional 168 for goal hours and capacity | scenario bound yes; others optional | VAL-3 | API clients sending >168 start receiving 400 |
| **BD-07** | Keep `calc.ts` as the demo engine with shared vectors | keep; or demo posts data to a backend endpoint | **keep** | FE-3 | The alternative breaks the offline-demo principle and needs an unauthenticated endpoint (a security change) |
| **BD-08** | Add `vitest` (dev dependency) | add; or backend-only vectors (demo parity then unverified) | **add** | FE-2, FE-3 | One devDependency and a lockfile change |
| **BD-09** | Baseline snapshot API | reuse `POST /scenarios/evaluate` with empty modifications; or new `GET /planning/summary` | **reuse** | BE-5, FE-4 | The alternative adds an endpoint that duplicates the same data |
| BD-10 | Per-entry rounding before summing 52/12 amounts | keep (backend and frontend agree); or sum then round | **keep** | none | Changes totals by at most a few cents |
| BD-11 | Events with status COMPLETED count toward weekly load | keep counting; or exclude | **keep** | none | Recurring events rarely become "completed" |
| BD-12 | Retire `frontend/index.legacy.html` and `frontend/js/*` | separate decision | not in this phase | none | Removes a divergent third implementation |
| BD-13 | Deprecate override fields on `/conflicts/detect` | keep; or deprecate | **keep for now** | none | No external clients known |
| BD-14 | New helper class vs methods on `ConflictDetectionService` | `PlanningCalculator` (recommended); or no new class | **PlanningCalculator** | BE-1 | Without it, formula tests need Mockito |

### 13.2 Risks

| ID | Risk | Mitigation |
|---|---|---|
| R-01 | User-visible change: exact decimals replace truncation and floor, so some plans gain or lose a TIME_DEFICIT | Approve BD-01 explicitly; vector coverage; release note |
| R-02 | Personal-mode time KPIs depend on one more async call | First plan call is part of the initial load; stale-while-revalidate afterwards; fallback labelled "estimated locally" on error |
| R-03 | Demo engine drifts from backend again | Shared vectors in both test suites; run both in CI |
| R-04 | `ConflictDetectionRequest` type change | JSON is wire compatible; confirm with a pure bind test (VAL tests) |
| R-05 | `Metrics` record gains fields | Only `WhatIfScenarioService` constructs it (verified by search); update in the same change |
| R-06 | Steering documents are stale (frontend technology, unimplemented features) and can mislead future work | Not edited here by instruction; recommend a separate update |
| R-07 | DB-backed tests cannot be run in this analysis | Pure tests cover rules and formulas; DB tests listed for developers |
| R-08 | Working tree has 89 uncommitted changes; line numbers may move | Commit or stash a baseline before implementation; re-read before editing |
| R-09 | `vitest` and Vite versions: a Vitest issue tracker entry ([vitest-dev/vitest#10610](https://github.com/vitest-dev/vitest/issues/10610)) refers to a vulnerability in Vite 8.0.0 to 8.0.15; only the search snippet was read, not the advisory | When adding `vitest`, check the installed `vite` version and update if it falls in that range |
| R-10 | Two read passes inside one `READ COMMITTED` transaction could mix data under concurrent edits | Low impact; not addressed in Phase 1 |
| R-11 | Behaviour of Jackson/Bean Validation for `Map<String, @DecimalMin BigDecimal>` in Spring Boot 4 was not executed here | Cover with `ScenarioRequestValidationTests` before relying on it |
| R-12 | `GlobalExceptionHandler` maps database overflow to 409 | Prevented by VAL-1/VAL-3, not by changing the handler |

---

## 14. Files that must NOT be modified in this phase

| Area | Paths | Reason |
|---|---|---|
| Database | `database/schema.sql`, `database/migrations/**`, `database/*.md`, `database/discovery-audit/**` | Impact class A; schema changes need separate approval |
| Persistence layer | `backend/src/main/java/com/novaris/lifesimulator/entity/**`, `.../repository/**` | No change needed |
| Authentication and recovery | `AuthController`, `AuthService`, `PasswordRecoveryController/Service`, `SecurityQuestionController/Service`, `RecoverySecurityProperties`, `config/SecurityConfig.java`, `security/**`, `dto/auth/**`, `dto/recovery/**`, `dto/security/**` | Out of scope; `SecurityConfig.java` already has uncommitted changes by others |
| Unaffected services and controllers | `BudgetService`, `BudgetController`, `IncomeController`, `ExpenseController`, `LifeGoalController`, `LifeGoalService`, `ScheduleEventController`, `ScheduleEventService`, `UserController`, `UserService`, `AuditLogService` | Already correct for this phase |
| `AssistantService` beyond calculation lines | provider, intent parsing, drafts | No AI changes in this phase; only L95-97 and L119-124 may change |
| Build and wrapper | `backend/pom.xml`, `mvnw`, `mvnw.cmd`, `.mvn/**`, `effective-pom*`, `.env.example`, `settings.json`, `.gitignore` | No backend dependency or config change |
| Kiro configuration | `.kiro/steering/**`, `.kiro/hooks/**`, `.kiro/logs/**`, `.kiro/specs/schedule-events-crud/**`, `.kiro/specs/csrf-cookie-persistence/**` | Instruction forbids editing |
| Frontend generated or vendor | `frontend/dist/**`, `frontend/node_modules/**`, `frontend/.figma/**`, `frontend/public/**` | Generated or platform-managed |
| Frontend shell and unrelated pages | `frontend/index.html`, `frontend/vite.config.ts`, `frontend/tsconfig.json`, `frontend/AGENTS.md`, `frontend/src/router.tsx`, `frontend/src/state/session.tsx`, `frontend/src/pages/auth/**`, `frontend/src/pages/Settings.tsx`, `frontend/src/components/ui/**`, `frontend/src/components/shell/**` | Unrelated to calculations |
| Legacy frontend | `frontend/index.legacy.html`, `frontend/js/app.js`, `frontend/js/api-client.js` | Not served by `index.html`; retirement is BD-12 |
| IDE folders | `.idea/**`, `.vscode/**` | Not project logic |

---

## Appendix A. Verification log

Files read in full or in the cited ranges: `ConflictDetectionService`, `WhatIfScenarioService`, `BudgetService`, `AssistantService`, `LifeGoalService` (calculation parts), `ScheduleEventService` (validation), `ConflictDetectionController`, `WhatIfScenarioController`, `GlobalExceptionHandler`, `ConcurrencyConfig`, `SecurityConfig` (matchers), entities `LifeGoal`, `UserPreferences`, `ScheduleEvent`, `WhatIfScenario`, `ScenarioModification`, DTOs `ConflictDetectionRequest`, `ConflictResponse`, `ScenarioEvaluationResponse`, `ScenarioModificationRequest`, `GoalRequest`, `BudgetEntryRequest`, `BudgetSummaryResponse`, `PreferencesRequest`, `ScheduleEventRequest`, `pom.xml`, `LifeGoalAndConflictUnitTests`, `database/schema.sql`, `frontend/src/lib/{calc,api,types,format,demo}.ts`, `state/workspace.tsx`, `pages/{Overview,Conflicts,WhatIf,Schedule,LifeMap,Budget,Assistant}.tsx` (relevant parts), `pages/assistant/answers.ts`, `components/domain/{scenario.ts,forms.tsx}`, `lib/parser.ts` (calculation use), `frontend/js/app.js` (calculation functions), `frontend/package.json`, `tsconfig.json`, `vite.config.ts`, `tests/domain.test.mjs`, `BACKEND_API.md`, `README.md`, `database/API_MAPPING.md`, steering and existing specs (structure only).

Commands run: `node -v` (v26.13.0); one `node -p` expression printing `Math.fround` values for six sample amounts (no project code, no database); `git status --short` and `git log -1` (read-only). No Maven, no tests, no SQL, no installs.

Web source used: [Vitest 4.1 release notes](https://main.vitest.dev/blog/vitest-4-1) (Vite 8 support). Content was rephrased for compliance with licensing restrictions.

## Appendix B. Known limits of this analysis

1. The original audit input for LS-01 is unavailable; `FX-LS01` is a reconstruction that reproduces the reported symptoms.
2. Java was not compiled or run. Claims about `BigDecimal.valueOf(float)` widening follow the Java language rules, and the float values were computed in Node (`Math.fround`). They should be confirmed by `LS04-*` once implemented.
3. Line numbers come from the working tree at analysis time and will shift.
4. The Spring Boot 4 / Jackson / Bean Validation behaviours in R-11 are untested here.
5. No performance measurement was made.

## Appendix C. Implementation record (2026-11-08)

Sections 1 to 14 above are the original read-only analysis. This appendix records what was built under the later implementation authorization. Where it disagrees with an earlier section, this appendix describes the shipped behaviour.

### C.1 Decisions applied

BD-01 to BD-14 were approved as recommended in section 13 and are implemented as written, with these specifics:

| ID | As shipped |
|---|---|
| BD-01 / BD-10 | `BigDecimal`, scale 2, `HALF_UP`, rounded per entry. Frontend demo engine uses integer hundredths. |
| BD-02 | `ON_HOLD` goals count toward weekly required hours. Active HIGH goal = priority `HIGH` and status not `COMPLETED`, so `ON_HOLD` HIGH goals are included in `highPriorityRequiredHours`. |
| BD-03 / BD-04 | Available-hours clamp at 0 and the goal-funding comparison are unchanged. |
| BD-05 | Contradictory scenarios return warnings in `issues` (HTTP 200), not errors. |
| BD-06 | Input bounds applied (C.3). |
| BD-07 | Demo mode stays offline and uses `frontend/src/lib/calc.ts`. |
| BD-08 | Vitest 4.1.0 added as the only new dependency (frontend dev, pinned exact). |
| BD-09 | Reused the stateless endpoint `POST /api/v1/scenarios/evaluate`. |
| BD-11 | `COMPLETED` events still count toward committed hours. |
| BD-12 | `frontend/js/*` and `index.legacy.html` were not changed or deleted. |
| BD-13 | `POST /conflicts/detect` keeps all override fields. |
| BD-14 | `PlanningCalculator` introduced as the single calculation helper. |

### C.2 Deviations from the text above

1. **`PlanningCalculator` is `public final`** (not package-private), with public nested records `Inputs` and `Snapshot`. `ConflictDetectionService` is Spring-proxied and exposes them in public methods.
2. **`ConflictDetectionService`** gained `loadSnapshot()` and `detect(Snapshot, Inputs, LocalDate)`. `calculateCommittedWeeklyHours` and `calculateGoalHours` were removed. `WhatIfScenarioService` now takes 4 constructor arguments.
3. **Zero-cost guard (defect fix).** `GOAL_BUDGET_EXCEEDS_AVAILABLE` fires only when the active goal budget is greater than 0. Before, a negative monthly balance produced "Your active goals require $0.00". The approved comparison (BD-04) is unchanged. Applied in the backend, `calc.ts` and Life Map.
4. **Type changes.** `ConflictDetectionRequest` fields and `ScenarioModificationRequest.newValue` are `BigDecimal`. `ScenarioModificationResponse.newValue` changed from `Double` to `BigDecimal`. JSON stays numeric, but values are now exact. `ScenarioEvaluationResponse` gained `analysisDate`, `issues` and four additive `Metrics` fields (`weeklyCapacityHours`, `committedWeeklyHours`, `highPriorityRequiredHours`, `activeGoalBudget`).
5. **No local fallback in personal mode.** If the backend evaluation fails, figures show `—` (or `…` while loading) and the What-If page shows an error state. A labelled local estimate was rejected.
6. **Frontend request lifecycle** lives in `src/lib/plan.ts` (`derivePlanView`, `schedulePlanRequest` with 250 ms debounce, abort and stale-response guard, `createLatestRunner`) and `src/lib/abort.ts`. `api.detectConflicts`, `api.evaluateScenario` and `ConflictOverrides` were removed; `api.evaluate` and strict response validation (`toEvaluation`, error `INVALID_RESPONSE`) were added.
7. **Build fix.** `frontend/tsconfig.json` had `ignoreDeprecations: "6.0"` while TypeScript 5.9.3 is installed (TS5103), so typecheck failed before any change. That option and `baseUrl` were removed.
8. **`frontend/tests/domain.test.mjs` rewritten.** It now checks `/scenarios/evaluate` and reports its real assertion count (36), instead of a hard-coded "30/30" (the old file ran 36 assertions).
9. **Test name.** The spec named `WhatIfEvaluationTests`; the equivalent coverage is `ScenarioEvaluationServiceTests`.

### C.3 Validation bounds

| Field | Rule |
|---|---|
| `AVAILABLE_WEEKLY_HOURS` | 0 to 168, else `400 INVALID_SCENARIO_VALUE` |
| `REQUIRED_GOAL_HOURS` | 0 to 9999.99 |
| `MONTHLY_INCOME`, `MONTHLY_EXPENSES`, `SAVINGS_TARGET` | 0 to 9999999999.99 |
| More than 2 decimals | Rounded `HALF_UP` (kept for client compatibility) |
| `GoalRequest` hours / budget | hours at most 168, budget at most 9999999999.99 |
| `PreferencesRequest` capacity / savings | capacity at most 168, savings at most 9999999999.99 |
| `ConflictDetectionRequest` | hours at most 9999.99, money at most 9999999999.99 (`400 VALIDATION_FAILED`) |

Saved scenarios with legacy out-of-range stored values still evaluate. Hard validation applies to incoming requests only.

### C.4 Verification (real counts)

Only pure or mocked tests were run. No database was opened and no `@SpringBootTest` class was executed.

| Check | Result |
|---|---|
| Baseline backend pure tests (before changes) | 31 passed |
| Final backend pure tests, 12 classes | **139 run, 0 failed, 0 errors, 0 skipped**, BUILD SUCCESS |
| Frontend typecheck | baseline FAILED (TS5103); now passes (exit 0) |
| Frontend contract test (`domain.test.mjs`) | 36 of 36 assertions |
| Frontend Vitest | 6 files, **79 passed** |
| Frontend production build | succeeds (output to a temp folder, `frontend/dist` untouched); only the existing chunk-size warning |
| Red run of `calc.regression.test.ts` on the old `calc.ts` | 3 failed, 1 passed (LS-01 deficit, cancelled overlap, cancelled day load) |
| Mutation checks (temporary, then restored; file hash matched) | per-goal truncation: 17 tests failed; floor of available: 16 failed; float money: 27 failed |

Backend class counts: PlanningCalculatorTests 24, ConflictDetectionDecimalRulesTests 16, ScenarioEvaluationServiceTests 24, ScenarioRequestValidationTests 9, AssistantCapacityTextTests 3, CalculationVectorTests 22, WhatIfScenarioControllerTests 9, PlanningServicesWiringTests 1, LifeGoalAndConflictUnitTests 2, RecoveryRateLimiterTests 13, PasswordRecoveryServiceTests 8, SecurityQuestionServiceTests 8.

The shared golden vectors are in `backend/src/test/resources/calculation-vectors/plan-vectors.json` (22 vectors, expectations derived by hand, fixture FX-LS01 still labelled "reconstructed"). `CalculationVectorTests` and `frontend/tests/calc.parity.test.ts` both read that file.

### C.5 Not verified (blocked) and known limits

1. **Blocked by design:** `FullStackDomainIntegrationTests`, `BudgetIntegrationTests`, `SecurityIntegrationTests`, `LifeSimulatorApplicationTests`, `PersistenceLayerIntegrationTests`, `UserPersistenceIntegrationTests` need the live database. They compile (`test-compile` succeeds) but were never run.
2. **Spring context startup and the Security/CSRF path of `POST /scenarios/evaluate` are unverified.** `PlanningServicesWiringTests` partly covers wiring (real services under transaction proxies over mocked repositories). `WhatIfScenarioControllerTests` use standalone MockMvc with no security filter.
3. **No browser or component-render test.** UI behaviour is covered at the view-model level (`plan.ts`, `calc.ts`), not by rendering pages.
4. **Vite 8.0.5** is installed, which falls in the range reported in Vitest issue #10610 (Vite 8.0.0 to 8.0.15). It was not upgraded. Tests pass on this combination.
5. **Remaining local arithmetic in personal mode:** the Overview saved-scenario list (`scenarioDeltas`) subtracts exact hundredths from backend baseline values for a one-line summary. Overview and Budget `utilization` is still computed in the browser.
6. **Not fixed (out of scope or protected):** `CurrentUserService.requireUserId()` does a database lookup per call; `saveScenario` in personal mode upserts fields one by one, so a partial failure is possible; the steering documents still describe a vanilla-JS frontend and list implemented features as missing.
