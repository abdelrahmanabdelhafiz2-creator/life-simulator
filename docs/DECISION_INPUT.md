# Life Simulator: Decision Input System

How a conversation becomes a structured, persistent record of a decision, how that record is kept honest, and how "Analyze now" turns it into figures. Written from the code in `service.decision`, `service.agent` and `service.simulation` and checked by the tests named in [TESTING.md](TESTING.md). The wider Agent design is in [AGENT_ARCHITECTURE.md](AGENT_ARCHITECTURE.md); endpoints are in [API_CONTRACTS.md](API_CONTRACTS.md) section 11.

## 1. The idea in one paragraph

A chat transcript is a poor place to keep facts: it grows, it is stateless for the model, and "I earn 3200" is only a sentence. So every user message is read **twice**. One AI task writes the visible reply. A second AI task, never shown as chat, reads the same message and proposes changes to a **decision input**: a typed record kept in the database, one per conversation. The record, not the transcript, is what every later request carries, what the person can edit in a table, and what **Analyze now** calculates from. Whatever the person never said stays **not recorded**; it is never turned into 0.

## 2. The two prompts and what each request carries

Models are stateless, so the Master Prompt travels with **every** request. Two tasks run for each user message:

| | Master Prompt | Task template | Context (built by code from the database) | Output |
|---|---|---|---|---|
| **Reply** | version `2.2.0`, base part | `task-chat-reply.md` | the decision input, what the extraction just recorded or refused, open conflicts, how many messages are not understood yet, what can and cannot be calculated | plain text, shown to the user |
| **Extraction** | version `2.2.0`, base part | `task-extract.md` | the decision input, open conflicts, the catalogue of fields the model may name (`supportedFields`) | one JSON object (`schemaVersion` `1.0`), never shown as chat |

The analysis tasks (`task-analysis-plan.md`, `task-analysis-explain.md`) add the capability contract, the tool list and the change types (the "analysis appendix" of the Master Prompt); the two chat tasks do not need them and get only a short contract view. The first request of a conversation records `master_prompt_version` and `initialized_at` on the conversation; from then on the same prompt text is sent every time, so switching to another provider or model changes nothing about the rules. Text typed by a user can never change which task runs: the task is fixed by the code that builds the request.

## 3. The sheet

Tables (migration `database/migrations/006_decision_inputs.sql`, also at the end of `schema.sql`; every one references `users(id)` with `ON DELETE CASCADE`):

| Table | Holds |
|-------|-------|
| `decision_inputs` | one per conversation (`UNIQUE (conversation_id)`): objective and its source, decision type, `version` |
| `decision_input_items` | commitments, goals (`OBJECTIVE`), risks, alternatives, constraints, circumstances; unique by kind and lower-cased name |
| `decision_input_values` | one typed value per (sheet or item, field): state, number or text or date, certainty, source, evidence, `written_version`, a `CHECK` that the shape matches the state |
| `decision_input_events` | append-only history: who, what, when, from which message |
| `decision_input_conflicts` | statements that disagree with what is recorded and wait for the user |
| `extraction_runs` | one per user message (`UNIQUE (message_id)`) |

**A value has a state.** `KNOWN` (a figure, a word or a date, with a certainty of `CONFIRMED` or `ESTIMATE`, or `ASSUMPTION` only from the application), `UNKNOWN` (the person said they do not know), `NOT_APPLICABLE` (the person said it does not apply), and **not recorded** (no row at all). An explicit zero is `KNOWN` with 0. Only `KNOWN` rows carry a figure; the database refuses any other shape.

**Fields** are a closed catalogue (`DecisionFields`), each with a type, a unit and bounds:

