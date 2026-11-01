# LIFE SIMULATOR — Proposed REST API Mapping

These are proposed endpoints only. They are not implemented. All authenticated endpoints derive the owner from Spring Security's authenticated principal; clients must not choose an arbitrary owner ID.

## Authentication and account

| Method | Endpoint | Purpose | Request | Response | Entities | Authorization |
|---|---|---|---|---|---|---|
| POST | `/api/auth/sign-up` | Create a personal account | `email`, `password`, `fullName` | User summary and session/token | `users`, `user_profiles`, `user_preferences` | Anonymous; rate limited |
| POST | `/api/auth/sign-in` | Authenticate | `email`, `password`, `rememberMe` | Session/JWT and user summary | `users`, `audit_logs` | Anonymous; rate limited |
| POST | `/api/auth/sign-out` | End session | None | `204` | Session store | Authenticated |
| POST | `/api/auth/recovery/start` | Identify account and return recovery-question prompts | `accountIdentifier` | Short-lived recovery challenge; no hashes or answers | `users`, `user_security_questions`, `audit_logs` | Anonymous; generic account response |
| POST | `/api/auth/recovery/verify` | Verify all three answers | `recoveryChallenge`, `answers` | Short-lived server-controlled recovery session | `user_security_questions`, `audit_logs` | Rate limited; never returns hashes |
| POST | `/api/auth/recovery/reset-password` | Set a new password after verification | `recoverySession`, `newPassword` | `204` | `users`, `audit_logs` | Recovery-session bound |
| POST | `/api/auth/change-password` | Change password for an authenticated Personal Account | `currentPassword`, `newPassword` | `204` | `users`, `audit_logs` | Authenticated; never returns hashes |
| POST | `/api/auth/security-questions` | Configure exactly three distinct questions | `questions[]` with `questionNumber`, `questionId`, `answer` | Sanitized configuration summary | `user_security_questions`, `audit_logs` | Authenticated Personal Account; answer hashes are server-only |
| POST | `/api/auth/demo-session` | Enter isolated demo | None | Demo session and workspace summary | Demo owner/session | Anonymous; rate limited |
| DELETE | `/api/account` | Request account deletion | `confirmation: DELETE` | Deletion status | `users`, owned rows, `audit_logs` | Authenticated; confirmation required |

## Profile and preferences

| Method | Endpoint | Purpose | Request | Response | Entities | Authorization |
|---|---|---|---|---|---|---|
| GET | `/api/me` | Get current account/profile | None | Account and profile DTO | `users`, `user_profiles` | Current user |
| PATCH | `/api/me/profile` | Update profile | `fullName`, `planningFocus` | Profile DTO | `user_profiles` | Current user |
| GET | `/api/me/preferences` | Read preferences | None | Preferences DTO | `user_preferences` | Current user |
| PATCH | `/api/me/preferences` | Update settings | `theme`, `language`, `notificationsEnabled`, `weeklyCapacityHours`, `savingsTarget` | Preferences DTO | `user_preferences` | Current user |
| POST | `/api/me/demo-data/reset` | Restore sample demo plan | None | Dashboard DTO | Goals, schedule, budget rows | Demo principal only |

## Goals

| Method | Endpoint | Purpose | Request | Response | Entities | Authorization |
|---|---|---|---|---|---|---|
| GET | `/api/goals` | List goals | Filters optional | Goal list | `life_goals` | Owner-scoped |
| POST | `/api/goals` | Create goal | Goal fields | Goal DTO | `life_goals` | Owner-scoped |
| GET | `/api/goals/{goalId}` | Read one goal | Path ID | Goal DTO | `life_goals` | Owner-scoped |
| PATCH | `/api/goals/{goalId}` | Update goal | Changed goal fields | Goal DTO | `life_goals` | Owner-scoped |
| DELETE | `/api/goals/{goalId}` | Delete goal | Path ID | `204` | `life_goals` | Owner-scoped |

## Schedule

| Method | Endpoint | Purpose | Request | Response | Entities | Authorization |
|---|---|---|---|---|---|---|
| GET | `/api/schedule-events` | List commitments | Optional day/date filters | Event list | `schedule_events` | Owner-scoped |
| POST | `/api/schedule-events` | Create commitment | Title, day, time, duration, recurrence, type, category | Event DTO | `schedule_events` | Owner-scoped |
| PATCH | `/api/schedule-events/{eventId}` | Update commitment | Changed event fields | Event DTO | `schedule_events` | Owner-scoped |
| DELETE | `/api/schedule-events/{eventId}` | Delete commitment | Path ID | `204` | `schedule_events` | Owner-scoped |
| GET | `/api/schedule/conflicts` | Detect overlaps/time issues | Optional date scope | Conflict DTO list | `schedule_events`, `life_goals`, preferences | Owner-scoped |

## Budget

| Method | Endpoint | Purpose | Request | Response | Entities | Authorization |
|---|---|---|---|---|---|---|
| GET | `/api/budget` | Read budget summary | None | Totals plus entry lists | Income, expenses, preferences | Owner-scoped |
| POST | `/api/income` | Add income assumption | Title, amount, frequency, category | Income DTO | `income_entries` | Owner-scoped |
| PATCH | `/api/income/{incomeId}` | Update income | Changed fields | Income DTO | `income_entries` | Owner-scoped |
| DELETE | `/api/income/{incomeId}` | Delete income | Path ID | `204` | `income_entries` | Owner-scoped |
| POST | `/api/expenses` | Add expense assumption | Title, amount, frequency, category | Expense DTO | `expense_entries` | Owner-scoped |
| PATCH | `/api/expenses/{expenseId}` | Update expense | Changed fields | Expense DTO | `expense_entries` | Owner-scoped |
| DELETE | `/api/expenses/{expenseId}` | Delete expense | Path ID | `204` | `expense_entries` | Owner-scoped |

