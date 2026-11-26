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
import lombok.Getter;
import lombok.Setter;

/**
 * The structured-extraction step of one user message. There is at most one per message (unique message id), which is
 * what makes a retry idempotent: a run that is APPLIED or NO_CHANGE is never applied again.
 */
@Entity
@Table(name = "extraction_runs")
@Getter
@Setter
public class ExtractionRun {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "owner_user_id", nullable = false, updatable = false)
	private UUID ownerUserId;

	@Column(name = "conversation_id", nullable = false, updatable = false)
	private UUID conversationId;

	@Column(name = "message_id", nullable = false, updatable = false)
	private UUID messageId;

	/** PENDING, APPLIED, NO_CHANGE or FAILED. */
	@Column(name = "status", nullable = false, length = 12)
	private String status = "PENDING";

	@Column(name = "attempts", nullable = false)
	private int attempts;

	/** The sheet version the model was shown; values written after it are protected from this run. */
	@Column(name = "base_version", nullable = false)
	private long baseVersion;

	@Column(name = "prompt_version", nullable = false, length = 20)
	private String promptVersion;

	@Column(name = "provider_label", length = 200)
	private String providerLabel;

	@Column(name = "error_code", length = 40)
	private String errorCode;

	@Column(name = "error_message", length = 500)
	private String errorMessage;

	@Column(name = "result_json")
	private String resultJson;

	@Column(name = "changes_applied", nullable = false)
	private int changesApplied;

	@Column(name = "conflicts_opened", nullable = false)
	private int conflictsOpened;

	@Column(name = "rejected_count", nullable = false)
	private int rejectedCount;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	@Column(name = "applied_at")
	private Instant appliedAt;
}
