# Life Simulator: Implementation Roadmap for the Nine Approved Capabilities

**Status update (2026-11-14; later AI platform & lifecycle updates on 2026-11-20/21): the nine capabilities have been built.** The design that was actually implemented is in [AGENT_ARCHITECTURE.md](AGENT_ARCHITECTURE.md) (plus [DECISION_INPUT.md](DECISION_INPUT.md) and [AGENT_LIFECYCLE.md](AGENT_LIFECYCLE.md)); the table below is the 2026-11-14 status snapshot (later live OpenRouter/Gemini checks and the personal-mode browser test are recorded in [AI_PLATFORM_VERIFICATION_REPORT.md](AI_PLATFORM_VERIFICATION_REPORT.md) and [TESTING.md](TESTING.md)). The plan text in sections 0 to 4 is kept as the record of the original reasoning. Where it differs from the build (for example `decisions`/`decision_alternatives`/`reports` tables, `/decisions/{id}/evaluate`, the `OVERRIDE`-only change set), **the build and AGENT_ARCHITECTURE.md are authoritative**: alternatives are typed changes evaluated by one engine and stored inside immutable `analysis_runs`, there is no separate `reports` table, and reports are built from stored analyses.

| # | Capability | Status | What exists | What is not there |
|---|------------|--------|-------------|-------------------|
| C1 | AI Reasoning Copilot | Implemented; **not verified against a real provider** | Conversation with validated operations, confirmation, duplicate and correction handling, plan/execute/explain flow, repair and grounding, Gemini and OpenAI-compatible (LM Studio) adapters, two provider settings areas | A real provider conversation has not been run end to end (see the final report). All automated Agent tests use a scripted model behind the real adapters |
| C2 | Advanced Decision Intelligence | Implemented | `compare_alternatives`: up to 6 alternatives scored on weighted criteria chosen from a catalog of eight exact engine metrics (time balance, monthly balance, conflicts, balance above the reserve, free hours, required hours, money in, money out), with a fixed direction each, per-criterion contributions that add up to the score, trade-offs and ranking stability. Reachable without AI through the Decision Lab builder | Criteria come from the fixed catalog: formulas written by the user are not supported. The score is a decision aid |
| C3 | Personal Decision Simulation | Implemented | `run_simulation` over typed changes (nineteen change types); parity with the existing What If engine is tested. The Decision Lab builder lets a person describe up to six options of up to twenty changes without AI | Weekly effort and monthly money only |
| C4 | Independent Product Architecture | Implemented (a constraint) | Enforced by `ArchitectureRulesTests` | Nothing to add |
| C5 | Long-Term Trajectory Simulation | Implemented | `project_trajectory`, up to 60 months, explicit assumptions | No inflation, growth or interest unless the user states it |
| C6 | Risk & Uncertainty Analysis | Implemented | Exact sensitivity, margins, risk register, seeded sampling over user-given ranges | Probabilities are never invented; sampling is an estimate of the given ranges, not a forecast |
| C7 | Goal Optimization & Prioritization | Implemented | `prioritize_goals`: explicit score, exact search up to 14 objectives, greedy beyond (labelled) | The score formula is fixed |
| C8 | Decision History & Learning | Implemented | Decision records, numbered analysis versions, chosen alternative, outcomes, accuracy per metric | Accuracy needs outcomes that carry a plan figure; no automatic learning that changes future results |
| C9 | Decision Reports & Insights | Implemented | JSON, CSV and print-ready HTML from stored results, rule-based insights | No server-side PDF (print the HTML page) |

Still not built: brute-force rate limiting of **login** (closed area), browser/UI automated tests beyond the smoke script.

Labels used throughout: **Existing** = in the repository today (path given); **Extension point** = existing and verified in [EXTENSION_POINTS.md](EXTENSION_POINTS.md) (`E1`...`E17`); **Proposed** = does not exist yet. File and table names marked Proposed are suggestions, not a promise.

## 0. Starting position (what is already true)

| Fact | Where |
|---|---|
| One authoritative formula set for hours and money, exact decimals | `service/PlanningCalculator` (E1) |
| One consistent read of the user's plan, reusable under changed inputs | `PlanningCalculator.Snapshot`, `ConflictDetectionService.loadSnapshot/detect` (E2) |
| Baseline-vs-scenario comparison with validation and contradiction warnings | `WhatIfScenarioService.evaluateSnapshot` (E3) |
| Scenarios are limited to **five numeric overrides** (code, DB CHECK, frontend) | `ALLOWED_FIELDS`, `scenario_modifications_field_chk`, `SCENARIO_FIELDS` |
| Atomic, owner-isolated, replace-all persistence pattern | `WhatIfScenarioService.create/update` (E4) |
| Goal graph with dependencies and milestone-driven progress | `LifeGoalService` (E5) |
| A seam for an AI provider (draft + confirmation + deterministic numbers) | `AssistantService`, `AssistantResponse` (E7) |
| Bounded executor that propagates security context | `ConcurrencyConfig` (E10) |
| Test assets: golden vectors, API-driven test accounts, database guard, architecture rules | [TESTING.md](TESTING.md) |

