# Life Simulator: Engineering Decisions

Architecture decision records for choices that shape the code. Status: **Accepted** = implemented and verified; **Proposed** = a recommendation for the future capabilities, not built.

---

## ADR-001: Modular monolith, no microservices
**Status**: Accepted.
**Decision**: One Spring Boot application and one database; modules are packages with a strict one-way layering (controller -> service -> repository -> entity). The frontend is a separate static app.
**Why**: the product is a single-user planning tool whose features share one dataset and one calculation engine. A network boundary between goals, budget and conflicts would add latency, partial failure and distributed transactions with no scaling benefit. Everything transactional (account deletion cascade, scenario save, dependency locking) relies on one database transaction.
**Alternatives**: services per domain (rejected: cost with no benefit), a single package with no layering (rejected: the layering is cheap and keeps the engine testable).
**Enforcement**: `ArchitectureRulesTests` fails the build on controller -> repository imports, upward imports, and on any dependency on the Codegeist / Business Teams / Jira project.

## ADR-002: One authoritative implementation per business rule
**Status**: Accepted.
**Decision**: Weekly time, balances, savings gap, active goal budget and the conflict predicates exist once, in `PlanningCalculator`; money conversion exists once, in `BudgetService`. Controllers, the assistant, the scenario evaluator and the conflict service all call them.
**Why**: before this, five code paths computed the weekly balance with different rounding (truncation, floor, round) and produced five different answers for the same data. A single definition removes the class of bug.
**Consequence**: a rule change is a change to one method plus the golden vectors.

## ADR-003: Exact decimals, scale 2, `HALF_UP`
**Status**: Accepted.
**Decision**: `BigDecimal` for every hour and money value in the calculation path; published scale 2; compare with `compareTo` and no epsilon; weekly->monthly conversion by 52/12 rounded **per entry**. The frontend demo engine works in integer hundredths, which is the same arithmetic.
**Why**: `Float` turned typed values like `1000.10` into `1000.0999755859375`, which created false budget conflicts when a balance equalled its target; truncating hours turned 12.6 required into 12 and hid a deficit.
**Alternatives**: a money library (rejected: single implicit currency, no conversion needed), summing before rounding (rejected: it would change totals by cents relative to the approved behaviour).

## ADR-004: Server calculates, browser displays (personal mode); the demo engine mirrors it
**Status**: Accepted.
**Decision**: In personal mode every plan figure (weekly time, conflicts, scenario metrics, budget totals, utilization) is a server value. If the server cannot answer, pages show a placeholder; they never show a browser-computed number. The offline demo workspace keeps its own engine (`lib/calc.ts`) because working without a backend is a product requirement.
**Why**: honest numbers (a stale or locally guessed figure is worse than a dash) and one source of truth.
**Drift control**: `plan-vectors.json` is read by both `CalculationVectorTests` and `calc.parity.test.ts`; changing a formula in one tier alone fails the other suite.

## ADR-005: Stateless scenario evaluation, atomic scenario saving
**Status**: Accepted.
**Decision**: `POST /scenarios/evaluate` evaluates unsaved values from one snapshot and writes nothing. Saving is a separate, single request (`POST`/`PUT /scenarios` with the name **and** all values) executed in one transaction under an owner-scoped row lock, with replace-all semantics.
**Why**: the UI evaluates values the user has not saved; and the earlier save used `2 + n` separate requests, so a failure in the middle left a scenario with only some values whose name then blocked every retry (unique name per user).
**Consequence**: `409 SCENARIO_NAME_TAKEN` is explicit; the old per-field endpoints stay for compatibility but the web app does not use them.

## ADR-006: Test database isolation by construction
**Status**: Accepted.
**Decision**: Spring tests ignore the application's datasource variables and connect only to a database whose name ends in `_test` (default `life_simulator_test`). Two test-classpath components enforce it before any bean exists, and the second confirms `current_database()` with the server. A script rebuilds the test database from `schema.sql`.
**Why**: the application's own default URL is the real database and the integration tests create users and data; with no override, `mvn test` would have written to it. Relying on the developer to export the right variable is not a safeguard.
**Consequence**: `LIFESIMULATOR_DB_URL` has no effect on tests; `LIFESIMULATOR_TEST_DB_URL` does, and must still end in `_test`.

