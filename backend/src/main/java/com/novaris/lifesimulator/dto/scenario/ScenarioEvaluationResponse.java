package com.novaris.lifesimulator.dto.scenario;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.novaris.lifesimulator.dto.conflict.ConflictResponse;

/**
 * Result of evaluating a scenario against the user's stored plan. Baseline and scenario are computed from the
 * same data snapshot. {@code scenarioId} and {@code scenarioName} are null for an unsaved (ad hoc) scenario.
 */
public record ScenarioEvaluationResponse(
		UUID scenarioId,
		String scenarioName,
		LocalDate analysisDate,
		Metrics baseline,
		Metrics scenario,
		Deltas deltas,
		List<ConflictResponse> baselineConflicts,
		List<ConflictResponse> scenarioConflicts,
		List<ConflictResponse> resolvedConflicts,
		List<ConflictResponse> addedConflicts,
		List<ScenarioIssue> issues) {

	/**
	 * {@code weeklyCapacityHours}, {@code committedWeeklyHours}, {@code highPriorityRequiredHours} and
	 * {@code activeGoalBudget} come from the stored plan and are identical in the baseline and scenario blocks
	 * (a scenario overrides only available hours, required hours, income, expenses and the savings target).
	 */
	public record Metrics(
			BigDecimal weeklyCapacityHours,
			BigDecimal committedWeeklyHours,
			BigDecimal availableWeeklyHours,
			BigDecimal requiredGoalHours,
			BigDecimal weeklyTimeBalance,
			BigDecimal highPriorityRequiredHours,
			BigDecimal monthlyIncome,
			BigDecimal monthlyExpenses,
			BigDecimal monthlyBalance,
			BigDecimal savingsTarget,
			BigDecimal savingsGap,
			BigDecimal activeGoalBudget,
			int conflictCount) {
	}

	public record Deltas(
			BigDecimal availableWeeklyHours,
			BigDecimal requiredGoalHours,
			BigDecimal weeklyTimeBalance,
			BigDecimal monthlyIncome,
			BigDecimal monthlyExpenses,
			BigDecimal monthlyBalance,
			BigDecimal savingsGap,
			int conflictCount) {
	}

	/**
	 * A logically contradictory or suspicious scenario input. Issues are warnings: the scenario is still
	 * evaluated, and the user decides what to do. {@code severity} is currently always {@code WARNING}.
	 */
	public record ScenarioIssue(String code, String severity, List<String> fields, String message) {
	}
}
