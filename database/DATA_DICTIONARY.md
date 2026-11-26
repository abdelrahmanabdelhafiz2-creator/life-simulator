# LIFE SIMULATOR — Data Dictionary

This dictionary is authoritative for the columns in [schema.sql](./schema.sql). `numeric(12,2)` values are monetary amounts unless noted otherwise. UUID examples are synthetic.

> **Out of date (2026-11-20):** `schema.sql` now has 32 tables. The 17 added after the original 15 (migrations `005_agent_platform.sql`, `006_decision_inputs.sql` and `008_agent_lifecycle.sql`) are not in this dictionary; their columns and constraints are in `schema.sql`, and the decision input tables are explained in [../docs/DECISION_INPUT.md](../docs/DECISION_INPUT.md).
>
> **Coverage (2026-11-08):** of the 32 tables now in `schema.sql`, the sections below cover only the original 11. The next four, which brought the total to 15 by 2026-11-08, are documented in [ER_DIAGRAM.md](./ER_DIAGRAM.md) and `schema.sql`: `password_reset_tokens`, `recovery_rate_limits`, `goal_milestones`, `goal_dependencies`. Also added since: `schedule_events.event_date|priority|status` and `income_entries|expense_entries.entry_date`. Passwords and security-question answers are hashed with **BCrypt** (not Argon2id). `users.deleted_at` exists but is never written; account deletion is a hard delete with `ON DELETE CASCADE`.

## `users`

| Column | Type | Null | Meaning and validation | Example |
|---|---|---:|---|---|
| `id` | uuid | No | Server-generated owner identity; primary key. | `00000000-0000-0000-0000-000000000001` |
| `email` | varchar(320) | No | Lowercase unique login identifier. | `amina@example.test` |
| `password_hash` | text | Yes | BCrypt hash; required for PERSONAL, absent for DEMO. | `$2a$10$...` |
| `account_type` | varchar(16) | No | `PERSONAL` or `DEMO`. | `PERSONAL` |
| `created_at` | timestamptz | No | Creation time. | `2026-10-30T19:50:00Z` |
| `updated_at` | timestamptz | No | Last identity change. | `2026-10-30T19:50:00Z` |
| `deleted_at` | timestamptz | Yes | Unused: nothing writes it. Account deletion is a hard delete (cascade). | `NULL` |

## `user_profiles`

| Column | Type | Null | Meaning and validation | Example |
|---|---|---:|---|---|
| `user_id` | uuid | No | PK and FK to `users`; one profile per user. | `...0001` |
| `full_name` | varchar(200) | No | Display name; trimmed and non-empty. | `Amina Tester` |
| `planning_focus` | varchar(200) | Yes | Optional onboarding focus. | `Career planning` |
| `created_at` / `updated_at` | timestamptz | No | Audit timestamps. | `2026-10-30T19:50:00Z` |

## `user_preferences`

| Column | Type | Null | Meaning and validation | Example |
|---|---|---:|---|---|
| `user_id` | uuid | No | PK/FK to `users`. | `...0001` |
| `theme` | varchar(16) | No | `light` or `dark`. | `light` |
| `language` | varchar(32) | No | Current UI values: English, Spanish, French. | `English` |
| `notifications_enabled` | boolean | No | Current notification preference; not a delivery record. | `true` |
| `weekly_capacity_hours` | numeric(6,2) | No | Non-negative weekly capacity. | `40.00` |
| `savings_target` | numeric(12,2) | No | Non-negative monthly savings threshold in current logic. | `250.00` |
| `updated_at` | timestamptz | No | Preference modification time. | `2026-10-30T19:50:00Z` |

## `life_goals`

| Column | Type | Null | Meaning and validation | Example |
|---|---|---:|---|---|
| `id` | uuid | No | Goal primary key. | `...1001` |
| `owner_user_id` | uuid | No | Owning user; FK to users. | `...0001` |
| `title` | varchar(200) | No | Goal name; non-empty. | `Build portfolio project` |
| `description` | text | Yes | User-facing description. | `Create a demonstrable project` |
| `category` | varchar(100) | No | Current free-text category. | `Career` |
| `priority` | varchar(16) | No | `HIGH`, `MEDIUM`, or `LOW`. | `HIGH` |
| `target_date` | date | No | Goal deadline. | `2027-03-31` |
| `required_weekly_hours` | numeric(6,2) | No | Hours required per week; non-negative. | `5.00` |
| `estimated_budget` | numeric(12,2) | No | Estimated goal cost; non-negative. | `150.00` |
| `status` | varchar(32) | No | `PLANNING`, `IN_PROGRESS`, `ON_HOLD`, `COMPLETED`. | `IN_PROGRESS` |
| `progress_percent` | numeric(5,2) | No | Manual/display progress from 0 to 100. | `35.00` |
| `created_at` / `updated_at` | timestamptz | No | Audit timestamps. | `2026-10-30T19:50:00Z` |

