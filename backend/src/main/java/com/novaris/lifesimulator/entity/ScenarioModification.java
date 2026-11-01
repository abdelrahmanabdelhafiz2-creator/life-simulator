package com.novaris.lifesimulator.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "scenario_modifications", uniqueConstraints = @UniqueConstraint(
		name = "scenario_modifications_unique_field", columnNames = {"scenario_id", "field_name"}))
public class ScenarioModification {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "scenario_id", nullable = false)
	private WhatIfScenario scenario;

	@Column(name = "field_name", nullable = false, length = 40)
	private String fieldName;

	@Column(name = "numeric_value", nullable = false, precision = 12, scale = 2)
	private BigDecimal numericValue;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	public ScenarioModification() {
	}

	public UUID getId() { return id; }
	public WhatIfScenario getScenario() { return scenario; }
	public void setScenario(WhatIfScenario scenario) { this.scenario = scenario; }
	public String getFieldName() { return fieldName; }
	public void setFieldName(String fieldName) { this.fieldName = fieldName; }
	public BigDecimal getNumericValue() { return numericValue; }
	public void setNumericValue(BigDecimal numericValue) { this.numericValue = numericValue; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
}
