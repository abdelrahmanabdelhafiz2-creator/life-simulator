package com.novaris.lifesimulator.service.simulation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic evaluation of a savings goal: "save {@code target} within {@code months}, starting from {@code start},
 * with this monthly income and these monthly expenses". Exact {@link BigDecimal} arithmetic, scale 2, HALF_UP. No
 * interest, inflation or raises are assumed; every rule is stated in {@link Result#rules()}.
 *
 * <ul>
 * <li>monthly surplus = income - expenses</li>
 * <li>remaining = max(0, target - start)</li>
 * <li>required per month = remaining / months</li>
 * <li>projected savings at the deadline = start + surplus x months</li>
 * <li>gap at the deadline = projected - target (negative: shortfall)</li>
 * <li>months needed = ceiling(remaining / surplus) when the surplus is positive; 0 when nothing remains; none otherwise</li>
 * <li>feasible = surplus >= required per month</li>
 * </ul>
 */
public final class SavingsGoalEvaluator {

	public static final String VERSION = "1.0.0";

	public record MonthPoint(int month, BigDecimal savings) {
	}

	public record Result(String version, BigDecimal target, int months, BigDecimal startingSavings, BigDecimal monthlyIncome,
			BigDecimal monthlyExpenses, BigDecimal monthlySurplus, BigDecimal remainingToSave, BigDecimal requiredMonthlySaving,
			BigDecimal projectedSavingsAtDeadline, BigDecimal gapAtDeadline, Integer monthsNeeded, boolean feasible, boolean alreadyReached,
			BigDecimal surplusShareRequiredPercent, List<MonthPoint> path, List<String> rules) {
	}

	private SavingsGoalEvaluator() {
	}

	public static Result evaluate(BigDecimal target, int months, BigDecimal start, BigDecimal income, BigDecimal expenses) {
		if (target == null || start == null || income == null || expenses == null) {
			throw new IllegalArgumentException("A savings evaluation needs the target, the starting savings, the income and the expenses.");
		}
		if (months < 1 || months > TrajectoryProjector.MAX_MONTHS) {
			throw new IllegalArgumentException("The months must be between 1 and " + TrajectoryProjector.MAX_MONTHS + ".");
		}
		BigDecimal t = s2(target);
		BigDecimal st = s2(start);
		BigDecimal surplus = s2(income.subtract(expenses));
		BigDecimal remaining = t.subtract(st).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
		BigDecimal m = BigDecimal.valueOf(months);
		BigDecimal required = remaining.divide(m, 2, RoundingMode.HALF_UP);
		BigDecimal projected = s2(st.add(surplus.multiply(m)));
		BigDecimal gap = s2(projected.subtract(t));
		boolean reached = remaining.signum() == 0;
		Integer needed;
		if (reached) {
			needed = 0;
		}
		else if (surplus.signum() > 0) {
			needed = remaining.divide(surplus, 0, RoundingMode.CEILING).intValueExact();
		}
		else {
			needed = null;
		}
		boolean feasible = reached || surplus.compareTo(required) >= 0;
		BigDecimal share = surplus.signum() > 0 ? required.multiply(BigDecimal.valueOf(100)).divide(surplus, 2, RoundingMode.HALF_UP) : null;
		List<MonthPoint> path = new ArrayList<>();
		BigDecimal running = st;
		path.add(new MonthPoint(0, running));
		for (int i = 1; i <= months; i++) {
			running = s2(running.add(surplus));
			path.add(new MonthPoint(i, running));
		}
		List<String> rules = List.of(
				"Monthly surplus = monthly income - monthly expenses.",
				"Remaining to save = amount to save - savings you have now (never below 0).",
				"Required per month = remaining / months, rounded to 2 decimals (half up).",
				"Projected savings = savings now + monthly surplus x months; no interest, inflation or raises are assumed.",
				"Months needed = remaining / monthly surplus, rounded up to a whole month; none when the surplus is not positive.");
		return new Result(VERSION, t, months, st, s2(income), s2(expenses), surplus, remaining, required, projected, gap, needed, feasible,
				reached, share, List.copyOf(path), rules);
	}

	private static BigDecimal s2(BigDecimal v) {
		return v.setScale(2, RoundingMode.HALF_UP);
	}
}
