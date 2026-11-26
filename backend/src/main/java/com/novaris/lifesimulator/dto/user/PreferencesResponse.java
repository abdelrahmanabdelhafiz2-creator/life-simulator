package com.novaris.lifesimulator.dto.user;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** {@code currencyCode} is the ISO 4217 code of the account's amounts, or null when the user has not chosen one. */
public record PreferencesResponse(UUID userId, String theme, String language, boolean notificationsEnabled,
		BigDecimal weeklyCapacityHours, BigDecimal savingsTarget, Instant updatedAt, String currencyCode) {
}
