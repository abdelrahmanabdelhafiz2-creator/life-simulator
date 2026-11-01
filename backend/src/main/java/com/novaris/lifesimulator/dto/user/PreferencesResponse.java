package com.novaris.lifesimulator.dto.user;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PreferencesResponse(UUID userId, String theme, String language, boolean notificationsEnabled,
		BigDecimal weeklyCapacityHours, BigDecimal savingsTarget, Instant updatedAt) {
}
