# Life Simulator: Data Flows

How data moves for the important operations. Sequences were traced in the code on 2026-11-08 (`frontend/src/state/workspace.tsx`, `frontend/src/lib/api.ts`, `frontend/src/lib/plan.ts`, and the backend services). Notation: `FE` = React app, `API` = controller + service, `DB` = PostgreSQL.

## 1. Registration and first access (closed area, described only)

```
FE  GET  /auth/csrf                                       -> XSRF-TOKEN cookie
FE  POST /auth/register  {name,email,password,3 questions} (X-XSRF-TOKEN)
API one transaction: users + user_profiles + user_preferences + 3 user_security_questions + audit row
FE  POST /auth/login     -> JSESSIONID cookie
FE  loadPersonal(): 8 parallel GETs  (see section 2)
```

Accounts created before security questions existed can still log in; recovery simply has nothing to ask.

## 2. Loading the personal workspace

```
FE  Promise.allSettled([
      GET /users/me                 GET /users/me/preferences
      GET /goals                    GET /schedule-events
      GET /income                   GET /expenses
      GET /budget/summary           GET /scenarios ])
```

* If **all eight** fail the page shows one error with Retry. Otherwise each section that failed shows its own error state (`sectionErrors`), and the others render normally.
* `budget` = the server summary, or, if it failed, the explicit `UNAVAILABLE_BUDGET` placeholder (source `unavailable`). The browser never substitutes its own totals.
* Nothing from a personal session is written to `localStorage`.

## 3. The plan request (every weekly-time, conflict and balance figure)

```
state change ──► effect in WorkspaceProvider ──► schedulePlanRequest(250 ms debounce)
                                                   │ aborts the previous request, ignores late answers
                                                   ▼
FE  POST /scenarios/evaluate  { analysisDate }           (empty modifications = baseline)
API WhatIfScenarioService.evaluateAdHoc
      ConflictDetectionService.loadSnapshot()           one consistent read: events, goals, dependencies,
      PlanningCalculator + 7 rules                      budget summary, capacity, savings target
DB  reads only
FE  toEvaluation(): strict validation, any malformed field -> ApiError INVALID_RESPONSE
FE  derivePlanView(): capacity, baseline, conflicts for every page
```

The request is re-sent when **goals, events, the budget version, weekly capacity, savings target** change, or when the user presses "Re-run". Theme, language and notification changes do not trigger it.

`budgetVersion` is bumped after every successful income/expense create, update or delete, **independently** of the separate `GET /budget/summary` refresh, so a failed summary refresh can no longer leave the plan stale.

States: `loading` (a figure shows `...`, the previous result is kept for context), `ready`, `error` (figures show a dash and What If? offers a retry; no local estimate is shown).

## 4. Goal management

```
FE  POST/PUT/DELETE /goals[/{id}]                        -> local list updated from the response
FE  milestones and dependencies: call the endpoint, then GET /goals (reload with the derived progress/status)
API LifeGoalService
      PUT goal / milestone writes   lock the goal row (PESSIMISTIC_WRITE)
      add dependency                lock the USER row, run cycle check, insert
      milestone change              recalculates progress and may change status
DB  life_goals, goal_milestones, goal_dependencies  (children ON DELETE CASCADE)
FE  the plan request re-runs because `data.goals` changed
```

## 5. Budget management

```
FE  POST/PUT/DELETE /income|/expenses[/{id}]             -> entry list updated
FE  setBudgetVersion(+1)           -> plan request re-runs (conflicts, savings gap)
FE  GET /budget/summary            -> totals, categories, trends, utilization (BudgetService)
```

Weekly entries are converted once, in `BudgetService`, with x 52/12 rounded per entry. The Budget and Overview pages read `budgetUtilizationPercent` from the summary; they do not compute it.

## 6. Conflict detection

Personal mode: the conflicts shown in the Conflict Center, Overview and Life Map are `baselineConflicts` of the plan request in section 3. There is no second source, so these pages cannot disagree with the time figures.
Demo mode: `evaluateScenarioLocal` in `lib/calc.ts` produces the same structure offline, bound to the backend by `plan-vectors.json`.
`GET /conflicts` and `POST /conflicts/detect` exist for other clients and are not called by the web app.

## 7. Scenario evaluation (What If?)

```
User edits sliders ──► Run comparison
FE  createLatestRunner.run(signal => POST /scenarios/evaluate { modifications, analysisDate })
      starting a new run aborts the previous one; a superseded run resolves { stale: true }
API baseline AND scenario from the same snapshot; validation errors -> 400; contradictions -> issues[] (200)
FE  WhatIf renders baseline | scenario | deltas | resolved / added conflicts | warnings
    Nothing is persisted. The server writes nothing.
```