## ADR-007: `schema.sql` creates, migrations upgrade, both must be identical
**Status**: Accepted.
**Decision**: No migration tool is introduced. `database/schema.sql` is the complete schema for a new database; numbered idempotent files in `database/migrations` upgrade older databases. `ddl-auto: validate` makes drift fail at start-up.
**Why**: the project is small and the database is managed by hand; a migration framework would be new infrastructure. The equivalence of the two paths was **measured** (identical catalogs, 334 rows) rather than assumed.
**Revisit**: when more than one environment is deployed, introduce a versioned migration tool (Flyway) with `schema.sql` as the baseline.

## ADR-008: Session cookies, CSRF header, ownership by id (unchanged)
**Status**: Accepted (closed area).
**Decision**: Server session + `XSRF-TOKEN`/`X-XSRF-TOKEN`; every resource lookup is owner-scoped and a foreign id is `404`. The current user is resolved by email on each request.
**Consequence**: because the identity is the email, ending a session must also happen when an account is deleted, otherwise a second device's session could act as the next owner of that email. `UserService.deleteCurrentAccount` expires every session of the email after commit.

## ADR-009: The assistant is deterministic until an AI provider is deliberately added
**Status**: Accepted for `/assistant`. The provider seam was built separately as the LifeSimulatorAgent (ADR-014); the old parser stays deterministic and does not call it.
**Decision**: `AssistantService` is a regex/keyword parser. No outbound call exists. `status()` says so even when an API key is set.
**Why**: the earlier status text claimed a configured provider was "used for intent extraction", which was false and would mislead any privacy review.
**Rule for the future**: AI output is a draft the user confirms; numbers in any answer come from `PlanningCalculator`.

## ADR-010: Legacy static frontend removed
**Status**: Accepted.
**Decision**: `frontend/index.legacy.html`, `frontend/js/*` and `frontend/css/style.css` were removed from the working tree. They were unreferenced by the build and tests, `index.legacy.html` was byte-identical (after line-ending normalisation) to `frontend/index.html` as committed at HEAD, and the page wrote the same `localStorage` keys as the React demo workspace with a different calculation (weekly money x 4.33, no recurrence factor), so opening it could corrupt demo data.
**Recovery**: `git checkout HEAD -- frontend/js frontend/css` restores the tracked files; `git show HEAD:frontend/index.html > frontend/index.legacy.html` restores the page. The old documents under `database/discovery-audit/` describe that generation of the app and are marked archived.

## ADR-011: Future capabilities stay inside the monolith and the shared engine
**Status**: Accepted and followed by the implementation (2026-11-14). The shape differs from the original proposal: see ADR-015 and AGENT_ARCHITECTURE.md.
**Decision**: each of the nine approved capabilities is a package of services/controllers over the existing `Snapshot` and `PlanningCalculator`, with its own owner-scoped tables and its own frontend page. Probabilistic or AI components never write into the deterministic engine; they consume its outputs.
**Why**: keeps one calculation authority, one transaction boundary, and one deployment, as required for an independent product.

## ADR-012: Plan snapshots read in one `REPEATABLE_READ` transaction

**Status**: Accepted, verified by test.
**Context**: a plan snapshot is several SQL reads (events, goals, dependencies, budget, capacity). Under PostgreSQL's default `READ COMMITTED` each statement sees the data committed at that moment, so a write committed between two reads produced a plan that mixed two states.
**Decision**: the outermost methods that load a snapshot declare `@Transactional(readOnly = true, isolation = REPEATABLE_READ)`: `ConflictDetectionService.detectConflicts` / `loadSnapshot`, `WhatIfScenarioService.evaluate` / `evaluateAdHoc` / `evaluateWithModifications`, `AssistantService.interpret`.
**Why on every entry point**: a transaction that is already running keeps its own isolation, so declaring it only on `loadSnapshot` has no effect when a caller opened the transaction first. The mutation check below shows it: `loadSnapshot` kept its isolation, yet removing the isolation from the outer `evaluateAdHoc` alone made the test fail.
**Evidence**: `SnapshotConsistencyIntegrationTests` commits a second goal on another connection between two reads. With the isolation the result is 5 h; with it removed from `evaluateAdHoc` the same test returned 12 h and failed (mutation check, 2026-11-08), and the file was then restored byte for byte.
**Alternatives rejected**: one SQL statement per snapshot (rewrites every repository), `SERIALIZABLE` (adds retry handling for no benefit on read-only work), accepting the race (the result can be wrong while looking exact).
**Cost**: read-only snapshot isolation in PostgreSQL does not block writers; the only cost is that a long run sees data as of its start, which is the intended behaviour.