## `schedule_events`

| Column | Type | Null | Meaning and validation | Example |
|---|---|---:|---|---|
| `id` | uuid | No | Event primary key. | `...2001` |
| `owner_user_id` | uuid | No | Owning user. | `...0001` |
| `title` | varchar(200) | No | Commitment title. | `Part-time work` |
| `day_of_week` | smallint | No | 0–6; mapping must be documented by API (recommended Sunday=0). | `2` |
| `start_time` | time | No | Local plan time. | `14:00` |
| `duration_minutes` | integer | No | 15–1440 minutes; frontend accepts quarter-hour increments. | `360` |
| `recurrence` | varchar(32) | No | `WEEKLY`, `BIWEEKLY`, `MONTHLY`, or `ONCE`; vocabulary needs product approval. | `WEEKLY` |
| `event_type` | varchar(16) | No | `FIXED` or `FLEXIBLE`. | `FIXED` |
| `category` | varchar(100) | No | Free-text category. | `Work` |
| `created_at` / `updated_at` | timestamptz | No | Audit timestamps. | `2026-10-30T19:50:00Z` |

## `income_entries` and `expense_entries`

Both tables have the same columns and semantics:

| Column | Type | Null | Meaning and validation | Example |
|---|---|---:|---|---|
| `id` | uuid | No | Entry primary key. | `...3001` |
| `owner_user_id` | uuid | No | Owning user. | `...0001` |
| `title` | varchar(200) | No | Entry label. | `Part-time salary` |
| `amount` | numeric(12,2) | No | Non-negative recurring amount. | `800.00` |
| `frequency` | varchar(16) | No | `MONTHLY` or `WEEKLY`. | `MONTHLY` |
| `category` | varchar(100) | No | Free-text category. | `Work` |
| `created_at` / `updated_at` | timestamptz | No | Audit timestamps. | `2026-10-30T19:50:00Z` |

## `what_if_scenarios`

| Column | Type | Null | Meaning and validation | Example |
|---|---|---:|---|---|
| `id` | uuid | No | Scenario primary key. | `...4001` |
| `owner_user_id` | uuid | No | Scenario owner. | `...0001` |
| `name` | varchar(200) | No | User-visible unique name per owner. | `Reduce monthly expenses` |
| `created_at` / `updated_at` | timestamptz | No | Scenario timestamps. | `2026-10-30T19:50:00Z` |

## `scenario_modifications`

| Column | Type | Null | Meaning and validation | Example |
|---|---|---:|---|---|
| `id` | uuid | No | Modification primary key. | `...5001` |
| `scenario_id` | uuid | No | FK to scenario; cascade on scenario deletion. | `...4001` |
| `field_name` | varchar(40) | No | One of `AVAILABLE_WEEKLY_HOURS`, `MONTHLY_INCOME`, `MONTHLY_EXPENSES`, `REQUIRED_GOAL_HOURS`. | `MONTHLY_EXPENSES` |
| `numeric_value` | numeric(12,2) | No | Non-negative replacement assumption. | `300.00` |
| `created_at` / `updated_at` | timestamptz | No | Modification timestamps. | `2026-10-30T19:50:00Z` |

## `user_security_questions`

| Column | Type | Null | Meaning and validation | Example |
|---|---|---:|---|---|
| `id` | uuid | No | Security-question record key. | `...6001` |
| `user_id` | uuid | No | Personal Account owner; FK to `users`, cascades on deletion. | `...0001` |
| `question_number` | smallint | No | Position 1, 2, or 3; unique per user. | `1` |
| `question_id` | varchar(64) | No | Approved catalog question identifier; unique per user. | `first_school` |
| `answer_hash` | text | No | Secure answer hash; plaintext is never stored or returned. | `argon2id:...` |
| `created_at` | timestamptz | No | Configuration creation time. | `2026-10-30T19:50:00Z` |
| `updated_at` | timestamptz | No | Last configuration update time. | `2026-10-30T19:50:00Z` |

Exactly three rows must be completed in one backend setup transaction
before security-question recovery is enabled for a Personal Account.
SQL constraints enforce positions and uniqueness but cannot guarantee
that all three rows exist at every moment.

## `audit_logs`

| Column | Type | Null | Meaning and validation | Example |
|---|---|---:|---|---|
| `id` | uuid | No | Append-only event key. | `...7001` |
| `user_id` | uuid | Yes | Actor; nullable for anonymous events and retained history. | `...0001` |
| `event_type` | varchar(80) | No | Application event such as `SIGN_IN_SUCCESS` or `ACCOUNT_DELETE_REQUESTED`. | `SIGN_IN_SUCCESS` |
| `ip_address` | inet | Yes | Source address where policy permits. | `192.0.2.10` |
| `metadata` | jsonb | No | Non-secret event context; never passwords/tokens. | `{"mode":"personal"}` |
| `created_at` | timestamptz | No | Event time. | `2026-10-30T19:50:00Z` |
