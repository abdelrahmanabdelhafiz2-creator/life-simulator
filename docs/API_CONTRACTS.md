# Life Simulator: REST API Contracts

The single reference for the HTTP API. Verified against the controllers, DTO records, `SecurityConfig` and `GlobalExceptionHandler` on 2026-11-08. Behaviour marked **(tested)** is asserted by a test named in [TESTING.md](TESTING.md); the rest was read from the code.

Base URL: `http://localhost:8080/api/v1`. All bodies are JSON.

## 1. Conventions

| Topic | Contract |
|---|---|
| Authentication | Session cookie `JSESSIONID` (HttpOnly, SameSite=Lax, 30 minutes). "Auth" below means a valid session is required; otherwise `401`. |
| CSRF | `GET /auth/csrf` sets the readable cookie `XSRF-TOKEN`. **Every non-GET request** (including the public POSTs) must send it back in header `X-XSRF-TOKEN`; otherwise `403 FORBIDDEN`. |
| CORS | Allowed origins: `http://localhost` and `http://127.0.0.1` on ports 5500, 5173, 8443, 3000. Credentials allowed. Change `SecurityConfig.corsConfigurationSource()` for any other host. |
| Numbers | Decimals are JSON numbers. Money has at most 2 decimals; hours are stored with 2 decimals. Inputs with more decimals on scenario values are rounded half-up. |
| Dates / times | `yyyy-MM-dd`; times `HH:mm:ss` (the API also accepts `HH:mm`); timestamps ISO-8601 UTC (`Instant`). |
| Correlation | Every response carries `X-Request-Id`. Errors from `GlobalExceptionHandler` also carry it as `requestId`. |
| Ownership | A resource id that belongs to another user answers `404` (never `403`) **(tested)**. |
| IDs | UUIDs. A malformed id answers `400 BAD_REQUEST` **(tested)**. |

### Error body (RFC 9457 `application/problem+json`)

```json
{ "type": "about:blank", "title": "Bad Request", "status": 400, "detail": "Request validation failed.",
  "instance": "/api/v1/auth/register", "code": "VALIDATION_FAILED", "requestId": "…",
  "errors": { "field": "message" } }
```

`errors` is present only for `VALIDATION_FAILED`. Responses produced by the security filters (401, 403, session expiry) are fixed JSON with `type`, `title`, `status`, `detail`, `code` and **no** `requestId`.

| Status | `code` | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bean Validation failed; see `errors`. **(tested)** |
| 400 | `BAD_REQUEST` | Unreadable body, wrong parameter type, malformed id, missing body **(tested)**; also any `IllegalArgumentException` raised inside a library (logged at WARN). |
| 400 | endpoint specific | `INVALID_SCENARIO_FIELD`, `INVALID_SCENARIO_VALUE`, `INVALID_GOAL_STATE`, `INVALID_PREFERENCES`, `SELF_DEPENDENCY`, `CONFIRMATION_REQUIRED`, `INVALID_REQUEST`, recovery codes (see tables). |
| 401 | `UNAUTHORIZED` | No session, or the user no longer exists **(tested)**. |
| 401 | `SESSION_EXPIRED` | Session was ended by a password change / reset, **account deletion**, or timeout **(tested)**. |
| 401 | `INVALID_CREDENTIALS`, `INVALID_PASSWORD` | Wrong login / wrong current password on a re-authenticated action. |
| 403 | `FORBIDDEN` | Missing or wrong CSRF token, or access denied. |
| 404 | `NOT_FOUND` | Unknown URL **(tested)**. |
| 404 | `*_NOT_FOUND` | `GOAL_NOT_FOUND`, `MILESTONE_NOT_FOUND`, `DEPENDENCY_NOT_FOUND`, `SCENARIO_NOT_FOUND`, `PROFILE_NOT_FOUND`, `PREFERENCES_NOT_FOUND`. |
| 405 | `METHOD_NOT_ALLOWED` | Wrong HTTP method; `Allow` header present **(tested)**. |
| 409 | `SCENARIO_NAME_TAKEN` | A scenario with that name already exists for this user **(tested)**. |
| 409 | `DUPLICATE_DEPENDENCY`, `CIRCULAR_DEPENDENCY` | Goal dependency rules. |
| 409 | `CONFLICT` | A database constraint was violated and no more specific code applies (logged with SQLState and constraint name). |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Body is not JSON **(tested)**. |
| 429 | `RECOVERY_LOCKED`, `RATE_LIMITED` | Password recovery throttling. |
| 500 | `INTERNAL_ERROR` | Unexpected server error. |

