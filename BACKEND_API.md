# Backend REST API Reference

Base URL: `http://localhost:8080/api/v1`

- **Authentication**: HTTP session cookie (`JSESSIONID`, `HttpOnly`, `SameSite=Lax`, 30m timeout).
- **CSRF**: `GET /api/v1/auth/csrf` sets cookie `XSRF-TOKEN`; all `POST`/`PUT`/`DELETE` requests send header `X-XSRF-TOKEN`.
- **Correlation**: Every response includes `X-Request-Id`.
- **Errors**: RFC 9457 `ProblemDetail` JSON with `status`, `detail`, `code`, `requestId`, and optional `errors` field map.

## Authentication (`/api/v1/auth`)
- `GET /auth/csrf` (Public) -> `204 No Content` + sets `XSRF-TOKEN` cookie.
- `POST /auth/register` (Public, CSRF) -> `{ fullName, email, password (12..200) }` -> `201 Created` `{ userId, email, fullName }`.
- `POST /auth/login` (Public, CSRF) -> `{ email, password }` -> `200 OK` `{ userId, email, fullName }`.
- `POST /auth/logout` (Auth, CSRF) -> `204 No Content`.
- `POST /auth/change-password` (Auth, CSRF) -> `{ currentPassword, newPassword (12..200) }` -> `200 OK` `{ message }`.
- `POST /auth/recovery/start` (Public, CSRF) -> `{ accountIdentifier }` -> `200 OK` `{ recoverySession, questions }`.
- `POST /auth/recovery/verify` (Public, CSRF) -> `{ recoverySession, answers[3] }` -> `200 OK` `{ resetToken }`.
- `POST /auth/recovery/reset-password` (Public, CSRF) -> `{ resetToken, newPassword (12..200) }` -> `200 OK` `{ message }`.

## Security Questions (`/api/v1/security-questions`)
- `GET /security-questions` (Auth) -> `200 OK` `[{ id, text }]`.
- `POST /security-questions` (Auth, CSRF) -> `{ questions: [{ questionId, answer }] (size=3, distinct) }` -> `200 OK` `{ message }`.

## User Profile, Preferences & Account Deletion (`/api/v1/users/me`)
- `GET /users/me` (Auth) -> `ProfileResponse`.
- `PUT /users/me` (Auth, CSRF) -> `{ fullName, planningFocus }` -> `ProfileResponse`.
- `GET /users/me/preferences` (Auth) -> `PreferencesResponse`.
- `PUT /users/me/preferences` (Auth, CSRF) -> `{ theme, language, notificationsEnabled, weeklyCapacityHours, savingsTarget }` -> `PreferencesResponse`.
- `POST /users/me/delete` and `DELETE /users/me` (Auth, CSRF) -> `{ currentPassword, confirmation: "DELETE" }` -> `200 OK` `{ message }` (deletes user + cascades, logs anonymous audit event, invalidates session).

## Life Goals, Milestones & Dependencies (`/api/v1/goals`)
- `GET /goals?status=` (Auth) -> `List<GoalResponse>` (includes `milestones` and `dependencies`).
- `GET /goals/{id}` (Auth) -> `GoalResponse`.
- `POST /goals` (Auth, CSRF) -> `GoalRequest` -> `201 Created` `GoalResponse`.
- `PUT /goals/{id}` (Auth, CSRF) -> `GoalRequest` -> `GoalResponse`.
- `DELETE /goals/{id}` (Auth, CSRF) -> `204 No Content`.
- `GET /goals/{id}/milestones` (Auth) -> `List<MilestoneResponse>`.
- `POST /goals/{id}/milestones` (Auth, CSRF) -> `{ title, targetDate, completed, sortOrder }` -> `201 Created` `MilestoneResponse` (recalculates goal progress/status).
- `PUT /goals/{id}/milestones/{milestoneId}` (Auth, CSRF) -> `MilestoneRequest` -> `MilestoneResponse`.
- `DELETE /goals/{id}/milestones/{milestoneId}` (Auth, CSRF) -> `204 No Content`.
- `GET /goals/{id}/dependencies` (Auth) -> `List<GoalDependencyResponse>`.
- `POST /goals/{id}/dependencies` (Auth, CSRF) -> `{ dependsOnGoalId }` -> `201 Created` `GoalDependencyResponse` (prevents self-dependency, duplicates, and circular dependency graphs via BFS under pessimistic user lock).
- `DELETE /goals/{id}/dependencies/{dependencyId}` (Auth, CSRF) -> `204 No Content`.

