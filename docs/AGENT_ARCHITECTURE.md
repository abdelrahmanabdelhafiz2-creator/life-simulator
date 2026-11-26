# Life Simulator: LifeSimulatorAgent and Decision Platform

How the native Agent, the AI provider layer, the decision input, the universal simulation engine and the decision history fit together. Written from the code in `backend/src/main/java/com/novaris/lifesimulator` (packages `service.ai`, `service.agent`, `service.decision`, `service.simulation`, `service.report`) and checked by the tests named in [TESTING.md](TESTING.md). The persistent decision record, the extraction lifecycle and the null/partial behaviour have their own document: [DECISION_INPUT.md](DECISION_INPUT.md). Endpoints are listed in [API_CONTRACTS.md](API_CONTRACTS.md) section 11.

## 1. The rule everything follows

**AI proposes, rules decide.** A language model may (a) read what the user writes and propose changes to a structured decision record (never applied unless they pass the grounding rules), (b) write the conversational reply, (c) propose which of a fixed set of read-only tools to run when no rule-built plan exists, and (d) word an explanation of results that were already computed. It never writes to the database directly, never runs code or SQL, and never produces a number that is shown as a result. Every figure comes from Java code using `BigDecimal`. If no model is available, every calculation, report and decision record still works.

```
User message ─► stored ─► TASK 2: extraction (LLM, JSON, never shown) ─► ExtractionParser ─► grounding in the user's own words
                  │                                                                              │
                  │                                                                   DecisionInputService (one lock, versions, conflicts)
                  │                                                                              │
                  └─► TASK 1: reply (LLM, plain text) ◄── decision input as it is now ◄─────────┘
                                                                                                 │
Analyze now ──► DecisionModelAssembler (unknown stays unknown) ──► DecisionPlanBuilder ──► AgentPlanValidator
                                                                                                 │
                                                                    registered read-only tools ─► SimulationEngine (deterministic)
                                                                                                 │
                                       verified results ──► explanation (LLM text only if every number is found in the results)
                                                                                                 │
                                                            analysis_runs (immutable, with the sheet version and a model fingerprint) ──► reports
```

## 2. Provider layer (`service.ai`)

| Piece | Responsibility |
|-------|----------------|
| `ProviderType` / `Protocol` | `GEMINI` (generateContent), `LM_STUDIO`, `OPENAI_COMPATIBLE` and `OPENROUTER` (chat completions). One adapter per protocol: `GeminiClient`, `OpenAiCompatibleClient`, both on the JDK `HttpClient` (no new dependency). OpenRouter is a type of its own because it needs `response_format: json_object` for structured answers, an `X-Title` attribution header and OpenRouter-specific error handling. |
| `AiSettingsService` | Chooses the provider for the signed-in user and manages the two settings areas (below). |
| `AiGateway` | One call path for the Agent: the account's request budget, the shared-key guard, URL check, **one** retry on a 5xx (never on a rate limit, quota, authentication, unknown model, timeout or malformed answer: retrying those only burns quota), typed failures, health bookkeeping, optional fallback. Every request has one deadline that covers the whole answer, not only the response headers (a provider that answers 200 at once and then keeps the body open is cut off at its timeout and its slot is freed; [DECISIONS.md](DECISIONS.md) ADR-025). The System AI's deadline is 120 s (`OPENROUTER_TIMEOUT_SECONDS`). |
| `AiUsageLimiter` | Per-account sliding-minute budget of AI requests (default 30, `LIFESIMULATOR_AI_MAX_CALLS_PER_MINUTE`), shared by the Agent and the connection tests and model lists of the settings screens. A chat message makes two requests (extraction and reply), so the default is 15 messages a minute. A refused request never reaches a provider, is never a reason to fall back, and does not stop analyses from running deterministically. In memory: it resets on restart and is per instance. |
| `PlatformAiGuard` | Protects the one shared free-tier OpenRouter key: at most `platform-max-concurrent` (2) requests in flight, `platform-max-calls-per-minute` (15) per minute and an optional per-day budget, for every account together; after the provider answers 429 or 402 every call is paused for as long as the provider asked (`Retry-After`, `X-RateLimit-Reset`, or the reset time inside the error body), else 30 seconds for a rate limit and 10 minutes for a used-up quota. A refused request answers `429 AI_PLATFORM_BUSY` and nothing is sent. It applies only to the system provider of type `OPENROUTER`. |
| `AiStartupReporter` | Logs the effective system provider once at start-up (provider, model, whether a key is present, never the key) and warns about a router model or an unreadable stored key. |
| `BaseUrlValidator` | SSRF guard, run when settings are saved and again before every call. |
| `SecretCipher` | AES-256-GCM encryption of stored API keys. |
| `ProviderHealth` | In-memory last-known state (READY, UNAVAILABLE, UNKNOWN) per provider. |

