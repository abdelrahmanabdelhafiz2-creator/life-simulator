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
 * One durable AI task: the answer to one user message (kind TURN). Status PENDING (queued), PROCESSING (a worker holds it
 * until {@code leaseUntil}), COMPLETED (reply stored, decision input updated exactly once) or FAILED (nothing applied; it
 * can be retried). The user message itself is stored before the task exists, so a failure never loses what was written.
 */
@Entity
@Table(name = "agent_tasks")
@Getter
@Setter
public class AgentTask {

	public static final String PENDING = "PENDING";
	public static final String PROCESSING = "PROCESSING";
	public static final String COMPLETED = "COMPLETED";
	public static final String FAILED = "FAILED";

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "owner_user_id", nullable = false, updatable = false)
	private UUID ownerUserId;

	@Column(name = "conversation_id", nullable = false, updatable = false)
	private UUID conversationId;

	@Column(name = "user_message_id", nullable = false, updatable = false)
	private UUID userMessageId;

	@Column(name = "assistant_message_id")
	private UUID assistantMessageId;

	@Column(name = "kind", nullable = false, length = 16)
	private String kind = "TURN";

	@Column(name = "status", nullable = false, length = 12)
	private String status = PENDING;

	@Column(name = "client_request_id")
	private UUID clientRequestId;

	@Column(name = "attempts", nullable = false)
	private int attempts;

	@Column(name = "prompt_version", nullable = false, length = 20)
	private String promptVersion;

	/** FULL when the complete Master Prompt was sent (the first turn of a conversation), COMPACT for the core layer. */
	@Column(name = "prompt_layer", length = 8)
	private String promptLayer;

	@Column(name = "provider_label", length = 200)
	private String providerLabel;

	/** The validated structured answer of the model (the coordinated response), kept for audit and for the next prompt. */
	@Column(name = "response_json", columnDefinition = "text")
	private String responseJson;

	@Column(name = "error_status")
	private Integer errorStatus;

	@Column(name = "error_code", length = 40)
	private String errorCode;

	@Column(name = "error_message", length = 500)
	private String errorMessage;

	@Column(name = "lease_until")
	private Instant leaseUntil;

	@Column(name = "started_at")
	private Instant startedAt;

	@Column(name = "completed_at")
	private Instant completedAt;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}
