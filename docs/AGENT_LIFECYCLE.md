# Life Simulator: Agent Lifecycle (Master Prompt 3.0.0)

How a conversation is opened, how each message is answered by one coordinated structured AI request running as a durable background task, how the backend-owned decision record is updated, and how Analyze now hands the record to the deterministic Java engine. Written from the code in `service.agent`, `service.decision` and `service.simulation`; the earlier design is in [DECISION_INPUT.md](DECISION_INPUT.md) and [AGENT_ARCHITECTURE.md](AGENT_ARCHITECTURE.md).

## 1. Responsibilities

| Part | Does | Never does |
|---|---|---|
| AI model | understands the message, proposes structured changes, names missing inputs, ambiguities and conflicts, writes the reply, explains verified results | calculates a result, writes data, decides what is saved |
| Backend | owns the conversation and the decision record, builds the prompts, validates every proposed change (catalogue, bounds, grounding in the user's words, period guard, currency), applies it exactly once, runs the task lifecycle, decides when Analyze now may run | trusts a model figure without grounding |
| Java engine | every figure: balances, savings goal, projections, risk, comparison | sees the chat transcript |

## 2. Provider behaviour and the Master Prompt

The configured provider is OpenRouter's OpenAI-style `/chat/completions` (and Gemini / LM Studio / OpenAI-compatible as alternatives). These APIs are **stateless**: a request carries everything the model knows. There is no provider-side session to "initialise". Therefore:

* `backend/src/main/resources/agent/master-prompt.md` (version **3.0.0**) has three parts: a **core** layer (9 rules, sent with every request), a **reference** layer (what Life Simulator is, the engine contracts, what goes where, how to ask and explain), and the **analysis appendix** (capability contract, tools, change types; analysis tasks only).
* Opening a conversation (`POST /agent/conversations`) records `master_prompt_version`, `master_prompt_fingerprint` (SHA-256 of the exact text) and `initialized_at`, and creates the empty decision record. **No model is called.**
* The first turn of a conversation sends the **FULL** layer (core + reference + capability contract). Later turns send the **COMPACT** layer (core only) plus the dynamic context. The layer used is stored per task (`agent_tasks.prompt_layer`). Correctness never depends on model memory: the core rules and the authoritative record travel with every request.

## 3. One coordinated request per message (`task-turn.md`, schema 2.0)

The previous lifecycle made two sequential provider requests per message (extraction, then reply). It now makes **one** request in JSON mode that returns both:

```json
{
  "schemaVersion": "2.0",
  "chatResponse": "text shown to the user",
  "decisionUnderstanding": { "objective": null, "decisionType": "SAVINGS_GOAL", "currency": "EGP" },
  "changes": [ { "scope": "SHEET", "item": null, "field": "MONTHLY_INFLOW", "action": "SET", "value": 15000,
                 "period": "MONTH", "certainty": "CONFIRMED", "isCorrection": false, "evidence": "15,000 EGP a month" } ],
  "missingInformation": [ { "field": "OPENING_BALANCE", "reason": "..." } ],
  "ambiguities": [], "openConflicts": [], "clarificationQuestions": [],
  "readiness": "NEEDS_INFORMATION"
}
```

Validation (`ExtractionParser.parseTurn`, then `ExtractionService.applyParsed`):

* the answer must be one JSON object with `schemaVersion` "2.0" and a non-empty `chatResponse` (reasoning markers removed); unknown keys are reported and ignored; at most 40 changes;
* each change goes through the same rules as before: a closed field catalogue, type and bounds, **every number must appear in the user's own words** (digits, separators, `2k`, English and Arabic number words, Arabic digits), an explicit zero needs a zero word, a recurring amount needs MONTH / WEEK / YEAR (never assumed monthly), a currency must be named by the user, a guess is refused;
* a known value is only replaced when the change is an explicit correction (`isCorrection`); otherwise an **open conflict** is stored and the recorded value stays; a value edited by the user after the message was read is never overwritten;
* `readiness` and `missingInformation` from the model are advisory; the backend computes its own (`EngineRequirements`).

An unusable answer gets **one repair request** stating what was wrong. If the second answer is still unusable: a plain-text reply is shown but nothing is recorded (the message stays "not understood yet" and can be re-read); otherwise the task fails with `AGENT_INVALID_OUTPUT` (or `AGENT_EMPTY_REPLY`) and nothing is applied.

## 4. The Dynamic Task Prompt

Built by `DecisionPromptContext.turnContext` for every request, from the database only:

| Key | Content |
|---|---|
| `latestMessage` | the message being answered (also the last chat message sent) |
| conversation messages | the last 12 messages up to this one (context only; facts live in the record) |
| `decisionRecord` | objective, decision type, currency, version, every recorded field with value, certainty and source, what is not recorded, the items |
| `engine` | the engine operation the decision needs, its required inputs with `satisfied`, and `missing` |
| `openConflicts` | disagreements waiting for the user |
| `previousQuestions` | the clarification questions of the previous completed turn |
| `recentCorrections` | the last 5 corrected values (from the record's history) |
| `messagesNotUnderstoodYet` | how many earlier messages failed to be read |
| `supportedFields` | the closed catalogue of fields per scope |

The template tells the model to report **only what the latest message adds or changes**; recorded values are not re-extracted.

## 5. The durable task lifecycle (`agent_tasks`)

```
POST /agent/conversations/{id}/messages {message, clientRequestId}   (?wait=0..60, default 20 s)
  1. one transaction: store the USER message + its extraction run + an agent_tasks row (PENDING)
  2. after commit: hand the task to the agentTaskExecutor (4-8 threads)
  3. wait up to `wait` seconds: 200 with the turn when COMPLETED, the stored error when FAILED, otherwise 202 {taskId}
GET  /agent/tasks/{taskId}         status PENDING | PROCESSING | COMPLETED | FAILED, `turn` once completed
POST /agent/tasks/{taskId}/retry   FAILED -> PENDING (same message, never a duplicate)
GET  /agent/conversations/{id}     includes `activeTask` (running, or the latest FAILED one)
```

* **Claim**: a worker locks the row (`SELECT ... FOR UPDATE`), sets PROCESSING, `attempts + 1` and a lease (`task-lease-seconds`, default 1900 s, above the provider timeout x attempts). Another worker only takes over after the lease ran out.
* **Exactly once**: the completion is ONE transaction that locks the task row, applies the validated changes (the extraction run is locked and checked too), stores the assistant message and marks the task COMPLETED. A second delivery, a parallel worker or a retry of a completed task applies nothing.
* **Idempotent submission**: `clientRequestId` is unique per conversation; the same message sent twice returns the same task. A new message while one is still being answered is refused with 409 `AGENT_TASK_IN_PROGRESS` (answers stay in order).
* **Recovery**: every `recovery-interval-millis` (15 s) PENDING tasks and tasks with an expired lease are started again; at start-up, tasks left PROCESSING by an earlier run of the server are reset to PENDING. After `max-task-attempts` (3) starts a task is FAILED with `AGENT_TASK_ABANDONED` and can be retried by the user.
* **Timeouts**: the provider request timeout is separate from the browser: OpenRouter defaults to 600 s (`OPENROUTER_TIMEOUT_SECONDS`, maximum 900); a 5xx is retried once. The HTTP request waits at most `wait` seconds. The browser polls (1 s, then 2.5 s, 5 s, and 15 s once late) and after **15 minutes** shows: *"Your AI response has not arrived yet. Your request is still being processed. You can continue waiting, and the completed response will appear when it becomes available."* Reaching that threshold cancels nothing; closing the page stops only the polling. Reopening the conversation resumes following the task.
* A genuine provider failure (timeout, 5xx after the retry, quota, authentication) fails the task with its error code and HTTP status; retryable failures offer a Retry button.

## 6. Analyze now

`POST /agent/analyze {conversationId, clientRequestId, useAi?}`:

1. A repeated `clientRequestId` returns the analysis already made.
2. If the conversation's latest message is still being answered, the analysis runs on what is recorded and says so; otherwise messages whose reading failed get another (bounded) chance. Messages that were understood are never sent to a model again.
3. The record is checked against the **engine input contract** (`EngineRequirements`, also shown in the snapshot as `readiness`):
   * `SAVINGS_GOAL` (declared, or an amount to save is recorded) requires SAVINGS_TARGET, HORIZON_MONTHS, MONTHLY_INFLOW, MONTHLY_OUTFLOW and OPENING_BALANCE (KNOWN, an explicit 0 included, or NOT_APPLICABLE). Missing inputs: **422 `ANALYSIS_INPUTS_MISSING`** with `missing` and `readiness`; nothing runs.
   * every other decision (`GENERAL_PARTIAL`): one recorded figure is enough; the engine calculates what it supports and reports the rest as not calculated.
4. The plan is built by rules (`DecisionPlanBuilder`), including `evaluate_savings_goal` when its inputs are recorded; the Java engine runs it (`SavingsGoalEvaluator`, exact `BigDecimal`, scale 2, HALF_UP: surplus, remaining, required per month, projected savings, gap, months needed, feasibility).
5. The run stores the decision-input id, version, model fingerprint (savings target included), the **full input snapshot** (`input_snapshot_json`) and the client request id. Opening it later compares the fingerprint with the current record: `stale: true` when an input changed. Stored results are never recalculated.
6. The explanation is optional AI wording checked against the verified numbers; when it fails or is not grounded, the deterministic explanation is used and the analysis stays valid.

## 7. Sequence

```mermaid
sequenceDiagram
  participant B as Browser
  participant C as AgentController
  participant T as AgentTaskService
  participant W as AgentTurnProcessor (worker)
  participant M as AI provider
  participant D as Decision record (DB)
  participant E as Java engine
  B->>C: POST /conversations
  C->>D: conversation (version, fingerprint) + empty record
  B->>C: POST /messages {text, clientRequestId}
  C->>T: submit
  T->>D: USER message + extraction run + task PENDING (one tx)
  T-->>W: dispatch after commit
  W->>D: claim (row lock, lease) and read record
  W->>M: Master Prompt (FULL or COMPACT) + Dynamic Task Prompt + window
  M-->>W: JSON 2.0 (chatResponse + changes)
  W->>D: validate, apply changes, store reply, task COMPLETED (one tx)
  C-->>B: 200 turn, or 202 taskId
  B->>C: GET /tasks/{id} (polling; 15-min notice, never cancels)
  B->>C: POST /analyze {conversationId, clientRequestId}
  C->>D: latest record + engine contract check (422 if inputs missing)
  C->>E: deterministic plan on the snapshot
  E-->>C: verified figures
  C->>M: optional explanation (numbers checked)
  C->>D: analysis run + snapshot + fingerprint
  C-->>B: analysis (later marked stale if inputs change)
```

## 8. Tables

`agent_tasks` (migration `008_agent_lifecycle.sql`): owner, conversation, user message (unique), assistant message, kind TURN, status, client request id (unique per conversation), attempts, prompt version and layer, provider label, the validated answer and the turn (`response_json`), error status / code / message, lease, timestamps. The same migration adds `agent_conversations.master_prompt_fingerprint`, the `SAVINGS_GOAL` decision type, and `analysis_runs.input_snapshot_json` and `client_request_id` (unique per owner). All statements are idempotent; no existing row is changed.

## 9. Verification (2026-11-21)

* Connectivity, outside the application (`scripts/diagnose-ai-provider.mjs --json`, run twice): OpenRouter, `recursive/flint-v1.0:free`, plain prompt 1572 ms and 1070 ms, JSON-mode prompt 3105 ms and 2863 ms, both parsed into a contract. Evidence: `docs/evidence/connectivity-2026-11-21.txt`.
* Backend `mvnw clean package` on the isolated `ls_repair_verify_test` database: 64 suites, 826 tests, 0 failures, 0 errors, 6 skipped (the live Gemini and OpenRouter tests).
* Frontend: type check 0, contract check 451/451, Vitest 15 files / 227 tests, production build 0.
* `scripts/verify-schema-equivalence.ps1`: identical (846 catalog rows), every migration idempotent.
* Real end to end (`scripts/run-fullstack-test.ps1 -RealProvider -LiveFile tests/live/savings.live.ts`, database `ls_e2e_demo_test`): 1 / 1 passed in 231 s. Observed output: `docs/evidence/savings-e2e-2026-11-21.json`. Provider latencies: 106.8 s (first turn, FULL layer, 4874 prompt tokens), 46.3 s, and 37.4 s + 28.8 s (the third answer had the wrong schema version and one repair fixed it).

## 10. Limitations

* Recovery at start-up assumes a single server instance (the monolith as shipped). Several instances would need the lease alone (no start-up reset).
* The 15-minute notice is a browser threshold; the actual limit of one provider request is the configured timeout (600 s by default for OpenRouter, at most 900 s) plus one retry for a 5xx.
* Grounding checks that a number appears in the user's words, not that it belongs to the field the model chose; the person sees and can correct every value.
* The demo workspace answers in the browser at once and has no background tasks.
