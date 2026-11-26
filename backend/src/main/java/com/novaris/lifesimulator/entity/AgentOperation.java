package com.novaris.lifesimulator.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * A data change the Agent proposed from a conversation, with what happened to it. This is also the audit trail of
 * every Agent-made change: nothing reaches the plan tables except through a row here.
 */
@Entity
@Table(name = "agent_operations")
@Getter
@Setter
public class AgentOperation {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "owner_user_id", nullable = false, updatable = false)
	private UUID ownerUserId;

	@Column(name = "conversation_id", nullable = false, updatable = false)
	private UUID conversationId;

	@Column(name = "entity_id")
	private UUID entityId;

	@Column(name = "op_type", nullable = false, length = 40)
	private String opType;

	/** APPLIED, PENDING_CONFIRMATION, REJECTED, FAILED or SKIPPED_DUPLICATE. */
	@Column(name = "status", nullable = false, length = 24)
	private String status;

	/** CONFIRMED, ESTIMATE, PREFERENCE or ASSUMPTION. */
	@Column(name = "certainty", nullable = false, length = 16)
	private String certainty = "CONFIRMED";

	/** The validated operation as JSON text. */
	@Column(name = "payload", nullable = false)
	private String payload;

	@Column(name = "summary", length = 500)
	private String summary;

	/** Id of the record that was created or changed. */
	@Column(name = "result_ref", length = 100)
	private String resultRef;

	@Column(name = "message")
	private String message;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "resolved_at")
	private Instant resolvedAt;
}
