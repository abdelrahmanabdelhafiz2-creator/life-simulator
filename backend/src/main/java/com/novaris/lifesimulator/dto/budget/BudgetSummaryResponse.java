package com.novaris.lifesimulator.dto.budget;

import java.math.BigDecimal;

public record BudgetSummaryResponse(BigDecimal totalMonthlyIncome, BigDecimal totalMonthlyExpenses,
		BigDecimal remainingMonthlyBalance, long incomeEntriesCount, long expenseEntriesCount) {
}
