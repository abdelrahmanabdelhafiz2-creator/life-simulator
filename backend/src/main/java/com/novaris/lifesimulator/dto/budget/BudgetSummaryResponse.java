package com.novaris.lifesimulator.dto.budget;

import java.math.BigDecimal;
import java.util.List;

public record BudgetSummaryResponse(
		BigDecimal totalMonthlyIncome,
		BigDecimal totalMonthlyExpenses,
		BigDecimal remainingMonthlyBalance,
		long incomeEntriesCount,
		long expenseEntriesCount,
		BigDecimal savingsTarget,
		BigDecimal budgetUtilizationPercent,
		List<CategoryBreakdown> expenseCategories,
		List<CategoryBreakdown> incomeCategories,
		List<MonthlyTrendPoint> monthlyTrends) {

	public record CategoryBreakdown(String category, BigDecimal monthlyAmount, BigDecimal sharePercent) {
	}

	public record MonthlyTrendPoint(String period, BigDecimal income, BigDecimal expenses, BigDecimal balance) {
	}

	public BudgetSummaryResponse(BigDecimal totalMonthlyIncome, BigDecimal totalMonthlyExpenses,
			BigDecimal remainingMonthlyBalance, long incomeEntriesCount, long expenseEntriesCount) {
		this(totalMonthlyIncome, totalMonthlyExpenses, remainingMonthlyBalance, incomeEntriesCount, expenseEntriesCount,
				BigDecimal.ZERO, BigDecimal.ZERO, List.of(), List.of(), List.of());
	}
}
