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
 * The header of a decision input sheet: the authoritative, structured record of one decision under discussion. There is
 * exactly one per conversation. {@code version} is the sheet's logical clock: every change increases it, every stored
 * value remembers the version it was written at, and a result that depends on the sheet remembers the version it read.
 * All writes happen under a row lock on this header, so two writers can never interleave.
 */
@Entity
@Table(name = "decision_inputs")
@Getter
@Setter
public class DecisionInput {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "owner_user_id", nullable = false, updatable = false)
	private UUID ownerUserId;

	@Column(name = "conversation_id", nullable = false, updatable = false)
	private UUID conversationId;

	@Column(name = "objective")
	private String objective;

	/** CONVERSATION, MANUAL or IMPORTED. */
	@Column(name = "objective_source", length = 16)
	private String objectiveSource;

	@Column(name = "objective_version")
	private Long objectiveVersion;

	@Column(name = "decision_type", length = 24)
	private String decisionType;

	/** ISO 4217 code of the currency the user used for the money figures of this sheet; null when the user never named one. */
	@Column(name = "currency_code", length = 3)
	private String currencyCode;

	@Column(name = "version", nullable = false)
	private long version;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}
