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

/** A statement that disagrees with what is recorded and was not applied: it waits for the user to keep or accept it. */
@Entity
@Table(name = "decision_input_conflicts")
@Getter
@Setter
public class DecisionInputConflict {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "decision_input_id", nullable = false, updatable = false)
	private UUID decisionInputId;

	@Column(name = "owner_user_id", nullable = false, updatable = false)
	private UUID ownerUserId;

	@Column(name = "item_id", updatable = false)
	private UUID itemId;

	@Column(name = "item_label", length = 200, updatable = false)
	private String itemLabel;

	@Column(name = "field_key", nullable = false, length = 32, updatable = false)
	private String fieldKey;

	@Column(name = "current_text", length = 500, updatable = false)
	private String currentText;

	/** The proposed value as validated JSON (a field value), applied only if the user accepts it. */
	@Column(name = "proposed_json", nullable = false, updatable = false)
	private String proposedJson;

	@Column(name = "proposed_text", length = 500, updatable = false)
	private String proposedText;

	@Column(name = "reason", nullable = false, length = 300, updatable = false)
	private String reason;

	@Column(name = "source_message_id", updatable = false)
	private UUID sourceMessageId;

	@Column(name = "extraction_run_id", updatable = false)
	private UUID extractionRunId;

	/** OPEN, ACCEPTED or KEPT. */
	@Column(name = "status", nullable = false, length = 12)
	private String status = "OPEN";

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "resolved_at")
	private Instant resolvedAt;
}
