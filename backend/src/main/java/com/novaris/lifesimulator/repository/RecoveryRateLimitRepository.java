package com.novaris.lifesimulator.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

import com.novaris.lifesimulator.entity.RecoveryRateLimit;

public interface RecoveryRateLimitRepository extends JpaRepository<RecoveryRateLimit, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from RecoveryRateLimit r where r.identifierHash = :identifierHash")
	Optional<RecoveryRateLimit> findByIdentifierHashForUpdate(@Param("identifierHash") String identifierHash);

	Optional<RecoveryRateLimit> findByIdentifierHash(String identifierHash);

	/**
	 * Atomically guarantees that a row for the given identifier_hash exists.
	 * Uses PostgreSQL ON CONFLICT DO NOTHING to eliminate first-insert concurrency race conditions.
	 */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query(nativeQuery = true, value = """
			INSERT INTO recovery_rate_limits (id, identifier_hash, failed_attempts, locked_until, first_attempt_at, last_attempt_at, created_at, updated_at)
			VALUES (gen_random_uuid(), :identifierHash, 0, NULL, :now, :now, :now, :now)
			ON CONFLICT (identifier_hash) DO NOTHING
			""")
	void ensureRecordExists(@Param("identifierHash") String identifierHash, @Param("now") Instant now);

	/**
	 * Purges expired rate limit metadata where neither an active cooldown nor a recent attempt window is active.
	 * Only safe, expired rate-limit records are removed; user account data is never affected.
	 */
	@Modifying
	@Query("DELETE FROM RecoveryRateLimit r WHERE (r.lockedUntil IS NULL OR r.lockedUntil < :cutoff) AND r.lastAttemptAt < :cutoff")
	int deleteExpiredRecords(@Param("cutoff") Instant cutoff);
}
