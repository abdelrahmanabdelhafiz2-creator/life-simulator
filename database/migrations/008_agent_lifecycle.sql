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