## ADR-013: No default database

**Status**: Accepted, verified by test and by running the built application.
**Context**: `application.yaml` defaulted `LIFESIMULATOR_DB_URL` to the real application database, `start-backend.ps1` and `init-database.ps1` did the same, and `.env.example` listed it as the value to copy. Tests were already forced onto a `*_test` database (ADR-006), but a development run or a script with a forgotten variable would have used real data, and `init-database.ps1` would have altered its schema.
**Decision**: no component has a default database.

* `application.yaml`: `url: ${LIFESIMULATOR_DB_URL}` and `username: ${LIFESIMULATOR_DB_USERNAME}` have no fallback. Only the password may be empty.
* `DatabaseConfigurationGuard` (an `EnvironmentPostProcessor`, runs last) stops start-up before any bean or connection pool exists when the URL or the user is missing or blank, or the URL is not `jdbc:postgresql:`. `DatabaseNotConfiguredFailureAnalyzer` prints a short "APPLICATION FAILED TO START" block that names the missing variable and what to set. Messages carry setting names only, never values.
* `start-backend.ps1` checks the same two variables first and exits 1 without starting Maven; it prints the URL without its query string.
* `init-database.ps1 -Database` is required.
* `.env.example` holds placeholders that are not valid database names.

**Why a guard class and not the yaml alone**: observed, not assumed. With only the yaml change, Spring Boot bound the unresolved `${LIFESIMULATOR_DB_URL}` as the literal text; the application still stopped (the PostgreSQL driver rejected the text, so no connection was ever opened), but after a 338-line Hibernate stack trace that never named the variable. The guard turns that accident into a deliberate, readable refusal.
**Tests**: the test classpath supplies the explicit test database first, via `TestDatabaseEnvironmentPostProcessor`, whose order is now fixed to run before the guard. `DatabaseConfigurationGuardTests` (10) and `DatabaseConfigurationSafetyTests` (7) need no database. Run against the built jar with nothing configured: exit code 1, 14 lines of output, no stack trace, no pool, no listening port.
**Alternatives rejected**: keeping a default but printing it (still silent when nobody reads it); a deny-list in production code that refuses a database by name unless a second variable confirms it. The second is a small addition if the owner wants it, but it encodes one deployment's naming into the product and blocks legitimate use of that database; an explicit URL is already a deliberate act.
**Consequence**: a developer must set two variables once per shell. The error says which.

## ADR-014: A native Agent: the model proposes, the application decides

**Status**: Accepted (2026-11-14). Design: [AGENT_ARCHITECTURE.md](AGENT_ARCHITECTURE.md).
**Decision**: The LifeSimulatorAgent lives inside the monolith. A language model may propose typed data operations, choose among registered read-only tools and word an explanation. It cannot write to the database, run SQL or code, call an unregistered tool, or supply a result number. Every proposal is parsed strictly, validated, grounded in what the user actually wrote, and confirmed by the user when it changes something that exists or rests on an assumption. Explanations are accepted only when every number in them appears in the verified results.
**Alternatives rejected**: letting the model call services directly (no validation point, no audit); an external agent framework (new dependency, new trust boundary); free-form SQL or code tools (unbounded blast radius).
**Consequence**: with no provider every calculation, report and decision record still works. A failing provider is reported, never replaced by invented text.

## ADR-015: One universal engine; companies and platforms are data, not code

