# Life Simulator: Technology Steering

Verified against the repository on 2026-11-14. Detailed documentation lives in `docs/` (start at `docs/ARCHITECTURE.md`; the Agent: `docs/AGENT_ARCHITECTURE.md`).

## Versions in use

| Component | Technology | Version |
|-----------|-----------|---------|
| Backend language | Java | 25 (jdk-25.0.2) |
| Backend framework | Spring Boot | 4.0.9 |
| Build tool | Apache Maven (wrapper, `only-script`) | 3.10.0 |
| Persistence | Spring Data JPA / Hibernate | 7.2 (managed by Spring Boot) |
| Database | PostgreSQL | 18 installed, 15+ supported, `pgcrypto` required |
| Security | Spring Security | 7.x (managed by Spring Boot) |
| Serialization | Jackson | 3 (`tools.jackson`); `jackson-databind` 2 is also on the classpath |
| Boilerplate reduction | Lombok | annotation processing only |
| Frontend | React 19 + TypeScript 5.9 + Vite 8.3 + Tailwind CSS 4 | pnpm, Vitest 4.1 |
| Node.js | 20.19+ or 22.12+ | required by Vite 8 (`frontend/.mise.toml` pins 22) |

## Backend structure

- Package root: `com.novaris.lifesimulator`; entry point `LifeSimulatorApplication`.
- Modular monolith, single deployable JAR. No microservices.
- `ddl-auto: validate`; `open-in-view: false`.
- No Flyway or Liquibase. `database/schema.sql` creates a new database; `database/migrations/*.sql` upgrade older ones (both verified identical).

## Database

- PostgreSQL with `pgcrypto`; UUID primary keys (`gen_random_uuid()`); `timestamptz` everywhere; enum-like columns use `CHECK` constraints.
- **32 tables** (migration `008_agent_lifecycle.sql` adds `agent_tasks`, the `SAVINGS_GOAL` decision type and the analysis snapshot columns). The original 15: `users`, `user_profiles`, `user_preferences`, `user_security_questions`, `password_reset_tokens`, `recovery_rate_limits`, `life_goals`, `goal_milestones`, `goal_dependencies`, `schedule_events`, `income_entries`, `expense_entries`, `what_if_scenarios`, `scenario_modifications`, `audit_logs`. Added by migration `005_agent_platform.sql`: `ai_system_settings`, `ai_user_provider_settings`, `planning_entities`, `entity_items`, `agent_conversations`, `agent_messages`, `agent_operations`, `decision_records`, `analysis_runs`, `decision_outcomes`. Added by migration `006_decision_inputs.sql` (the Decision Input System, see `docs/DECISION_INPUT.md`): `decision_inputs`, `decision_input_items`, `decision_input_values`, `decision_input_events`, `decision_input_conflicts`, `extraction_runs`; it also adds `OPENROUTER` to the two provider-type constraints and the columns that tell whether a stored analysis is still current.
- `database/schema.sql` is authoritative. A schema change = edit `schema.sql` + add an idempotent numbered migration + keep the entity in step (Hibernate validates at start-up).

## Security principles (non-negotiable)

1. Server-side session (`JSESSIONID`, HttpOnly, SameSite=Lax, 30 minutes). No JWT.
2. CSRF: `CookieCsrfTokenRepository` (`XSRF-TOKEN` readable by the SPA, sent back as `X-XSRF-TOKEN`) on every non-GET request.
3. BCrypt for passwords and security-question answers; never stored or logged in clear text.
4. Ownership: every id lookup is filtered by the authenticated user; a foreign id answers 404.
5. CORS is limited to local origins; production requires editing `SecurityConfig.corsConfigurationSource()`.
6. Authentication and password recovery are a **closed area**: change them only for a demonstrated, reproducible defect, with the minimum change and regression tests.

## AI provider and secrets

