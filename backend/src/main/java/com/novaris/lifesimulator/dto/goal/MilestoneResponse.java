package com.novaris.lifesimulator.dto.goal;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record MilestoneResponse(
		UUID id,
		UUID goalId,
		String title,
		LocalDate targetDate,
		boolean completed,
		int sortOrder,
		Instant createdAt,
		Instant updatedAt) {
}

