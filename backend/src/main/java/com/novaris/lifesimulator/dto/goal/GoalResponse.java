package com.novaris.lifesimulator.dto.goal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record GoalResponse(
		UUID id,
		String title,
		String description,
		String category,
		String priority,
		LocalDate targetDate,
		BigDecimal requiredWeeklyHours,
		BigDecimal estimatedBudget,
		String status,
		BigDecimal progressPercent,
		List<MilestoneResponse> milestones,
		List<GoalDependencyResponse> dependencies,
		Instant createdAt,
		Instant updatedAt) {

	public GoalResponse(UUID id, String title, String description, String category, String priority,
			LocalDate targetDate, BigDecimal requiredWeeklyHours, BigDecimal estimatedBudget, String status,
			BigDecimal progressPercent, Instant createdAt, Instant updatedAt) {
		this(id, title, description, category, priority, targetDate, requiredWeeklyHours, estimatedBudget, status,
				progressPercent, List.of(), List.of(), createdAt, updatedAt);
	}
}
