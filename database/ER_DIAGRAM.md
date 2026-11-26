# LIFE SIMULATOR: Entity Relationship Diagram

> **Out of date (2026-11-20):** `schema.sql` now has **32 tables**. This diagram shows the original 15. The 10 added by migration `005_agent_platform.sql` (AI provider settings, planning entities and items, conversations, messages, operations, decisions, analyses, outcomes) and the 6 added by `006_decision_inputs.sql` (`decision_inputs`, `decision_input_items`, `decision_input_values`, `decision_input_events`, `decision_input_conflicts`, `extraction_runs`) and the 1 added by `008_agent_lifecycle.sql` (`agent_tasks`) are described in [../docs/AGENT_ARCHITECTURE.md](../docs/AGENT_ARCHITECTURE.md), [../docs/DECISION_INPUT.md](../docs/DECISION_INPUT.md) and [../docs/AGENT_LIFECYCLE.md](../docs/AGENT_LIFECYCLE.md) and defined in `schema.sql`; they have not been drawn here.

Reflects [schema.sql](./schema.sql): **15 tables** (the original ones). Conflicts, dashboard metrics, projections and budget totals are calculated outputs and are not tables. Every user-owned table references `users(id)` with `ON DELETE CASCADE`, except `audit_logs.user_id` (`ON DELETE SET NULL`).

```mermaid
erDiagram
    USERS ||--|| USER_PROFILES : has
    USERS ||--|| USER_PREFERENCES : has
    USERS ||--o{ LIFE_GOALS : owns
    USERS ||--o{ SCHEDULE_EVENTS : owns
    USERS ||--o{ INCOME_ENTRIES : owns
    USERS ||--o{ EXPENSE_ENTRIES : owns
    USERS ||--o{ WHAT_IF_SCENARIOS : owns
    USERS ||--o{ USER_SECURITY_QUESTIONS : configures
    USERS ||--o{ PASSWORD_RESET_TOKENS : receives
    USERS |o--o{ AUDIT_LOGS : generates
    LIFE_GOALS ||--o{ GOAL_MILESTONES : has
    LIFE_GOALS ||--o{ GOAL_DEPENDENCIES : "depends (goal_id)"
    LIFE_GOALS ||--o{ GOAL_DEPENDENCIES : "required by (depends_on_goal_id)"
    WHAT_IF_SCENARIOS ||--o{ SCENARIO_MODIFICATIONS : contains

    USERS {
        uuid id PK
        varchar email UK
        text password_hash
        varchar account_type
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at "never written"
    }
    USER_PROFILES {
        uuid user_id PK, FK
        varchar full_name
        varchar planning_focus
    }
    USER_PREFERENCES {
        uuid user_id PK, FK
        varchar theme
        varchar language
        boolean notifications_enabled
        numeric weekly_capacity_hours
        numeric savings_target
    }
    LIFE_GOALS {
        uuid id PK
        uuid owner_user_id FK
        varchar title
        text description
        varchar category
        varchar priority
        date target_date
        numeric required_weekly_hours
        numeric estimated_budget
        varchar status
        numeric progress_percent
    }
    GOAL_MILESTONES {
        uuid id PK
        uuid goal_id FK
        varchar title
        date target_date
        boolean completed
        integer sort_order
    }
    GOAL_DEPENDENCIES {
        uuid id PK
        uuid goal_id FK
        uuid depends_on_goal_id FK
    }
    SCHEDULE_EVENTS {
        uuid id PK
        uuid owner_user_id FK
        varchar title
        smallint day_of_week
        time start_time
        integer duration_minutes
        varchar recurrence
        varchar event_type
        varchar category
        date event_date
        varchar priority
        varchar status
    }
    INCOME_ENTRIES {
        uuid id PK
        uuid owner_user_id FK
        varchar title
        numeric amount
        varchar frequency
        varchar category
        date entry_date
    }
    EXPENSE_ENTRIES {
        uuid id PK
        uuid owner_user_id FK
        varchar title
        numeric amount
        varchar frequency
        varchar category
        date entry_date
    }
    WHAT_IF_SCENARIOS {
        uuid id PK
        uuid owner_user_id FK
        varchar name "unique per owner"
    }
    SCENARIO_MODIFICATIONS {
        uuid id PK
        uuid scenario_id FK
        varchar field_name "one of 5, unique per scenario"
        numeric numeric_value
    }
    USER_SECURITY_QUESTIONS {
        uuid id PK
        uuid user_id FK
        smallint question_number "1..3"
        varchar question_id
        text answer_hash
    }
    PASSWORD_RESET_TOKENS {
        uuid id PK
        uuid user_id FK
        varchar token_hash UK
        timestamptz expires_at
        timestamptz used_at
    }
    RECOVERY_RATE_LIMITS {
        uuid id PK
        varchar identifier_hash UK "HMAC of the email, no FK"
        integer failed_attempts
        timestamptz locked_until
        timestamptz first_attempt_at
        timestamptz last_attempt_at
    }
    AUDIT_LOGS {
        uuid id PK
        uuid user_id FK "nullable, SET NULL"
        varchar event_type
        inet ip_address
        jsonb metadata
        timestamptz created_at
    }
```

`created_at` / `updated_at` columns exist on most tables and are omitted above for readability. `RECOVERY_RATE_LIMITS` has no relationship on purpose: it is keyed by a keyed hash of the e-mail so that unknown accounts are throttled identically to known ones.