- Provider layer in `service.ai` on the JDK `HttpClient` (no AI SDK dependency): Gemini `generateContent` and OpenAI-style chat completions (OpenRouter, LM Studio, OpenAI-compatible). Settings: `lifesimulator.ai.*` (see `docs/OPERATIONS.md` and `.env.example`).
- **System AI is OpenRouter with one fixed model**: `OPENROUTER_API_KEY`, `OPENROUTER_MODEL` (default `nvidia/nemotron-3.5-lightning:free`), `OPENROUTER_BASE_URL`. Never `openrouter/free` or another router id, never a silent switch to another model or provider. `GEMINI_API_KEY` and the Gemini setup are kept. `PlatformAiGuard` protects the shared free-tier key (it allows about 50 requests a day); only a 5xx is retried, once.
- **One coordinated AI request per chat message** (`agent/task-turn.md`, schema 2.0): one JSON answer carries the visible `chatResponse` and the structured changes; the backend validates and applies them exactly once. It runs as a durable background task (`agent_tasks`, PENDING/PROCESSING/COMPLETED/FAILED, polled by the browser; a 15-minute notice never cancels it). The Master Prompt (`agent/master-prompt.md`, 3.0.0) is sent in full on the first turn and as its core layer afterwards; providers are stateless, so the authoritative record travels with every request. The extraction-only task re-reads failed messages. See `docs/AGENT_LIFECYCLE.md`.
- **Unknown is not zero**: the engine takes an `InputKnowledge` with the model; an unknown input gives `null` figures, skipped findings and a coverage report, never 0 (`SimulationEngine` 1.2.0).
- API keys are write-only through the API, encrypted with AES-256-GCM using `LIFESIMULATOR_SECRET_KEY` (base64, 32 bytes), never logged. Without that key the server refuses to store a key; it never keeps one in clear text.
- Provider addresses are checked against private networks and cloud metadata before saving and before every call; external hosts need https.
- The model never writes data, runs SQL or code, or supplies a result number. See `docs/AGENT_ARCHITECTURE.md`.
- Automated tests use a scripted fake provider (`testsupport/FakeLlmServer`, `ScriptedModel`: replies, extractions, plans and explanations) and say so. `GeminiLiveIntegrationTests` and `OpenRouterLiveIntegrationTests` are the only tests that contact a real provider; the first is skipped without `GEMINI_API_KEY`, the second unless `LIFESIMULATOR_LIVE_OPENROUTER=1` and `OPENROUTER_API_KEY` are set (it spends part of the 50-request daily free tier, so the helper script hides the key from ordinary runs).

## Money and time arithmetic

`BigDecimal`, scale 2, `HALF_UP`. No `float`/`double`/`Float`/`Double`/`intValue()`/`floor` on business values. One implementation per rule (`PlanningCalculator`, `BudgetService`); the browser only displays server values in personal mode. The demo engine (`frontend/src/lib/calc.ts`) mirrors the backend and is bound to it by `backend/src/test/resources/calculation-vectors/plan-vectors.json`.

## Testing approach

- Backend: JUnit 5, Mockito, MockMvc. Pure unit tests need no database; the integration tests (`@SpringBootTest` + `@AutoConfigureMockMvc`) need a live PostgreSQL.
- **Tests never use the `life_simulator` database.** They connect to a database named `*_test` (default `life_simulator_test`) chosen by `LIFESIMULATOR_TEST_DB_URL`; `LIFESIMULATOR_DB_URL` is ignored by tests. Two guards in `backend/src/test/java/.../testsupport` enforce this before any SQL runs. Rebuild the test database with `scripts/reset-test-database.ps1`.
- Create test data through the API with `testsupport/TestAccounts` and delete it again; never use unscoped deletes.
- No H2, no Testcontainers.
- Frontend: Vitest (`frontend/tests`, node environment, no component rendering) plus a wiring check (`tests/domain.test.mjs`).
- `ArchitectureRulesTests` enforces the layering and the independence from the separate Codegeist / Business Teams / Jira project.

## Running the project (Windows PowerShell)

```powershell
.\scripts\reset-test-database.ps1                  # test database
cd backend;  .\mvnw.cmd test                       # full backend suite (counts and the live and browser checks: docs/TESTING.md)
cd ..\frontend; pnpm typecheck; pnpm test; pnpm build
.\scripts\start-backend.ps1  /  .\scripts\start-frontend.ps1   # prints the database it will use
```

If PowerShell blocks `.ps1` files, run them with `powershell -NoProfile -ExecutionPolicy Bypass -File <script>`; `.cmd` files are unaffected. The frontend dev server is Vite on port 5500 (not a static file server).

Environment variables: see `.env.example` and `docs/OPERATIONS.md`.
