package com.novaris.lifesimulator.dto.goal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.util.UUID;

public record GoalResponse(UUID id, String title, String description, String category, String priority,
		LocalDate targetDate, BigDecimal requiredWeeklyHours, BigDecimal estimatedBudget, String status,
		BigDecimal progressPercent, Instant createdAt, Instant updatedAt) {
}
