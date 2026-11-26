-- Migration: Add index on last_attempt_at for efficient rate-limit retention cleanup
-- Version: 4.0
-- Safe to run on an existing database after 003_add_recovery_rate_limiting.sql.

CREATE INDEX IF NOT EXISTS idx_recovery_rate_limits_last_attempt ON recovery_rate_limits (last_attempt_at);