**Gaps that the capabilities must fill** (nothing below exists): a structured *decision* with alternatives; a way to express a change to the plan other than the five numbers; any notion of *time* beyond a weekly template (no start/end dates on commitments, no accumulated savings balance); stored evaluation results; outcome data; reports.

## 1. Unified architecture

```
                          EXISTING                                      PROPOSED
 Snapshot (events, goals, deps, budget, capacity) ──►  SnapshotTransformer (applies a list of Changes)
        │                                                        │
        ▼                                                        ▼
 PlanningCalculator + ConflictDetectionService.detect  ◄── modified Snapshot (same engine, no second one)
        │
        ├──► DecisionEvaluator (C3)      metrics + conflicts per Alternative
        ├──► DecisionScorer (C2)         criteria, weights, trade-offs, explanation
        ├──► ProjectionEngine (C5)       monthly time series over N periods
        ├──► RiskAnalyzer (C6)           sensitivity (deterministic) + seeded sampling
        └──► GoalOptimizer (C7)          feasible, ranked goal sets
                         │
                         ▼
             Evaluation store (Proposed: jsonb result + engineVersion + inputHash + seed)
                         │
        ┌────────────────┼──────────────────┬──────────────────────┐
        ▼                ▼                  ▼                      ▼
   History (C8)     Reports (C9)     Copilot context (C1)     UI pages
```

### 1.1 Shared domain concepts (Proposed)

