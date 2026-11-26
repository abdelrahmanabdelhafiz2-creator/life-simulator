# Life Simulator: Structure Steering

Verified against the repository on 2026-11-14. See `docs/ARCHITECTURE.md` for the full map and `docs/AGENT_ARCHITECTURE.md` for the Agent.

## Architecture overview

A **modular monolith** with a clean frontend/backend separation. No code is shared between the layers; they communicate over REST.

```
Life-Simulator/
├── backend/     Spring Boot application (Maven)
├── frontend/    React + TypeScript + Vite app (pnpm, no shared code with the backend)
├── database/    schema.sql, migrations/, reference documents
├── docs/        Engineering documentation
├── scripts/     init-database, reset-test-database, start-backend, start-frontend
└── .kiro/       Kiro configuration (steering, specs, hooks)
```

## Backend packages (`com.novaris.lifesimulator`)

```
config/      SecurityConfig, ConcurrencyConfig, RequestCorrelationFilter, SchedulingConfig, RecoverySecurityProperties, AiProperties, AgentConfig, DatabaseConfigurationGuard (+ exception, failure analyzer): no default database
controller/  16 REST controllers, all under /api/v1
service/     business rules and transactions; PlanningCalculator = the shared formulas
  service/ai/          provider adapters, gateway, address and secret safety
  service/agent/       LifeSimulatorAgent, conversation, extraction (ExtractionService, ExtractionParser), decision plan builder, tools, prompts, validation; legacy operation confirm/reject
  service/decision/    the decision input: DecisionInputService (locked writes, versions, conflicts), DecisionFields (the closed field catalogue), DecisionModelAssembler (sheet to engine model, unknown stays unknown)
  service/simulation/  the universal deterministic engine (SimulationEngine and its analyses)
  service/report/      report assembly and export
repository/  26 Spring Data repositories
entity/      26 JPA entities (one per table, including AgentTask)
dto/         records grouped by area: agent, ai, assistant, auth, budget, conflict, decision, entity, goal, recovery, scenario, schedule, security, simulation, user
security/    CurrentUserService, UserSessionManager, recovery rate limiting, security-question catalog (closed area)
exception/   ApiException, GlobalExceptionHandler (RFC 9457 ProblemDetail)
```

Controllers (all under `/api/v1`): `Auth`, `PasswordRecovery`, `SecurityQuestion`, `User` (`/users/me`), `LifeGoal` (`/goals`, milestones, dependencies), `ScheduleEvent`, `Income`, `Expense`, `Budget` (`/budget/summary`), `ConflictDetection`, `WhatIfScenario` (`/scenarios`, including `POST /scenarios/evaluate`), `Assistant`, `AiProvider` (`/ai`), `Agent` (`/agent`), `PlanningEntity` (`/entities`), `Decision` (`/decisions`). Full contract: `docs/API_CONTRACTS.md`.

## Layering (enforced by `ArchitectureRulesTests`)

```
Controller -> Service -> Repository -> JPA/Hibernate -> PostgreSQL
```

- Controllers map HTTP and DTOs; no business rules, no repository access.
- Services enforce ownership (`CurrentUserService.requireUserId()`), business rules and transactions (`@Transactional`, `readOnly = true` for reads).
- Entities and DTOs never import services, controllers or repositories.
- Errors are RFC 9457 `ProblemDetail` with a `code` and `requestId`.
- New code must not introduce a dependency on the separate Codegeist / Business Teams / Jira project.

## Frontend (`frontend/src`)

```
main.tsx, App.tsx, router.tsx     mount, session gate, hash router
state/    session.tsx (closed), workspace.tsx (all data + plan request), assistantMemory.ts
lib/      api.ts (HTTP client and request function), agent.ts (Agent, AI provider, entity and decision endpoints: no calculations), analysisView.ts (display arrangement of stored results), plan.ts (request lifecycle), calc.ts (DEMO engine), demo.ts, parser.ts, format.ts, types.ts
pages/    Overview, LifeMap, Schedule, Budget, Conflicts, WhatIf, Assistant (+ assistant/AgentPanel), Analysis (Decision Lab), Decisions, Entities, Settings (+ settings/AiProviders), auth/
components/  ui/ (presentational), domain/ (widgets), shell/ (layout, navigation)
```

- Personal mode shows only server numbers; demo mode uses `lib/calc.ts` offline. Never compute a plan figure in a page.
- The legacy static frontend (`index.legacy.html`, `js/`, `css/`) was removed; it is in git history.

## Naming conventions

- Entity fields `snake_case` in the database, `camelCase` in Java; controller methods `camelCase`.
- DTOs are Java `record` types with Bean Validation annotations.
- Backend tests end in `Tests.java` (`ScenarioPersistenceIntegrationTests`), methods are descriptive (`snake_case` or `camelCase`).
- Frontend tests are `tests/*.test.ts`.

## Module boundaries

- Services depend on repositories and on other services only through their public methods (for example `ConflictDetectionService` <- `WhatIfScenarioService`, `BudgetService` <- `ConflictDetectionService`).
- Ownership is enforced in every service method that reads or writes by id.
- A new capability = new service(s) + controller + owner-scoped tables + a frontend page, reusing `Snapshot` / `PlanningCalculator`; see `docs/EXTENSION_POINTS.md` and `docs/ROADMAP.md`.
