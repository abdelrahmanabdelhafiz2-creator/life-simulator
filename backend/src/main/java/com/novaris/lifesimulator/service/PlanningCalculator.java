package com.novaris.lifesimulator.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import com.novaris.lifesimulator.entity.GoalDependency;
import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.entity.ScheduleEvent;

/**
 * Canonical, side-effect-free planning formulas shared by conflict detection, scenario evaluation and
 * the assistant. All values are {@link BigDecimal}; published values use scale 2 with
 * {@link RoundingMode#HALF_UP}. No {@code float}, {@code double} or integer truncation is used for business
 * values, so every caller sees the same number for the same stored data.
 *
 * <p>Money conversion (weekly to monthly, 52/12) stays in {@link BudgetService}, which is the
 * authoritative source for monthly income and expenses. This class only combines those totals.
 *
 * <p>Definitions (see {@code .kiro/specs/shared-calculation-engine-implementation-spec.md}, section 5.4):
 * <ul>
 * <li>committed = sum over events that are not CANCELLED of minutes/60 x recurrence factor
 * (WEEKLY 1, BIWEEKLY 1/2, MONTHLY 12/52, ONCE 0, null or unknown 1)</li>
 * <li>available = max(0, capacity - committed)</li>
 * <li>required = sum of hours of goals whose status is not COMPLETED (ON_HOLD counts)</li>
 * <li>high-priority required = the same sum restricted to priority HIGH, so it is always &lt;= required</li>
 * <li>balance = available - required; TIME_DEFICIT exactly when required &gt; available</li>
 * <li>active goal budget = sum of estimated budgets of PLANNING and IN_PROGRESS goals</li>
 * </ul>
 */
public final class PlanningCalculator {

	/** 12/52 at scale 10, the weekly share of one monthly occurrence. */
	public static final BigDecimal MONTHLY_EVENT_FACTOR =
			BigDecimal.valueOf(12).divide(BigDecimal.valueOf(52), 10, RoundingMode.HALF_UP);

	/** A week has 168 hours; no available-time value can exceed it. */
	public static final BigDecimal MAX_WEEKLY_HOURS = new BigDecimal("168.00");
	/** Largest value that fits a numeric(6,2) hours column. */
	public static final BigDecimal MAX_HOURS_VALUE = new BigDecimal("9999.99");
	/** Largest value that fits a numeric(12,2) money column. */
	public static final BigDecimal MAX_AMOUNT_VALUE = new BigDecimal("9999999999.99");

	private static final BigDecimal SIXTY = BigDecimal.valueOf(60);
	private static final BigDecimal HALF = new BigDecimal("0.5");

	private PlanningCalculator() {
	}

	/** The five values a scenario may override, plus the figures derived from them. */
	public record Inputs(
			BigDecimal availableWeeklyHours,
			BigDecimal requiredGoalHours,
			BigDecimal monthlyIncome,
			BigDecimal monthlyExpenses,
			BigDecimal savingsTarget) {

		public Inputs {
			availableWeeklyHours = scale2(availableWeeklyHours);
			requiredGoalHours = scale2(requiredGoalHours);
			monthlyIncome = scale2(monthlyIncome);
			monthlyExpenses = scale2(monthlyExpenses);
			savingsTarget = scale2(savingsTarget);
		}

		/** Returns a copy where every non-null argument replaces the corresponding value. */
		public Inputs withOverrides(BigDecimal available, BigDecimal required, BigDecimal income,
				BigDecimal expenses, BigDecimal savings) {
			return new Inputs(
					available != null ? available : availableWeeklyHours,
					required != null ? required : requiredGoalHours,
					income != null ? income : monthlyIncome,
					expenses != null ? expenses : monthlyExpenses,
					savings != null ? savings : savingsTarget);
		}

		public BigDecimal weeklyTimeBalance() {
			return PlanningCalculator.weeklyTimeBalance(availableWeeklyHours, requiredGoalHours);
		}

		public BigDecimal monthlyBalance() {
			return PlanningCalculator.monthlyBalance(monthlyIncome, monthlyExpenses);
		}

		public BigDecimal savingsGap() {
			return PlanningCalculator.savingsGap(monthlyBalance(), savingsTarget);
		}
	}

