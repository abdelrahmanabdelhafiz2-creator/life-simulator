package com.novaris.lifesimulator.dto.conflict;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;

/**
 * Optional overrides for {@code POST /api/v1/conflicts/detect}. Every field may be omitted.
 * Values are exact decimals (numeric(6,2) for hours, numeric(12,2) for money); JSON numbers bind to
 * {@link BigDecimal} from their decimal text, so {@code 1000.10} stays {@code 1000.10}.
 */
public record ConflictDetectionRequest(
		@DecimalMin("0.00") @DecimalMax("9999.99") BigDecimal availableWeeklyHours,
		@DecimalMin("0.00") @DecimalMax("9999.99") BigDecimal goalRequiredHours,
		@DecimalMin("0.00") @DecimalMax("9999999999.99") BigDecimal monthlyIncome,
		@DecimalMin("0.00") @DecimalMax("9999999999.99") BigDecimal monthlyExpenses,
		@DecimalMin("0.00") @DecimalMax("9999999999.99") BigDecimal savingsTarget,
		LocalDate analysisDate) {
}