## 2. Authentication (`/auth`) and recovery: closed area

Documented for completeness; not modified in this engineering phase.

| Method | Path | Auth | Request | Success | Notes |
|---|---|---|---|---|---|
| GET | `/auth/csrf` | public | - | 204, sets `XSRF-TOKEN` | |
| POST | `/auth/register` | public + CSRF | `{ fullName (<=200), email, password (12..200), securityQuestions: [{questionId, answer}] }` exactly 3, distinct ids from the catalog, distinct non-empty answers | 201 `{ userId, email, fullName }` | Account, profile, preferences, questions and audit event in one transaction. |
| POST | `/auth/login` | public + CSRF | `{ email, password }` | 200 `{ userId, email, fullName }` | Accounts without security questions can still log in. |
| POST | `/auth/logout` | CSRF | - | 204 | Handled by the Spring logout filter; succeeds even without a session. |
| POST | `/auth/change-password` | auth | `{ currentPassword, newPassword (12..200) }` | 200 `{ message }` | Ends all sessions of the user after commit. |
| POST | `/auth/recovery/start` | public + CSRF | `{ accountIdentifier (email) }` | 200 `{ recoverySession, questions: [{id,text}] }` | Same shape for unknown accounts (decoy questions). |
| POST | `/auth/recovery/verify` | public + CSRF | `{ recoverySession, answers[3]: {questionId, answer} }` | 200 `{ resetToken }` | Wrong / unknown all answer `400 INVALID_ANSWER`; `429 RECOVERY_LOCKED`, `RATE_LIMITED`. |
| POST | `/auth/recovery/reset-password` | public + CSRF | `{ resetToken, newPassword (12..200) }` | 200 `{ message }` | Single-use token, 30 minutes. |
| GET | `/security-questions` | auth | - | 200 `[{ id, text }]` | The approved catalog. |
| POST | `/security-questions` | auth | `{ currentPassword, questions[3] }` | 200 `{ message }` | Replaces all three; wrong password `401 INVALID_PASSWORD`; invalid set `400 INVALID_REQUEST`. |

## 3. User settings and account (`/users/me`)

| Method | Path | Request | Success | Errors |
|---|---|---|---|---|
| GET | `/users/me` | - | 200 `ProfileResponse { userId, email, fullName, planningFocus, createdAt, updatedAt }` | 404 `PROFILE_NOT_FOUND` |
| PUT | `/users/me` | `{ fullName (<=200, required), planningFocus (<=200) }` | 200 `ProfileResponse` | 400 `VALIDATION_FAILED` |
| GET | `/users/me/preferences` | - | 200 `PreferencesResponse { userId, theme, language, notificationsEnabled, weeklyCapacityHours, savingsTarget, updatedAt }` | 404 `PREFERENCES_NOT_FOUND` |
| PUT | `/users/me/preferences` | `{ theme: light|dark, language: English|Spanish|French, notificationsEnabled, weeklyCapacityHours (0..168), savingsTarget (0..9999999999.99) }` | 200 `PreferencesResponse` | 400 `INVALID_PREFERENCES`, `VALIDATION_FAILED` |
| POST | `/users/me/delete` (and `DELETE /users/me`, same body) | `{ currentPassword, confirmation: "DELETE" }` | 200 `{ message }`; the account, everything it owns and **all of its sessions** are gone **(tested)** | 400 `CONFIRMATION_REQUIRED`; 401 `INVALID_PASSWORD` |

## 4. Goals (`/goals`)

`GoalRequest`: `title` (<=200, required), `description` (<=10000), `category` (<=100, required), `priority` (HIGH|MEDIUM|LOW), `targetDate` (required), `requiredWeeklyHours` (0..168), `estimatedBudget` (0..9999999999.99), `status` (PLANNING|IN_PROGRESS|ON_HOLD|COMPLETED), `progressPercent` (0..100). `GoalResponse` adds `id`, `milestones[]`, `dependencies[]`, `createdAt`, `updatedAt`.

