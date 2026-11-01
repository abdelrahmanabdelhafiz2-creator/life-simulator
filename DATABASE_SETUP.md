# Database Setup & Migration Guide

Life Simulator uses **PostgreSQL 15+** as its authoritative datastore with `spring.jpa.hibernate.ddl-auto: validate`. Hibernate validates every table and column on startup and never alters the schema automatically.

## 1. Prerequisites

- PostgreSQL 15 or newer running locally on port `5432`.
- `pgcrypto` extension available (standard in PostgreSQL contrib).

## 2. Initializing a Brand-New Database

Run the PowerShell helper from the project root:

```powershell
$env:LIFESIMULATOR_DB_USERNAME="postgres"
.\scripts\init-database.ps1 -Database "life_simulator"
```

Or run the SQL files manually in order:

```powershell
psql -U postgres -c "CREATE DATABASE life_simulator;"
psql -U postgres -d life_simulator -v ON_ERROR_STOP=1 -f database/schema.sql
psql -U postgres -d life_simulator -v ON_ERROR_STOP=1 -f database/migrations/001_add_password_reset_tokens.sql
psql -U postgres -d life_simulator -v ON_ERROR_STOP=1 -f database/migrations/002_complete_domain_features.sql
```

## 3. Upgrading an Existing Populated Database (Non-Destructive)

**Never re-run `database/schema.sql` against a populated database.** Instead, run only the idempotent migrations:

```powershell
.\scripts\init-database.ps1 -Database "life_simulator" -UpgradeOnly
```

Or manually:

```powershell
psql -U postgres -d life_simulator -v ON_ERROR_STOP=1 -f database/migrations/001_add_password_reset_tokens.sql
psql -U postgres -d life_simulator -v ON_ERROR_STOP=1 -f database/migrations/002_complete_domain_features.sql
```

## 4. Isolated Test Database Setup

Always run automated integration tests against a separate test database (`life_simulator_test`) so user data in `life_simulator` is never touched:

```powershell
.\scripts\init-database.ps1 -Database "life_simulator_test"
$env:LIFESIMULATOR_DB_URL="jdbc:postgresql://localhost:5432/life_simulator_test"
```

## 5. Tables (13 Total)

1. `users`
2. `user_profiles`
3. `user_preferences`
4. `life_goals`
5. `goal_milestones`
6. `goal_dependencies`
7. `schedule_events`
8. `income_entries`
9. `expense_entries`
10. `what_if_scenarios`
11. `scenario_modifications`
12. `user_security_questions`
13. `password_reset_tokens`
14. `audit_logs`
