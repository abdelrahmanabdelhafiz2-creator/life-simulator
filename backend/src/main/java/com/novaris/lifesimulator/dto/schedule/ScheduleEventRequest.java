package com.novaris.lifesimulator.dto.schedule;

import java.time.LocalTime;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ScheduleEventRequest(
		@NotBlank @Size(max = 200) String title,
		@NotNull Short dayOfWeek,
		@NotNull LocalTime startTime,
		@NotNull Integer durationMinutes,
		@NotBlank String recurrence,
		@NotBlank String eventType,
		@NotBlank @Size(max = 100) String category) {
}
