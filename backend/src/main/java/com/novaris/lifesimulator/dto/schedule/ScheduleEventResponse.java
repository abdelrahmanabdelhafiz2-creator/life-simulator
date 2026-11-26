package com.novaris.lifesimulator.dto.schedule;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

public record ScheduleEventResponse(
		UUID id,
		String title,
		Short dayOfWeek,
		LocalTime startTime,
		Integer durationMinutes,
		String recurrence,
		String eventType,
		String category,
		LocalDate eventDate,
		String priority,
		String status,
		Instant createdAt,
		Instant updatedAt) {
}