| Method | Path | Request | Success | Errors |
|---|---|---|---|---|
| GET | `/goals?status=` | - | 200 `GoalResponse[]` | |
| GET | `/goals/{id}` | - | 200 | 404 `GOAL_NOT_FOUND` |
| POST | `/goals` | `GoalRequest` | 201 | 400 `INVALID_GOAL_STATE`, `VALIDATION_FAILED` |
| PUT | `/goals/{id}` | `GoalRequest` | 200 | 404, 400 |
| DELETE | `/goals/{id}` | - | 204 | 404 |
| GET | `/goals/{id}/milestones` | - | 200 `MilestoneResponse[] { id, goalId, title, targetDate, completed, sortOrder, createdAt, updatedAt }` | 404 |
| POST | `/goals/{id}/milestones` | `{ title (<=200), targetDate?, completed?, sortOrder? (>=0) }` | 201; recalculates goal progress / status | 404 |
| PUT | `/goals/{id}/milestones/{milestoneId}` | `MilestoneRequest` | 200 | 404 `MILESTONE_NOT_FOUND` |
| DELETE | `/goals/{id}/milestones/{milestoneId}` | - | 204 | 404 |
| GET | `/goals/{id}/dependencies` | - | 200 `GoalDependencyResponse[] { id, goalId, dependsOnGoalId, dependsOnTitle, dependsOnStatus, dependsOnTargetDate, createdAt }` | 404 |
| POST | `/goals/{id}/dependencies` | `{ dependsOnGoalId }` | 201 | 400 `SELF_DEPENDENCY`; 409 `DUPLICATE_DEPENDENCY`, `CIRCULAR_DEPENDENCY` |
| DELETE | `/goals/{id}/dependencies/{dependencyId}` | - | 204 | 404 `DEPENDENCY_NOT_FOUND` |

## 5. Schedule events (`/schedule-events`)

`ScheduleEventRequest`: `title` (<=200), `dayOfWeek` (0=Sunday..6), `startTime`, `durationMinutes` (15..1440), `recurrence` (WEEKLY|BIWEEKLY|MONTHLY|ONCE), `eventType` (FIXED|FLEXIBLE), `category` (<=100), optional `eventDate`, `priority` (default MEDIUM), `status` (default SCHEDULED). Range checks beyond `@NotNull` happen in the service and return `400 INVALID_SCHEDULE_EVENT`.

| Method | Path | Success |
|---|---|---|
| GET | `/schedule-events?dayOfWeek=&category=&from=&to=` | 200 `ScheduleEventResponse[]` |
| GET | `/schedule-events/{id}` | 200 / 404 |
| POST | `/schedule-events` | 201 |
| PUT | `/schedule-events/{id}` | 200 |
| DELETE | `/schedule-events/{id}` | 204 |

## 6. Budget (`/income`, `/expenses`, `/budget`)

`BudgetEntryRequest`: `title` (<=200), `amount` (0.01..9999999999.99, <=2 decimals), `frequency` (MONTHLY|WEEKLY), `category` (<=100), optional `entryDate`. `BudgetEntryResponse`: `id, title, amount, frequency, category, entryDate, createdAt, updatedAt`.

| Method | Path | Success |
|---|---|---|
| GET | `/income`, `/expenses` (`?category=&from=&to=`) | 200 list |
| GET | `/income/{id}`, `/expenses/{id}` | 200 / 404 |
| POST | `/income`, `/expenses` | 201 **(tested)** |
| PUT | `/income/{id}`, `/expenses/{id}` | 200 |
| DELETE | `/income/{id}`, `/expenses/{id}` | 204 |
| GET | `/budget/summary?from=&to=` | 200 `BudgetSummaryResponse` |

`BudgetSummaryResponse`: `totalMonthlyIncome, totalMonthlyExpenses, remainingMonthlyBalance, incomeEntriesCount, expenseEntriesCount, savingsTarget, budgetUtilizationPercent, expenseCategories[{category, monthlyAmount, sharePercent}], incomeCategories[], monthlyTrends[{period, income, expenses, balance}]`. Rules: [BUSINESS_LOGIC.md](BUSINESS_LOGIC.md) section 2.

## 7. Scenarios (`/scenarios`)

