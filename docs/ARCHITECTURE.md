# Life Simulator: Architecture Map

Status: describes the code as verified on 2026-11-08, extended on 2026-11-14 with the LifeSimulatorAgent, the AI provider layer, the universal simulation engine, entities, decisions and reports (the rows marked in section 2; design in [AGENT_ARCHITECTURE.md](AGENT_ARCHITECTURE.md)). Where a statement depends on something that was not run, it says so.

Life Simulator is a **modular monolith**: one Spring Boot application (one deployable JAR), one PostgreSQL database, and a separate React single-page app that talks to it over REST. There are no microservices and no message broker, and none are planned (see [DECISIONS.md](DECISIONS.md), ADR-001).

## 1. Runtime view

```
 Browser (React 19 SPA, Vite dev server :5500)
   |  fetch, credentials: include, X-XSRF-TOKEN header on writes
   v
 Spring Boot 4.0.9 / Java 25  (:8080)               PostgreSQL 18
   Security filter chain  ->  Controller  ->  Service  ->  Repository  ->  JPA/Hibernate  -->  tables
   (session + CSRF + CORS)   (REST, DTOs)    (rules,       (Spring Data)    (ddl-auto: validate)
                                              ownership)
```

| Part | Technology | Entry point |
|---|---|---|
| Backend | Java 25, Spring Boot 4.0.9, Spring Security 7, Spring Data JPA (Hibernate 7.2), Maven wrapper | `backend/src/main/java/com/novaris/lifesimulator/LifeSimulatorApplication.java` |
| Frontend | React 19, TypeScript 5.9, Vite 8, Tailwind CSS 4, pnpm | `frontend/src/main.tsx` (loaded by `frontend/index.html`) |
| Database | PostgreSQL 18 (15+ works), `pgcrypto`, 32 tables (15 original + 10 added by migration `005_agent_platform.sql` + 6 added by `006_decision_inputs.sql`, see [DECISION_INPUT.md](DECISION_INPUT.md), + `agent_tasks` added by `008_agent_lifecycle.sql`, see [AGENT_LIFECYCLE.md](AGENT_LIFECYCLE.md)) | `database/schema.sql` |

The frontend has no code shared with the backend and no generated client. Contracts are documented in [API_CONTRACTS.md](API_CONTRACTS.md) and checked by tests on both sides.

## 2. Backend structure

Package root `com.novaris.lifesimulator`. Dependencies point downward only: controller -> service -> repository.

| Package | Responsibility | Notes |
|---|---|---|
| `controller` | HTTP mapping, request validation (`@Valid`), DTO <-> entity mapping. No business rules. | 16 controllers, all under `/api/v1` (the four added for the Agent: `AiProviderController`, `AgentController`, `PlanningEntityController`, `DecisionController`). |
| `service` | Business rules, ownership checks, transactions. | `PlanningCalculator` is the only place where the shared planning formulas live. |
| `repository` | Spring Data interfaces and a few locking / fetch-join queries. | 31 repositories. Locks: `findByIdForUpdate` style methods (the decision input sheet is locked pessimistically while it is written). |
| `entity` | JPA mappings, one per table. | UUID ids (`@UuidGenerator`), `Instant` timestamps. |
| `dto` | Java `record` request/response types, grouped by area (`auth`, `budget`, `conflict`, `goal`, `scenario`, `schedule`, `user`, `recovery`, `security`, `assistant`, `ai`, `agent`, `entity`, `decision`, `simulation`). | Bean Validation on requests. |
| `security` | Current-user lookup, session registry helper, recovery rate limiting, security-question catalog. | **Closed area** (see section 6). |
| `config` | `SecurityConfig`, `ConcurrencyConfig`, `RequestCorrelationFilter`, `SchedulingConfig`, `RecoverySecurityProperties`; start-up guard against a missing database: `DatabaseConfigurationGuard`, `DatabaseNotConfiguredException`, `DatabaseNotConfiguredFailureAnalyzer` (registered in `META-INF/spring.factories`, ADR-013). | |
| `exception` | `ApiException`, `GlobalExceptionHandler` (RFC 9457 `ProblemDetail`). | |

### Modules (logical, inside the one package tree)

