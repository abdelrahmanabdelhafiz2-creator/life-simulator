package com.novaris.lifesimulator.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * One typed value of a decision sheet (item == null) or of one of its items. The value columns are null unless
 * {@code state} is KNOWN, so an unknown value is never a zero; an explicit zero is KNOWN with {@code numValue} 0.
 */
@Entity
@Table(name = "decision_input_values")
@Getter
@Setter
public class DecisionInputValue {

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

	@Column(name = "field_key", nullable = false, length = 32, updatable = false)
	private String fieldKey;

	/** KNOWN, UNKNOWN or NOT_APPLICABLE. */
	@Column(name = "state", nullable = false, length = 16)
	private String state;

	@Column(name = "num_value", precision = 18, scale = 4)
	private BigDecimal numValue;

	@Column(name = "text_value")
	private String textValue;

	@Column(name = "date_value")
	private LocalDate dateValue;

	/** CONFIRMED or ESTIMATE for a KNOWN value (ASSUMPTION exists for imported defaults only); null otherwise. */
	@Column(name = "certainty", length = 16)
	private String certainty;

	/** CONVERSATION, MANUAL or IMPORTED. */
	@Column(name = "source", nullable = false, length = 16)
	private String source;

	@Column(name = "source_message_id")
	private UUID sourceMessageId;

	@Column(name = "evidence", length = 500)
	private String evidence;

	/** The sheet version at which this value was last written. */
	@Column(name = "written_version", nullable = false)
	private long writtenVersion;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt = Instant.now();
}
