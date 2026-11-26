package com.novaris.lifesimulator.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "schedule_events")
public class ScheduleEvent {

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

	@Column(name = "day_of_week", nullable = false)
	private Short dayOfWeek;

	@Column(name = "start_time", nullable = false)
	private LocalTime startTime;

	@Column(name = "duration_minutes", nullable = false)
	private Integer durationMinutes;

	@Column(name = "recurrence", nullable = false, length = 32)
	private String recurrence;

	@Column(name = "event_type", nullable = false, length = 16)
	private String eventType;

	@Column(name = "category", nullable = false, length = 100)
	private String category;

	@Column(name = "event_date")
	private LocalDate eventDate;

	@Column(name = "priority", nullable = false, length = 16)
	private String priority = "MEDIUM";

	@Column(name = "status", nullable = false, length = 24)
	private String status = "SCHEDULED";

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	public ScheduleEvent() {
	}

	public UUID getId() { return id; }
	public User getOwner() { return owner; }
	public void setOwner(User owner) { this.owner = owner; }
	public String getTitle() { return title; }
	public void setTitle(String title) { this.title = title; }
	public Short getDayOfWeek() { return dayOfWeek; }
	public void setDayOfWeek(Short dayOfWeek) { this.dayOfWeek = dayOfWeek; }
	public LocalTime getStartTime() { return startTime; }
	public void setStartTime(LocalTime startTime) { this.startTime = startTime; }
	public Integer getDurationMinutes() { return durationMinutes; }
	public void setDurationMinutes(Integer durationMinutes) { this.durationMinutes = durationMinutes; }
	public String getRecurrence() { return recurrence; }
	public void setRecurrence(String recurrence) { this.recurrence = recurrence; }
	public String getEventType() { return eventType; }
	public void setEventType(String eventType) { this.eventType = eventType; }
	public String getCategory() { return category; }
	public void setCategory(String category) { this.category = category; }
	public LocalDate getEventDate() { return eventDate; }
	public void setEventDate(LocalDate eventDate) { this.eventDate = eventDate; }
	public String getPriority() { return priority; }
	public void setPriority(String priority) { this.priority = priority; }
	public String getStatus() { return status; }
	public void setStatus(String status) { this.status = status; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
}
