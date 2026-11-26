package com.novaris.lifesimulator.entity;

import java.math.BigDecimal;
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

/** What actually happened for one metric of a decided decision, next to what the analysis had planned. */
@Entity
@Table(name = "decision_outcomes")
@Getter
@Setter
public class DecisionOutcome {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "decision_id", nullable = false, updatable = false)
	private UUID decisionId;

	@Column(name = "owner_user_id", nullable = false, updatable = false)
	private UUID ownerUserId;

	@Column(name = "metric", nullable = false, length = 32)
	private String metric;

	@Column(name = "planned", precision = 14, scale = 2)
	private BigDecimal planned;

	@Column(name = "actual", nullable = false, precision = 14, scale = 2)
	private BigDecimal actual;

	@Column(name = "note")
	private String note;

	@Column(name = "recorded_at", nullable = false)
	private Instant recordedAt;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;
}
