package com.novaris.lifesimulator.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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
 * One data point of a {@link PlanningEntity}. {@code kind} decides which columns apply:
 * <ul>
 * <li>OBJECTIVE: hours (weekly effort), amount (one-time cost), priority, status, targetDate, progressPercent,
 * dependsOnItemId</li>
 * <li>COMMITMENT: hours (weekly effort already spoken for)</li>
 * <li>CAPACITY: hours (weekly capacity)</li>
 * <li>INFLOW / OUTFLOW: amount (per month)</li>
 * <li>RESERVE: amount (the monthly reserve or savings target)</li>
 * <li>RISK: probability (0..1, only when someone supplied it), amount (monthly money impact), hours (weekly impact)</li>
 * </ul>
 * {@code certainty} records whether a value is a confirmed fact, an estimate, a preference or an assumption.
 */
@Entity
@Table(name = "entity_items")
@Getter
@Setter
public class EntityItem {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "entity_id", nullable = false, updatable = false)
	private UUID entityId;

	@Column(name = "owner_user_id", nullable = false, updatable = false)
	private UUID ownerUserId;

	@Column(name = "kind", nullable = false, length = 16)
	private String kind;

	@Column(name = "name", nullable = false, length = 200)
	private String name;

	@Column(name = "amount", precision = 14, scale = 2)
	private BigDecimal amount;

	@Column(name = "hours", precision = 10, scale = 2)
	private BigDecimal hours;

	@Column(name = "priority", length = 8)
	private String priority;

	@Column(name = "status", length = 16)
	private String status;

	@Column(name = "target_date")
	private LocalDate targetDate;

	@Column(name = "progress_percent", precision = 5, scale = 2)
	private BigDecimal progressPercent;

	@Column(name = "probability", precision = 5, scale = 4)
	private BigDecimal probability;

	@Column(name = "depends_on_item_id")
	private UUID dependsOnItemId;

	@Column(name = "certainty", nullable = false, length = 16)
	private String certainty = "CONFIRMED";

	@Column(name = "notes")
	private String notes;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}
