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