**Status**: Accepted (2026-11-14).
**Decision**: One `SimulationEngine` works on a neutral model (capacity, commitments, objectives, money in and out, reserve, risks). `DomainConfiguration` (`INDIVIDUAL`, `COMPANY`, `PLATFORM`) changes wording and bounds only. An individual's model is assembled from the existing goals, schedule and budget (the existing conflict code is unchanged and the engine is pinned to it by `SimulationEngineParityTests`); companies and platforms are rows in `planning_entities` / `entity_items`. Alternatives are typed `Change`s from a closed set, not free-form formulas. Analyses are stored as immutable `analysis_runs`; there is no separate `reports` table.
**Alternatives rejected**: one engine per domain (three copies of every rule); expression strings as changes (injection and validation risk); recalculating a stored analysis on read (the number would change under the user).

## ADR-016: Two AI provider areas, administrator by e-mail list, keys write-only

**Status**: Accepted (2026-11-14).
**Decision**: A platform provider (environment default, optional administrator override in `ai_system_settings`) and a personal provider per account. Administrators are the addresses in `LIFESIMULATOR_AI_ADMIN_EMAILS`; no role column was added to `users`, so authentication stays untouched. API keys are encrypted with AES-256-GCM (`LIFESIMULATOR_SECRET_KEY`, context-bound per owner), accepted but never returned or logged, and refused outright when no encryption key is configured. Fallback from a personal to the platform provider happens only if the account allowed it and is always disclosed.
**Alternatives rejected**: a `role` column (touches the closed authentication area); storing keys in clear text when no key is set (silent downgrade of a security property); silent fallback (the user would not know whose provider saw the question).

## ADR-017: Provider addresses are validated like untrusted input

**Status**: Accepted (2026-11-14).
**Decision**: `BaseUrlValidator` allows only `http`/`https`, no credentials in the address, resolves every address, and refuses private, link-local (including cloud metadata), carrier-grade NAT, unique-local, wildcard and multicast ranges. Loopback over `http` is allowed for local servers (configurable). External hosts need `https`. The check runs when settings are saved and again before every call, and redirects are not followed, so a name that is re-pointed after saving is caught at the next call. **Residual risk**: the address is resolved once for the check and again by the HTTP client when it connects, so a DNS answer that changes between the two (rebinding) is not excluded. Production deployments that need that closed should set `LIFESIMULATOR_AI_ALLOWED_HOSTS` and `LIFESIMULATOR_AI_ALLOW_LOCAL_URLS=false`.

## ADR-018: No AI SDK; the JDK `HttpClient` and two small adapters

**Status**: Accepted (2026-11-14).
**Decision**: `GeminiClient` and `OpenAiCompatibleClient` use `java.net.http.HttpClient`. No new dependency, no vendor library that would add its own HTTP stack, logging and retry behaviour to review.
**Consequence**: Provider specifics (model discovery, error mapping) live in two files and are tested against local fake servers; adding a protocol means adding one class that implements `LlmClient`.

## ADR-019: A person can build an analysis without any AI, and a cost guard protects the platform provider

