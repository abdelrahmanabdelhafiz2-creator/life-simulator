# Database Setup & Migration Guide

Life Simulator uses **PostgreSQL** (developed and tested on 18; 15 or newer works) with `spring.jpa.hibernate.ddl-auto: validate`. Hibernate checks every table and column on start-up and never changes the schema. There is no Flyway or Liquibase: the SQL files in `database/` are applied by hand or by `scripts/init-database.ps1`.

## 1. The two kinds of SQL file

| File | Use it for |
|---|---|
| `database/schema.sql` | **A new, empty database.** It is the complete current schema (32 tables, constraints and indexes) and installs the `pgcrypto` extension itself. It is create-only: running it twice on the same database fails. |
| `database/migrations/001..008_*.sql` | **An existing database** created from an older `schema.sql`. Each file only adds what the newer schema has; all eight are safe to run repeatedly. |

Do **not** apply the migrations after `schema.sql` on a new database: it already contains everything. (It is harmless, since they do nothing, but pointless.)

Verified on 2026-11-08 with scratch PostgreSQL 18 databases: `schema.sql` alone produces exactly the same columns, defaults, constraints and indexes as the older `schema.sql` committed at HEAD (11 tables) followed by migrations 001 to 004; only the physical column order of columns added by migration differs (irrelevant to JPA). Subsequent schema additions (`005_agent_platform.sql`, `006_decision_inputs.sql`, `007_nullable_currency_inputs.sql`, `008_agent_lifecycle.sql`) expanded `schema.sql` to 32 tables and are covered by `scripts/verify-schema-equivalence.ps1`.

## 2. Prerequisites

* PostgreSQL running on `localhost:5432` with a user that may create databases (the scripts use `postgres`).
* `psql` on PATH, or installed under `C:\Program Files\PostgreSQL\<version>\bin` (the scripts find it there).
* The password in the environment, never in a file: `$env:LIFESIMULATOR_DB_PASSWORD = '...'`.

## 3. New database

```powershell
$env:LIFESIMULATOR_DB_PASSWORD = '<password>'
.\scripts\init-database.ps1 -Database <your_database>
```

`-Database` is required and has **no default**: the script changes the schema of the database you name, so you must name it. It creates the database if it does not exist and applies `schema.sql`. It checks every `psql` exit code and ends by reporting the table count (expected 32). Manual equivalent:

```powershell
psql -U postgres -c "CREATE DATABASE <your_database>;"
psql -U postgres -d <your_database> -v ON_ERROR_STOP=1 -f database/schema.sql
```

## 4. Upgrading an existing database (non-destructive)

```powershell
.\scripts\init-database.ps1 -Database <your_database> -UpgradeOnly
```

When the database already exists the script never re-runs `schema.sql`; it applies every file in `database/migrations` in name order (currently 001 to 008). A database that is missing a table (for example `recovery_rate_limits`) makes the application refuse to start with a Hibernate validation error; this is the fix.

> Take a backup first (`pg_dump -U postgres -Fc <your_database> > backup.dump`) before upgrading a database that holds real data.

## 5. Test databases (this is what automated tests use)

Automated tests never connect to the application database (`life_simulator`, if that is what you named yours). They use a database whose name ends in `_test`, by default `life_simulator_test` (see [docs/TESTING.md](docs/TESTING.md)). **`scripts\reset-test-database.ps1` DROPS and recreates that test database: everything in it is deleted.** Do not keep data you care about in a `*_test` database. Create or rebuild it from the authoritative schema:

```powershell
.\scripts\reset-test-database.ps1
```

The script refuses any name that does not match `^[A-Za-z0-9_]+_test$`, refuses `life_simulator` in any letter case, and confirms `current_database()` before it applies the schema. Use another name with `-Database ci_test`.

The **application** has no default database. It refuses to start until the URL and the user are set explicitly, so to run it against a test database:

```powershell
$env:LIFESIMULATOR_DB_URL      = 'jdbc:postgresql://localhost:5432/life_simulator_test'
$env:LIFESIMULATOR_DB_USERNAME = '<your_database_user>'
```

## 6. Tables (32)

| # | Table | Purpose |
|---|---|---|
| 1 | `users` | Accounts (email, BCrypt hash). |
| 2 | `user_profiles` | Full name, planning focus. |
| 3 | `user_preferences` | Theme, language, weekly capacity, savings target. |
| 4 | `user_security_questions` | Three hashed answers per account. |
| 5 | `password_reset_tokens` | Single-use reset tokens (30 minutes). |
| 6 | `recovery_rate_limits` | Recovery lock-out counters, keyed by an HMAC of the email. |
| 7 | `life_goals` | Goals. |
| 8 | `goal_milestones` | Milestones of a goal. |
| 9 | `goal_dependencies` | "Goal A needs goal B" edges. |
| 10 | `schedule_events` | Weekly commitments. |
| 11 | `income_entries` | Recurring income. |
| 12 | `expense_entries` | Recurring expenses. |
| 13 | `what_if_scenarios` | Saved scenarios (name unique per user). |
| 14 | `scenario_modifications` | The up-to-five values of a scenario. |
| 15 | `audit_logs` | Security / account events; `user_id` becomes NULL when an account is deleted. |

The table above lists the original 15. The other 17 are defined in `schema.sql` and are added to older databases by the migrations: `ai_system_settings`, `ai_user_provider_settings`, `planning_entities`, `entity_items`, `agent_conversations`, `agent_messages`, `agent_operations`, `decision_records`, `analysis_runs`, `decision_outcomes` (migration 005); `decision_inputs`, `decision_input_items`, `decision_input_values`, `decision_input_events`, `decision_input_conflicts`, `extraction_runs` (migration 006); `agent_tasks` (migration 008). They are described in [docs/AGENT_ARCHITECTURE.md](docs/AGENT_ARCHITECTURE.md), [docs/DECISION_INPUT.md](docs/DECISION_INPUT.md) and [docs/AGENT_LIFECYCLE.md](docs/AGENT_LIFECYCLE.md).

All user-owned tables reference `users(id) ON DELETE CASCADE`. Details of columns: [database/DATA_DICTIONARY.md](database/DATA_DICTIONARY.md).

## 7. Known limitations

* No automated migration runner or schema version table; the migrations are applied by hand or by the script.
* `users.deleted_at` exists but is never written; account deletion is a hard delete.
* `password_reset_tokens` rows are removed only when a reset succeeds; expired unused rows accumulate (the table is small).
