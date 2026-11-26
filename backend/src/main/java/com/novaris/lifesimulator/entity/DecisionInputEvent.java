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

/** An append-only history entry: one change to a decision sheet. */
@Entity
@Table(name = "decision_input_events")
@Getter
@Setter
public class DecisionInputEvent {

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

	@Column(name = "field_key", length = 32, updatable = false)
	private String fieldKey;

	@Column(name = "action", nullable = false, length = 24, updatable = false)
	private String action;

	@Column(name = "old_text", length = 500, updatable = false)
	private String oldText;

	@Column(name = "new_text", length = 500, updatable = false)
	private String newText;

	@Column(name = "source", nullable = false, length = 16, updatable = false)
	private String source;

	@Column(name = "source_message_id", updatable = false)
	private UUID sourceMessageId;

	@Column(name = "extraction_run_id", updatable = false)
	private UUID extractionRunId;

	@Column(name = "sheet_version", nullable = false, updatable = false)
	private long sheetVersion;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;
}
