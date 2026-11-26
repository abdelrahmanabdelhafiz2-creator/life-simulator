package com.novaris.lifesimulator.dto.goal;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record GoalRequest(
		@NotBlank @Size(max = 200) String title,
		@Size(max = 10000) String description,
		@NotBlank @Size(max = 100) String category,
		@NotBlank String priority,
		@NotNull LocalDate targetDate,
		@NotNull @DecimalMin("0.00") @DecimalMax("168.00") BigDecimal requiredWeeklyHours,
		@NotNull @DecimalMin("0.00") @DecimalMax("9999999999.99") BigDecimal estimatedBudget,
		@NotBlank String status,
		@NotNull @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal progressPercent) {
}
