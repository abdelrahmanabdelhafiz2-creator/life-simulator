package com.novaris.lifesimulator.dto.scenario;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * Body of {@code POST /api/v1/scenarios/evaluate}. Everything is optional: an empty body evaluates the
 * stored plan only (baseline). Allowed keys are AVAILABLE_WEEKLY_HOURS, REQUIRED_GOAL_HOURS, MONTHLY_INCOME,
 * MONTHLY_EXPENSES and SAVINGS_TARGET; unknown keys are rejected by the service with INVALID_SCENARIO_FIELD.
 * Values with more than two decimals are rounded half-up to two decimals, as for saved scenario values.
 */
public record ScenarioEvaluationRequest(
		Map<String, @NotNull @DecimalMin("0.00") @DecimalMax("9999999999.99") BigDecimal> modifications,
		LocalDate analysisDate) {
}