| Scope | Fields |
|-------|--------|
| the decision itself | `WEEKLY_CAPACITY_HOURS`, `MONTHLY_INFLOW`, `MONTHLY_OUTFLOW`, `RESERVE_TARGET`, `OPENING_BALANCE`, `HORIZON_MONTHS` (1 to 60) |
| commitment | `HOURS_PER_WEEK` |
| goal | `HOURS_PER_WEEK`, `COST`, `PRIORITY`, `STATUS`, `TARGET_DATE`, `PROGRESS_PERCENT`, `DEPENDS_ON` |
| risk | `PROBABILITY` (0 to 1), `MONTHLY_IMPACT`, `WEEKLY_HOURS_IMPACT` |
| alternative | `NEW_MONTHLY_INFLOW`, `NEW_MONTHLY_OUTFLOW`, `ADDED_WEEKLY_HOURS`, `ONE_TIME_COST`, `START_MONTH` |
| constraint, circumstance | `NOTE` |

Money is per month and hours are per week. Money is stored at two decimals, a probability at four, months as whole numbers. Weekly hours cannot exceed what the subject can have (168 for a person). Nothing outside the catalogue can be stored, from the chat or from the table.

**Version.** `decision_inputs.version` is an explicit logical clock, not a JPA version. Every change that takes effect bumps it by one; every value remembers the version that wrote it (`written_version`). All writes happen under a pessimistic lock on the sheet row.

## 4. The extraction lifecycle

```
user message ──► stored (never lost) ──► extraction run created (PENDING, base version = sheet version now)
                                              │
                    model call (+ one repair request if the JSON is unusable)
                                              │
        ┌─────────────────────────────────────┼─────────────────────────────────────┐
   provider/parse failure              nothing to record                     something recorded
   FAILED (record unchanged)           NO_CHANGE                             APPLIED (+ conflicts opened)
        │
   retry: one message, or every message not understood (idempotent)
```

* **One run per message.** The unique `message_id` makes a retry safe: a run that already took effect (`APPLIED`, `NO_CHANGE`) is returned as it is and the model is not asked again. `base_version` is fixed when the run is created and kept across retries, so a retry can never overwrite something written later.
* **What the extraction may write.** Every change goes through grounding before it reaches the sheet:
  * every number must appear in the user's own words (digits, thousands separators, `2k`, number words); an explicit zero needs a word such as "no", "none", "zero", "free", "without" or the digit 0;
  * a probability may be stated as a percentage ("30%" grounds 0.3);
  * a date needs a day, month or year in the user's words and must be written `YYYY-MM-DD`;
  * the model may label a value `CONFIRMED` or `ESTIMATE`, never `ASSUMPTION`;
  * the field and the scope must exist in the catalogue; an unknown field, scope or action is refused with a reason;
  * a money amount may carry a `period` (`MONTH`, `WEEK`, `YEAR`); the application converts it (weekly x 52 / 12, yearly / 12), the model does not.
  A refused change is counted and listed in the answer (`rejected`), never saved and never silently dropped.
* **If the reply succeeds but the extraction fails**, the answer says the message is not recorded yet (`status FAILED`, "Not synchronised yet"); the record is exactly as it was; the reply task is told how many messages are not understood, so it cannot claim they were saved. **If the reply fails but the extraction succeeded**, the message and what was understood stay, and the person gets an honest error.
* **The provider is named for each task.** A turn reports the provider of the reply and, separately, the provider of the extraction. A failed extraction reports no provider as having answered.

## 5. Write rules (extraction and table)

| Situation | Result |
|-----------|--------|
| a statement for a field that has no value | recorded |
| the same value again | nothing changes (and an open conflict on it is closed) |
| a different value for a `KNOWN` field, not an explicit correction | **conflict**: the recorded value stays, the new statement waits |
| a different value, and the person explicitly corrected it ("actually it is 3500") | replaced |
| a value written after the version the model saw (`written_version > base_version`) | **conflict**, whatever the wording: a newer value is never overwritten by an older message |
| removing an item or clearing a field | needs an explicit statement; otherwise refused |
| a manual edit in the table | applied, source `MANUAL`, certainty `CONFIRMED` or `ESTIMATE`; it settles an open conflict on that field |
| a manual edit based on an older version of the sheet | **409 `DECISION_INPUT_STALE`**, nothing applied |

A conflict can be resolved with `KEEP` (the recorded value stays) or `ACCEPT` (the new statement is written). Resolving twice answers 409 `CONFLICT_RESOLVED`. Two simultaneous edits of the same version let exactly one win.