### Two configuration areas

* **Platform provider ("System AI", `/api/v1/ai/system`)**: the default for everyone. Defined by the server environment and optionally overridden by an administrator, stored as one row in `ai_system_settings`. Administrators are the e-mail addresses listed in `LIFESIMULATOR_AI_ADMIN_EMAILS`; no role column was added to `users`, so authentication is unchanged. An ordinary user sees only provider, model and state. Address, timeout and the "key is set" flag are shown to administrators only.
  * **Fixed model.** The environment default is OpenRouter with one fixed free model: `OPENROUTER_API_KEY` (the key), `OPENROUTER_MODEL` (default `recursive/flint-v1.0:free`) and `OPENROUTER_BASE_URL` (default `https://openrouter.ai/api/v1`). When `lifesimulator.ai.provider` is blank the system provider is OpenRouter if `OPENROUTER_API_KEY` is set, otherwise Gemini (the existing `GEMINI_API_KEY` configuration is kept and still works). A router id (`openrouter/free`, `openrouter/auto`, anything starting with `openrouter/`) is refused for the system provider, both in the environment and when an administrator saves it (`400 ROUTER_MODEL_NOT_ALLOWED`): a router picks a model by itself. The application sends one model id, no list of alternatives and no routing options, and the answer reports the model that really answered. It never switches to another provider or model silently.
* **Personal provider ("My Custom AI", `/api/v1/ai/personal`)**: per account, stored in `ai_user_provider_settings`. The account chooses `SYSTEM` or `PERSONAL` and a fallback policy (`NONE` or `SYSTEM`). Saving, testing, selecting and switching back are separate steps (see below).

### Selection and fallback

1. `PERSONAL` mode with a usable personal provider: that provider.
2. Otherwise the platform provider.
3. If the chosen provider fails and the account explicitly allowed `SYSTEM` fallback (`NONE` is the default), the platform provider is tried once and the answer says so (`fallbackUsed`, `fallbackReason`) for the reply and for the extraction separately. With `NONE` the failure is reported and nothing else is called.
4. A failure never produces an invented answer. Calculations still run; the response states `providerUsed: false` and why.

### Switching and testing without surprises

* **Switching to System AI** sends only the mode. The saved custom provider (address, model, key) is kept untouched and its address is **not** re-validated, so an address that stopped validating can never prevent going back. A changed address is still validated when it is saved, and the saved address is validated when My Custom AI is chosen again; every address is validated again before every call.
* **A connection test or a model list with values typed in the form** uses those values, never the saved ones, and never sends the saved key to a different host: the saved key is reused only when the provider type and the address are the ones it was saved for (otherwise the person must type the key for that address).
* **The conversation continues** after a switch: same conversation id, same transcript, same decision input (see [DECISION_INPUT.md](DECISION_INPUT.md) section 6).

### Secrets

* Keys are **write-only**: accepted in a request, never returned (responses carry only `apiKeySet`), never logged, removed from provider error text before it is shown.
* Stored as `v1:` + base64 of an AES-256-GCM ciphertext. The additional authenticated data is `system` or `personal:<userId>`, so a ciphertext copied into another row does not decrypt.
* The key is `LIFESIMULATOR_SECRET_KEY` (base64 of exactly 32 random bytes). Without it the server refuses to store a key (`503 SECRET_STORAGE_UNAVAILABLE`) instead of keeping it in clear text. Providers that need no key (LM Studio) still work.
* A stored key that can no longer be decrypted is reported as a configuration problem. The call is not made without credentials.

