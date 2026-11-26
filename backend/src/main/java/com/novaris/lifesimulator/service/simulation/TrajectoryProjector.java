package com.novaris.lifesimulator.service.simulation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.ObjectiveOutlook;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.TrajectoryPeriod;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.TrajectoryResult;
import com.novaris.lifesimulator.service.PlanningCalculator;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Objective;

/**
 * Long-term trajectory: the plan month by month, with explicit rules and no hidden growth.
 *
 * <ul>
 * <li>Month 0 is today. Month {@code m} is the state after {@code m} months; the model of month {@code m} is the
 * saved plan with every {@link Change} whose {@code effectiveMonth <= m} applied.</li>
 * <li>{@code cashBalance(m) = cashBalance(m-1) + monthlyBalance(m)}, starting from the opening balance. When the user
 * gives no opening balance it is 0 and the result says so.</li>
 * <li>An objective's one-time cost is charged in the month its target date is reached. Objectives without a target
 * date are never charged. {@code fundedBalance = cashBalance - costs due so far}.</li>
 * <li>Findings are re-evaluated at each month's date, so deadlines that pass show up as conflicts at the right month.</li>
 * <li>No inflation, interest, raises or seasonality are assumed. Income and costs stay as saved unless a change says
 * otherwise.</li>
 * <li>Unknown inputs are never zero: a month whose income or expenses are unknown has no balance, and the cash balance
 * exists only for months after which every earlier month's balance was known. A month whose capacity or objectives
 * are unknown has no time balance.</li>
 * </ul>
 */
public final class TrajectoryProjector {

	public static final int MAX_MONTHS = 60;

	private TrajectoryProjector() {
	}

	public static TrajectoryResult project(SimulationModel base, List<Change> changes, int months, BigDecimal openingBalance,
			LocalDate today) {
		return project(KnownModel.full(base), changes, months, openingBalance, today);
	}

