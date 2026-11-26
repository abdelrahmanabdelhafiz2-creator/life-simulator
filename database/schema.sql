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
    -- ISO 4217 code of the account's amounts; NULL = not chosen (amounts are shown without a currency). Never a conversion.
    currency_code varchar(3),
    CONSTRAINT user_preferences_theme_chk CHECK (theme IN ('light', 'dark')),
    CONSTRAINT user_preferences_language_chk CHECK (language IN ('English', 'Spanish', 'French')),
    CONSTRAINT user_preferences_capacity_chk CHECK (weekly_capacity_hours >= 0),
    CONSTRAINT user_preferences_savings_chk CHECK (savings_target >= 0),
    CONSTRAINT user_preferences_currency_chk CHECK (currency_code IS NULL OR currency_code ~ '^[A-Z]{3}$')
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
    event_date date,
    priority varchar(16) NOT NULL DEFAULT 'MEDIUM',
    status varchar(24) NOT NULL DEFAULT 'SCHEDULED',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT schedule_events_title_chk CHECK (length(btrim(title)) > 0),
    CONSTRAINT schedule_events_day_chk CHECK (day_of_week BETWEEN 0 AND 6),
    CONSTRAINT schedule_events_duration_chk CHECK (duration_minutes BETWEEN 15 AND 1440),
    CONSTRAINT schedule_events_recurrence_chk CHECK (recurrence IN ('WEEKLY', 'BIWEEKLY', 'MONTHLY', 'ONCE')),
    CONSTRAINT schedule_events_type_chk CHECK (event_type IN ('FIXED', 'FLEXIBLE')),
    CONSTRAINT schedule_events_priority_chk CHECK (priority IN ('HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT schedule_events_status_chk CHECK (status IN ('SCHEDULED', 'COMPLETED', 'CANCELLED'))
);

CREATE TABLE income_entries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title varchar(200) NOT NULL,
    amount numeric(12,2) NOT NULL,
    frequency varchar(16) NOT NULL,
    category varchar(100) NOT NULL DEFAULT 'Other',
    entry_date date NOT NULL DEFAULT CURRENT_DATE,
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
    entry_date date NOT NULL DEFAULT CURRENT_DATE,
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
            'REQUIRED_GOAL_HOURS',
            'SAVINGS_TARGET'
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

CREATE TABLE IF NOT EXISTS password_reset_tokens (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash varchar(256) NOT NULL,
    expires_at timestamptz NOT NULL,
    used_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT password_reset_tokens_token_unique UNIQUE (token_hash)
);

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

CREATE TABLE IF NOT EXISTS goal_dependencies (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    goal_id uuid NOT NULL REFERENCES life_goals(id) ON DELETE CASCADE,
    depends_on_goal_id uuid NOT NULL REFERENCES life_goals(id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT goal_dependencies_not_self_chk CHECK (goal_id <> depends_on_goal_id),
    CONSTRAINT goal_dependencies_unique_pair UNIQUE (goal_id, depends_on_goal_id)
);

CREATE INDEX IF NOT EXISTS idx_password_reset_tokens_user ON password_reset_tokens (user_id);
CREATE INDEX IF NOT EXISTS idx_password_reset_tokens_expires ON password_reset_tokens (expires_at);
CREATE INDEX IF NOT EXISTS idx_goal_milestones_goal ON goal_milestones (goal_id, sort_order, created_at);
CREATE INDEX IF NOT EXISTS idx_goal_dependencies_goal ON goal_dependencies (goal_id);
CREATE INDEX IF NOT EXISTS idx_goal_dependencies_depends_on ON goal_dependencies (depends_on_goal_id);
CREATE INDEX IF NOT EXISTS idx_schedule_events_owner_date ON schedule_events (owner_user_id, event_date);
CREATE INDEX IF NOT EXISTS idx_income_entries_owner_date ON income_entries (owner_user_id, entry_date);
CREATE INDEX IF NOT EXISTS idx_expense_entries_owner_date ON expense_entries (owner_user_id, entry_date);

CREATE TABLE IF NOT EXISTS recovery_rate_limits (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    identifier_hash varchar(64) NOT NULL,
    failed_attempts integer NOT NULL DEFAULT 0,
    locked_until timestamptz,
    first_attempt_at timestamptz NOT NULL DEFAULT now(),
    last_attempt_at timestamptz NOT NULL DEFAULT now(),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT recovery_rate_limits_identifier_unique UNIQUE (identifier_hash),
    CONSTRAINT recovery_rate_limits_attempts_chk CHECK (failed_attempts >= 0)
);

CREATE INDEX IF NOT EXISTS idx_recovery_rate_limits_lookup ON recovery_rate_limits (identifier_hash);
CREATE INDEX IF NOT EXISTS idx_recovery_rate_limits_locked ON recovery_rate_limits (locked_until);
CREATE INDEX IF NOT EXISTS idx_recovery_rate_limits_last_attempt ON recovery_rate_limits (last_attempt_at);



-- 005_agent_platform.sql
-- Adds the tables behind the native LifeSimulatorAgent: AI provider settings (system and personal), planning
-- entities (companies, platforms) with their items, conversations, Agent operations, decision history, analysis
-- runs and decision outcomes. Idempotent: safe to run more than once. Every user-owned table references users(id)
-- with ON DELETE CASCADE, so deleting an account removes everything the Agent stored for it.

CREATE TABLE IF NOT EXISTS ai_system_settings (
    id smallint PRIMARY KEY DEFAULT 1,
    provider_type varchar(24) NOT NULL,
    protocol varchar(32) NOT NULL,
    base_url varchar(500),
    model varchar(200),
    api_key_encrypted text,
    timeout_seconds integer NOT NULL DEFAULT 60,
    updated_by_user_id uuid REFERENCES users(id) ON DELETE SET NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ai_system_settings_singleton_chk CHECK (id = 1),
    CONSTRAINT ai_system_settings_type_chk CHECK (provider_type IN ('GEMINI', 'LM_STUDIO', 'OPENAI_COMPATIBLE')),
    CONSTRAINT ai_system_settings_protocol_chk CHECK (protocol IN ('GEMINI_GENERATE_CONTENT', 'OPENAI_CHAT_COMPLETIONS')),
    CONSTRAINT ai_system_settings_timeout_chk CHECK (timeout_seconds BETWEEN 1 AND 300)
);

CREATE TABLE IF NOT EXISTS ai_user_provider_settings (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    provider_mode varchar(16) NOT NULL DEFAULT 'SYSTEM',
    fallback_policy varchar(16) NOT NULL DEFAULT 'NONE',
    provider_type varchar(24),
    protocol varchar(32),
    base_url varchar(500),
    model varchar(200),
    api_key_encrypted text,
    timeout_seconds integer NOT NULL DEFAULT 60,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ai_user_provider_mode_chk CHECK (provider_mode IN ('SYSTEM', 'PERSONAL')),
    CONSTRAINT ai_user_provider_fallback_chk CHECK (fallback_policy IN ('NONE', 'SYSTEM')),
    CONSTRAINT ai_user_provider_type_chk CHECK (provider_type IS NULL OR provider_type IN ('GEMINI', 'LM_STUDIO', 'OPENAI_COMPATIBLE')),
    CONSTRAINT ai_user_provider_protocol_chk CHECK (protocol IS NULL OR protocol IN ('GEMINI_GENERATE_CONTENT', 'OPENAI_CHAT_COMPLETIONS')),
    CONSTRAINT ai_user_provider_timeout_chk CHECK (timeout_seconds BETWEEN 1 AND 300)
);

CREATE TABLE IF NOT EXISTS planning_entities (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    entity_type varchar(16) NOT NULL,
    name varchar(200) NOT NULL,
    description text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT planning_entities_type_chk CHECK (entity_type IN ('COMPANY', 'PLATFORM')),
    CONSTRAINT planning_entities_name_chk CHECK (length(btrim(name)) > 0),
    CONSTRAINT planning_entities_owner_name_unique UNIQUE (owner_user_id, name)
);

CREATE TABLE IF NOT EXISTS entity_items (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    entity_id uuid NOT NULL REFERENCES planning_entities(id) ON DELETE CASCADE,
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    kind varchar(16) NOT NULL,
    name varchar(200) NOT NULL,
    amount numeric(14,2),
    hours numeric(10,2),
    priority varchar(8),
    status varchar(16),
    target_date date,
    progress_percent numeric(5,2),
    probability numeric(5,4),
    depends_on_item_id uuid REFERENCES entity_items(id) ON DELETE SET NULL,
    certainty varchar(16) NOT NULL DEFAULT 'CONFIRMED',
    notes text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT entity_items_kind_chk CHECK (kind IN ('OBJECTIVE', 'COMMITMENT', 'INFLOW', 'OUTFLOW', 'CAPACITY', 'RESERVE', 'RISK')),
    CONSTRAINT entity_items_name_chk CHECK (length(btrim(name)) > 0),
    CONSTRAINT entity_items_amount_chk CHECK (amount IS NULL OR amount >= 0),
    CONSTRAINT entity_items_hours_chk CHECK (hours IS NULL OR hours >= 0),
    CONSTRAINT entity_items_priority_chk CHECK (priority IS NULL OR priority IN ('HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT entity_items_status_chk CHECK (status IS NULL OR status IN ('PLANNING', 'IN_PROGRESS', 'ON_HOLD', 'COMPLETED')),
    CONSTRAINT entity_items_progress_chk CHECK (progress_percent IS NULL OR progress_percent BETWEEN 0 AND 100),
    CONSTRAINT entity_items_probability_chk CHECK (probability IS NULL OR probability BETWEEN 0 AND 1),
    CONSTRAINT entity_items_certainty_chk CHECK (certainty IN ('CONFIRMED', 'ESTIMATE', 'PREFERENCE', 'ASSUMPTION')),
    CONSTRAINT entity_items_not_self_dependent_chk CHECK (depends_on_item_id IS NULL OR depends_on_item_id <> id),
    CONSTRAINT entity_items_entity_kind_name_unique UNIQUE (entity_id, kind, name)
);

CREATE TABLE IF NOT EXISTS agent_conversations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    entity_id uuid REFERENCES planning_entities(id) ON DELETE SET NULL,
    title varchar(200) NOT NULL DEFAULT 'New conversation',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS agent_messages (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    conversation_id uuid NOT NULL REFERENCES agent_conversations(id) ON DELETE CASCADE,
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role varchar(12) NOT NULL,
    content text NOT NULL,
    metadata text,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT agent_messages_role_chk CHECK (role IN ('USER', 'ASSISTANT'))
);

CREATE TABLE IF NOT EXISTS agent_operations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    conversation_id uuid NOT NULL REFERENCES agent_conversations(id) ON DELETE CASCADE,
    entity_id uuid REFERENCES planning_entities(id) ON DELETE SET NULL,
    op_type varchar(40) NOT NULL,
    status varchar(24) NOT NULL,
    certainty varchar(16) NOT NULL DEFAULT 'CONFIRMED',
    payload text NOT NULL,
    summary varchar(500),
    result_ref varchar(100),
    message text,
    created_at timestamptz NOT NULL DEFAULT now(),
    resolved_at timestamptz,
    CONSTRAINT agent_operations_status_chk CHECK (status IN ('APPLIED', 'PENDING_CONFIRMATION', 'REJECTED', 'FAILED', 'SKIPPED_DUPLICATE')),
    CONSTRAINT agent_operations_certainty_chk CHECK (certainty IN ('CONFIRMED', 'ESTIMATE', 'PREFERENCE', 'ASSUMPTION'))
);

CREATE TABLE IF NOT EXISTS decision_records (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    entity_id uuid REFERENCES planning_entities(id) ON DELETE SET NULL,
    title varchar(200) NOT NULL,
    question text,
    status varchar(16) NOT NULL DEFAULT 'OPEN',
    chosen_alternative varchar(200),
    rationale text,
    decided_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT decision_records_title_chk CHECK (length(btrim(title)) > 0),
    CONSTRAINT decision_records_status_chk CHECK (status IN ('OPEN', 'DECIDED', 'REVIEWED', 'ARCHIVED'))
);

CREATE TABLE IF NOT EXISTS analysis_runs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    decision_id uuid REFERENCES decision_records(id) ON DELETE CASCADE,
    entity_id uuid REFERENCES planning_entities(id) ON DELETE SET NULL,
    version integer NOT NULL DEFAULT 1,
    objective text,
    capability varchar(48),
    plan_source varchar(24) NOT NULL,
    provider_label varchar(200),
    engine_version varchar(20) NOT NULL,
    input_hash varchar(64) NOT NULL,
    plan_json text NOT NULL,
    results_json text NOT NULL,
    narrative_json text,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT analysis_runs_plan_source_chk CHECK (plan_source IN ('AI', 'DETERMINISTIC_DEFAULT', 'DIRECT')),
    CONSTRAINT analysis_runs_version_chk CHECK (version >= 1),
    CONSTRAINT analysis_runs_decision_version_unique UNIQUE (decision_id, version)
);

CREATE TABLE IF NOT EXISTS decision_outcomes (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    decision_id uuid NOT NULL REFERENCES decision_records(id) ON DELETE CASCADE,
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    metric varchar(32) NOT NULL,
    planned numeric(14,2),
    actual numeric(14,2) NOT NULL,
    note text,
    recorded_at timestamptz NOT NULL DEFAULT now(),
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT decision_outcomes_metric_chk CHECK (metric IN (
        'MONTHLY_INFLOW', 'MONTHLY_OUTFLOW', 'MONTHLY_BALANCE', 'WEEKLY_TIME_BALANCE', 'CONFLICT_COUNT', 'OBJECTIVE_COST'))
);

CREATE INDEX IF NOT EXISTS idx_planning_entities_owner ON planning_entities (owner_user_id);
CREATE INDEX IF NOT EXISTS idx_entity_items_entity ON entity_items (entity_id, kind);
CREATE INDEX IF NOT EXISTS idx_entity_items_owner ON entity_items (owner_user_id);
CREATE INDEX IF NOT EXISTS idx_agent_conversations_owner_updated ON agent_conversations (owner_user_id, updated_at DESC);
CREATE INDEX IF NOT EXISTS idx_agent_messages_conversation ON agent_messages (conversation_id, created_at);
CREATE INDEX IF NOT EXISTS idx_agent_messages_owner ON agent_messages (owner_user_id);
CREATE INDEX IF NOT EXISTS idx_agent_operations_conversation ON agent_operations (conversation_id, created_at);
CREATE INDEX IF NOT EXISTS idx_agent_operations_owner_status ON agent_operations (owner_user_id, status);
CREATE INDEX IF NOT EXISTS idx_decision_records_owner_updated ON decision_records (owner_user_id, updated_at DESC);
CREATE INDEX IF NOT EXISTS idx_analysis_runs_owner_created ON analysis_runs (owner_user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_analysis_runs_decision ON analysis_runs (decision_id, version);
CREATE INDEX IF NOT EXISTS idx_decision_outcomes_decision ON decision_outcomes (decision_id, recorded_at);
CREATE INDEX IF NOT EXISTS idx_decision_outcomes_owner ON decision_outcomes (owner_user_id);

-- Decision Input System: the persistent, structured, per-conversation record of what the user has told Life Simulator about
-- a decision, kept separately from the chat transcript. Also: OpenRouter as a provider type, a record of which Master Prompt
-- version a conversation was initialised with, one extraction run per user message, and the data needed to tell whether a
-- stored analysis is still current. Idempotent: safe to run more than once. Every user-owned table references users(id)
-- with ON DELETE CASCADE, so deleting an account removes everything stored here for it.

-- 1. OpenRouter is a provider type of its own.
ALTER TABLE ai_system_settings DROP CONSTRAINT IF EXISTS ai_system_settings_type_chk;
ALTER TABLE ai_system_settings ADD CONSTRAINT ai_system_settings_type_chk
    CHECK (provider_type IN ('GEMINI', 'LM_STUDIO', 'OPENAI_COMPATIBLE', 'OPENROUTER'));
ALTER TABLE ai_user_provider_settings DROP CONSTRAINT IF EXISTS ai_user_provider_type_chk;
ALTER TABLE ai_user_provider_settings ADD CONSTRAINT ai_user_provider_type_chk
    CHECK (provider_type IS NULL OR provider_type IN ('GEMINI', 'LM_STUDIO', 'OPENAI_COMPATIBLE', 'OPENROUTER'));

-- 2. The Master Prompt version a conversation was initialised with (the logical initialisation happens once per conversation).
ALTER TABLE agent_conversations ADD COLUMN IF NOT EXISTS master_prompt_version varchar(20);
ALTER TABLE agent_conversations ADD COLUMN IF NOT EXISTS initialized_at timestamptz;

-- 3. The decision input sheet: one per conversation. `version` is the optimistic lock and the logical clock of the sheet.
CREATE TABLE IF NOT EXISTS decision_inputs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    conversation_id uuid NOT NULL REFERENCES agent_conversations(id) ON DELETE CASCADE,
    objective text,
    objective_source varchar(16),
    objective_version bigint,
    decision_type varchar(24),
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    -- ISO 4217 code the user used for this sheet's money figures; NULL = never named. A label only, never a conversion.
    currency_code varchar(3),
    CONSTRAINT decision_inputs_currency_chk CHECK (currency_code IS NULL OR currency_code ~ '^[A-Z]{3}$'),
    CONSTRAINT decision_inputs_conversation_unique UNIQUE (conversation_id),
    CONSTRAINT decision_inputs_version_chk CHECK (version >= 0),
    CONSTRAINT decision_inputs_objective_source_chk CHECK (objective_source IS NULL OR objective_source IN ('CONVERSATION', 'MANUAL', 'IMPORTED')),
    CONSTRAINT decision_inputs_type_chk CHECK (decision_type IS NULL OR decision_type IN (
        'JOB_CHANGE', 'MAJOR_PURCHASE', 'EDUCATION', 'RELOCATION', 'BUSINESS', 'FINANCIAL_PLAN', 'TIME_MANAGEMENT', 'GENERAL'))
);

-- Things the user is weighing or has: commitments, objectives (goals), risks, alternatives, constraints, circumstances.
CREATE TABLE IF NOT EXISTS decision_input_items (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    decision_input_id uuid NOT NULL REFERENCES decision_inputs(id) ON DELETE CASCADE,
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    kind varchar(16) NOT NULL,
    name varchar(200) NOT NULL,
    created_version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT decision_input_items_kind_chk CHECK (kind IN ('COMMITMENT', 'OBJECTIVE', 'RISK', 'ALTERNATIVE', 'CONSTRAINT', 'CIRCUMSTANCE')),
    CONSTRAINT decision_input_items_name_chk CHECK (length(btrim(name)) > 0)
);

-- One typed value per (sheet or item, field). Unknown stays unknown: a value is only ever present with state KNOWN, and an
-- explicit zero is a KNOWN value of 0. NOT_APPLICABLE and UNKNOWN carry no value. Provenance travels with every value.
CREATE TABLE IF NOT EXISTS decision_input_values (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    decision_input_id uuid NOT NULL REFERENCES decision_inputs(id) ON DELETE CASCADE,
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    item_id uuid REFERENCES decision_input_items(id) ON DELETE CASCADE,
    field_key varchar(32) NOT NULL,
    state varchar(16) NOT NULL,
    num_value numeric(18,4),
    text_value text,
    date_value date,
    certainty varchar(16),
    source varchar(16) NOT NULL,
    source_message_id uuid REFERENCES agent_messages(id) ON DELETE SET NULL,
    evidence varchar(500),
    written_version bigint NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT decision_input_values_state_chk CHECK (state IN ('KNOWN', 'UNKNOWN', 'NOT_APPLICABLE')),
    CONSTRAINT decision_input_values_certainty_chk CHECK (certainty IS NULL OR certainty IN ('CONFIRMED', 'ESTIMATE', 'ASSUMPTION')),
    CONSTRAINT decision_input_values_source_chk CHECK (source IN ('CONVERSATION', 'MANUAL', 'IMPORTED')),
    CONSTRAINT decision_input_values_shape_chk CHECK (
        (state = 'KNOWN' AND certainty IS NOT NULL
            AND ((num_value IS NOT NULL)::int + (text_value IS NOT NULL)::int + (date_value IS NOT NULL)::int) = 1)
        OR (state <> 'KNOWN' AND num_value IS NULL AND text_value IS NULL AND date_value IS NULL))
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_decision_input_values_scope
    ON decision_input_values (decision_input_id, COALESCE(item_id, '00000000-0000-0000-0000-000000000000'::uuid), field_key);
CREATE UNIQUE INDEX IF NOT EXISTS uq_decision_input_items_name
    ON decision_input_items (decision_input_id, kind, lower(name));

-- Append-only history of every change to a sheet (who, what, when, from which message).
CREATE TABLE IF NOT EXISTS decision_input_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    decision_input_id uuid NOT NULL REFERENCES decision_inputs(id) ON DELETE CASCADE,
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    item_id uuid,
    item_label varchar(200),
    field_key varchar(32),
    action varchar(24) NOT NULL,
    old_text varchar(500),
    new_text varchar(500),
    source varchar(16) NOT NULL,
    source_message_id uuid,
    extraction_run_id uuid,
    sheet_version bigint NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT decision_input_events_action_chk CHECK (action IN (
        'SET', 'CHANGE', 'MARK_UNKNOWN', 'MARK_NOT_APPLICABLE', 'CLEAR', 'ITEM_ADDED', 'ITEM_REMOVED',
        'OBJECTIVE_SET', 'TYPE_SET', 'CONFLICT_OPENED', 'CONFLICT_ACCEPTED', 'CONFLICT_KEPT', 'IMPORTED')),
    CONSTRAINT decision_input_events_source_chk CHECK (source IN ('CONVERSATION', 'MANUAL', 'IMPORTED'))
);

-- A statement that disagrees with what is recorded and could not be applied safely: it waits for the user.
CREATE TABLE IF NOT EXISTS decision_input_conflicts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    decision_input_id uuid NOT NULL REFERENCES decision_inputs(id) ON DELETE CASCADE,
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    item_id uuid REFERENCES decision_input_items(id) ON DELETE CASCADE,
    item_label varchar(200),
    field_key varchar(32) NOT NULL,
    current_text varchar(500),
    proposed_json text NOT NULL,
    proposed_text varchar(500),
    reason varchar(300) NOT NULL,
    source_message_id uuid,
    extraction_run_id uuid,
    status varchar(12) NOT NULL DEFAULT 'OPEN',
    created_at timestamptz NOT NULL DEFAULT now(),
    resolved_at timestamptz,
    CONSTRAINT decision_input_conflicts_status_chk CHECK (status IN ('OPEN', 'ACCEPTED', 'KEPT'))
);

-- One extraction run per user message (the unique message id is what makes a retry idempotent).
CREATE TABLE IF NOT EXISTS extraction_runs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    conversation_id uuid NOT NULL REFERENCES agent_conversations(id) ON DELETE CASCADE,
    message_id uuid NOT NULL REFERENCES agent_messages(id) ON DELETE CASCADE,
    status varchar(12) NOT NULL DEFAULT 'PENDING',
    attempts integer NOT NULL DEFAULT 0,
    base_version bigint NOT NULL DEFAULT 0,
    prompt_version varchar(20) NOT NULL,
    provider_label varchar(200),
    error_code varchar(40),
    error_message varchar(500),
    result_json text,
    changes_applied integer NOT NULL DEFAULT 0,
    conflicts_opened integer NOT NULL DEFAULT 0,
    rejected_count integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    applied_at timestamptz,
    CONSTRAINT extraction_runs_message_unique UNIQUE (message_id),
    CONSTRAINT extraction_runs_status_chk CHECK (status IN ('PENDING', 'APPLIED', 'NO_CHANGE', 'FAILED')),
    CONSTRAINT extraction_runs_attempts_chk CHECK (attempts >= 0)
);

