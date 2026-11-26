package com.novaris.lifesimulator.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "recovery_rate_limits",
		uniqueConstraints = @UniqueConstraint(name = "recovery_rate_limits_identifier_unique", columnNames = {"identifier_hash"}))
public class RecoveryRateLimit {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "identifier_hash", nullable = false, length = 64)
	private String identifierHash;

	@Column(name = "failed_attempts", nullable = false)
	private int failedAttempts;

	@Column(name = "locked_until")
	private Instant lockedUntil;

	@Column(name = "first_attempt_at", nullable = false)
	private Instant firstAttemptAt;

	@Column(name = "last_attempt_at", nullable = false)
	private Instant lastAttemptAt;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	public RecoveryRateLimit() {
	}

	public RecoveryRateLimit(String identifierHash) {
		this.identifierHash = identifierHash;
		this.failedAttempts = 0;
		this.firstAttemptAt = Instant.now();
		this.lastAttemptAt = Instant.now();
	}

	public UUID getId() {
		return id;
	}

	public String getIdentifierHash() {
		return identifierHash;
	}

	public void setIdentifierHash(String identifierHash) {
		this.identifierHash = identifierHash;
	}

	public int getFailedAttempts() {
		return failedAttempts;
	}

	public void setFailedAttempts(int failedAttempts) {
		this.failedAttempts = failedAttempts;
	}

	public Instant getLockedUntil() {
		return lockedUntil;
	}

	public void setLockedUntil(Instant lockedUntil) {
		this.lockedUntil = lockedUntil;
	}

	public Instant getFirstAttemptAt() {
		return firstAttemptAt;
	}

	public void setFirstAttemptAt(Instant firstAttemptAt) {
		this.firstAttemptAt = firstAttemptAt;
	}

	public Instant getLastAttemptAt() {
		return lastAttemptAt;
	}

	public void setLastAttemptAt(Instant lastAttemptAt) {
		this.lastAttemptAt = lastAttemptAt;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}
}