Allowed value fields: `AVAILABLE_WEEKLY_HOURS` (0..168), `REQUIRED_GOAL_HOURS` (0..9999.99), `MONTHLY_INCOME`, `MONTHLY_EXPENSES`, `SAVINGS_TARGET` (each 0..9999999999.99).

| Method | Path | Request | Success | Errors |
|---|---|---|---|---|
| GET | `/scenarios` | - | 200 `ScenarioResponse[] { id, name, modifications: [{id, scenarioId, fieldName, newValue}], createdAt, updatedAt }`, newest update first | |
| GET | `/scenarios/{id}` | - | 200 | 404 `SCENARIO_NOT_FOUND` **(tested for isolation)** |
| **POST** | `/scenarios` | `{ name (<=200), modifications?: { FIELD: number } }` | 201 `ScenarioResponse` with the stored values. **Name and values are saved in one transaction.** | 400 `INVALID_SCENARIO_FIELD` / `INVALID_SCENARIO_VALUE` (nothing saved); 409 `SCENARIO_NAME_TAKEN` **(tested)** |
| **PUT** | `/scenarios/{id}` | same body | 200. `modifications` absent = values untouched; present = **replaces** the set (missing fields removed, `{}` clears). | same, plus 404 **(tested)** |
| DELETE | `/scenarios/{id}` | - | 204; values removed by cascade **(tested; previously 500)** | 404 |
| POST | `/scenarios/evaluate` | `{ modifications?: { FIELD: number }, analysisDate? }` (empty or no body = baseline) | 200 `ScenarioEvaluationResponse`, **nothing is written** | 400 `INVALID_SCENARIO_FIELD`, `INVALID_SCENARIO_VALUE`, `VALIDATION_FAILED` |
| GET | `/scenarios/{id}/evaluate` | - | 200 `ScenarioEvaluationResponse` for the saved values | 404 |
| GET | `/scenarios/{id}/modifications` | - | 200 list | 404 |
| POST | `/scenarios/{id}/modifications` | `{ fieldName, newValue }` | 201 (insert **or** update of one value) | 400, 404 |
| DELETE | `/scenarios/{id}/modifications/{fieldName}` | - | 204 (idempotent) | 404 |

The per-field `/modifications` endpoints remain for compatibility. The web app does not use them: it saves with the single `POST`/`PUT` above so a failure can never leave a half-saved scenario.

### `ScenarioEvaluationResponse`

`scenarioId`, `scenarioName` (null for unsaved), `analysisDate`, `baseline` and `scenario` (**Metrics**), `deltas`, `baselineConflicts`, `scenarioConflicts`, `resolvedConflicts`, `addedConflicts`, `issues`.

* **Metrics**: `weeklyCapacityHours, committedWeeklyHours, availableWeeklyHours, requiredGoalHours, weeklyTimeBalance, highPriorityRequiredHours, monthlyIncome, monthlyExpenses, monthlyBalance, savingsTarget, savingsGap, activeGoalBudget, conflictCount`. Capacity, committed, high-priority hours and active goal budget always come from the stored plan.
* **Deltas**: `availableWeeklyHours, requiredGoalHours, weeklyTimeBalance, monthlyIncome, monthlyExpenses, monthlyBalance, savingsGap, conflictCount` (scenario minus baseline).
* **ConflictResponse**: `id, type, title, severity (HIGH|MEDIUM), explanation, affectedItems[], relevantDates[], suggestedSolution`.
* **issues**: `{ code, severity: "WARNING", fields[], message }` with codes `SCENARIO_AVAILABLE_EXCEEDS_CAPACITY`, `SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY`.

## 8. Conflicts (`/conflicts`): compatibility endpoints

| Method | Path | Request | Success |
|---|---|---|---|
| GET | `/conflicts?type=` | - | 200 `ConflictResponse[]` for the stored plan |
| POST | `/conflicts/detect` | optional `{ availableWeeklyHours (0..9999.99), goalRequiredHours (0..9999.99), monthlyIncome, monthlyExpenses, savingsTarget (0..9999999999.99), analysisDate }` | 200 `ConflictResponse[]` |

The web app uses `POST /scenarios/evaluate` instead. Note the looser bound on `availableWeeklyHours` here (9999.99) compared with scenarios (168); this endpoint is kept as it was.

