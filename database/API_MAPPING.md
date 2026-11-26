# REST API mapping

> **This file previously held a design-time proposal** (`/api/auth/sign-up`, `/api/me`, `PATCH` verbs, JWT, `/api/what-if/simulate`, ...). None of those endpoints exist; the proposal was written before the backend and never matched the implementation. It has been replaced so that nobody integrates against it.

The implemented API is documented in one place: **[../docs/API_CONTRACTS.md](../docs/API_CONTRACTS.md)** (base path `/api/v1`, session cookies, CSRF header, RFC 9457 errors).

## Table to endpoint map (implemented)

| Table | Endpoints |
|---|---|
| `users`, `user_profiles`, `user_preferences` | `/auth/*`, `/users/me`, `/users/me/preferences`, `/users/me/delete` |
| `user_security_questions`, `password_reset_tokens`, `recovery_rate_limits` | `/security-questions`, `/auth/recovery/*` |
| `life_goals`, `goal_milestones`, `goal_dependencies` | `/goals`, `/goals/{id}/milestones`, `/goals/{id}/dependencies` |
| `schedule_events` | `/schedule-events` |
| `income_entries`, `expense_entries` | `/income`, `/expenses`, `/budget/summary` |
| `what_if_scenarios`, `scenario_modifications` | `/scenarios`, `/scenarios/{id}/modifications`, `/scenarios/evaluate`, `/scenarios/{id}/evaluate` |
| (none; computed) | `/conflicts`, `/conflicts/detect`, `/assistant/*` |
| `audit_logs` | written by the services; no endpoint |

Conventions that held in the implementation: DTOs (Java records) at the HTTP boundary, owner derived from the authenticated principal (never from the request), `404` for another user's resource, `409` for duplicate names (`SCENARIO_NAME_TAKEN`) and graph conflicts.