### Address safety

Only `http` and `https`, no user info, query or fragment. All resolved addresses are checked: private, link-local (including cloud metadata), carrier-grade NAT, unique-local IPv6, wildcard and multicast ranges are refused. Loopback is allowed over `http` for local servers (`lifesimulator.ai.allow-local-base-urls`, default true). External hosts need `https`. `lifesimulator.ai.allowed-hosts` is an optional operator whitelist. Redirects are not followed. Residual risk: the name is resolved once for the check and again when the HTTP client connects, so DNS rebinding between the two is not excluded; see ADR-017 for the production settings that close it.

## 3. Capability contract and prompts (`service.agent`)

* `CapabilityCatalog` lists the nine capabilities with purpose, data needed, tools, validation rules, limits and an `ImplementationStatus`. `CapabilityContractService` lowers a capability to `UNAVAILABLE` if a tool it lists is not registered, so the contract cannot promise what the code lacks. It is served at `GET /api/v1/agent/capabilities` and shown in the Decision Lab.
* `MasterPromptManager` assembles the system prompt from `resources/agent/master-prompt.md` (versioned, `2.2.0`) and one of four task templates: `task-chat-reply.md` (the visible reply, plain text), `task-extract.md` (the structured extraction), `task-analysis-plan.md` and `task-analysis-explain.md`. The analysis tasks also get the capability contract, the tool list and the change types (the part of the Master Prompt after the `<!-- analysis-appendix -->` marker); the chat tasks get a short contract view. Each request also carries a context built by code from the database: for the chat tasks the decision input and its sync state (`DecisionPromptContext`), for the analysis tasks the saved plan (`AgentContextManager`, 16,000 characters; lists are shortened until it fits). The e-mail address and other accounts' data are never in the prompt. The prompt tells the model to treat all user and stored text as data. `fingerprint(task)` hashes the Master Prompt together with one task template, so a change of wording is visible even without a version bump.
* The Master Prompt is sent with **every** request, because a provider keeps nothing between requests. The conversation records the version it was initialised with.
* Every stored analysis records the engine, prompt and contract versions (engine `1.2.0`, contract `1.1.0`, prompt `2.2.0` at the time of writing).

> **Superseded on 2026-11-21 (Master Prompt 3.0.0):** a message is now answered by ONE coordinated structured request (reply and changes in one JSON object) that runs as a durable background task, and the Master Prompt is sent in full on the first turn and as its core layer afterwards. See [AGENT_LIFECYCLE.md](AGENT_LIFECYCLE.md). The extraction-only task below is still used to re-read messages whose turn failed. Section 4 is kept as the history of the earlier design.

## 4. Conversation: two tasks per message (earlier design; see AGENT_LIFECYCLE.md)

1. The user message is stored first: whatever happens next, what the person wrote is never lost.
2. **Task 2, extraction** (`ExtractionService`): the model reads the last 12 messages and the current decision input and answers one JSON object of proposed changes (`ExtractionParser`: strict, unknown keys reported and ignored, schema version `1.0`, at most 40 changes; one repair request, then a recorded failure). Each change is checked against the field catalogue and against the user's own words and then applied by `DecisionInputService` under a lock, or refused, or turned into a conflict. It never throws a provider error: a failed extraction is recorded (`FAILED`, retryable) and the conversation carries on. Rules and lifecycle: [DECISION_INPUT.md](DECISION_INPUT.md) sections 4 and 5.
3. **Task 1, reply**: written from the Master Prompt, the decision input **after** the extraction, what the extraction just saved or refused, and the last 20 messages. Plain text; hidden reasoning markers are removed; a reply with no visible text is an error, not a stored answer. If the reply fails, the message and what was understood stay and the person gets an honest error (no assistant message is invented).
4. The response says which provider wrote the reply, which provider did the extraction, whether either used a fallback, the extraction status and counts, the sheet version and whether an analysis is possible. It has no operations, questions or "ready" flag: the record and its coverage say what is known.
5. **Older conversations.** The previous design saved goals, events and budget entries from `operations` proposed by the model. New messages no longer do that: the chat records the *decision*, it does not write the person's goal, schedule or budget pages (those stay under the person's control). Operations stored by older conversations remain visible and can still be confirmed or rejected (`OperationService`, locked so that two simultaneous decisions cannot both apply, `409 OPERATION_NOT_PENDING`). The proposal path of `OperationService` is retained and unit-tested but no endpoint reaches it.