## 9. Assistant (`/assistant`)

| Method | Path | Request | Success |
|---|---|---|---|
| GET | `/assistant/status` | - | 200 `{ providerConfigured, providerName, model, deterministicEngineActive, message }`. `providerConfigured` only says an API key is set; **no external AI service is called**. |
| POST | `/assistant/interpret` | `{ message (<=2000, required) }` | 200 `{ intent, providerUsed, providerStatus, requiresConfirmation, draft: {kind, fields, days}?, analysis: {title, lines, links}?, notes, missingFields }`. Money and hours in `draft.fields` are exact decimals; unreadable values appear under `missingFields` instead of failing. |

## 10. Observability

`GET /actuator/health` (with probes) and `GET /actuator/info` are public and expose no details (`show-details: never`). No other actuator endpoint is exposed.

## 11. LifeSimulatorAgent, AI providers, entities and decisions

All paths are under `/api/v1`, require a session and, for non-GET requests, the CSRF header like every other endpoint. A resource that belongs to another account answers `404`. Design: [AGENT_ARCHITECTURE.md](AGENT_ARCHITECTURE.md). Money and hours are exact decimals; the browser only displays them.

### 11.1 AI providers (`/ai`)

API keys are **write-only**: they appear in requests and never in a response (only `apiKeySet`).

| Method | Path | Request | Success | Errors |
|--------|------|---------|---------|--------|
| GET | `/ai/status` | - | `{ selected{source,providerType,protocol,model,state,message}, fallbackPolicy, systemAvailable, personalConfigured, secretStorageAvailable, canEditSystem, message }`. `state` is `READY`, `UNAVAILABLE`, `UNKNOWN` or `NOT_CONFIGURED`. | |
| POST | `/ai/test` | - | `{ ok, state, message, providerType, model, latencyMillis, models[] }` for the provider the account is using | |
| GET | `/ai/system` | - | `{ canEdit, managedBy: ENVIRONMENT\|ADMINISTRATOR, configured, providerType, protocol, model, state, message, secretStorageAvailable }`; administrators also get `baseUrl`, `timeoutSeconds`, `apiKeySet` | |
| PUT | `/ai/system` | `{ providerType (GEMINI, LM_STUDIO, OPENAI_COMPATIBLE or OPENROUTER), baseUrl?, model?, apiKey?, clearApiKey?, timeoutSeconds(1..300)? }` | the same view | 403 `FORBIDDEN_RESOURCE` (not an administrator); 400 `INVALID_PROVIDER_URL`, `INVALID_PROVIDER_TYPE`, `ROUTER_MODEL_NOT_ALLOWED` (an `openrouter/...` router id: the platform provider needs one fixed model); 503 `SECRET_STORAGE_UNAVAILABLE` |
| DELETE | `/ai/system` | - | the view after returning to the environment default | 403 |
| POST | `/ai/system/test`, `/ai/system/models` | optional draft `{ providerType?, baseUrl?, model?, apiKey?, timeoutSeconds? }`; blank fields use what is saved; nothing is stored | test result / `{ ok, message, models[{id,displayName,supportsGeneration}] }` | 403 |
| GET | `/ai/personal` | - | `{ providerMode: SYSTEM\|PERSONAL, fallbackPolicy: NONE\|SYSTEM, configured, providerType, protocol, baseUrl, model, apiKeySet, timeoutSeconds, state, message, secretStorageAvailable }` | |
| PUT | `/ai/personal` | `{ providerMode, fallbackPolicy?, providerType?, baseUrl?, model?, apiKey?, clearApiKey?, timeoutSeconds? }`. `apiKey` null or absent keeps the stored key. `{ "providerMode": "SYSTEM" }` alone switches back to System AI without touching or re-validating the saved provider. The saved address is validated when `PERSONAL` is chosen and whenever an address is sent. | the view | 400 `INVALID_PROVIDER_MODE`, `INVALID_FALLBACK_POLICY`, `INVALID_PROVIDER_TYPE`, `PROVIDER_TYPE_REQUIRED`, `INVALID_PROVIDER_URL`; 503 `SECRET_STORAGE_UNAVAILABLE` |
| DELETE | `/ai/personal` | - | the (now empty) view; the key is deleted | |
| POST | `/ai/personal/test`, `/ai/personal/models` | optional draft as above. The saved key is reused only when the draft has the saved provider type and address; otherwise the draft must carry its own key, so a key is never sent to an address it was not saved for. | as above | |