	/**
	 * One consistent read of everything the planning rules need. Baseline and scenario results are both
	 * computed from the same snapshot, so they cannot disagree because data changed between two reads.
	 */
	public record Snapshot(
			List<ScheduleEvent> events,
			List<LifeGoal> goals,
			List<GoalDependency> dependencies,
			BigDecimal weeklyCapacityHours,
			BigDecimal monthlyIncome,
			BigDecimal monthlyExpenses,
			BigDecimal savingsTarget) {

		public Snapshot {
			events = events == null ? List.of() : List.copyOf(events);
			goals = goals == null ? List.of() : List.copyOf(goals);
			dependencies = dependencies == null ? List.of() : List.copyOf(dependencies);
			weeklyCapacityHours = scale2(weeklyCapacityHours);
			monthlyIncome = scale2(monthlyIncome);
			monthlyExpenses = scale2(monthlyExpenses);
			savingsTarget = scale2(savingsTarget);
		}

		public BigDecimal committedWeeklyHours() {
			return PlanningCalculator.committedWeeklyHours(events);
		}

		public BigDecimal availableWeeklyHours() {
			return PlanningCalculator.availableWeeklyHours(weeklyCapacityHours, committedWeeklyHours());
		}

		public BigDecimal requiredGoalHours() {
			return PlanningCalculator.requiredWeeklyHours(goals);
		}

		public BigDecimal highPriorityRequiredHours() {
			return PlanningCalculator.highPriorityRequiredHours(goals);
		}

		public int activeHighPriorityGoalCount() {
			return PlanningCalculator.activeHighPriorityGoalCount(goals);
		}

		public BigDecimal activeGoalBudget() {
			return PlanningCalculator.activeGoalBudget(goals);
		}

		/** The stored plan, with nothing overridden. */
		public Inputs baselineInputs() {
			return new Inputs(availableWeeklyHours(), requiredGoalHours(), monthlyIncome, monthlyExpenses, savingsTarget);
		}
	}

	/* ---------- time ---------- */

	public static BigDecimal recurrenceFactor(String recurrence) {
		if (recurrence == null) {
			return BigDecimal.ONE;
		}
		return switch (recurrence) {
			case "WEEKLY" -> BigDecimal.ONE;
			case "BIWEEKLY" -> HALF;
			case "MONTHLY" -> MONTHLY_EVENT_FACTOR;
			case "ONCE" -> BigDecimal.ZERO;
			default -> BigDecimal.ONE;
		};
	}

	/** Minutes per week one event occupies on average; CANCELLED events occupy none. */
	public static BigDecimal weeklyMinutes(ScheduleEvent event) {
		if (event == null || "CANCELLED".equals(event.getStatus())) {
			return BigDecimal.ZERO;
		}
		int minutes = event.getDurationMinutes() == null ? 0 : event.getDurationMinutes();
		return BigDecimal.valueOf(minutes).multiply(recurrenceFactor(event.getRecurrence()));
	}

	/** Committed weekly hours, rounded once at the end (not per event). */
	public static BigDecimal committedWeeklyHours(List<ScheduleEvent> events) {
		BigDecimal minutes = BigDecimal.ZERO;
		if (events != null) {
			for (ScheduleEvent event : events) {
				minutes = minutes.add(weeklyMinutes(event));
			}
		}
		return hoursFromMinutes(minutes);
	}

	/** Exact minutes to hours, rounded once to two decimals. Shared by the universal simulation engine. */
	public static BigDecimal hoursFromMinutes(BigDecimal minutes) {
		return nz(minutes).divide(SIXTY, 2, RoundingMode.HALF_UP);
	}

	/** An objective, goal or initiative counts as active unless it is COMPLETED (ON_HOLD still counts). */
	public static boolean isActiveStatus(String status) {
		return !"COMPLETED".equals(status);
	}

	/** Only PLANNING and IN_PROGRESS items are funded by the plan's money. */
	public static boolean countsTowardBudgetStatus(String status) {
		return "PLANNING".equals(status) || "IN_PROGRESS".equals(status);
	}

	public static BigDecimal availableWeeklyHours(BigDecimal capacity, BigDecimal committed) {
		return scale2(nz(capacity).subtract(nz(committed)).max(BigDecimal.ZERO));
	}

	public static boolean isActiveGoal(LifeGoal goal) {
		return goal != null && isActiveStatus(goal.getStatus());
	}