| Module | Controller(s) | Service(s) | Tables |
|---|---|---|---|
| Accounts and security | `AuthController`, `PasswordRecoveryController`, `SecurityQuestionController` | `AuthService`, `PasswordRecoveryService`, `SecurityQuestionService`, `AuditLogService` | `users`, `user_profiles`, `user_preferences`, `user_security_questions`, `password_reset_tokens`, `recovery_rate_limits`, `audit_logs` |
| User settings | `UserController` | `UserService` | `user_profiles`, `user_preferences` (+ account deletion cascade) |
| Goals | `LifeGoalController` | `LifeGoalService` | `life_goals`, `goal_milestones`, `goal_dependencies` |
| Schedule | `ScheduleEventController` | `ScheduleEventService` | `schedule_events` |
| Budget | `IncomeController`, `ExpenseController`, `BudgetController` | `BudgetService` | `income_entries`, `expense_entries` |
| Planning engine | `ConflictDetectionController`, `WhatIfScenarioController` | `PlanningCalculator`, `ConflictDetectionService`, `WhatIfScenarioService` | reads all of the above; writes `what_if_scenarios`, `scenario_modifications` |
| Assistant (parser) | `AssistantController` | `AssistantService` | reads goals, events, budget (deterministic parser; **it never calls an AI provider**) |
| AI providers | `AiProviderController` | `service.ai` (`AiSettingsService`, `AiGateway`, `GeminiClient`, `OpenAiCompatibleClient`, `BaseUrlValidator`, `SecretCipher`) | `ai_system_settings`, `ai_user_provider_settings` |
| Agent | `AgentController` | `service.agent` (`LifeSimulatorAgent`, `ConversationService`, `OperationService`, `AgentExecutionCoordinator`, tools) | `agent_conversations`, `agent_messages`, `agent_operations`, `analysis_runs`; writes goals, events and budget only through the existing services |
| Simulation engine | (used by the Agent) | `service.simulation` (`SimulationEngine`, `TrajectoryProjector`, `RiskAnalyzer`, `GoalPrioritizer`, `DecisionScorer`, `ModelAssembler`) | reads; no writes |
| Entities | `PlanningEntityController` | `PlanningEntityService` | `planning_entities`, `entity_items` |
| Decisions and reports | `DecisionController`, `AgentController` (reports) | `DecisionHistoryService`, `service.report` | `decision_records`, `decision_outcomes`, `analysis_runs` |

The design of the last five rows is in [AGENT_ARCHITECTURE.md](AGENT_ARCHITECTURE.md).

### Cross-cutting behaviour

* **Authentication**: server-side session (`JSESSIONID`, HttpOnly, SameSite=Lax, 30 min). No JWT.
* **CSRF**: `CookieCsrfTokenRepository` with a readable `XSRF-TOKEN` cookie; the SPA echoes it in `X-XSRF-TOKEN`. Required on every non-GET request including the public POSTs.
* **CORS**: allow-list of local origins in `SecurityConfig.corsConfigurationSource()` (ports 5500, 5173, 8443, 3000 on localhost and 127.0.0.1). Must be changed for any non-local deployment.
* **Ownership**: every by-id service method filters by the authenticated user (`CurrentUserService.requireUserId()`); a foreign id answers `404`, never `403`.
* **Errors**: `GlobalExceptionHandler` returns `application/problem+json` with `code` and `requestId`. Spring MVC client errors (404/405/415/missing parameter) keep their own status.
* **Correlation**: `RequestCorrelationFilter` puts a request id in the MDC and the `X-Request-Id` response header.
* **Transactions**: `@Transactional` on service methods (`readOnly = true` for reads). Controllers are not transactional. Open-in-view is off, so controllers must only touch data the service already loaded.

## 3. The planning engine (the part most features depend on)

```
 PlanningCalculator            pure formulas, BigDecimal, scale 2 HALF_UP, no I/O, no Spring
   |  (committed / available / required hours, balances, savings gap, active goal budget)
   v
 ConflictDetectionService      loadSnapshot()  one consistent read of events, goals, dependencies, budget, preferences
   |                           detect(snapshot, inputs, date)  seven conflict rules over that snapshot
   v
 WhatIfScenarioService         evaluateAdHoc / evaluate(id): baseline and scenario from the SAME snapshot
   |                           + validation (400) and contradiction warnings (issues)
   v
 POST /scenarios/evaluate      what the web app calls for every plan figure in personal mode
```

Money conversion (weekly -> monthly, x 52/12 rounded per entry) is **only** in `BudgetService`. `PlanningCalculator` combines those totals; it does not recompute them. The full rule list is in [BUSINESS_LOGIC.md](BUSINESS_LOGIC.md).

## 4. Frontend structure

`frontend/src`:

