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
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "life_goals")
public class LifeGoal {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "owner_user_id", nullable = false)
	private User owner;

	@Column(name = "title", nullable = false, length = 200)
	private String title;

	@Column(name = "description")
	private String description;

	@Column(name = "category", nullable = false, length = 100)
	private String category;

	@Column(name = "priority", nullable = false, length = 16)
	private String priority;

	@Column(name = "target_date", nullable = false)
	private LocalDate targetDate;

	@Column(name = "required_weekly_hours", nullable = false, precision = 6, scale = 2)
	private BigDecimal requiredWeeklyHours;

	@Column(name = "estimated_budget", nullable = false, precision = 12, scale = 2)
	private BigDecimal estimatedBudget;

	@Column(name = "status", nullable = false, length = 32)
	private String status;

	@Column(name = "progress_percent", nullable = false, precision = 5, scale = 2)
	private BigDecimal progressPercent;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	public LifeGoal() {
	}

	public UUID getId() { return id; }
	public User getOwner() { return owner; }
	public void setOwner(User owner) { this.owner = owner; }
	public String getTitle() { return title; }
	public void setTitle(String title) { this.title = title; }
	public String getDescription() { return description; }
	public void setDescription(String description) { this.description = description; }
	public String getCategory() { return category; }
	public void setCategory(String category) { this.category = category; }
	public String getPriority() { return priority; }
	public void setPriority(String priority) { this.priority = priority; }
	public LocalDate getTargetDate() { return targetDate; }
	public void setTargetDate(LocalDate targetDate) { this.targetDate = targetDate; }
	public BigDecimal getRequiredWeeklyHours() { return requiredWeeklyHours; }
	public void setRequiredWeeklyHours(BigDecimal requiredWeeklyHours) { this.requiredWeeklyHours = requiredWeeklyHours; }
	public BigDecimal getEstimatedBudget() { return estimatedBudget; }
	public void setEstimatedBudget(BigDecimal estimatedBudget) { this.estimatedBudget = estimatedBudget; }
	public String getStatus() { return status; }
	public void setStatus(String status) { this.status = status; }
	public BigDecimal getProgressPercent() { return progressPercent; }
	public void setProgressPercent(BigDecimal progressPercent) { this.progressPercent = progressPercent; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
}