| Concept | Meaning | Built on |
|---|---|---|
| **Change** | A typed edit to a Snapshot: `OVERRIDE` (today's five values), `ADD_COMMITMENT`, `REMOVE_COMMITMENT`, `ADD_INCOME`, `ADD_EXPENSE`, `SET_GOAL_HOURS`, `POSTPONE_GOAL`, `SET_CAPACITY`. Pure data. | generalises `Inputs.withOverrides` |
| **Alternative** | A named list of Changes ("take job B") | generalises `WhatIfScenario` |
| **Decision** | A question with 2+ Alternatives, a status and dates | new |
| **Assumption** | An explicit input the model needs and the user must see (start date, starting savings, growth, ranges) | new |
| **Evaluation** | The stored, reproducible result of running the engine on a Decision / Alternative | new |
| **Criterion** | A scored dimension (time slack, money, goal impact, risk, ...) with a user weight | new |
| **EngineVersion** | A constant bumped when any formula changes; stored in every Evaluation | new |

Rule: **Scenario (today) = Alternative with `OVERRIDE` changes only**. Existing scenarios and `POST /scenarios/evaluate` stay unchanged and become a view of the new model.

### 1.2 Shared calculation responsibilities

* `PlanningCalculator` stays the only home of per-period arithmetic. New pure classes (`ProjectionEngine`, `DecisionScorer`, `RiskAnalyzer`, `GoalOptimizer`) *call* it; they do not re-derive hours or money.
* All new numbers: `BigDecimal`, scale 2, `HALF_UP`; the frontend demo engine mirrors only what demo mode must show (see 1.6).
* Probabilistic code (C6) is isolated in `RiskAnalyzer` with an explicit seed; everything else is deterministic, which keeps golden vectors valid.

### 1.3 Common data model (Proposed; all owner-scoped, `ON DELETE CASCADE` from `users`)

`decisions`, `decision_alternatives` (with `changes jsonb`), `decision_evaluations` (`result jsonb`, `engine_version`, `input_hash`, `seed`, `created_at`), `decision_criteria`, `decision_outcomes`, `reports`. Each new table follows the convention in EXTENSION_POINTS E12 and ships with `schema.sql` + an idempotent migration (`005_...`, `006_...`) and an entity (Hibernate `validate` enforces the match).

### 1.4 Common API pattern (Proposed)

`/api/v1/decisions` (CRUD, replace-all alternatives in one transaction, like scenarios), `POST /decisions/{id}/evaluate` (read-only unless `save=true`), plus capability endpoints under the same resource (`/projections`, `/risk`, `/outcomes`, `/reports`). Errors use `ApiException` codes documented in API_CONTRACTS.md.

### 1.5 Module boundaries

New packages follow the existing layering and are checked by `ArchitectureRulesTests`: `service.decision`, `service.projection`, `service.risk`, `service.optimization`, `service.report`, `service.copilot` (names Proposed); controllers/DTOs/entities/repositories in the existing packages. A capability may call `PlanningCalculator`, `ConflictDetectionService` and read repositories through its own service; it must not call another capability's controller or write another capability's tables.

### 1.6 Demo mode policy

Demo mode must keep working offline. Per capability, either (a) the pure engine is ported to `lib/calc.ts` and pinned by shared vectors (C3, C5, C7), or (b) the page is **server-only** and shows "requires an account" in demo mode (C1, C6 sampling, C9 PDF/export). Never fake a server result in the browser.

### 1.7 Potential duplicated responsibilities to avoid

| Risk | Rule |
|---|---|
| A second copy of hours/money maths in a new service | Use `PlanningCalculator`; add the formula there. |
| Scenarios and Alternatives drifting apart | Scenarios become Alternatives with `OVERRIDE` changes; one evaluation path. |
| Audit log used as decision history | Keep them separate (audit is anonymised on deletion; history belongs to the user). |
| Report numbers recomputed | Reports read stored Evaluations; they do not recalculate. |
| Frontend recomputing server results | Same rule as today (ADR-004). |

### 1.8 Common infrastructure to build once

(1) `EngineVersion` + `input_hash` helper; (2) `SnapshotTransformer`; (3) an evaluation store with ownership and retention; (4) a long-running-run helper on the existing executor with explicit time budget and a proper `ApiException` on timeout (today a timeout is a 500); (5) a shared "assumption" UI component; (6) vectors for every new calculation.

### 1.9 Dependencies and recommended order

```
Prerequisites ──► C3 ──┬──► C2 ──┐
                       ├──► C5 ──┼──► C6 ──► C9
                       └──► C8 ──┘            ▲
 C7 (parallel track, needs BD-04) ────────────┤
 C1 (last: needs structured outputs of C2/C3/C5/C9) 
 C4 is a constraint on every step
```

| Step | Capability | Why here |
|---|---|---|
| 0 | Prerequisites (section 2) | remove known blockers |
| 1 | **C3** Personal Decision Simulation | creates Decision / Alternative / Change / Evaluation that 2, 5, 6, 8, 9 need |
| 2 (parallel) | **C7** Goal Optimization | needs only goals + dependencies; forces the funding-rule decision |
| 3 | **C2** Advanced Decision Intelligence | scores the Alternatives of C3 |
| 4 | **C5** Long-Term Trajectory | adds the time dimension to Snapshot evaluation |
| 5 | **C6** Risk & Uncertainty | needs C5's series and C3's alternatives |
| 6 | **C8** Decision History & Learning | needs persisted decisions; outcomes arrive over time |
| 7 | **C9** Reports & Insights | composes stored results of 2, 3, 5, 6, 8 |
| 8 | **C1** AI Reasoning Copilot | consumes structured results; needs a privacy review first |
| - | **C4** Independent Product Architecture | continuous constraint |

## 2. Prerequisites (before step 1)

| # | Work | Reason | Verification |
|---|---|---|---|
| P1 | Decide the goal-funding rule (BD-04 options B / C in `.kiro/specs/shared-calculation-engine-implementation-spec.md`, section 3.5) | `GOAL_BUDGET_EXCEEDS_AVAILABLE` compares a one-time total with one month of balance; C5, C6, C7 all depend on a sound funding rule | decision recorded as an ADR; vectors updated |
| P2 | Introduce `EngineVersion` and `input_hash` | reproducibility of stored evaluations | unit test |
| P3 | Cache the authenticated user id per request (or put it in the principal) | `CurrentUserService` queries the database on every call (4 to 7 times per planning request); simulations multiply it | measured query count test |
| P4 | Make timeouts in `ConflictDetectionService.detect` a proper `ApiException` instead of a 500. (The snapshot reads already run in one `REPEATABLE_READ` transaction and are tested; every new entry point that loads a snapshot must declare the same isolation, see EXTENSION_POINTS E2.) | long runs | integration test |
| P5 | Add component-level frontend tests (Testing Library + jsdom) | new pages are interactive; today no UI test exists | CI step |
| P6 | **Owner action, does not block product work.** The hook fix is applied in `.kiro/hooks/` (each hook starts `log-event.ps1` by a path relative to the repository root; ENGINEERING_REPORT section 7.1). What remains is to start a Kiro session and confirm that a line is written. Do **not** copy `docs/proposed-hooks/` over `.kiro/hooks/`: it is the older staged copy with absolute local paths | audit trail of agent work | a new session writes a line to `.kiro\logs\session.log` |

## 3. Capability plans

### C3. Personal Decision Simulation (build first)

1. **Objective**: let a user model a real decision as 2+ alternatives and see baseline vs. each alternative: time, money, goals, conflicts.
2. **Scope**: v1: create a Decision with Alternatives made of Changes; evaluate all; compare side by side; save/reopen. Out: time projection (C5), probabilities (C6), scoring (C2).
3. **Reuse**: `Snapshot`, `Inputs`, `PlanningCalculator`, `ConflictDetectionService.detect`, the evaluation response shape (`Metrics`, `Deltas`, conflict lists, `issues`), the atomic replace-all save pattern, `createLatestRunner`.
4. **Affected**: `WhatIfScenarioService` (delegate to the new evaluator), `pages/WhatIf.tsx`, `lib/plan.ts`, `GlobalExceptionHandler` (new codes only).
5. **New (Proposed)**: `SnapshotTransformer`, `Change` sealed type, `DecisionEvaluator`, `DecisionService`, `DecisionController`, DTOs, entities `Decision`, `DecisionAlternative`, `DecisionEvaluation`.
6. **Backend**: transformer produces a *new* immutable `Snapshot`; evaluator calls the existing `detect`. Evaluating N alternatives = 1 snapshot read + N transformations. Keep scenarios' endpoints; reimplement them on the transformer.
7. **Frontend**: new `pages/Decisions.tsx` (list, editor, comparison table), reuse `Comparison` pieces of `WhatIf.tsx`; state in `workspace.tsx`; demo mode: port the transformer to `calc.ts` with shared vectors.
8. **API (Proposed)**: `GET/POST /decisions`, `GET/PUT/DELETE /decisions/{id}` (PUT replaces alternatives), `POST /decisions/{id}/evaluate`, `POST /decisions/evaluate` (unsaved, stateless like `/scenarios/evaluate`).
9. **Data (Proposed)**: `decisions(id, owner_user_id, title, question, status, created_at, updated_at, UNIQUE(owner_user_id, title))`; `decision_alternatives(id, decision_id, position, name, changes jsonb, UNIQUE(decision_id, name))`; `decision_evaluations(...)` per 1.3. Migration `005_decisions.sql` (idempotent) + `schema.sql`.
10. **Depends on**: prerequisites P2 to P4 only.
11. **External**: none.
12. **Validation**: each Change validated by type and bounds (reuse scenario bounds); unknown type `400 INVALID_CHANGE`; contradiction warnings extended (`issues`); `409 DECISION_NAME_TAKEN`; all-or-nothing save.
13. **Security**: owner-scoped queries and locks (`findByIdAndOwnerIdForUpdate` pattern); 404 for foreign ids; `jsonb` content validated server-side, never trusted.
14. **Performance**: one snapshot read per evaluation; cap alternatives (for example 10) and changes per alternative (for example 50).
15. **Testing**: pure tests for the transformer (each Change type), vectors `DEC-*` in `plan-vectors.json`, `DecisionPersistenceIntegrationTests` modelled on `ScenarioPersistenceIntegrationTests`, equivalence test "scenario == alternative with OVERRIDE", frontend parity test.
16. **Acceptance**: a scenario and the equal alternative give identical metrics (byte-for-byte); evaluating 10 alternatives performs one snapshot read; failed save leaves nothing; foreign ids 404; vectors pass in Java and TypeScript.
17. **Phases**: (a) `Change` + transformer + vectors; (b) evaluator + stateless endpoint; (c) persistence + CRUD; (d) UI list/editor/comparison; (e) demo port.
18. **Order**: step 1.
19. **Risks**: model grows without bounds, mitigate with a closed `Change` set and per-type validation; two evaluation paths, mitigate with the equivalence test and by deleting the old path.

### C7. Goal Optimization & Prioritization (parallel track)

1. **Objective**: recommend which goals to pursue, in what order, within the user's time and money limits.
2. **Scope**: v1: given capacity and funding limits, choose and order active goals respecting dependencies, with a ranked explanation; show what to drop to remove a conflict. Out: automatic edits (the user applies suggestions).
3. **Reuse**: goals, dependencies, priorities, `Snapshot`, `PlanningCalculator` (hours, budget), `COMPETING_PRIORITIES` and `TIME_DEFICIT` predicates, `LifeGoalService` graph.
4. **Affected**: `ConflictDetectionService` (read only), `pages/LifeMap.tsx` (entry point).
5. **New**: `GoalOptimizer` (pure), `OptimizationService`, `OptimizationController`, DTOs.
6. **Backend**: deterministic selection under constraints (hours <= available, budget <= funding rule from P1, dependency order); transparent scoring (priority weight, urgency from `targetDate`, progress); ties broken by id for reproducibility.
7. **Frontend**: panel on Life Map ("Suggested plan") listing kept / postponed goals with reasons and a "try in What If" button (creates an alternative, C3).
8. **API**: `POST /optimization/goals` `{ constraints?: {...} }` -> ranked plan + `explanations[]` (read-only).
9. **Data**: none in v1 (stateless). Later: `optimization_runs` for history.
10. **Depends on**: P1 (funding rule). Independent of C3.
11. **External**: none (a simple exact search / greedy with dependency closure is sufficient at this scale).
12. **Validation**: constraint bounds; unsatisfiable input returns an explanation, not an error.
13. **Security**: read-only, owner data only.
14. **Performance**: n goals is small (tens); exact search over subsets is bounded by a cap, otherwise greedy.
15. **Testing**: pure tests with hand-derived expected plans, property tests (never exceeds limits, respects dependencies, deterministic), vectors `OPT-*`.
16. **Acceptance**: result never violates hours/budget/dependencies; identical input -> identical output; every omitted goal has a stated reason.
17. **Phases**: (a) pure optimiser + vectors; (b) endpoint; (c) Life Map panel; (d) demo port (optional).
18. **Order**: step 2, parallel with C3.
19. **Risks**: users read suggestions as commands, mitigate with "suggestion" wording and no automatic writes; funding rule disputes, mitigated by P1.

### C2. Advanced Decision Intelligence

1. **Objective**: compare alternatives across several criteria, show trade-offs and explain why one scores higher.
2. **Scope**: v1: weighted multi-criteria scoring of C3 alternatives with per-criterion contributions, sensitivity of the ranking to weights, dependency/conflict impact. Out: learned weights (C8), probabilities (C6).
3. **Reuse**: C3 evaluations, conflict counts and severities, goal dependency graph, `PlanningCalculator` metrics.
4. **Affected**: C3 UI (adds a "Score" tab).
5. **New**: `DecisionScorer` (pure), `Criterion` model, `decision_criteria` table, scoring endpoint/DTOs.
6. **Backend**: normalise each metric to 0..1 with documented min-max rules over the alternatives; weighted sum; return contributions; weight sensitivity = deterministic re-ranking over a grid.
7. **Frontend**: criteria editor (sliders), score bars, "what would change the winner" panel.
8. **API**: `PUT /decisions/{id}/criteria`, `GET /decisions/{id}/score`.
9. **Data**: `decision_criteria(id, decision_id, key, weight numeric(5,2), position)`; scores are computed on demand and stored only inside `decision_evaluations.result`.
10. **Depends on**: C3.
11. **External**: none.
12. **Validation**: weights >= 0 and not all zero; unknown criterion key `400`; fewer than 2 alternatives `409 NOT_ENOUGH_ALTERNATIVES`.
13. **Security**: owner-scoped as C3.
14. **Performance**: O(alternatives x criteria); negligible.
15. **Testing**: pure tests with hand-computed scores, ties, extreme weights; explanation sums equal the score; vectors `SCORE-*`.
16. **Acceptance**: contributions sum to the total exactly; changing weights in the stated direction changes the ranking as documented; ties resolved deterministically.
17. **Phases**: (a) scorer + vectors; (b) endpoints; (c) UI.
18. **Order**: step 3.
19. **Risks**: false precision (a score looks objective), mitigate by showing contributions, weights and normalisation, and by labelling it a decision aid; criteria overlap double-counts, mitigate with a documented criterion set.

### C5. Long-Term Life Trajectory Simulation

1. **Objective**: project the plan month by month over years: balance, savings, free hours, when goals complete, when conflicts appear.
2. **Scope**: v1: deterministic monthly projection (up to 60 months) of a Snapshot or an Alternative with explicit assumptions. Out: uncertainty (C6), reporting (C9).
3. **Reuse**: `Snapshot`, `PlanningCalculator`, `BudgetService` monthly totals, goal target dates and weekly hours, C3 transformer.
4. **Affected**: `Snapshot` gains optional time attributes; schedule events and budget entries need optional start/end dates (currently none, which limits fidelity).
5. **New**: `ProjectionEngine` (pure), `ProjectionAssumptions`, `ProjectionService`/Controller/DTOs, a trajectory chart.
6. **Backend**: monthly loop: apply month-dependent Changes (events starting/ending, income changes), accumulate savings (needs a **starting savings balance** assumption), mark goals complete when cumulative hours/progress rules say so, run `detect` per period or on state changes; output a typed series.
7. **Frontend**: `pages/Trajectory.tsx` with `components/ui/charts.tsx`; assumptions form; server-only in v1 (demo shows a notice) or ported with vectors.
8. **API**: `POST /projections` `{ decisionId?|alternativeId?|changes?, months, assumptions }` -> `{ periods: [...], milestones: [...], firstConflictByType }`.
9. **Data**: optional `start_date`/`end_date` columns on `schedule_events`, income/expense entries (migration `006_...`, nullable, backward compatible); stored runs only inside `decision_evaluations`.
10. **Depends on**: C3 (transformer); P1 (funding rule over time).
11. **External**: none.
12. **Validation**: horizon 1..60; assumptions bounded; contradictions reported as `issues`.
13. **Security**: owner-scoped; no cross-user data.
14. **Performance**: 60 periods x one in-memory evaluation each; target well under 200 ms; cap and a time budget with a proper error.
15. **Testing**: hand-derived multi-month vectors `TRAJ-*` (savings accumulation, an event ending in month 7, a goal finishing), property test "period 0 equals the baseline evaluation", determinism test.
16. **Acceptance**: period 0 equals today's baseline exactly; totals over N periods equal the sum of periodic results; same input same output; invalid horizon `400`.
17. **Phases**: (a) schema additions + domain rules written down and approved; (b) engine + vectors; (c) endpoint; (d) UI chart; (e) optional demo port.
18. **Order**: step 4.
19. **Risks**: hidden assumptions (inflation, raises) produce confident but arbitrary curves, mitigate with *explicit user-visible assumptions only* and no defaults that change results silently; weekly events have no anchor date, mitigate with the optional start date.

### C6. Risk & Uncertainty Analysis

1. **Objective**: show how fragile a plan or alternative is to uncertain inputs and what could go wrong.
2. **Scope**: v1: (a) deterministic sensitivity (change one input by +/- x %, report impact on balance and conflicts, rank drivers); (b) optional seeded sampling over user-supplied ranges to give percentiles and the probability of each conflict. Out: market models, external data.
3. **Reuse**: C5 projection and C3 transformer, `detect`, `ConcurrencyConfig` executor.
4. **Affected**: C3/C5 UI ("Risk" tab).
5. **New**: `RiskAnalyzer`, `UncertainInput` (distribution type: fixed range / triangular), `RiskService`/Controller/DTOs; a seeded RNG wrapper.
6. **Backend**: sensitivity is exact and deterministic; sampling uses an explicit seed stored with the result so a run can be reproduced; runs execute on the bounded executor with a time budget; no database access on worker threads.
7. **Frontend**: assumptions table (min / likely / max), tornado chart of drivers, percentile band on the trajectory, wording that distinguishes "exact" from "estimated".
8. **API**: `POST /risk/sensitivity`, `POST /risk/simulate` `{ target, uncertain[], samples, seed? }`.
9. **Data**: results inside `decision_evaluations` (`seed`, `samples`, `engine_version`); no separate tables in v1.
10. **Depends on**: C5 (series), C3 (targets).
11. **External**: none (java.util.random with a fixed algorithm, e.g. `L64X128MixRandom`, seeded).
12. **Validation**: ranges ordered, samples <= cap (for example 5,000), seed optional; timeout returns `503 RISK_TIMEOUT`, not 500.
13. **Security**: owner data only; the cap prevents resource abuse (rate limit per user recommended).
14. **Performance**: budget CPU per request; reject more than N concurrent runs per user.
15. **Testing**: sensitivity vectors `RISK-*`; sampling tests with a **fixed seed** asserting exact percentiles; statistical sanity tests with tolerances documented; reproducibility test (same seed same result).
16. **Acceptance**: sensitivity ordering matches hand calculation; same seed -> identical output; probabilities lie in [0,1] and sum rules hold; the UI states what is estimated.
17. **Phases**: (a) deterministic sensitivity; (b) seeded sampling; (c) UI; (d) limits and rate limiting.
18. **Order**: step 5.
19. **Risks**: users over-trust percentages, mitigate with explicit assumptions and ranges shown beside every result; non-reproducible results, mitigate with seeds and engine version; CPU abuse, mitigate with caps.

### C8. Decision History & Learning

1. **Objective**: keep what was decided and why, record what actually happened, and learn how accurate past estimates were.
2. **Scope**: v1: decision snapshots (inputs + chosen alternative + evaluation at decision time), outcome entries (planned vs. actual for money/time), a review timeline, simple accuracy statistics (estimate error by category). Out: automatic model training.
3. **Reuse**: C3 decisions and stored evaluations, `AuditLogService` pattern for event style, jsonb snapshots.
4. **Affected**: C3 (status transitions DRAFT -> DECIDED -> REVIEWED).
5. **New**: `DecisionOutcome`, `DecisionHistoryService`, controller/DTOs, a retention setting.
6. **Backend**: freezing a decision copies the evaluation and inputs (immutable); outcomes are append-only; statistics are deterministic aggregates (mean absolute error, bias per category).
7. **Frontend**: "Decided" state and an outcome form on the decision page; a timeline page; accuracy summary.
8. **API**: `POST /decisions/{id}/decide`, `POST /decisions/{id}/outcomes`, `GET /decisions/{id}/history`, `GET /insights/accuracy`.
9. **Data**: `decision_outcomes(id, decision_id, recorded_at, metric, planned numeric, actual numeric, note)`; `decisions` gains `decided_at`, `chosen_alternative_id`, frozen `snapshot jsonb`.
10. **Depends on**: C3.
11. **External**: none.
12. **Validation**: outcomes only after a decision is DECIDED; metrics from a closed list; bounds as money/hours.
13. **Security / privacy**: user-owned with `ON DELETE CASCADE` (deleted with the account, unlike audit logs); export and delete endpoints; retention default documented; no use of one user's data for another (no pooled "learning" without explicit consent).
14. **Performance**: tiny volumes; index on `(owner, decided_at)`.
15. **Testing**: persistence integration tests (immutability of the frozen snapshot, account deletion removes history), vectors for accuracy statistics, isolation tests.
16. **Acceptance**: a frozen decision never changes when plan data changes later; statistics match hand calculation; deleting the account removes all history rows.
17. **Phases**: (a) decide/freeze; (b) outcomes; (c) timeline UI; (d) accuracy statistics.
18. **Order**: step 6.
19. **Risks**: stored snapshots grow, mitigate with size limits and retention; privacy, mitigate with ownership, cascade deletion and export.

### C9. Decision Reports & Insights

1. **Objective**: produce understandable reports about a decision, a plan, a trajectory and risk, and surface insights worth acting on.
2. **Scope**: v1: report = ordered sections built from stored evaluations (summary, alternatives comparison, trajectory, risk, history); export as HTML print view, JSON and CSV; rule-based insights ("your biggest cost driver is X"). Out: server-side PDF (later), emailing.
3. **Reuse**: stored evaluations (C3/C2/C5/C6/C8), `BudgetService.summary` categories and trends, conflict lists, `charts.tsx`.
4. **Affected**: new pages only.
5. **New**: `ReportService` (assembles, never recalculates), `InsightRules` (pure), `Report` entity (optional), controller/DTOs.
6. **Backend**: sections are pure functions of stored results + a fixed template; insights are deterministic rules with thresholds documented; a report records the `engine_version` and creation time.
7. **Frontend**: report page with print stylesheet; export buttons; insights list on Overview.
8. **API**: `POST /reports` `{ decisionId, sections[] }`, `GET /reports/{id}`, `GET /reports/{id}/export?format=json|csv`, `GET /insights`.
9. **Data**: `reports(id, owner_user_id, decision_id, title, sections jsonb, engine_version, created_at)` (optional; reports can also be generated on demand).
10. **Depends on**: C3 minimum; richer with C2, C5, C6, C8.
11. **External**: none in v1 (browser print for PDF); a PDF library only if server-side PDF is approved later.
12. **Validation**: only sections that exist for the decision; export formats from a closed list.
13. **Security**: owner-scoped; exports contain only the owner's data; no public links.
14. **Performance**: assembly is O(sections); no recomputation.
15. **Testing**: report content tests against fixed stored evaluations, insight rule vectors, CSV/JSON schema tests, isolation tests.
16. **Acceptance**: every number in a report equals the stored evaluation it cites; a report never triggers a calculation; exports round-trip.
17. **Phases**: (a) section model + JSON; (b) HTML print view; (c) CSV; (d) insights; (e) optional persistence.
18. **Order**: step 7.
19. **Risks**: numbers drift from live data, mitigated by labelling the evaluation time and engine version; insight wording over-claims, mitigated by rule-based text with the evidence shown.

### C1. AI Reasoning Copilot (last)

1. **Objective**: help the user reason about a decision in natural language: challenge assumptions, suggest alternatives to model, explain results.
2. **Scope**: v1: a conversational helper that reads a **bounded, user-approved context** (a decision and its stored evaluation), proposes questions, alternatives and `Change` drafts, and explains deterministic results in plain language. Out: autonomous edits, calculations by the model.
3. **Reuse**: `AssistantService` and `AssistantResponse` (draft + `requiresConfirmation`), `lifesimulator.ai.*` configuration, C3/C2/C5/C6 results as context, `ApiException`.
4. **Affected**: `AssistantService`, `pages/Assistant.tsx`.
5. **New**: `ReasoningProvider` interface (deterministic parser as the default implementation, external provider behind the key), `CopilotContextBuilder`, `OutputValidator`, audit events for each call.
6. **Backend**: the context builder minimises data (only the selected decision, no identifiers beyond what is needed); provider output is parsed into a strict schema; **every number in the reply is recomputed or taken from stored evaluations, never from the model**; a draft Change is validated by the same code as manual input; timeouts and provider errors map to explicit `ApiException`s; provider abstraction allows swapping or disabling.
7. **Frontend**: confirmation UI for drafts (already the pattern), a visible "AI-generated" label, a context preview ("what will be sent"), off by default; server-only (hidden in demo).
8. **API**: `POST /copilot/messages` `{ decisionId?, message, contextApproval }`; reuse `/assistant/status` extended with `externalProviderEnabled`.
9. **Data**: optional `copilot_messages` (user-owned, retention-limited) or none in v1 (session-only).
10. **Depends on**: C3 (context), ideally C2/C5/C6/C9 (richer, structured results).
11. **External**: an LLM provider API behind the interface (the only external dependency in the whole roadmap); requires a written data-minimisation and retention review, a key management plan and a cost cap.
12. **Validation**: JSON-schema validation of provider output; unknown fields dropped; any draft Change validated server-side; refusal path when validation fails (never partially apply).
13. **Security / privacy**: explicit per-request context approval; no PII beyond the approved context; the key is never logged or returned; provider timeouts bounded; prompt-injection safe by construction because model output is data, not instructions to the system, and cannot trigger writes without confirmation.
14. **Performance**: bounded timeout (existing `timeout-seconds` setting), per-user rate limit, no blocking inside a database transaction.
15. **Testing**: provider contract tests with a fake provider (deterministic), schema-violation tests, "no number comes from the model" test (reply numbers are a subset of stored evaluation numbers), injection tests, privacy test (context contains only approved fields), a small evaluation set for explanation quality reviewed by hand.
16. **Acceptance**: with the provider disabled the product behaves as today; with a fake provider every output is validated; no unapproved data leaves the server (tested on the outbound request body); failures degrade to the deterministic assistant.
17. **Phases**: (a) interface + deterministic implementation behind it; (b) context builder + privacy tests; (c) external provider adapter, disabled by default; (d) UI with confirmation and context preview; (e) evaluation set.
18. **Order**: step 8.
19. **Risks**: data leakage (mitigated by minimisation, approval, tests on the outbound body), hallucinated numbers (never accepted as numbers), cost (caps), vendor lock-in (interface), user over-trust (labelling and confirmation).

### C4. Independent Product Architecture (standing constraint)

1. **Objective**: Life Simulator stays a standalone product: buildable, runnable, testable and documented without the Codegeist / Business Teams / Jira project.
2. **Scope**: a rule applied to every step above, not a feature.
3. **Existing guards**: `ArchitectureRulesTests` (no references to those names in backend, frontend, schema, migrations or manifests; layering rules), own database `life_simulator`, own `docs/`, own test database rules, no shared code or generated clients.
4. **Rules for new work**: no Jira / Atlassian / Business Teams terms or APIs; no shared database or tables; no shared package; any future integration is a separate project that consumes Life Simulator through its documented REST API or an explicit export, never the reverse.
5. **Acceptance**: `ArchitectureRulesTests` green on every change; the project builds and tests with only its own repository checked out; documentation is complete without outside references.
6. **Risk**: scope creep from the sister project, mitigated by the test that fails on the first forbidden term.

## 4. Risks that cut across capabilities

| Risk | Mitigation |
|---|---|
| The five-field scenario model blocks richer decisions | Build C3's `Change` model first; keep scenarios as a view |
| Demo and server engines drift again | Shared vectors for every portable calculation; server-only pages are labelled |
| Estimated results presented as facts | Always show assumptions, engine version and date; separate "exact" from "estimated" |
| Long computations and resource abuse | Bounded executor, caps, explicit timeouts, per-user limits |
| Schema churn without a migration tool | Numbered idempotent migrations + `schema.sql` equivalence check (script in `docs/TESTING.md`); revisit Flyway (ADR-007) once C3 and C5 land |
| Closed authentication area gets touched by new work | New capabilities depend only on `CurrentUserService`; any change there needs a demonstrated defect |