-- 4. Analyses made from a decision sheet, and the hash that tells whether the inputs have changed since.
ALTER TABLE analysis_runs ADD COLUMN IF NOT EXISTS model_hash varchar(64);
ALTER TABLE analysis_runs ADD COLUMN IF NOT EXISTS decision_input_id uuid REFERENCES decision_inputs(id) ON DELETE SET NULL;
ALTER TABLE analysis_runs ADD COLUMN IF NOT EXISTS decision_input_version bigint;
ALTER TABLE analysis_runs DROP CONSTRAINT IF EXISTS analysis_runs_plan_source_chk;
ALTER TABLE analysis_runs ADD CONSTRAINT analysis_runs_plan_source_chk
    CHECK (plan_source IN ('AI', 'DETERMINISTIC_DEFAULT', 'DIRECT', 'DECISION_INPUT'));

CREATE INDEX IF NOT EXISTS idx_decision_inputs_owner ON decision_inputs (owner_user_id);
CREATE INDEX IF NOT EXISTS idx_decision_input_items_sheet ON decision_input_items (decision_input_id, kind);
CREATE INDEX IF NOT EXISTS idx_decision_input_items_owner ON decision_input_items (owner_user_id);
CREATE INDEX IF NOT EXISTS idx_decision_input_values_sheet ON decision_input_values (decision_input_id);
CREATE INDEX IF NOT EXISTS idx_decision_input_values_owner ON decision_input_values (owner_user_id);
CREATE INDEX IF NOT EXISTS idx_decision_input_events_sheet ON decision_input_events (decision_input_id, created_at);
CREATE INDEX IF NOT EXISTS idx_decision_input_events_owner ON decision_input_events (owner_user_id);
CREATE INDEX IF NOT EXISTS idx_decision_input_conflicts_sheet ON decision_input_conflicts (decision_input_id, status);
CREATE INDEX IF NOT EXISTS idx_decision_input_conflicts_owner ON decision_input_conflicts (owner_user_id);
CREATE INDEX IF NOT EXISTS idx_extraction_runs_conversation ON extraction_runs (conversation_id, created_at);
CREATE INDEX IF NOT EXISTS idx_extraction_runs_owner ON extraction_runs (owner_user_id);
CREATE INDEX IF NOT EXISTS idx_analysis_runs_decision_input ON analysis_runs (decision_input_id);

