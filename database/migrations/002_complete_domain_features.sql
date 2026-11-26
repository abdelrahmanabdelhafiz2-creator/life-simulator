-- Migration: Complete domain features (milestones, dependencies, schedule/budget dates & metadata, scenario savings target)
-- Version: 2.0
-- Safe to run on an existing database after 001_add_password_reset_tokens.sql.
-- Uses IF NOT EXISTS / conditional DDL so existing user data is preserved.

CREATE TABLE IF NOT EXISTS goal_milestones (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    goal_id uuid NOT NULL REFERENCES life_goals(id) ON DELETE CASCADE,
    title varchar(200) NOT NULL,
    target_date date,
    completed boolean NOT NULL DEFAULT false,
    sort_order integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT goal_milestones_title_chk CHECK (length(btrim(title)) > 0),
    CONSTRAINT goal_milestones_order_chk CHECK (sort_order >= 0)
);

CREATE INDEX IF NOT EXISTS idx_goal_milestones_goal ON goal_milestones (goal_id, sort_order, created_at);

CREATE TABLE IF NOT EXISTS goal_dependencies (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    goal_id uuid NOT NULL REFERENCES life_goals(id) ON DELETE CASCADE,
    depends_on_goal_id uuid NOT NULL REFERENCES life_goals(id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT goal_dependencies_not_self_chk CHECK (goal_id <> depends_on_goal_id),
    CONSTRAINT goal_dependencies_unique_pair UNIQUE (goal_id, depends_on_goal_id)
);

CREATE INDEX IF NOT EXISTS idx_goal_dependencies_goal ON goal_dependencies (goal_id);
CREATE INDEX IF NOT EXISTS idx_goal_dependencies_depends_on ON goal_dependencies (depends_on_goal_id);

ALTER TABLE schedule_events ADD COLUMN IF NOT EXISTS event_date date;
ALTER TABLE schedule_events ADD COLUMN IF NOT EXISTS priority varchar(16) NOT NULL DEFAULT 'MEDIUM';
ALTER TABLE schedule_events ADD COLUMN IF NOT EXISTS status varchar(24) NOT NULL DEFAULT 'SCHEDULED';

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'schedule_events_priority_chk') THEN
        ALTER TABLE schedule_events ADD CONSTRAINT schedule_events_priority_chk CHECK (priority IN ('HIGH', 'MEDIUM', 'LOW'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'schedule_events_status_chk') THEN
        ALTER TABLE schedule_events ADD CONSTRAINT schedule_events_status_chk CHECK (status IN ('SCHEDULED', 'COMPLETED', 'CANCELLED'));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_schedule_events_owner_date ON schedule_events (owner_user_id, event_date);

ALTER TABLE income_entries ADD COLUMN IF NOT EXISTS entry_date date NOT NULL DEFAULT CURRENT_DATE;
ALTER TABLE expense_entries ADD COLUMN IF NOT EXISTS entry_date date NOT NULL DEFAULT CURRENT_DATE;

CREATE INDEX IF NOT EXISTS idx_income_entries_owner_date ON income_entries (owner_user_id, entry_date);
CREATE INDEX IF NOT EXISTS idx_expense_entries_owner_date ON expense_entries (owner_user_id, entry_date);

ALTER TABLE scenario_modifications DROP CONSTRAINT IF EXISTS scenario_modifications_field_chk;
ALTER TABLE scenario_modifications ADD CONSTRAINT scenario_modifications_field_chk CHECK (
    field_name IN (
        'AVAILABLE_WEEKLY_HOURS',
        'MONTHLY_INCOME',
        'MONTHLY_EXPENSES',
        'REQUIRED_GOAL_HOURS',
        'SAVINGS_TARGET'
    )
);