	/** Active means not COMPLETED, so ON_HOLD HIGH goals are included (consistent with required hours). */
	public static boolean isActiveHighPriorityGoal(LifeGoal goal) {
		return isActiveGoal(goal) && "HIGH".equals(goal.getPriority());
	}

	public static boolean countsTowardGoalBudget(LifeGoal goal) {
		return goal != null && countsTowardBudgetStatus(goal.getStatus());
	}

	public static BigDecimal requiredWeeklyHours(List<LifeGoal> goals) {
		return sumHours(goals, false);
	}

	public static BigDecimal highPriorityRequiredHours(List<LifeGoal> goals) {
		return sumHours(goals, true);
	}

	public static int activeHighPriorityGoalCount(List<LifeGoal> goals) {
		if (goals == null) {
			return 0;
		}
		return (int) goals.stream().filter(PlanningCalculator::isActiveHighPriorityGoal).count();
	}

	public static BigDecimal weeklyTimeBalance(BigDecimal available, BigDecimal required) {
		return scale2(nz(available).subtract(nz(required)));
	}

	public static boolean isTimeDeficit(BigDecimal available, BigDecimal required) {
		return scale2(required).compareTo(scale2(available)) > 0;
	}

	/* ---------- money ---------- */

	/** Sum of estimated budgets of PLANNING and IN_PROGRESS goals (the current, approved funding rule input). */
	public static BigDecimal activeGoalBudget(List<LifeGoal> goals) {
		BigDecimal total = BigDecimal.ZERO;
		if (goals != null) {
			for (LifeGoal goal : goals) {
				if (countsTowardGoalBudget(goal)) {
					total = total.add(nz(goal.getEstimatedBudget()));
				}
			}
		}
		return scale2(total);
	}

	public static BigDecimal monthlyBalance(BigDecimal income, BigDecimal expenses) {
		return scale2(nz(income).subtract(nz(expenses)));
	}

	/** Positive when the monthly balance covers the savings target, negative when it falls short. */
	public static BigDecimal savingsGap(BigDecimal monthlyBalance, BigDecimal savingsTarget) {
		return scale2(nz(monthlyBalance).subtract(nz(savingsTarget)));
	}

	public static boolean isBudgetConstraint(BigDecimal monthlyBalance, BigDecimal savingsTarget) {
		return scale2(monthlyBalance).compareTo(scale2(savingsTarget)) < 0;
	}

	/**
	 * Current approved rule: total cost of active goals compared with one month of balance. A plan whose active
	 * goals cost nothing cannot exceed any balance, so a negative balance alone is not reported here (it is
	 * reported by the savings-target rule instead).
	 */
	public static boolean goalBudgetExceedsBalance(BigDecimal activeGoalBudget, BigDecimal monthlyBalance) {
		BigDecimal cost = scale2(activeGoalBudget);
		return cost.signum() > 0 && cost.compareTo(scale2(monthlyBalance)) > 0;
	}

	/* ---------- helpers ---------- */

	public static BigDecimal scale2(BigDecimal value) {
		return nz(value).setScale(2, RoundingMode.HALF_UP);
	}

	/** Hours without trailing zeros: 12.60 becomes "12.6", 12.00 becomes "12". */
	public static String formatHours(BigDecimal hours) {
		BigDecimal stripped = scale2(hours).stripTrailingZeros();
		if (stripped.scale() < 0) {
			stripped = stripped.setScale(0);
		}
		return stripped.toPlainString();
	}

	/**
	 * Money with exactly two decimals and no currency symbol. Amounts are stored without a currency and may be in any
	 * currency the person uses (the currency is a separate label), so server text must not claim they are dollars.
	 */
	public static String formatMoney(BigDecimal amount) {
		return scale2(amount).toPlainString();
	}

	private static BigDecimal sumHours(List<LifeGoal> goals, boolean highPriorityOnly) {
		BigDecimal total = BigDecimal.ZERO;
		if (goals != null) {
			for (LifeGoal goal : goals) {
				boolean counts = highPriorityOnly ? isActiveHighPriorityGoal(goal) : isActiveGoal(goal);
				if (counts) {
					total = total.add(nz(goal.getRequiredWeeklyHours()));
				}
			}
		}
		return scale2(total);
	}

	private static BigDecimal nz(BigDecimal value) {
		return value == null ? BigDecimal.ZERO : value;
	}
}