A failed model call answers with `AI_NOT_CONFIGURED` (503), `AI_UNREACHABLE` (503), `AI_PROVIDER_AUTH_FAILED` (502), `AI_MODEL_UNAVAILABLE` (502), `AI_BAD_RESPONSE` (502), `AI_PROVIDER_ERROR` (502), `AI_REQUEST_REJECTED` (502), `AI_RATE_LIMITED` (429), `AI_QUOTA_EXCEEDED` (429), `AI_TIMEOUT` (504), `AI_USAGE_LIMIT` (429: the account used its own per-minute budget, 30 requests by default and a chat message makes two; nothing was sent to a provider, and analyses still run without AI) or `AI_PLATFORM_BUSY` (429: the platform's shared OpenRouter key is at its protective limit or paused after the provider said stop; nothing was sent, and the message says your data and calculations are unaffected). Only a 5xx is retried, once; a rate limit, a used-up quota, a bad key, an unknown model and a timeout are reported at once. The message never contains the key. A refused provider address answers `400 INVALID_PROVIDER_URL`.

### 11.2 Agent (`/agent`)

| Method | Path | Request | Success | Errors |
|--------|------|---------|---------|--------|
| GET | `/agent/capabilities` | - | the versioned Capability Contract: `{ contractVersion, productName, capabilities[{id,name,description,purpose,status,tools,limitations,...}], tools[], entityTypes[] }` | |
| GET / POST | `/agent/conversations` | POST: `{ entityId?, title? }` | list / 201 `{ id, entityId, title, createdAt, updatedAt, messageCount }` | 404 for an entity of another account |
| GET | `/agent/conversations/{id}` | - | `{ conversation{..., masterPromptVersion}, messages[{id,role,content,createdAt,extraction?,operations[],questions[]}], pendingOperations[] }`. `extraction` (user messages only) is the state of reading that message into the decision input; `operations` and `questions` hold only what older conversations stored. | 404 |
| DELETE | `/agent/conversations/{id}` | - | 204. Saved goals, schedule and budget stay; the conversation, its messages, its decision input and its extraction runs are deleted. | 404 |
| POST | `/agent/conversations/{id}/messages` | `{ message (<=4000) }` | `TurnResponse`: `{ conversationId, userMessageId, assistantMessageId, reply, provider{providerUsed,source,providerType,model,fallbackUsed,fallbackReason,statusMessage}, extraction{runId,messageId,status,attempts,changesApplied,conflictsOpened,rejectedCount,errorCode,errorMessage,summaries[],rejected[],notes[]}, extractionProvider{...as provider}, decisionInputVersion, canAnalyze, warnings[] }`. `extraction.status` is `APPLIED`, `NO_CHANGE`, `FAILED` (the record is unchanged; the message can be retried) or `PENDING`. A failed extraction does not fail the message: the reply is still written. `extractionProvider.providerUsed` is false when the extraction failed. | 404; the AI errors above when the **reply** cannot be written (the user message and what was understood are kept) |
| GET | `/agent/conversations/{id}/decision-input` | - | `SnapshotView`: `{ id, conversationId, version, objective, objectiveSource, decisionType, decisionTypes[], fields[FieldView], items[{id,kind,name,fields[FieldView]}], conflicts[{id,itemId,itemLabel,fieldKey,fieldLabel,currentText,proposedText,reason,createdAt}], sync{pending,failed,synchronised,problems[]}, coverage, notes[], canAnalyze, updatedAt }`. `FieldView`: `{ key, label, unit, type, state (KNOWN\|UNKNOWN\|NOT_APPLICABLE\|NOT_SUPPLIED), number, text, date, certainty, source (CONVERSATION\|MANUAL), evidence, updatedAt, writtenVersion, allowed[], help }`. A figure that is not known is `null`, never 0. Created empty on first use. | 404 |
| PUT | `/agent/conversations/{id}/decision-input` | `{ expectedVersion (required), objective?, clearObjective?, decisionType?, edits?[{itemId?, field, action SET\|MARK_UNKNOWN\|MARK_NOT_APPLICABLE\|CLEAR, number?, text?, date?, certainty? CONFIRMED\|ESTIMATE}], addItems?[{kind,name}], removeItems?[itemId] }` (up to 80 edits, 20 additions, 20 removals) | the new `SnapshotView` | 409 `DECISION_INPUT_STALE` (the sheet changed after `expectedVersion`; nothing was applied); 400 `INVALID_DECISION_INPUT` (nothing could be saved, with the reasons) |
| POST | `/agent/conversations/{id}/decision-input/conflicts/{conflictId}/resolve` | `{ resolution KEEP\|ACCEPT, expectedVersion? }` | the new `SnapshotView` | 404 `CONFLICT_NOT_FOUND`; 409 `CONFLICT_RESOLVED`, `DECISION_INPUT_STALE`; 400 `INVALID_RESOLUTION` |
| GET | `/agent/conversations/{id}/decision-input/history` | - | the last 100 changes, newest first: `[{ id, itemLabel, fieldKey, action, oldText, newText, source, sheetVersion, createdAt }]` | 404 |
| POST | `/agent/conversations/{id}/extractions/retry` | `{}` | `{ extractions[ExtractionView], decisionInput }` after retrying every message that is pending or failed, oldest first. Messages that were already understood are not sent to the AI again. | 404 |
| POST | `/agent/conversations/{id}/messages/{messageId}/extraction/retry` | `{}` | the same for one message. Idempotent: a message that took effect is returned as it is. | 404 `EXTRACTION_NOT_FOUND` |
| POST | `/agent/operations/{id}/confirm`, `/reject` | - | the operation (an older proposal that was waiting) | 404; 409 `OPERATION_NOT_PENDING` |
| POST | `/agent/analyze` | `{ objective? (<=4000), entityId?, conversationId?, decisionId?, decisionTitle?, useAi? (default true), steps? (<=12 of {tool, args}) }`. With a `conversationId` the analysis runs on the latest decision input of that conversation (waiting messages are retried first when `useAi` is true) and the objective defaults to the objective of the decision input, never to a chat message. A `conversationId` with an `entityId` of a different subject is `400 ENTITY_MISMATCH`. `steps` is an analysis the user built: no model plans it, and `useAi` then only decides whether an AI words the explanation. Allowed tools: `get_entity_summary`, `run_simulation`, `compare_alternatives`, `project_trajectory`, `analyze_risk`, `prioritize_goals`, `get_decision_history`, `build_report` (last). `compare_alternatives.weights` is a map from criteria (`TIME_BALANCE`, `MONTHLY_BALANCE`, `CONFLICT_COUNT`, `RESERVE_GAP`, `AVAILABLE_HOURS`, `REQUIRED_HOURS`, `MONTHLY_INFLOW`, `MONTHLY_OUTFLOW`) to non-negative numbers; only criteria above zero count. | `AnalysisResponse` (below); `useAi:false` makes no model request | 404 for foreign ids; 400 `INVALID_ANALYSIS_PLAN` (the reasons, nothing stored) for user-built steps that fail validation; 400 `VALIDATION_FAILED` for more than 12 steps |
| GET | `/agent/analyses?limit=20` | - | `[{ id, decisionId, version, entityId, objective, capability, planSource, providerLabel, engineVersion, createdAt }]` | |
| GET | `/agent/analyses/{id}` | - | the stored `AnalysisResponse`, unchanged | 404 |
| GET | `/agent/analyses/{id}/report?format=json\|csv\|html` | - | report built from the stored results. CSV neutralises spreadsheet formulas. HTML is served with `Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'`. | 404 `ANALYSIS_NOT_FOUND` |

`AnalysisResponse`: `analysisId, decisionId, version, entityId, entityKind, entityName, objective, status (COMPLETED|PARTIAL|NEEDS_CLARIFICATION), capability, planSource (AI|DETERMINISTIC_DEFAULT|DIRECT|DECISION_INPUT), provider, plan, steps[{tool,capability,status COMPLETED|FAILED|SKIPPED,message,data}], narrative{source AI|DETERMINISTIC, content{summary,keyFindings,recommendations,assumptions,limitations,followUpQuestions}, note}, assumptions[], missingInformation[{field,severity,question}], clarification, warnings[], engineVersion, promptVersion, contractVersion, createdAt, coverage{metrics[{key,label,status AVAILABLE|PARTIAL|UNAVAILABLE,reason,needs[]}], unknownInputs[], assumptions[], available, partial, unavailable}, decisionInputId, decisionInputVersion, stale, staleReason`. `status` is `PARTIAL` when a step did not complete or one of the six core figures (time available, time required, time balance, income, expenses, monthly balance) is not fully calculated. A figure the analysis could not calculate is `null` in `steps[].data` and never 0. `coverage` is null for analyses stored before it existed. `stale` is true when the inputs changed after the analysis ran (`GET /agent/analyses/{id}` compares the fingerprint of today's inputs with the stored one), and null when that cannot be told; the stored `steps` and `narrative` are returned unchanged either way.

### 11.3 Entities (`/entities`)

`EntityRequest`: `name` (<=200), `entityType` (`COMPANY`|`PLATFORM`; `INDIVIDUAL` is refused with `400 INVALID_ENTITY_DATA` because your own plan needs no entity), `description` (<=2000). `ItemRequest`: `kind` (`OBJECTIVE`, `COMMITMENT`, `CAPACITY`, `INFLOW`, `OUTFLOW`, `RESERVE`, `RISK`), `name`, `amount` (money per month; an objective's one-time cost), `hours` (per week), `priority`, `status`, `targetDate`, `progressPercent`, `probability` (0..1, risks only), `dependsOnItemId`, `certainty` (`CONFIRMED`, `ESTIMATE`, `PREFERENCE`, `ASSUMPTION`), `notes`.

| Method | Path | Success | Errors |
|--------|------|---------|--------|
| GET, POST | `/entities` | list / 201 | 409 `ENTITY_NAME_TAKEN`, `ENTITY_LIMIT_REACHED` (20) |
| GET, PUT, DELETE | `/entities/{id}` | entity / entity / 204 (items are deleted) | 404 `ENTITY_NOT_FOUND` |
| GET, POST | `/entities/{id}/items` | list / 201 | 400 `INVALID_ENTITY_DATA`; 409 `ENTITY_ITEM_EXISTS`, `ENTITY_ITEM_LIMIT_REACHED` (500) |
| PUT, DELETE | `/entities/{id}/items/{itemId}` | item / 204 | 404 `ENTITY_ITEM_NOT_FOUND`; 409 `CIRCULAR_DEPENDENCY` |

### 11.4 Decisions (`/decisions`)

| Method | Path | Request | Success | Errors |
|--------|------|---------|---------|--------|
| GET, POST | `/decisions` | POST `{ title (<=200), question?, entityId? }` | list / 201 `{ id, entityId, title, question, status OPEN\|DECIDED\|REVIEWED\|ARCHIVED, chosenAlternative, rationale, decidedAt, analysisCount, outcomeCount, ... }` | |
| GET | `/decisions/{id}` | - | `{ decision, analyses[], outcomes[], accuracy }` | 404 |
| POST | `/decisions/{id}/decide` | `{ chosenAlternative, rationale? }` | the decision (`DECIDED`) | 409 `DECISION_ARCHIVED` |
| POST | `/decisions/{id}/outcomes` | `{ metric, planned?, actual, note? }`. `metric`: `MONTHLY_INFLOW`, `MONTHLY_OUTFLOW`, `MONTHLY_BALANCE`, `WEEKLY_TIME_BALANCE`, `CONFLICT_COUNT`, `OBJECTIVE_COST`. A missing `planned` is taken from the latest stored simulation whose scenario name equals the chosen alternative (or `Current plan (no change)`); without one it stays empty. | 201 `{ id, metric, planned, actual, error (= actual - planned, null without a plan), plannedSource }` | 409 `DECISION_NOT_DECIDED`; 400 `INVALID_METRIC` |
| POST | `/decisions/{id}/review`, `/archive` | - | the decision | 409 `DECISION_NOT_DECIDED`, `NO_OUTCOMES` |
| DELETE | `/decisions/{id}` | - | 204 (analyses and outcomes are deleted) | 404 |
| GET | `/decisions/accuracy` | - | `{ decisionsWithOutcomes, comparableOutcomes, rows[{metric,samples,meanAbsoluteError,bias}], notes[] }` | |
