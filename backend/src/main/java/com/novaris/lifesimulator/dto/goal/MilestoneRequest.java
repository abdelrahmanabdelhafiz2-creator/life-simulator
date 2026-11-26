package com.novaris.lifesimulator.dto.goal;

import java.time.LocalDate;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record MilestoneRequest(
		@NotBlank @Size(max = 200) String title,
		LocalDate targetDate,
		Boolean completed,
		@Min(0) Integer sortOrder) {
}