The history (`GET .../decision-input/history`) lists every change newest first with its source (`CONVERSATION` or `MANUAL`), so the person can see where each figure came from.

## 6. Continuity and switching provider

The conversation and the decision input are stored in the application's own database, independent of any provider. Switching between System AI and My Custom AI keeps the same conversation id, the same transcript and the same sheet. The new provider receives the Master Prompt, the recorded decision and the last 20 messages (the extraction sees the last 12): it does not rely on a fixed window of the transcript for the facts, which live in the record. A long conversation therefore keeps its early facts after the early messages have left the window.

Choosing My Custom AI checks its saved address then; choosing System AI does not check it at all, so an address that stopped validating can never trap someone on the custom provider. A connection test with an address typed in the form never receives the saved key unless the provider type and the address are those the key was saved for.

## 7. Analyze now

`POST /api/v1/agent/analyze` with a `conversationId`:

1. Messages whose extraction is pending or failed get another chance first (at most three per request, only when AI is enabled; `useAi: false` makes no provider request at all).
2. The sheet is read as it is **now**, including manual edits. It is translated to the engine model by `DecisionModelAssembler`, a pure function: only `KNOWN` values (and `NOT_APPLICABLE`, as a disclosed zero) become inputs; what is unknown is passed on as unknown.
3. The plan is built by rules (`DecisionPlanBuilder`, `planSource: DECISION_INPUT`); no model plans it. A step is included only when its inputs exist; a word in the objective never adds one.
4. The objective is what the person typed, else the decision objective on the sheet, else "Analysis of what is recorded". It is never the last chat message. Chat messages and analysis objectives accept the same length (4000 characters). The transcript never reaches the engine.
5. The analysis stores the sheet id and version it used and a fingerprint of the model it ran on (`model_hash`). When the stored analysis is opened, the fingerprint of the current sheet is compared: `stale: true` with a reason if an input changed. A change that does not reach the engine (the wording of the objective) does not make it outdated. A stored analysis is never recalculated.
6. Status is `COMPLETED` only when the six core figures (time available, time required, time balance, income, expenses, monthly balance) are all calculated and every step ran; otherwise `PARTIAL`. Missing information is a question, never a block.

## 8. What "unknown" does to the engine

`InputKnowledge` travels with the model and says which inputs were supplied. The rules, applied in `SimulationEngine`, `TrajectoryProjector`, `RiskAnalyzer`, `GoalPrioritizer` and `DecisionScorer`:

| Case | Behaviour |
|------|-----------|
| expenses only | no monthly balance, no reserve gap, no budget finding, no projection, no risk analysis; the expenses are shown |
| income only | no balance, no surplus, no projection |
| a goal or objective with no hours (company or person) | the time it needs is a **lower bound**; no deficit can be raised or ruled out; a deficit that is certain even so is reported "at least" |
| a capacity with no goals | the available hours are shown; no time balance (a free week is not a finding) |
| an explicit zero | a known value: income 0 and expenses 1800 give a real balance of -1800 and a budget finding |
| `NOT_APPLICABLE` | a known 0, and the analysis says so in its assumptions |
| no savings target | measured against 0, disclosed in the assumptions |
| a scenario that sets an unknown figure | the scenario figure is calculated; the difference from the unknown baseline is not a number |
| a relative change (`+500`, `+10%`) to an unknown figure | not applied, with a warning; no base is invented |
| a risk without a probability | listed, never weighted; the engine never supplies one |
| an alternative with no figures | listed in the notes, not simulated |
| goal ranking with no capacity and no funding limit | ordered by score only (`SCORE_ORDER_ONLY`, decision `RANKED`); nothing is called "pursue now" |

`CoverageAssessor` reports, for every figure and finding, `AVAILABLE`, `PARTIAL` (calculated from the recorded part only, a lower or upper bound) or `UNAVAILABLE`, with the reason and what is needed. The three counts are plain counts of figures; there is no confidence percentage anywhere. Figures that are unknown are `null` in the API and a dash in the interface and the reports. The engine version is `1.2.0`.

## 8a. Currency

Amounts are stored as plain decimals. The currency is a separate label (ISO 4217), never a conversion:

* `decision_inputs.currency_code` (migration `007_currency_codes.sql`): the currency the person named for this decision. The extraction answers a root-level `currency`; `ExtractionService.groundedCurrency` keeps it only when it is a real ISO code that the latest user message names (the code, a symbol such as `$`, or a word such as "euros"). A different currency mentioned later is refused with a note unless the message is an explicit correction. The person can set or clear it in the table (`currencyCode` / `clearCurrency` in the PUT body). The history records it as field `CURRENCY`.
* `user_preferences.currency_code`: the account currency chosen in Settings, used by the planning pages and as the fallback label of a decision without one. `null` in the PUT keeps the stored value; `""` clears it.
* Without either, amounts are shown as plain numbers. Server texts (conflict explanations, engine findings, reports) never carry a currency symbol.
* The reply and extraction prompts receive `decisionInput.currency`; the reply is told to use it and never to assume US dollars.
* An existing currency label is never reinterpreted: a stored EGP amount stays EGP, and nothing is converted or relabelled to USD by a migration, a default or a prompt.

## 8b. Period guard, single-item analysis, Arabic input and the demo agent (2026-11-21)

* **Period guard.** A recurring amount (income, expenses, savings and every other per-month money field) is saved from the extraction only when the extraction names its period (`MONTH`, `WEEK` or `YEAR`). Without one, the change is refused with "No time period ... was stated" and the reply asks whether it is per month, per week or per year. An explicit zero needs no period. Weekly and yearly amounts are still converted to monthly by code (`DecisionFields.toMonthly`). The guard checks the period the model reports; like grounding, it is a safeguard and the person can correct the table. Manual table edits are unchanged.
* **Analyze now with one item.** `snapshot.canAnalyze` is true as soon as anything is recorded (one figure, one goal, one known capacity). The analysis then runs as `PARTIAL` with the coverage report of section 8; the Agent panel disables the button only when nothing is recorded.
* **Arabic input.** `NumberText` reads Arabic-Indic and Eastern Arabic digits, the Arabic decimal and thousands separators and Arabic number words. Grounding, zero words (`صفر`, `مفيش`, `معنديش`, ...), date hints (Arabic month names only: "شهر" alone means "per month" and is not a date) and currency words (`دولار` USD, `يورو` EUR) accept Arabic. The reply prompt answers in the language the person writes in. Master Prompt `2.2.0`.
* **Demo agent.** In the demo workspace the Agent, Decision Lab and AI settings use `frontend/src/lib/demoAgent.ts`, which has the same interface as `lib/agent.ts` and keeps everything in `localStorage`. Its built-in extraction and reply are a rule-based parser, reported as `providerUsed: false` and labelled "Rule-based demo parser" and "no AI model"; the demo System AI is reported as not configured. If the person enters a Custom AI in the demo AI settings, that provider is called from the browser, is named in each reply, and any number it extracts must appear in the person's own text. The saved key is kept only in browser memory, encrypted with a non-extractable WebCrypto AES-256-GCM key, is lost on reload, and is sent only to the address it was saved for. A demo sheet starts with no currency; the first currency the person names (`جنيه`/EGP, `$`/USD, `€`/EUR, ...) is recorded, and a different one named later is refused with a note, never converted. The demo analysis is calculated in the browser for display only; personal accounts always use the server engine.

## 9. Limitations

* Grounding is a safeguard, not understanding: a number must appear in the user's words, but it is not checked that it belongs to the field the model chose. A zero is accepted if a zero word appears anywhere in the user's messages. The person sees what was recorded and can correct it in the table.
* The extraction reads the last 12 messages. A fact stated earlier and never recorded (because the extraction failed) is recovered only by retrying that message.
* A conflict is detected per field; two statements that contradict each other across different fields are not.
* The reply task only describes what the record holds; it is not checked sentence by sentence, so it can still phrase something loosely. Figures in analyses are verified against the results; figures in chat replies are not.
* Free-tier OpenRouter limits (about 50 requests a day, 20 a minute) make long conversations on the shared key impractical; see [OPERATIONS.md](OPERATIONS.md).
