package com.novaris.lifesimulator.entity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "what_if_scenarios", uniqueConstraints = @UniqueConstraint(
		name = "what_if_scenarios_owner_name_unique", columnNames = {"owner_user_id", "name"}))
public class WhatIfScenario {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "owner_user_id", nullable = false)
	private User owner;

	@Column(name = "name", nullable = false, length = 200)
	private String name;

	@OneToMany(fetch = FetchType.LAZY, mappedBy = "scenario")
	private List<ScenarioModification> modifications = new ArrayList<>();

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	public WhatIfScenario() {
	}

	public UUID getId() { return id; }
	public User getOwner() { return owner; }
	public void setOwner(User owner) { this.owner = owner; }
	public String getName() { return name; }
	public void setName(String name) { this.name = name; }
	public List<ScenarioModification> getModifications() { return modifications; }
	public void setModifications(List<ScenarioModification> modifications) { this.modifications = modifications; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }

	/**
	 * Marks the scenario row as modified so {@code @UpdateTimestamp} refreshes {@code updated_at}. Used when only the
	 * child modification rows changed, which otherwise leaves the parent row clean and its timestamp stale.
	 */
	public void touch() { this.updatedAt = Instant.now(); }
}