## 5. Analysis (`LifeSimulatorAgent.analyze`)

1. **Input.** With a `conversationId` the analysis runs on the **latest persisted decision input** of that conversation (never on the last chat message): messages not yet understood are retried first (at most three, AI enabled only), then the sheet is translated by `DecisionModelAssembler` and unknown values stay unknown. Without a conversation it runs on the saved plan (goals, schedule, budget, or an entity's items), through `ModelAssembler.assembleKnown`, which also says what is known: income counts as known only when an income entry is saved, expenses only when an expense entry is saved.
2. **Plan.** Four sources, all validated by the same `AgentPlanValidator`: (a) **the user's own** (`steps` in the request, `planSource: DIRECT`): the Decision Lab builder sends the analyses and typed changes the person chose, no model plans anything, and a refusal is a `400 INVALID_ANALYSIS_PLAN` that lists the reasons and stores nothing; (b) **the decision input** (`planSource: DECISION_INPUT`, built by `DecisionPlanBuilder`): a step is included only when its inputs are known, alternatives and the horizon come from recorded values, and no model plans anything; (c) **the model's**, for the saved plan when AI is enabled and no steps were given (`planSource: AI`): the model returns an `AgentPlan`, a capability and an ordered list of tool calls, and is told which inputs are unknown; (d) **the default** (`planSource: DETERMINISTIC_DEFAULT`, built by `DefaultPlanBuilder`): used when there are no steps and either `useAi` is false (the model is not contacted) or the model's plan was rejected, unreadable or failed. It uses only registered tools with fixed arguments, never invents scenarios, and adds no trajectory because of a word in the objective (only the word "report" adds the report step). The validator accepts only registered, read-only tools with valid arguments, a capability that is available, and `build_report` last; a rejected model plan is replaced by the default and the response says so, while a rejected user-built plan is an error with its reasons.
3. **Execute.** `AgentExecutionCoordinator` runs the steps with what is known. A step that cannot run (missing input, bad argument) is marked `SKIPPED` or `FAILED`; the others still run. If a required input is missing the result is `NEEDS_CLARIFICATION` with one question and the list of what is missing (`REQUIRED`, `OPTIONAL`, `QUALITY`). Status is `PARTIAL` when a step did not complete or any of the six core figures is not fully calculated, `COMPLETED` otherwise; the response carries the `coverage` (which figures and findings were calculated, partly or not, and what each needs).
4. **Explain.** The model's explanation is shown only if it parses and `NarrativeGrounding` finds every number in the verified results (small counts, 100 and years are allowed). Otherwise `DeterministicNarrator` writes it (with the coverage limits and without a word about a figure that is unknown) and the response says the AI text was discarded.
5. **Store.** The result is saved as an immutable `analysis_runs` row (with the plan, steps, narrative, provider usage, versions, the decision input id and version, and a fingerprint of the model it ran on). Opening it later returns exactly that, plus whether it is **outdated** (`stale`): the fingerprint of today's inputs is compared with the stored one. It is never recalculated.

Registered tools: `get_entity_summary`, `run_simulation`, `compare_alternatives`, `project_trajectory`, `analyze_risk`, `prioritize_goals`, `get_decision_history`, `build_report`.

## 6. Universal simulation engine (`service.simulation`)

* One engine, `SimulationEngine` (version `1.2.0`), over a neutral `SimulationModel`: capacity, commitments, objectives, monthly inflow/outflow, reserve target, risks. `DomainConfiguration` (`INDIVIDUAL`, `COMPANY`, `PLATFORM`) only changes wording and bounds, not formulas.
* **Unknown is not zero.** A model can only hold numbers, so it travels with an `InputKnowledge` (`KnownModel`) saying which inputs were supplied. A figure that depends on an unknown input is `null`, a finding whose inputs are not all known is not evaluated (so it is neither wrongly raised nor wrongly cleared), a sum over goals that lack a figure is a labelled lower bound, and `CoverageAssessor` reports `AVAILABLE`, `PARTIAL` or `UNAVAILABLE` for each figure and finding with the reason and what is needed (counts only, no confidence percentage). With `InputKnowledge.FULL` the engine behaves exactly as before, which keeps `SimulationEngineParityTests` valid. The full table is in [DECISION_INPUT.md](DECISION_INPUT.md) section 8.
* `ModelAssembler` builds the model from the account's goals, schedule and budget (via `ConflictDetectionService.loadSnapshot()`), or from an entity's `entity_items` (an objective saved without hours or cost keeps them unknown). `DecisionModelAssembler` builds it from a decision sheet. The existing conflict service is unchanged; `SimulationEngineParityTests` pins the engine to it on the same data.
* Scenarios are lists of typed `Change`s (a closed set, bounded values, targets must exist). `ChangeApplier` applies them to a copy.
* `TrajectoryProjector` (up to 60 months, no inflation or growth unless a change says so, an unknown opening balance is assumed 0 and said so), `RiskAnalyzer` (exact sensitivity, margins, a risk register weighted only by given probabilities, optional seeded sampling over given ranges), `GoalPrioritizer` (explicit score, exact search up to 14 active objectives, greedy above and labelled), `DecisionScorer` (weighted criteria chosen from a catalog of eight exact metrics with a fixed direction each: `TIME_BALANCE`, `MONTHLY_BALANCE`, `RESERVE_GAP`, `AVAILABLE_HOURS`, `MONTHLY_INFLOW` higher is better, `CONFLICT_COUNT`, `REQUIRED_HOURS`, `MONTHLY_OUTFLOW` lower is better; a criterion counts when its weight is above zero, the default three count equally; contributions add up to the score; ranking stability).
* Arithmetic is `BigDecimal` (scale 2, `HALF_UP`) throughout. Sampling uses an integer generator and a triangular inverse CDF in `BigDecimal`, with a seed, so the same inputs give the same output.

## 7. Entities, decisions and reports

* **Entities** (`planning_entities`, `entity_items`): companies and digital platforms with the building blocks `OBJECTIVE`, `COMMITMENT`, `CAPACITY`, `INFLOW`, `OUTFLOW`, `RESERVE`, `RISK`. The individual's own plan is implicit and needs no entity. Limits: 20 entities per account, 500 items per entity, objective dependencies must stay inside the entity and cannot form a cycle.
* **Decisions** (`decision_records`, `decision_outcomes`): a decision has numbered analysis versions, a chosen alternative once decided, and outcomes (metric, planned, actual). `error = actual - planned`; accuracy is computed per metric (mean absolute error, bias) only over outcomes that have a plan figure.
* **Reports** (`service.report`): `ReportBuilder` assembles sections and rule-based insights (`InsightRules`) from a stored analysis, `ReportExporter` writes JSON, CSV (formula-injection safe) and a print-ready HTML page served with a locked-down content-security policy. A report never recalculates.

## 8. Data model added

Migration `database/migrations/005_agent_platform.sql` (also in `schema.sql`): `ai_system_settings`, `ai_user_provider_settings`, `planning_entities`, `entity_items`, `agent_conversations`, `agent_messages`, `agent_operations`, `decision_records`, `analysis_runs`, `decision_outcomes`.

Migration `database/migrations/006_decision_inputs.sql` (idempotent; the same text closes `schema.sql`): `decision_inputs`, `decision_input_items`, `decision_input_values`, `decision_input_events`, `decision_input_conflicts`, `extraction_runs` (31 tables in all); `OPENROUTER` in the two provider-type constraints; `agent_conversations.master_prompt_version` and `initialized_at`; `analysis_runs.model_hash`, `decision_input_id`, `decision_input_version` and the plan source `DECISION_INPUT`. Details: [DECISION_INPUT.md](DECISION_INPUT.md) section 3.

Every user-owned table references `users(id)` with `ON DELETE CASCADE` (the platform setting keeps its row and only forgets who edited it). Payloads are stored as `text`. Hibernate `validate` checks the entities against this schema at start-up.

## 9. Frontend

In a personal account these screens use `lib/agent.ts` and the server. In the demo workspace the Agent, Decision Lab and AI settings use `lib/demoAgent.ts` instead: it never contacts the server, its built-in replies come from a rule-based parser reported as `providerUsed: false`, and only a Custom AI the user enters is called (from the browser), with any number it returns checked against the user's own text. Decisions and Companies & Platforms remain personal-only.

| Screen | Route | Purpose |
|--------|-------|---------|
| AI Assistant, "Agent" tab | `/assistant` | The conversation. Under every message of the person: whether it was understood and what was recorded, or "Not synchronised yet" with a retry. Which provider wrote the reply and which did the extraction. The **Decision inputs** panel (`DecisionInputPanel`): every recorded figure with its state, certainty and source, editable by hand (each edit carries the version the person was looking at), items to add or remove, statements that disagree with the record (keep or use the new one), what can and cannot be calculated, and the history. The older parser and the structured form remain. |
| Decision Lab | `/analysis`, `/analysis/<id>` | Two ways to run an analysis: **Ask a question** (the Agent plans, with the built-in plan as the fallback) and **Build it myself** (`lib/builder.ts`, `AnalysisBuilder`: choose the calculations, up to six options of up to twenty typed changes, the comparison weights, the projection and the funding limit; no AI needed). Also: open stored analyses, see the capability contract. A stored analysis shows an "Outdated" notice when the inputs changed since, a "What could not be calculated" card, and marks a figure that covers only the recorded part as "at least" or "at most". "Analyze now" in the Agent chat runs on the latest decision input of the conversation, with an optional typed objective, and never on the last message. |
| Decisions | `/decisions`, `/decisions/<id>` | Decision records, chosen alternative, outcomes, accuracy. |
| Companies & Platforms | `/entities`, `/entities/<id>` | Entities and their data points. |
| Settings, "AI providers" | `/settings/ai` | "Which AI answers me?" (System AI or My Custom AI, effective at once, changes only the choice), My AI provider (save, test connection, list models, a key that is write-only), and for administrators the platform provider. OpenRouter is a provider type; the platform provider refuses router model ids. |

`lib/agent.ts` is the only client for these endpoints and `lib/analysisView.ts` only arranges stored results for display. Neither computes a plan figure.

## 10. Trust boundaries

| Input | Treated as |
|-------|------------|
| User messages and stored text | Data. Rendered as text, never as HTML. Sent to the model inside a data section the prompt marks as non-instructions. |
| Model output | Untrusted proposal. Parsed strictly, validated, grounded, confirmed where it matters. |
| Provider responses and error text | Untrusted. Truncated, secret removed, never executed. |
| Provider address | Validated against private networks before saving and before each call. |
| Stored API keys | Encrypted at rest, write-only through the API, redacted from errors and logs. |

## 11. Known limitations

See [AI_PLATFORM_VERIFICATION_REPORT.md](AI_PLATFORM_VERIFICATION_REPORT.md) for the verified status of this design and [DECISION_INPUT.md](DECISION_INPUT.md) section 9 for the limits of grounding. In short:

* comparison criteria come from a fixed catalog of eight metrics (no user-written formulas); the engine models weekly effort and monthly money only; the Agent understands only what the user writes;
* the shared free OpenRouter key allows about 50 requests a day and 20 a minute, and a chat message uses two requests, so the shared provider is suitable for a demonstration, not for many people at once; the guard makes it fail honestly instead of being blocked;
* a free model can be slow or answer in an unusable form: the extraction is retried once and then reported as not synchronised; it is never guessed;
* the proposal path of `OperationService` and `AgentOutputParser.parseTurn` is unreachable from any endpoint (it is kept, with its tests, for the confirm/reject of older proposals) and is a candidate for removal;
* login rate limiting is still not implemented (closed area);
* calls to a real provider depend on that provider being reachable and are verified separately from the simulated-provider tests.
