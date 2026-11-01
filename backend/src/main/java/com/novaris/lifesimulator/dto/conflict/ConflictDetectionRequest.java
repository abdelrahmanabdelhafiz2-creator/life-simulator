package com.novaris.lifesimulator.dto.conflict;

import java.time.LocalDate;

public record ConflictDetectionRequest(
		Integer availableWeeklyHours,
		Integer goalRequiredHours,
		Float monthlyIncome,
		Float monthlyExpenses,
		Float savingsTarget,
		LocalDate analysisDate) {
}