**Status**: Accepted (2026-11-14).
**Decision**: (1) `POST /agent/analyze` accepts optional `steps`: the same typed steps an AI plan may contain, validated by the same `AgentPlanValidator`, filed as `planSource: DIRECT` (already allowed by the `analysis_runs` check constraint, so no migration). The Decision Lab's "Build it myself" form sends them. Without this the comparison of alternatives and custom scenarios could only be reached through a model, which would make two of the nine capabilities depend on a provider being reachable. (2) The comparison weighs criteria from a fixed catalog of eight exact engine metrics, each with one documented direction, instead of three hard-coded ones; a criterion counts when its weight is above zero. Formulas written by the user are not supported (they would need an expression language and its validation). (3) Each account has a per-minute budget of AI requests (`LIFESIMULATOR_AI_MAX_CALLS_PER_MINUTE`, default 30), shared by Agent turns, AI-planned or AI-worded analyses and connection tests. A refused request never reaches a provider and analyses still run deterministically.
**Alternatives rejected**: a general expression language for criteria (injection and validation surface, and it would hide the direction of each criterion); letting only the model build alternatives (the capability would disappear without a provider); no request budget (any registered account could exhaust the operator's provider key and quota).
**Consequence**: engine and contract versions moved to 1.1.0 because the comparison's output can differ for the same inputs when weights are given. Stored analyses keep the version they were made with and are never recalculated. The budget lives in memory: it resets on restart and is per instance.

## ADR-020: System AI is OpenRouter with one fixed model; a guard protects the shared free-tier key

**Status**: Accepted (2026-11-20). Design: [AGENT_ARCHITECTURE.md](AGENT_ARCHITECTURE.md) section 2.
**Decision**: (1) `OPENROUTER` is a provider type of its own that reuses the chat-completions adapter. The platform default is OpenRouter with the model in `OPENROUTER_MODEL` (default `recursive/flint-v1.0:free`), the key in `OPENROUTER_API_KEY` and the address in `OPENROUTER_BASE_URL`; a blank `LIFESIMULATOR_AI_PROVIDER` means OpenRouter when the key is present, otherwise Gemini (the existing Gemini setup is untouched). (2) Router ids (`openrouter/...`) are refused for the system provider, in the environment and in the administrator form: a router chooses a model by itself, which breaks "one fixed model". The request names exactly one model, sends no model list or routing option, and the response reports the model that answered. (3) `PlatformAiGuard` limits requests in flight, per minute and optionally per day for the shared key and pauses all calls for the time the provider asked after a 429 or 402. (4) Only a 5xx is retried, once. Rate limits and quotas are never retried (the free tier is 50 requests a day: a retry would spend the budget the person needs), and the person sees the reason.
**Evidence**: checked against the real provider on 2026-11-20 with the platform key: `GET /key` (free tier, daily limit 50), a chat answer from the configured model, an answer with `response_format: json_object`, a tool call, a 401 with an invalid key (`User not found.`) and a 400 for a model id that does not exist. The live test in `OpenRouterLiveIntegrationTests` repeats the chat, the structured answer through the real prompts and parser, the invalid key and the unknown model.
**Alternatives rejected**: `openrouter/free` or another router (chooses the model for you; also changes behaviour without notice); an OpenAI-compatible preset instead of a type (the JSON mode, the attribution header and the error shapes are OpenRouter-specific); retrying a 429 (burns the daily budget); a fallback to Gemini when OpenRouter fails (the mission is one fixed System AI; a fallback exists only as the account's own, disclosed `SYSTEM` policy for a custom provider).
**Consequence**: the shared key serves a demonstration, not a crowd (about 25 chat messages a day). Operators who need more add credits or let people bring their own provider.

## ADR-021: A Decision Input System separates facts from conversation

**Status**: Accepted (2026-11-20). Design: [DECISION_INPUT.md](DECISION_INPUT.md).
**Decision**: Every user message runs two AI tasks: an extraction that proposes changes to a persistent, typed, per-conversation record, and a reply written from that record. The record is new tables (migration `006_decision_inputs.sql`): one sheet per conversation with an explicit logical version, typed values with a state (`KNOWN`, `UNKNOWN`, `NOT_APPLICABLE`, or no row at all), provenance, evidence and the version that wrote them, items, an append-only history, conflicts, and one extraction run per message. All writes happen under a pessimistic lock on the sheet row; a manual edit must carry the version the person was looking at.
**Why**: models are stateless and the transcript is not a database. Persisting the facts independently of the provider lets the conversation continue on another provider, makes every figure editable and auditable, and gives Analyze now a stable input that is not "the last message".
**Alternatives rejected**: reusing `entity_items` (it models a company's saved data with a different lifecycle and has no notion of unknown or provenance); a JSON blob per conversation (no per-field provenance, no database-level shape check, no cheap history); keeping facts only in the transcript with a larger window (cost grows, facts fall out, nothing to edit); JPA `@Version` as the sheet version (a counter that only advances when something changed is the logical clock the write rules need).
**Consequence**: the chat no longer writes the person's goals, schedule or budget pages; it records the decision. Older pending operations stay decidable.

## ADR-022: An extraction proposes; the application grounds, versions and refuses

**Status**: Accepted (2026-11-20).
**Decision**: The model may only propose changes to catalogued fields. Each one must be grounded in the user's own words (digits, number words, `2k`; an explicit zero needs a zero word; a date needs a day, month or year), may be labelled only `CONFIRMED` or `ESTIMATE`, and money in another period is converted by code. A statement that differs from a recorded value is applied only as an explicit correction, otherwise it waits as a conflict; a value written after the version the model saw is never overwritten, whatever the wording. A failed extraction leaves the record unchanged and is retried idempotently (one run per message, base version fixed). A refused change is listed in the answer, never silently dropped.
**Alternatives rejected**: trusting the model's own certainty label (a model can invent and label it CONFIRMED); last-writer-wins (a stale chat message could undo a manual edit); failing the whole message when the extraction fails (the person loses the reply for a recoverable background step).
**Consequence and limit**: grounding checks that a number was said, not that it belongs to the field the model picked; the table and the history let the person see and fix that.

## ADR-023: Unknown is not zero in the engine

**Status**: Accepted (2026-11-20). Engine version 1.2.0; contract version unchanged (1.1.0).
**Decision**: The engine takes an `InputKnowledge` beside the model. A figure that depends on an unknown input is `null`; a finding whose inputs are not all known is not evaluated; a sum over goals that lack a figure is a lower bound and says so; a relative change to an unknown figure is not applied; trajectory, risk, prioritisation and scoring follow the same rules. `CoverageAssessor` reports available, partial and unavailable per figure and finding with the reason and the need, as plain counts and never as a percentage. `InputKnowledge.FULL` reproduces the old behaviour exactly, so the parity tests against the Conflict Center stay valid. `DefaultPlanBuilder` no longer adds a projection because of a word in the objective, and an analysis is `PARTIAL` unless the six core figures are calculated.
**Why**: the earlier engine could only hold numbers, so expenses alone produced a budget constraint, income alone a surplus and a twelve-month projection, and a company objective alone a time deficit. Each is a statement about the person that nobody made.
**Alternatives rejected**: nullable fields inside every engine record (touches every formula and every test); a confidence percentage (it would be invented); blocking analysis until everything is filled in (the product principle is to say what is unknown, not to refuse).
**Consequence**: stored analyses carry the coverage and a fingerprint of their inputs; opening one tells whether the inputs changed since, without recalculating it.

## ADR-024: The Master Prompt is versioned and sent with every request

**Status**: Accepted (2026-11-20).
**Decision**: `master-prompt.md` has a version (`2.0.0`) and a marker that separates the part every task needs from the analysis appendix (contract, tools, change types). Four task templates exist (reply, extraction, plan, explain). The prompt is part of every request, whichever provider answers, and the conversation records the version it was initialised with. Tests fingerprint each task so a change of wording is visible.
**Why**: a provider keeps nothing between requests, and a switch of provider must not change the rules.
**Consequence**: a prompt change is a deliberate, reviewable version bump.

## ADR-025: A request to a provider has one deadline that covers the whole answer

**Status**: Accepted (2026-11-20).
**Decision**: `LlmHttp.send` waits for the complete answer with a wall-clock deadline (the request's timeout) and cancels the exchange when it passes. The System AI has its own default timeout of 120 s (`OPENROUTER_TIMEOUT_SECONDS`, maximum 300) because the fixed free model is slow: answers took 6 to 74 s in the real conversation check.
**Why**: found with the real provider. `HttpRequest.timeout` only limits the wait for the response headers, and OpenRouter answers 200 immediately and then pads the body with blanks while the model is still thinking. The configured timeout therefore never fired: one reply stayed open for more than five minutes, and with only two slots on the shared key two such calls would have stopped every account's AI. A test with a server that sends its headers at once and then stalls reproduced it (the call returned after the full stall instead of at its timeout) before the fix.
**Consequence**: a stalled provider is reported as a timeout at the configured time and its slot is freed. A timeout is never retried (it would burn quota for the same stall).