| Path | Responsibility |
|---|---|
| `main.tsx`, `App.tsx`, `router.tsx` | Mount, session gate, hash router (`#/overview`, `#/what-if/new`, ...). |
| `state/session.tsx` | Sign-in / demo / sign-out state. **Closed area.** |
| `state/workspace.tsx` | The single data context: loads personal data, performs mutations, schedules the plan request, exposes `capacity`, `baseline`, `conflicts`, `budget`, `plan`. |
| `state/assistantMemory.ts` | Per-user, session-only assistant conversation memory; cleared on sign-out. |
| `lib/api.ts` | The only HTTP client: CSRF handling, error mapping (`ApiError`), response mappers, strict validators for the evaluation response. |
| `lib/plan.ts` | React-free plan state: `derivePlanView`, `schedulePlanRequest` (debounce + abort + stale guard), `createLatestRunner`, `isBaselineKnown`. |
| `lib/calc.ts` | The **demo-workspace** engine (offline). Same results as the backend, enforced by golden vectors. Never used for numbers in personal mode. |
| `lib/demo.ts` | `localStorage` persistence and migration for the demo workspace. |
| `lib/parser.ts` | Local natural-language parser for the Assistant page. |
| `lib/types.ts`, `lib/format.ts` | Shared types and display formatting (display only). |
| `pages/*` | Overview, Life Map, Schedule, Budget, Conflicts, What If?, Assistant (with the Agent tab and `assistant/AgentPanel.tsx`), Decision Lab (`Analysis.tsx`), Decisions, Companies & Platforms (`Entities.tsx`), Settings (with `settings/AiProviders.tsx`), auth pages. In the demo workspace the Agent, Decision Lab and AI settings use `lib/demoAgent.ts` (local, rule-based, honestly labelled; an optional Custom AI called from the browser); Decisions and Companies & Platforms show "needs a personal account". |
| `lib/demoAgent.ts` | Demo-only stand-in for `lib/agent.ts`: same interface, data in `localStorage`, rule-based extraction reported as `providerUsed: false`, an optional browser-side Custom AI whose numbers must be found in the user's text. The demo System AI is reported as not configured. |
| `lib/agent.ts`, `lib/analysisView.ts` | The only client for `/agent`, `/ai`, `/entities`, `/decisions`, and the arrangement of stored analysis results for display. They compute nothing and never keep an API key. |
| `components/ui`, `components/domain`, `components/shell` | Presentational components, domain widgets, app shell. |

### Personal mode versus demo mode

| | Personal mode (signed in) | Demo mode (no account) |
|---|---|---|
| Data store | PostgreSQL through the API | `localStorage` key `life-simulator` |
| Weekly time, conflicts, What If results | Server only (`POST /scenarios/evaluate`). A pending or failed request shows a placeholder, never a local guess. | `lib/calc.ts` |
| Money totals | Server only (`GET /budget/summary`). If it fails the page shows "unavailable". | `clientBudgetSummary` in `lib/calc.ts` |
| Network | Required | Never used |

Demo data is never discarded when signing in or out; only an explicit reset or "delete demo data" clears it.

## 5. Database interaction

* `ddl-auto: validate`: Hibernate checks the schema at start-up and never changes it. A missing table or column stops the application.
* **No migration tool** (no Flyway/Liquibase). `database/schema.sql` creates an empty database; `database/migrations/*.sql` upgrade databases created from older versions of the schema. See [DATABASE_SETUP.md](../DATABASE_SETUP.md).
* All primary keys are UUIDs (`gen_random_uuid()`); all timestamps are `timestamptz` (UTC).
* Every user-owned table references `users(id) ON DELETE CASCADE`; `audit_logs.user_id` is `ON DELETE SET NULL`, so audit history survives account deletion without personal data.
* Locks: `PESSIMISTIC_WRITE` on the user row (dependency graph edits), goal rows (milestones), scenario rows (scenario edits), and rate-limit rows (recovery).

## 6. Closed areas (do not modify without a demonstrated defect)

Authentication and password recovery were implemented, reviewed and closed: `AuthController/Service`, `PasswordRecoveryController/Service`, `SecurityQuestionController/Service`, `security/**`, `RecoverySecurityProperties`, `dto/auth|recovery|security/**`, `state/session.tsx`, `pages/auth/**`. Observations about them are recorded in [ENGINEERING_REPORT.md](ENGINEERING_REPORT.md) without changing them.

## 7. Main execution flows

1. **Sign-up / sign-in**: `POST /auth/register` (exactly three security questions) -> session -> `GET /users/me`, `/users/me/preferences`.
2. **Load the workspace** (frontend `loadPersonal`): eight parallel GETs (profile, preferences, goals, events, income, expenses, budget summary, scenarios). Each section can fail independently and shows its own error state.
3. **Every plan figure**: after any change to goals, events, entries, capacity or savings target, one debounced `POST /scenarios/evaluate`. See [DATA_FLOW.md](DATA_FLOW.md).
4. **Save a scenario**: one `POST /scenarios` or `PUT /scenarios/{id}` carrying the name and all values; one server transaction.
5. **Delete account**: `POST /users/me/delete` -> database cascade -> session invalidated.

## 8. Known limitations (verified, not fixed)

* `CurrentUserService.requireUser()` performs a database lookup on every call (4 to 7 per request in the planning path). Correct, but wasteful.
* Weekly events store only a weekday, so BIWEEKLY / MONTHLY events and overlaps are approximations (see BUSINESS_LOGIC.md, "Schedule overlap").
* The conflict engine evaluates its rule groups on an executor although the work is in-memory and trivial.
* No audit event is written for several recovery rejections (observation recorded in the engineering report; area is closed).
