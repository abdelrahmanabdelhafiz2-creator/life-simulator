package com.novaris.lifesimulator.dto.goal;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record GoalDependencyResponse(
		UUID id,
		UUID goalId,
		UUID dependsOnGoalId,
		String dependsOnTitle,
		String dependsOnStatus,
		LocalDate dependsOnTargetDate,
		Instant createdAt) {
}