## Dashboard and conflicts

| Method | Endpoint | Purpose | Request | Response | Entities | Authorization |
|---|---|---|---|---|---|---|
| GET | `/api/dashboard` | Read live overview | None | Goals, committed hours, income, expenses, balance, deadline, conflicts | All core plan tables | Owner-scoped |
| GET | `/api/conflicts` | Calculate current conflicts | None | Typed conflict DTOs | All core plan tables | Owner-scoped |

Conflict responses should use stable codes rather than UI titles, for example `WEEKLY_TIME_DEFICIT`, `GOAL_BUDGET_EXCEEDS_BALANCE`, `PAST_DEADLINE`, and `OVERLAPPING_FIXED_EVENTS`.

## What If scenarios

| Method | Endpoint | Purpose | Request | Response | Entities | Authorization |
|---|---|---|---|---|---|---|
| POST | `/api/what-if/simulate` | Calculate an unsaved scenario | Available hours/income/expenses/goal hours | Scenario result with derived totals/conflicts | No required write; reads owner data | Owner-scoped |
| GET | `/api/what-if/scenarios` | List saved scenarios | None | Scenario summaries | `what_if_scenarios` | Owner-scoped |
| POST | `/api/what-if/scenarios` | Save scenario | Name and modifications | Scenario DTO | `what_if_scenarios`, `scenario_modifications` | Owner-scoped |
| GET | `/api/what-if/scenarios/{scenarioId}` | Read saved scenario | Path ID | Scenario and modifications | Scenario tables | Owner-scoped |
| POST | `/api/what-if/scenarios/{scenarioId}/run` | Recalculate saved scenario | Optional overrides | Scenario result | Scenario tables plus owner plan | Owner-scoped |
| PATCH | `/api/what-if/scenarios/{scenarioId}` | Rename/change modifications | Name/modifications | Scenario DTO | Scenario tables | Owner-scoped |
| DELETE | `/api/what-if/scenarios/{scenarioId}` | Delete scenario | Path ID | `204` | Scenario tables | Owner-scoped |

## Validation and response conventions

* Return `400` for malformed or failed Bean Validation requests.
* Return `401` when unauthenticated and `403` when authenticated but not allowed.
* Return `404` for an owner-scoped resource that is absent; do not disclose another user's existence.
* Return `409` for duplicate scenario names or optimistic-lock conflicts.
* Return `422` only if the project adopts semantic-validation error responses separately from malformed requests.
* Use DTOs, not JPA entities, at the HTTP boundary.
* Include stable IDs, timestamps, and normalized enum values in responses.

## Spring Boot entity mapping

| Database table | Java entity | Required mapping | Repository |
|---|---|---|---|
| `users` | `UserEntity` | `@Entity`, `@Table`, `@Id`, `@GeneratedValue`, unique email, enum converter or string enum | `UserRepository extends JpaRepository<UserEntity, UUID>` |
| `user_profiles` | `UserProfileEntity` | `@OneToOne`, `@MapsId`, `@JoinColumn(name="user_id")` | `UserProfileRepository` |
| `user_preferences` | `UserPreferencesEntity` | `@OneToOne`, `@MapsId`, `@JoinColumn` | `UserPreferencesRepository` |
| `life_goals` | `LifeGoalEntity` | `@ManyToOne(fetch=LAZY)`, `@JoinColumn(owner_user_id)`, Bean Validation | `LifeGoalRepository` |
| `schedule_events` | `ScheduleEventEntity` | `@ManyToOne(fetch=LAZY)`, `@JoinColumn`, `LocalTime`, integer duration | `ScheduleEventRepository` |
| `income_entries` | `IncomeEntryEntity` | `@ManyToOne(fetch=LAZY)`, `BigDecimal amount`, enum/string frequency | `IncomeEntryRepository` |
| `expense_entries` | `ExpenseEntryEntity` | `@ManyToOne(fetch=LAZY)`, `BigDecimal amount`, enum/string frequency | `ExpenseEntryRepository` |
| `what_if_scenarios` | `WhatIfScenarioEntity` | `@ManyToOne(fetch=LAZY)`, owner/name unique constraint | `WhatIfScenarioRepository` |
| `scenario_modifications` | `ScenarioModificationEntity` | `@ManyToOne(fetch=LAZY)`, unique `(scenario, fieldName)`, `BigDecimal` | `ScenarioModificationRepository` |
| `user_security_questions` | `UserSecurityQuestionEntity` | `@ManyToOne`, unique `(user, questionNumber)` and `(user, questionId)`, answer hash server-only | `UserSecurityQuestionRepository` |
| `audit_logs` | `AuditLogEntity` | `@ManyToOne(optional=true)`, `@JdbcTypeCode(SqlTypes.JSON)` for metadata | `AuditLogRepository` |

Entity relationships should use lazy child-to-owner loading, DTO mapping, and owner-scoped repository methods. Do not expose bidirectional collection graphs directly in JSON. Validation should cover non-negative money/hours, enum values, required text, duration range, token expiry, and scenario field names; service validation should cover ownership and cross-record calculations.
