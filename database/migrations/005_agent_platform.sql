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
