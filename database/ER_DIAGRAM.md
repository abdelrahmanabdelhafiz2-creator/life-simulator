# LIFE SIMULATOR — Proposed Entity Relationship Diagram

This diagram reflects the schema in [schema.sql](./schema.sql). Conflicts, dashboard metrics, and schedule/budget totals are calculated outputs and therefore are not tables.

```mermaid
erDiagram
    USERS ||--|| USER_PROFILES : has
    USERS ||--|| USER_PREFERENCES : has
    USERS ||--o{ LIFE_GOALS : owns
    USERS ||--o{ SCHEDULE_EVENTS : owns
    USERS ||--o{ INCOME_ENTRIES : owns
    USERS ||--o{ EXPENSE_ENTRIES : owns
    USERS ||--o{ WHAT_IF_SCENARIOS : owns
    WHAT_IF_SCENARIOS ||--o{ SCENARIO_MODIFICATIONS : contains
    USERS ||--o{ USER_SECURITY_QUESTIONS : configures
    USERS ||--o{ AUDIT_LOGS : generates

    USERS {
        uuid id PK
        varchar email UK
        text password_hash
        varchar account_type
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    USER_PROFILES {
        uuid user_id PK, FK
        varchar full_name
        varchar planning_focus
        timestamptz created_at
        timestamptz updated_at
    }
    USER_PREFERENCES {
        uuid user_id PK, FK
        varchar theme
        varchar language
        boolean notifications_enabled
        numeric weekly_capacity_hours
        numeric savings_target
        timestamptz updated_at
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
        timestamptz created_at
        timestamptz updated_at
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
        timestamptz created_at
        timestamptz updated_at
    }
    INCOME_ENTRIES {
        uuid id PK
        uuid owner_user_id FK
        varchar title
        numeric amount
        varchar frequency
        varchar category
        timestamptz created_at
        timestamptz updated_at
    }
    EXPENSE_ENTRIES {
        uuid id PK
        uuid owner_user_id FK
        varchar title
        numeric amount
        varchar frequency
        varchar category
        timestamptz created_at
        timestamptz updated_at
    }
    WHAT_IF_SCENARIOS {
        uuid id PK
        uuid owner_user_id FK
        varchar name
        timestamptz created_at
        timestamptz updated_at
    }
    SCENARIO_MODIFICATIONS {
        uuid id PK
        uuid scenario_id FK
        varchar field_name
        numeric numeric_value
        timestamptz created_at
        timestamptz updated_at
    }
    USER_SECURITY_QUESTIONS {
        uuid id PK
        uuid user_id FK
        smallint question_number
        varchar question_id
        text answer_hash
        timestamptz created_at
        timestamptz updated_at
    }
    AUDIT_LOGS {
        uuid id PK
        uuid user_id FK
        varchar event_type
        inet ip_address
        jsonb metadata
        timestamptz created_at
    }
```
