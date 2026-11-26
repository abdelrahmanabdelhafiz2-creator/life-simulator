package com.novaris.lifesimulator.dto.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Companies and digital platforms the user plans for, and their data points (see {@code EntityItem}). */
public final class EntityDtos {

	private EntityDtos() {
	}

	public record EntityRequest(
			@NotBlank @Size(max = 200) String name,
			@NotBlank @Size(max = 16) String entityType,
			@Size(max = 2000) String description) {
	}

	public record EntityResponse(UUID id, String entityType, String name, String description, long itemCount, Instant createdAt,
			Instant updatedAt) {
	}

	/**
	 * Which fields matter depends on {@code kind}: OBJECTIVE (hours, amount = one-time cost, priority, status,
	 * targetDate, progressPercent, dependsOnItemId), COMMITMENT and CAPACITY (hours per week), INFLOW, OUTFLOW and
	 * RESERVE (amount per month), RISK (probability between 0 and 1 if known, amount per month, hours per week).
	 * Fields that do not apply to the kind are ignored.
	 */
	public record ItemRequest(
			@NotBlank @Size(max = 16) String kind,
			@NotBlank @Size(max = 200) String name,
			@DecimalMin("0.00") @DecimalMax("999999999999.99") BigDecimal amount,
			@DecimalMin("0.00") @DecimalMax("10000000.00") BigDecimal hours,
			@Size(max = 8) String priority,
			@Size(max = 16) String status,
			LocalDate targetDate,
			@DecimalMin("0.00") @DecimalMax("100.00") BigDecimal progressPercent,
			@DecimalMin("0.0000") @DecimalMax("1.0000") BigDecimal probability,
			UUID dependsOnItemId,
			@Size(max = 16) String certainty,
			@Size(max = 2000) String notes) {
	}

	public record ItemResponse(
			UUID id,
			UUID entityId,
			String kind,
			String name,
			BigDecimal amount,
			BigDecimal hours,
			String priority,
			String status,
			LocalDate targetDate,
			BigDecimal progressPercent,
			BigDecimal probability,
			UUID dependsOnItemId,
			String certainty,
			String notes,
			Instant createdAt,
			Instant updatedAt) {
	}
}
