package com.novaris.lifesimulator.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "goal_dependencies",
		uniqueConstraints = @UniqueConstraint(name = "goal_dependencies_unique_pair", columnNames = {"goal_id", "depends_on_goal_id"}))
public class GoalDependency {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "goal_id", nullable = false)
	private LifeGoal goal;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "depends_on_goal_id", nullable = false)
	private LifeGoal dependsOnGoal;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	public GoalDependency() {
	}

	public UUID getId() { return id; }
	public LifeGoal getGoal() { return goal; }
	public void setGoal(LifeGoal goal) { this.goal = goal; }
	public LifeGoal getDependsOnGoal() { return dependsOnGoal; }
	public void setDependsOnGoal(LifeGoal dependsOnGoal) { this.dependsOnGoal = dependsOnGoal; }
	public Instant getCreatedAt() { return createdAt; }
}

