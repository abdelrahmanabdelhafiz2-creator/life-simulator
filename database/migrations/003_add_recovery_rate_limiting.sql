-- Migration: Add recovery rate limits table for persistent brute-force protection
-- Version: 3.0
-- Safe to run on an existing database after 002_complete_domain_features.sql.
-- Uses IF NOT EXISTS / conditional DDL so existing user data is preserved.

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