Before the server has answered once, saved-scenario lists show "Calculating…" instead of comparing against placeholder hours.

## 8. Scenario persistence (save, rename, delete)

```
Save (new)       FE  POST /scenarios {name, modifications}         ─┐ one request,
Save (existing)  FE  PUT  /scenarios/{id} {name, modifications}    ─┘ one transaction
API  validate every value                      -> 400, nothing written
     lock scenario row (owner-scoped)          -> 404 for another user's id
     name unique per user                      -> 409 SCENARIO_NAME_TAKEN
     replace values (delete missing, update changed, insert new), touch updated_at
DB   what_if_scenarios, scenario_modifications  (unique (scenario_id, field_name); child rows cascade)
FE   the response is the saved scenario; the list is updated from it (no follow-up GET)
Delete           FE  DELETE /scenarios/{id}                         -> cascade removes values
```

Before this change the client issued `2 + n` separate requests (create, one POST per value, then a GET). A failure after the first one left a scenario with its name but only some values, and every retry hit the unique-name constraint. The old per-field endpoints still exist on the server for other clients.

## 9. Demo mode

```
loadDemo() from localStorage "life-simulator" (seeded on first use)  ─►  all state in memory
every change ─► saveDemo()                                           ─►  calculations in lib/calc.ts
No network call is made. Signing in or out never clears demo data; "Reset demo" and "Delete demo data" are explicit, confirmed actions.
```

Known gaps in demo persistence (not changed): an unreadable stored value is replaced by the seed on the next save, data with an unknown `schemaVersion` is migrated through the v1 path (dropping fields v1 did not have), a full `localStorage` quota is swallowed silently, and two tabs overwrite each other (last write wins).

## 10. Account deletion

```
FE  POST /users/me/delete {currentPassword, "DELETE"}
API lock user row, verify password, write anonymous audit row (metadata.deletedAccountId)
    DELETE users row ─► ON DELETE CASCADE removes profile, preferences, goals (+milestones, dependencies),
                         events, income, expenses, scenarios (+modifications), security questions, reset tokens
                         audit_logs.user_id -> NULL (history kept, unlinked)
    after commit: expire EVERY session registered for that email
API controller: invalidate the calling session, clear the security context
```

The after-commit step matters because the current user is resolved by email on each request: without it, a second device's session would keep working and would act as whoever registers that email next.

The Agent tables are deleted by the same cascade: conversations, messages, operations, decision inputs (with their items, values, history and conflicts), extraction runs, entities, decisions, analyses and the account's personal AI provider settings. `AgentHardeningIntegrationTests` counts the rows of each before and after.

## 11. A chat message (two AI tasks) and Analyze now

```
FE  POST /agent/conversations/{id}/messages {message}
API store the user message (never lost)
    ExtractionService.begin: one extraction_runs row per message (UNIQUE message_id), base_version = sheet version now
    TASK 2  AI call 1 (system prompt = Master Prompt + extraction task + decision input + supported fields) ─► JSON of proposed changes
            parse strictly (one repair request) ─► ground every change in the user's own words ─► DecisionInputService.applyExtraction
            lock the sheet row; per change: record / unchanged / refuse / open a conflict; sheet.version + 1 if anything changed; history rows
            run = APPLIED | NO_CHANGE | FAILED (a failure never throws: the record is unchanged and the run can be retried)
    TASK 1  AI call 2 (system prompt = Master Prompt + reply task + the decision input AFTER step 2 + what was just saved or refused)
            ─► plain text reply ─► stored as the assistant message
FE  the reply, the extraction status and counts, which provider did each task, the sheet version

FE  POST /agent/analyze {conversationId, objective?, useAi?}
API retry up to 3 messages whose extraction is pending or failed (only when useAi)
    read the decision input as it is NOW ─► DecisionModelAssembler (unknown stays unknown) ─► DecisionPlanBuilder ─► AgentPlanValidator
    ─► registered read-only tools ─► SimulationEngine with InputKnowledge ─► CoverageAssessor
    ─► explanation (AI text only if every number is in the results) ─► analysis_runs (sheet id and version, model fingerprint)
FE  GET /agent/analyses/{id} later: stored result unchanged + stale flag (today's fingerprint != stored fingerprint)
```

A manual edit in the decision input table is `PUT /agent/conversations/{id}/decision-input` with the `expectedVersion` the person was looking at; the same lock and history apply, and a mismatch is `409 DECISION_INPUT_STALE` with nothing written. Switching between System AI and My Custom AI only changes which provider receives the two calls; the conversation, the transcript and the sheet stay where they are. Details: [DECISION_INPUT.md](DECISION_INPUT.md).