## Schedule Events (`/api/v1/schedule-events`)
- `GET /schedule-events?dayOfWeek=&category=&from=&to=` (Auth) -> `List<ScheduleEventResponse>`.
- `GET /schedule-events/{id}` (Auth) -> `ScheduleEventResponse`.
- `POST /schedule-events` (Auth, CSRF) -> `{ title, dayOfWeek (0..6), startTime, durationMinutes (15..1440), recurrence, eventType, category, eventDate?, priority?, status? }` -> `201 Created`.
- `PUT /schedule-events/{id}` (Auth, CSRF) -> `ScheduleEventRequest` -> `ScheduleEventResponse`.
- `DELETE /schedule-events/{id}` (Auth, CSRF) -> `204 No Content`.

## Budget, Income & Expenses (`/api/v1/income`, `/api/v1/expenses`, `/api/v1/budget`)
- `GET /income?category=&from=&to=` / `POST /income` / `PUT /income/{id}` / `DELETE /income/{id}`.
- `GET /expenses?category=&from=&to=` / `POST /expenses` / `PUT /expenses/{id}` / `DELETE /expenses/{id}`.
- `GET /budget/summary?from=&to=` (Auth) -> `BudgetSummaryResponse` (`totalMonthlyIncome`, `totalMonthlyExpenses`, `remainingMonthlyBalance`, `savingsTarget`, `budgetUtilizationPercent`, `expenseCategories`, `incomeCategories`, `monthlyTrends`).

## Conflict Detection (`/api/v1/conflicts`)
- `GET /conflicts?type=` (Auth) -> `List<ConflictResponse>`.
- `POST /conflicts/detect` (Auth, CSRF) -> optional `ConflictDetectionRequest` overrides -> `List<ConflictResponse>` across 7 rule types (`TIME_DEFICIT`, `COMPETING_PRIORITIES`, `BUDGET_CONSTRAINT`, `GOAL_BUDGET_EXCEEDS_AVAILABLE`, `PAST_DEADLINE`, `GOAL_DEPENDENCY`, `SCHEDULE_OVERLAP`).

## What-If Scenarios (`/api/v1/scenarios`)
- `GET /scenarios`, `GET /scenarios/{id}`, `POST /scenarios`, `PUT /scenarios/{id}`, `DELETE /scenarios/{id}`.
- `POST /scenarios/{id}/modifications` -> `{ fieldName, newValue }` (`AVAILABLE_WEEKLY_HOURS`, `REQUIRED_GOAL_HOURS`, `MONTHLY_INCOME`, `MONTHLY_EXPENSES`, `SAVINGS_TARGET`).
- `DELETE /scenarios/{id}/modifications/{fieldName}` -> `204 No Content`.
- `GET /scenarios/{id}/evaluate` -> read-only `ScenarioEvaluationResponse` (baseline metrics, scenario metrics, deltas, resolved/added conflicts).

## AI Assistant (`/api/v1/assistant`)
- `GET /assistant/status` (Auth) -> `AssistantStatusResponse`.
- `POST /assistant/interpret` (Auth, CSRF) -> `{ message }` -> `AssistantResponse` (structured draft or deterministic analysis).

## Observability (`/actuator`)
- `GET /actuator/health` and `GET /actuator/info` (Public, sanitized: `show-details: never`, `env` & `configprops` disabled).
