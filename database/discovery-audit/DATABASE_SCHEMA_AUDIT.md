# Database schema audit

## Actual status

No database is connected, initialized, migrated, or queried. `database/schema.sql` is a PostgreSQL proposal only. The project contains no Spring Boot backend, entity, repository, JDBC/JPA configuration, driver manifest, migration runner, or environment configuration.

## Proposed tables found

`schema.sql` defines 11 tables: `users`, `user_profiles`, `user_preferences`, `life_goals`, `schedule_events`, `income_entries`, `expense_entries`, `what_if_scenarios`, `scenario_modifications`, `user_security_questions`, and `audit_logs`. It also defines UUID defaults through `pgcrypto`, foreign keys, checks, unique constraints, and indexes. The DDL itself is documentation/design, not executed state.

## Comparison with implementation

| Proposed table | Frontend evidence | Status |
|---|---|---|
| `users` | email and account object exist; no server identity | Partial mapping; backend absent |
| `user_profiles` | `settings.name` exists | Partial mapping |
| `user_preferences` | theme, language, notifications, capacity, savings exist | Strong field mapping |
| `life_goals` | `data.goals[]` exists | Strong mapping, but frontend IDs are strings |
| `schedule_events` | `data.commitments[]` exists | Mapping needs day/time/recurrence decisions |
| `income_entries` | `data.income[]` exists | Strong mapping |
| `expense_entries` | `data.expenses[]` exists | Strong mapping |
| `what_if_scenarios` | temporary scenario has no name or saved container | Future-only |
| `scenario_modifications` | four temporary numeric overrides exist | Future-only |
| `user_security_questions` | no current persisted equivalent; recovery UI is frontend-only | Selected backend recovery infrastructure |
| `audit_logs` | no frontend equivalent | Recommended backend infrastructure |

## Documentation consistency

The existing design report, dictionary, ER diagram, and API mapping consistently describe the same 11-table proposal and correctly label it as design-only. The main audit correction is evidentiary: documentation references browser-tested behavior, but the repository itself has no backend or database runtime. The proposal also models `duration_minutes`, while the frontend stores hours; this conversion must be explicit. The proposal allows normalized enum values and constraints that the UI does not currently enforce.

## Constraints requiring implementation decisions

- Frontend priority/status/type/frequency/day values are free-text; SQL checks assume fixed normalized vocabularies.
- Frontend `targetDate` can be empty in loaded data, while SQL requires `NOT NULL`.
- Frontend goal progress is not bounded by the edit form, while SQL requires 0-100.
- Frontend weekly income uses `4.33`; the backend must document or replace that rule.
- Frontend has no time zone or calendar-date recurrence model.
- Security-question recovery requires exactly three distinct questions for Personal Accounts; the setup transaction must enforce completeness because SQL row constraints alone cannot.
- Saved scenarios and their base-plan/version semantics are not implemented.
- Account deletion currently deletes browser data only and explicitly cannot delete a backend account.
