-- LIFE SIMULATOR - proposed PostgreSQL schema
-- Design only. Do not run against production without migration review.

CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE users (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    email varchar(320) NOT NULL,
    password_hash text,
    account_type varchar(16) NOT NULL DEFAULT 'PERSONAL',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    deleted_at timestamptz,
    CONSTRAINT users_email_lower_chk CHECK (email = lower(email)),
    CONSTRAINT users_account_type_chk CHECK (account_type IN ('PERSONAL', 'DEMO')),
    CONSTRAINT users_password_rule_chk CHECK (
        account_type = 'DEMO' OR password_hash IS NOT NULL
    ),
    CONSTRAINT users_email_unique UNIQUE (email)
);

CREATE TABLE user_profiles (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    full_name varchar(200) NOT NULL,
    planning_focus varchar(200),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT user_profiles_full_name_chk CHECK (length(btrim(full_name)) > 0)
);

CREATE TABLE user_preferences (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    theme varchar(16) NOT NULL DEFAULT 'light',
    language varchar(32) NOT NULL DEFAULT 'English',
    notifications_enabled boolean NOT NULL DEFAULT true,
    weekly_capacity_hours numeric(6,2) NOT NULL DEFAULT 40.00,
    savings_target numeric(12,2) NOT NULL DEFAULT 0.00,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT user_preferences_theme_chk CHECK (theme IN ('light', 'dark')),
    CONSTRAINT user_preferences_language_chk CHECK (language IN ('English', 'Spanish', 'French')),
    CONSTRAINT user_preferences_capacity_chk CHECK (weekly_capacity_hours >= 0),
    CONSTRAINT user_preferences_savings_chk CHECK (savings_target >= 0)
);

CREATE TABLE life_goals (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title varchar(200) NOT NULL,
    description text,
    category varchar(100) NOT NULL,
    priority varchar(16) NOT NULL,
    target_date date NOT NULL,
    required_weekly_hours numeric(6,2) NOT NULL DEFAULT 0,
    estimated_budget numeric(12,2) NOT NULL DEFAULT 0,
    status varchar(32) NOT NULL DEFAULT 'PLANNING',
    progress_percent numeric(5,2) NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT life_goals_title_chk CHECK (length(btrim(title)) > 0),
    CONSTRAINT life_goals_priority_chk CHECK (priority IN ('HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT life_goals_status_chk CHECK (status IN ('PLANNING', 'IN_PROGRESS', 'ON_HOLD', 'COMPLETED')),
    CONSTRAINT life_goals_hours_chk CHECK (required_weekly_hours >= 0),
    CONSTRAINT life_goals_budget_chk CHECK (estimated_budget >= 0),
    CONSTRAINT life_goals_progress_chk CHECK (progress_percent BETWEEN 0 AND 100)
);

CREATE TABLE schedule_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title varchar(200) NOT NULL,
    day_of_week smallint NOT NULL,
    start_time time NOT NULL,
    duration_minutes integer NOT NULL,
    recurrence varchar(32) NOT NULL DEFAULT 'WEEKLY',
    event_type varchar(16) NOT NULL DEFAULT 'FIXED',
    category varchar(100) NOT NULL DEFAULT 'Personal',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT schedule_events_title_chk CHECK (length(btrim(title)) > 0),
    CONSTRAINT schedule_events_day_chk CHECK (day_of_week BETWEEN 0 AND 6),
    CONSTRAINT schedule_events_duration_chk CHECK (duration_minutes BETWEEN 15 AND 1440),
    CONSTRAINT schedule_events_recurrence_chk CHECK (recurrence IN ('WEEKLY', 'BIWEEKLY', 'MONTHLY', 'ONCE')),
    CONSTRAINT schedule_events_type_chk CHECK (event_type IN ('FIXED', 'FLEXIBLE'))
);

CREATE TABLE income_entries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title varchar(200) NOT NULL,
    amount numeric(12,2) NOT NULL,
    frequency varchar(16) NOT NULL,
    category varchar(100) NOT NULL DEFAULT 'Other',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT income_entries_title_chk CHECK (length(btrim(title)) > 0),
    CONSTRAINT income_entries_amount_chk CHECK (amount >= 0),
    CONSTRAINT income_entries_frequency_chk CHECK (frequency IN ('MONTHLY', 'WEEKLY'))
);

CREATE TABLE expense_entries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title varchar(200) NOT NULL,
    amount numeric(12,2) NOT NULL,
    frequency varchar(16) NOT NULL,
    category varchar(100) NOT NULL DEFAULT 'Other',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT expense_entries_title_chk CHECK (length(btrim(title)) > 0),
    CONSTRAINT expense_entries_amount_chk CHECK (amount >= 0),
    CONSTRAINT expense_entries_frequency_chk CHECK (frequency IN ('MONTHLY', 'WEEKLY'))
);

CREATE TABLE what_if_scenarios (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name varchar(200) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT what_if_scenarios_name_chk CHECK (length(btrim(name)) > 0),
    CONSTRAINT what_if_scenarios_owner_name_unique UNIQUE (owner_user_id, name)
);

CREATE TABLE scenario_modifications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    scenario_id uuid NOT NULL REFERENCES what_if_scenarios(id) ON DELETE CASCADE,
    field_name varchar(40) NOT NULL,
    numeric_value numeric(12,2) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT scenario_modifications_field_chk CHECK (
        field_name IN (
            'AVAILABLE_WEEKLY_HOURS',
            'MONTHLY_INCOME',
            'MONTHLY_EXPENSES',
            'REQUIRED_GOAL_HOURS'
        )
    ),
    CONSTRAINT scenario_modifications_value_chk CHECK (numeric_value >= 0),
    CONSTRAINT scenario_modifications_unique_field UNIQUE (scenario_id, field_name)
);

CREATE TABLE user_security_questions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    question_number smallint NOT NULL,
    question_id varchar(64) NOT NULL,
    answer_hash text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT user_security_questions_number_chk CHECK (question_number BETWEEN 1 AND 3),
    CONSTRAINT user_security_questions_position_unique UNIQUE (user_id, question_number),
    CONSTRAINT user_security_questions_question_unique UNIQUE (user_id, question_id)
);

CREATE TABLE audit_logs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid REFERENCES users(id) ON DELETE SET NULL,
    event_type varchar(80) NOT NULL,
    ip_address inet,
    metadata jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT audit_logs_event_type_chk CHECK (length(btrim(event_type)) > 0)
);

CREATE INDEX idx_life_goals_owner_status ON life_goals (owner_user_id, status);
CREATE INDEX idx_life_goals_owner_target_date ON life_goals (owner_user_id, target_date);
CREATE INDEX idx_schedule_events_owner_day_time ON schedule_events (owner_user_id, day_of_week, start_time);
CREATE INDEX idx_income_entries_owner ON income_entries (owner_user_id);
CREATE INDEX idx_expense_entries_owner ON expense_entries (owner_user_id);
CREATE INDEX idx_what_if_scenarios_owner_updated ON what_if_scenarios (owner_user_id, updated_at DESC);
CREATE INDEX idx_scenario_modifications_scenario ON scenario_modifications (scenario_id);
CREATE INDEX idx_user_security_questions_user ON user_security_questions (user_id);
CREATE INDEX idx_audit_logs_user_created ON audit_logs (user_id, created_at DESC);
