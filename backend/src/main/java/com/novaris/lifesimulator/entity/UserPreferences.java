package com.novaris.lifesimulator.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UpdateTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "user_preferences")
public class UserPreferences {

	@Id
	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	@OneToOne(fetch = FetchType.LAZY, optional = false)
	@MapsId
	@JoinColumn(name = "user_id", nullable = false)
	private User user;

	@Column(name = "theme", nullable = false, length = 16)
	private String theme;

	@Column(name = "language", nullable = false, length = 32)
	private String language;

	@Column(name = "notifications_enabled", nullable = false)
	private boolean notificationsEnabled;

	@Column(name = "weekly_capacity_hours", nullable = false, precision = 6, scale = 2)
	private BigDecimal weeklyCapacityHours;

	@Column(name = "savings_target", nullable = false, precision = 12, scale = 2)
	private BigDecimal savingsTarget;

	/** ISO 4217 code of the account's amounts; null when the user has not chosen one. A label only, never a conversion. */
	@Column(name = "currency_code", length = 3)
	private String currencyCode;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected UserPreferences() {
	}

	public UserPreferences(User user, String theme, String language, boolean notificationsEnabled,
			BigDecimal weeklyCapacityHours, BigDecimal savingsTarget) {
		this.user = user;
		this.theme = theme;
		this.language = language;
		this.notificationsEnabled = notificationsEnabled;
		this.weeklyCapacityHours = weeklyCapacityHours;
		this.savingsTarget = savingsTarget;
	}

	public UUID getUserId() {
		return userId;
	}

	public User getUser() {
		return user;
	}

	public void setUser(User user) {
		this.user = user;
	}

	public String getTheme() {
		return theme;
	}

	public void setTheme(String theme) {
		this.theme = theme;
	}

	public String getLanguage() {
		return language;
	}

	public void setLanguage(String language) {
		this.language = language;
	}

	public boolean isNotificationsEnabled() {
		return notificationsEnabled;
	}

	public void setNotificationsEnabled(boolean notificationsEnabled) {
		this.notificationsEnabled = notificationsEnabled;
	}

	public BigDecimal getWeeklyCapacityHours() {
		return weeklyCapacityHours;
	}

	public void setWeeklyCapacityHours(BigDecimal weeklyCapacityHours) {
		this.weeklyCapacityHours = weeklyCapacityHours;
	}

	public BigDecimal getSavingsTarget() {
		return savingsTarget;
	}

	public void setSavingsTarget(BigDecimal savingsTarget) {
		this.savingsTarget = savingsTarget;
	}

	public String getCurrencyCode() {
		return currencyCode;
	}

	public void setCurrencyCode(String currencyCode) {
		this.currencyCode = currencyCode;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}
}