	public static TrajectoryResult project(KnownModel known, List<Change> changes, int months, BigDecimal openingBalance,
			LocalDate today) {
		if (months < 1 || months > MAX_MONTHS) {
			throw new IllegalArgumentException("The horizon must be between 1 and " + MAX_MONTHS + " months.");
		}
		SimulationModel base = known.model();
		boolean assumedOpening = openingBalance == null;
		BigDecimal opening = PlanningCalculator.scale2(assumedOpening ? BigDecimal.ZERO : openingBalance);
		List<TrajectoryPeriod> periods = new ArrayList<>();
		Map<String, Integer> firstByType = new LinkedHashMap<>();
		Integer firstTimeDeficit = null;
		Integer firstShortfall = null;
		BigDecimal cash = opening;
		boolean cashKnown = true;
		boolean moneyEverKnown = false;
		List<String> warnings = new ArrayList<>(ChangeApplier.applyKnown(known, changes, today).warnings());
		KnownModel last = known;

		for (int m = 0; m <= months; m++) {
			final int month = m;
			List<Change> effective = changes.stream().filter(c -> c.effectiveMonth() <= month).toList();
			KnownModel stepKnown = ChangeApplier.applyKnown(known, effective, today).known();
			SimulationModel model = stepKnown.model();
			InputKnowledge k = stepKnown.knowledge();
			last = stepKnown;
			LocalDate date = today.plusMonths(m);
			List<ConflictResponse> conflicts = SimulationEngine.conflicts(model, k, date);
			BigDecimal monthlyBalance = k.balance() ? model.monthlyBalance() : null;
			if (m > 0) {
				if (monthlyBalance == null) {
					cashKnown = false;
				}
				else if (cashKnown) {
					cash = PlanningCalculator.scale2(cash.add(monthlyBalance));
				}
			}
			if (monthlyBalance != null) {
				moneyEverKnown = true;
			}
			// An assumed opening balance of 0 means nothing when not even the monthly balance is known.
			BigDecimal cashShown = cashKnown && (m > 0 || !assumedOpening || monthlyBalance != null) ? cash : null;
			BigDecimal due = cashShown == null ? null : dueCosts(model, date);
			BigDecimal funded = cashShown == null ? null : PlanningCalculator.scale2(cashShown.subtract(due));
			BigDecimal timeBalance = k.capacity() && k.objectivesPresent()
					? PlanningCalculator.weeklyTimeBalance(model.availableHours(), model.requiredHours()) : null;
			periods.add(new TrajectoryPeriod(m, date, monthlyBalance, cashShown, due, funded, timeBalance, conflicts.size()));
			if (firstTimeDeficit == null && timeBalance != null && timeBalance.signum() < 0) {
				firstTimeDeficit = m;
			}
			if (firstShortfall == null && funded != null && funded.signum() < 0) {
				firstShortfall = m;
			}
			for (ConflictResponse c : conflicts) {
				firstByType.putIfAbsent(c.type(), m);
			}
		}

		List<ObjectiveOutlook> outlook = new ArrayList<>();
		for (Objective o : last.model().objectives()) {
			if (!o.active() || o.targetDate() == null) {
				continue;
			}
			int dueMonth = monthsUntil(today, o.targetDate());
			int index = Math.min(dueMonth, months);
			TrajectoryPeriod at = periods.get(index);
			String note = dueMonth > months
					? "Due after the " + months + "-month horizon; judged at the end of the horizon."
					: dueMonth == 0 && o.targetDate().isBefore(today) ? "The target date has already passed." : "";
			outlook.add(new ObjectiveOutlook(o.id(), o.name(), o.targetDate(), dueMonth, o.cost(),
					at.fundedBalance() == null ? null : at.fundedBalance().signum() >= 0,
					at.timeBalance() == null ? null : at.timeBalance().signum() >= 0, note));
		}

		List<String> assumptions = new ArrayList<>();
		assumptions.add("Income and costs stay at the saved monthly amounts unless a change says otherwise: no growth, inflation, interest or seasonality is assumed.");
		if (!moneyEverKnown) {
			assumptions.add("The cash balance is not shown: it needs both the monthly income and the monthly expenses, and at least one of them is not known.");
		}
		else {
			assumptions.add(assumedOpening
					? "The opening balance is assumed to be 0 because none was provided; add one for a realistic cash position."
					: "The opening balance of " + PlanningCalculator.formatMoney(opening) + " was provided by you.");
		}
		assumptions.add("An objective's one-time cost is charged in the month its target date is reached; objectives without a target date are not charged.");
		assumptions.add("Weekly effort hours are compared each month using that month's commitments and active objectives.");
		if (!known.knowledge().complete()) {
			assumptions.addAll(CoverageAssessor.assess(base, known.knowledge()).assumptions());
		}
		TrajectoryPeriod end = periods.get(periods.size() - 1);
		return new TrajectoryResult(SimulationEngine.VERSION, months, moneyEverKnown ? opening : null, assumedOpening && moneyEverKnown, periods,
				firstTimeDeficit, firstShortfall, firstByType, end.fundedBalance(), outlook, assumptions, warnings);
	}

	/** Whether the projection holds any figure at all: false when neither money nor time can be projected from what is known. */
	public static boolean hasAnyFigure(TrajectoryResult result) {
		return result.periods().stream().anyMatch(p -> p.cashBalance() != null || p.timeBalance() != null);
	}

	private static BigDecimal dueCosts(SimulationModel model, LocalDate date) {
		BigDecimal total = BigDecimal.ZERO;
		for (Objective o : model.objectives()) {
			if (o.fundedByPlan() && o.targetDate() != null && !o.targetDate().isAfter(date)) {
				total = total.add(o.cost());
			}
		}
		return PlanningCalculator.scale2(total);
	}

	/** Whole months from today until the date is reached (0 when it is today or already past). */
	static int monthsUntil(LocalDate today, LocalDate target) {
		if (!target.isAfter(today)) {
			return 0;
		}
		int k = (int) ChronoUnit.MONTHS.between(today, target);
		return today.plusMonths(k).isBefore(target) ? k + 1 : k;
	}
}