-- ===== Agent lifecycle (same statements as database/migrations/008_agent_lifecycle.sql) =====
-- Agent lifecycle (Master Prompt 3.0.0): durable asynchronous turn tasks, the savings-goal decision type, and analyses
-- tied to the exact input snapshot they ran on. Idempotent and backward compatible: no existing row is changed.

-- 1. Initialization metadata of a conversation: the fingerprint of the Master Prompt text it was initialised with.
ALTER TABLE agent_conversations ADD COLUMN IF NOT EXISTS master_prompt_fingerprint varchar(64);

-- 2. One durable task per user message. The message is stored first; the task answers it in the background, survives a
--    closed browser and a server restart (lease_until), and is applied exactly once (the row lock plus the extraction run).
CREATE TABLE IF NOT EXISTS agent_tasks (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    conversation_id uuid NOT NULL REFERENCES agent_conversations(id) ON DELETE CASCADE,
    user_message_id uuid NOT NULL REFERENCES agent_messages(id) ON DELETE CASCADE,
    assistant_message_id uuid REFERENCES agent_messages(id) ON DELETE SET NULL,
    kind varchar(16) NOT NULL DEFAULT 'TURN',
    status varchar(12) NOT NULL DEFAULT 'PENDING',
    client_request_id uuid,
    attempts integer NOT NULL DEFAULT 0,
    prompt_version varchar(20) NOT NULL,
    prompt_layer varchar(8),
    provider_label varchar(200),
    response_json text,
    error_status integer,
    error_code varchar(40),
    error_message varchar(500),
    lease_until timestamptz,
    started_at timestamptz,
    completed_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT agent_tasks_status_chk CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED')),
    CONSTRAINT agent_tasks_kind_chk CHECK (kind IN ('TURN')),
    CONSTRAINT agent_tasks_layer_chk CHECK (prompt_layer IS NULL OR prompt_layer IN ('FULL', 'COMPACT')),
    CONSTRAINT agent_tasks_attempts_chk CHECK (attempts >= 0),
    CONSTRAINT agent_tasks_message_unique UNIQUE (user_message_id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_agent_tasks_client_request ON agent_tasks (conversation_id, client_request_id)
    WHERE client_request_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_agent_tasks_conversation ON agent_tasks (conversation_id, created_at);
CREATE INDEX IF NOT EXISTS idx_agent_tasks_owner ON agent_tasks (owner_user_id);
CREATE INDEX IF NOT EXISTS idx_agent_tasks_open ON agent_tasks (status, lease_until) WHERE status IN ('PENDING', 'PROCESSING');

-- 3. A savings goal ("save 20,000 within ten months") is its own decision type with its own required engine inputs.
ALTER TABLE decision_inputs DROP CONSTRAINT IF EXISTS decision_inputs_type_chk;
ALTER TABLE decision_inputs ADD CONSTRAINT decision_inputs_type_chk CHECK (decision_type IS NULL OR decision_type IN (
    'JOB_CHANGE', 'MAJOR_PURCHASE', 'EDUCATION', 'RELOCATION', 'BUSINESS', 'FINANCIAL_PLAN', 'TIME_MANAGEMENT', 'GENERAL', 'SAVINGS_GOAL'));

-- 4. Every analysis keeps the exact decision-input snapshot it ran on, and a repeated click (same client request id) is
--    answered with the analysis already made instead of a second one.
ALTER TABLE analysis_runs ADD COLUMN IF NOT EXISTS input_snapshot_json text;
ALTER TABLE analysis_runs ADD COLUMN IF NOT EXISTS client_request_id uuid;
CREATE UNIQUE INDEX IF NOT EXISTS uq_analysis_runs_client_request ON analysis_runs (owner_user_id, client_request_id)
    WHERE client_request_id IS NOT NULL;
