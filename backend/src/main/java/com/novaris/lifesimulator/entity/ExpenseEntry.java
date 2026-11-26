package com.novaris.lifesimulator.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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
@Table(name = "expense_entries")
public class ExpenseEntry {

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

	@Column(name = "amount", nullable = false, precision = 12, scale = 2)
	private BigDecimal amount;

	@Column(name = "frequency", nullable = false, length = 16)
	private String frequency;

	@Column(name = "category", nullable = false, length = 100)
	private String category;

	@Column(name = "entry_date", nullable = false)
	private LocalDate entryDate = LocalDate.now();

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	public ExpenseEntry() {
	}

	public ExpenseEntry(User owner, String title, BigDecimal amount, String frequency, String category) {
		this(owner, title, amount, frequency, category, LocalDate.now());
	}

	public ExpenseEntry(User owner, String title, BigDecimal amount, String frequency, String category, LocalDate entryDate) {
		this.owner = owner;
		this.title = title;
		this.amount = amount;
		this.frequency = frequency;
		this.category = category;
		this.entryDate = entryDate == null ? LocalDate.now() : entryDate;
	}

	public UUID getId() { return id; }
	public User getOwner() { return owner; }
	public void setOwner(User owner) { this.owner = owner; }
	public String getTitle() { return title; }
	public void setTitle(String title) { this.title = title; }
	public BigDecimal getAmount() { return amount; }
	public void setAmount(BigDecimal amount) { this.amount = amount; }
	public String getFrequency() { return frequency; }
	public void setFrequency(String frequency) { this.frequency = frequency; }
	public String getCategory() { return category; }
	public void setCategory(String category) { this.category = category; }
	public LocalDate getEntryDate() { return entryDate; }
	public void setEntryDate(LocalDate entryDate) { this.entryDate = entryDate == null ? LocalDate.now() : entryDate; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
}
