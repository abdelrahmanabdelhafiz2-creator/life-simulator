package com.novaris.lifesimulator.service.simulation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.ChangeView;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.Deltas;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.Metrics;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.ScenarioOutcome;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.SimulationResult;
import com.novaris.lifesimulator.service.PlanningCalculator;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Commitment;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Objective;

/**
 * The one universal deterministic simulation engine. It evaluates a {@link SimulationModel} (an individual, a
 * company or a platform; only the {@link DomainConfiguration} wording differs), applies scenario {@link Change}s and
 * reports metrics, findings and deltas.
 *
 * <p>Pure: no I/O, no clock (the analysis date is a parameter), no randomness, no floating point. The same model,
 * changes, date and {@link #VERSION} always give the same result. All arithmetic delegates to
 * {@link PlanningCalculator}, the project's single home of the plan formulas. The seven findings mirror the
 * conflict rules of {@code ConflictDetectionService}; {@code SimulationEngineParityTests} proves they agree on the
 * same data.
 *
 * <p><b>Missing information.</b> A model cannot say that an input is unknown, so it travels with an
 * {@link InputKnowledge}. A figure whose inputs are not all known is reported as {@code null} (never as zero), a
 * finding whose inputs are not all known is not evaluated (it cannot be wrongly raised or wrongly cleared), and
 * {@link CoverageAssessor} says which is which. With {@link InputKnowledge#FULL} the engine behaves exactly as it did
 * before knowledge existed.
 */
public final class SimulationEngine {

	/** Bumped whenever a formula or rule changes; stored with every analysis so results stay reproducible. */
	public static final String VERSION = "1.2.0";

	public static final int MAX_SCENARIOS = 6;
	public static final int MAX_CHANGES_PER_SCENARIO = 20;

	private SimulationEngine() {
	}

	/** A named list of changes. */
	public record Scenario(String name, List<Change> changes) {
		public Scenario {
			changes = changes == null ? List.of() : List.copyOf(changes);
		}
	}

	/* ---------- simulation ---------- */

	public static SimulationResult simulate(SimulationModel base, List<Scenario> scenarios, LocalDate today) {
		return simulate(KnownModel.full(base), scenarios, today);
	}

	public static SimulationResult simulate(KnownModel known, List<Scenario> scenarios, LocalDate today) {
		SimulationModel base = known.model();
		InputKnowledge baseKnowledge = known.knowledge();
		List<ConflictResponse> baselineConflicts = conflicts(base, baseKnowledge, today);
		Metrics baseline = metrics(base, baseKnowledge, baselineConflicts.size());
		List<ScenarioOutcome> outcomes = new ArrayList<>();
		List<String> warnings = new ArrayList<>();
		for (Scenario scenario : scenarios) {
			ChangeApplier.AppliedKnown applied = ChangeApplier.applyKnown(known, scenario.changes(), today);
			SimulationModel model = applied.known().model();
			InputKnowledge knowledge = applied.known().knowledge();
			List<ConflictResponse> conflicts = conflicts(model, knowledge, today);
			Metrics metrics = metrics(model, knowledge, conflicts.size());
			outcomes.add(new ScenarioOutcome(scenario.name(),
					scenario.changes().stream().map(SimulationEngine::view).toList(), metrics, deltas(baseline, metrics),
					conflicts, difference(baselineConflicts, conflicts), difference(conflicts, baselineConflicts), applied.warnings()));
			applied.warnings().forEach(w -> warnings.add(scenario.name() + ": " + w));
		}
		List<String> assumptions = new ArrayList<>(standardAssumptions(base, baseKnowledge));
		if (base.isEmpty()) {
			warnings.add(baseKnowledge.complete()
					? "There is no data for this " + base.domain().entityLabel() + " yet, so every figure is zero."
					: "Nothing has been recorded for this " + base.domain().entityLabel() + " yet, so no figure can be calculated.");
		}
		return new SimulationResult(VERSION, today, base.domain().name(), base.name(), baseline, baselineConflicts,
				outcomes, assumptions, warnings, CoverageAssessor.assess(base, baseKnowledge));
	}

	static List<String> standardAssumptions(SimulationModel m, InputKnowledge k) {
		List<String> list = new ArrayList<>();
		list.add("Time figures are weekly effort hours; money figures are per month. Recurring commitments are averaged per week.");
		list.add(k.complete()
				? "Only items you have saved are included. Anything missing counts as zero and is not estimated."
				: "Only what was supplied is used. A figure whose inputs are not all known is shown as unavailable, never as zero, and nothing is estimated.");
		list.add("Scenario changes are applied to a copy of the saved data; nothing is changed in your records.");
		if (m.domain() == DomainConfiguration.INDIVIDUAL) {
			list.add("Weekly capacity and the savings target come from your preferences.");
		}
		list.addAll(k.assumptions());
		return list;
	}

	/* ---------- metrics ---------- */

	public static Metrics metrics(SimulationModel m, int conflictCount) {
		return metrics(m, InputKnowledge.FULL, conflictCount);
	}

	/** The figures of one state. A figure that depends on an unknown input is null; sums over partly unknown objectives are lower bounds. */
	public static Metrics metrics(SimulationModel m, InputKnowledge k, int conflictCount) {
		BigDecimal committed = m.committedHours();
		BigDecimal available = k.capacity() ? PlanningCalculator.availableWeeklyHours(m.capacity(), committed) : null;
		BigDecimal required = k.objectivesPresent() ? m.requiredHours() : null;
		BigDecimal timeBalance = available != null && required != null ? PlanningCalculator.weeklyTimeBalance(available, required) : null;
		BigDecimal monthlyBalance = k.balance() ? m.monthlyBalance() : null;
		BigDecimal reserveGap = monthlyBalance == null ? null : PlanningCalculator.savingsGap(monthlyBalance, m.reserveTarget());
		int activeCount = (int) m.objectives().stream().filter(Objective::active).count();
		return new Metrics(k.capacity() ? m.capacity() : null, committed, available, required, timeBalance,
				k.objectivesPresent() ? m.highPriorityRequiredHours() : null,
				k.inflow() ? m.monthlyInflow() : null, k.outflow() ? m.monthlyOutflow() : null, monthlyBalance,
				k.reserve() ? m.reserveTarget() : null, reserveGap,
				k.objectivesPresent() ? m.activeObjectiveCost() : null, activeCount, conflictCount);
	}

	static Deltas deltas(Metrics baseline, Metrics scenario) {
		return new Deltas(
				diff(scenario.available(), baseline.available()),
				diff(scenario.required(), baseline.required()),
				diff(scenario.timeBalance(), baseline.timeBalance()),
				diff(scenario.monthlyInflow(), baseline.monthlyInflow()),
				diff(scenario.monthlyOutflow(), baseline.monthlyOutflow()),
				diff(scenario.monthlyBalance(), baseline.monthlyBalance()),
				diff(scenario.reserveGap(), baseline.reserveGap()),
				diff(scenario.activeObjectiveCost(), baseline.activeObjectiveCost()),
				scenario.conflictCount() - baseline.conflictCount());
	}

	/** {@code a - b}, or null when either is unknown: a change from or to an unknown figure is not a number. */
	private static BigDecimal diff(BigDecimal a, BigDecimal b) {
		return a == null || b == null ? null : PlanningCalculator.scale2(a.subtract(b));
	}

	static ChangeView view(Change c) {
		return new ChangeView(c.type().name(), c.target(), c.name(), c.value(), c.priority(), c.date(),
				c.effectiveMonth() == 0 ? null : c.effectiveMonth());
	}

	/** Findings in {@code a} whose id does not appear in {@code b}. */
	private static List<ConflictResponse> difference(List<ConflictResponse> a, List<ConflictResponse> b) {
		Set<String> ids = new LinkedHashSet<>();
		b.forEach(c -> ids.add(c.id()));
		return a.stream().filter(c -> !ids.contains(c.id())).toList();
	}

	/* ---------- the seven rules ---------- */

	/** All findings for the model as of {@code today}, in the same order as the legacy conflict service (every input known). */
	public static List<ConflictResponse> conflicts(SimulationModel m, LocalDate today) {
		return conflicts(m, InputKnowledge.FULL, today);
	}

	/**
	 * The findings that can be judged from what is known. A rule whose inputs are not all known is skipped: it neither
	 * raises a finding on a missing value nor reports "no problem" about it.
	 */
	public static List<ConflictResponse> conflicts(SimulationModel m, InputKnowledge k, LocalDate today) {
		List<ConflictResponse> out = new ArrayList<>();
		out.addAll(timeAndPriorityRules(m, k));
		out.addAll(budgetRules(m, k));
		out.addAll(deadlineAndDependencyRules(m, today));
		out.addAll(scheduleRules(m));
		return out;
	}

	private static List<ConflictResponse> timeAndPriorityRules(SimulationModel m, InputKnowledge k) {
		List<ConflictResponse> out = new ArrayList<>();
		if (!(k.capacity() && k.objectivesPresent())) {
			return out;
		}
		DomainConfiguration d = m.domain();
		BigDecimal available = m.availableHours();
		BigDecimal required = m.requiredHours();
		String atLeast = k.objectiveHoursUnknown().isEmpty() ? "" : " (at least: some weekly hours are not recorded)";
		if (PlanningCalculator.isTimeDeficit(available, required)) {
			out.add(new ConflictResponse("time-deficit", "TIME_DEFICIT", "Weekly time deficit", "HIGH",
					"Your " + d.objectives() + " require " + PlanningCalculator.formatHours(required)
							+ " hours per week" + atLeast + ", but only " + PlanningCalculator.formatHours(available) + " hours are available.",
					List.of(d.objectives(), d.commitments()), List.of("Every week"),
					"Reduce the hours the " + d.objectives() + " need, free " + d.commitments() + " time, or extend target dates."));
		}
		List<Objective> highActive = m.objectives().stream().filter(o -> o.active() && "HIGH".equals(o.priority())).toList();
		BigDecimal highHours = m.highPriorityRequiredHours();
		if (highActive.size() >= 2 && PlanningCalculator.isTimeDeficit(available, highHours)) {
			List<String> dates = highActive.stream().filter(o -> o.targetDate() != null)
					.map(o -> o.name() + ": " + o.targetDate()).toList();
			out.add(new ConflictResponse("competing-priorities", "COMPETING_PRIORITIES", "Competing high-priority " + d.objectives(), "MEDIUM",
					highActive.size() + " high-priority " + d.objectives() + " alone require " + PlanningCalculator.formatHours(highHours)
							+ " hours per week, exceeding the " + PlanningCalculator.formatHours(available) + " available hours.",
					highActive.stream().map(o -> "objective:" + o.id()).toList(), dates.isEmpty() ? List.of() : dates,
					"Lower the priority of one, reduce its weekly hours, or stagger target dates."));
		}
		return out;
	}

	private static List<ConflictResponse> budgetRules(SimulationModel m, InputKnowledge k) {
		List<ConflictResponse> out = new ArrayList<>();
		if (!k.balance()) {
			return out;
		}
		DomainConfiguration d = m.domain();
		BigDecimal balance = m.monthlyBalance();
		if (PlanningCalculator.isBudgetConstraint(balance, m.reserveTarget())) {
			out.add(new ConflictResponse("budget-constraint", "BUDGET_CONSTRAINT", "Budget constraint", "MEDIUM",
					"The monthly balance is " + PlanningCalculator.formatMoney(balance) + ", below the "
							+ PlanningCalculator.formatMoney(m.reserveTarget()) + " " + d.reserve() + ".",
					List.of(d.inflow(), d.outflow(), d.reserve()), List.of("Every month"),
					"Reduce " + d.outflow() + ", increase " + d.inflow() + ", or adjust the " + d.reserve() + "."));
		}
		BigDecimal cost = m.activeObjectiveCost();
		if (k.objectivesPresent() && PlanningCalculator.goalBudgetExceedsBalance(cost, balance)) {
			String atLeast = k.objectiveCostUnknown().isEmpty() ? "" : " (at least: some costs are not recorded)";
			out.add(new ConflictResponse("goal-budget-exceeds-available", "GOAL_BUDGET_EXCEEDS_AVAILABLE",
					"Objective budget exceeds available funds", "MEDIUM",
					"Your active " + d.objectives() + " need " + PlanningCalculator.formatMoney(cost) + atLeast
							+ ", but the current monthly balance is only " + PlanningCalculator.formatMoney(balance) + ".",
					List.of(d.objectives(), "budget"), List.of("Every month"),
					"Prioritize, reduce estimated costs, or improve the monthly balance."));
		}
		return out;
	}

	private static List<ConflictResponse> deadlineAndDependencyRules(SimulationModel m, LocalDate today) {
		List<ConflictResponse> out = new ArrayList<>();
		DomainConfiguration d = m.domain();
		Map<String, Objective> byId = new HashMap<>();
		m.objectives().forEach(o -> byId.put(o.id(), o));
		for (Objective o : m.objectives()) {
			if (!o.active()) {
				continue;
			}
			if (o.targetDate() != null && o.targetDate().isBefore(today)) {
				out.add(new ConflictResponse("past-deadline-" + o.id(), "PAST_DEADLINE", "Past deadline", "HIGH",
						"\"" + o.name() + "\" has a target date in the past (" + o.targetDate() + ") and is not completed.",
						List.of("objective:" + o.id()), List.of(o.targetDate().toString()),
						"Choose a new target date or mark it as complete."));
			}
		}
		for (Objective o : m.objectives()) {
			for (String prerequisiteId : o.dependsOn()) {
				Objective pre = byId.get(prerequisiteId);
				if (pre == null || !o.active() || !pre.active()) {
					continue;
				}
				boolean inverted = o.targetDate() != null && pre.targetDate() != null && o.targetDate().isBefore(pre.targetDate());
				boolean activeWhileBlocked = "IN_PROGRESS".equals(o.status()) || inverted;
				if (!activeWhileBlocked) {
					continue;
				}
				String reason = inverted
						? "\"" + o.name() + "\" is due on " + o.targetDate() + ", before its prerequisite \"" + pre.name() + "\" (" + pre.targetDate() + ")."
						: "\"" + o.name() + "\" is in progress while its prerequisite \"" + pre.name() + "\" is still " + pre.status() + ".";
				List<String> dates = new ArrayList<>();
				if (o.targetDate() != null) dates.add(o.name() + ": " + o.targetDate());
				if (pre.targetDate() != null) dates.add(pre.name() + ": " + pre.targetDate());
				out.add(new ConflictResponse("goal-dependency-" + o.id() + "-" + pre.id(), "GOAL_DEPENDENCY",
						"Blocked dependency", inverted ? "HIGH" : "MEDIUM", reason,
						List.of("objective:" + o.id(), "objective:" + pre.id()), dates,
						"Complete the prerequisite first, put this " + singular(d.objectives()) + " on hold, or adjust target dates."));
			}
		}
		return out;
	}

	private static List<ConflictResponse> scheduleRules(SimulationModel m) {
		List<ConflictResponse> out = new ArrayList<>();
		List<Commitment> fixed = m.commitments().stream()
				.filter(c -> c.fixed() && c.dayOfWeek() != null && c.startMinute() != null && c.durationMinutes() != null
						&& c.weeklyMinutes().signum() > 0)
				.sorted((a, b) -> a.startMinute().compareTo(b.startMinute()))
				.toList();
		for (int i = 0; i < fixed.size(); i++) {
			Commitment a = fixed.get(i);
			for (int j = i + 1; j < fixed.size(); j++) {
				Commitment b = fixed.get(j);
				if (a.dayOfWeek().equals(b.dayOfWeek())
						&& a.startMinute() < b.startMinute() + b.durationMinutes()
						&& b.startMinute() < a.startMinute() + a.durationMinutes()) {
					out.add(new ConflictResponse("schedule-overlap-" + a.id() + "-" + b.id(), "SCHEDULE_OVERLAP",
							"Overlapping fixed commitments", "HIGH",
							"\"" + a.name() + "\" overlaps with \"" + b.name() + "\".",
							List.of("commitment:" + a.id(), "commitment:" + b.id()), List.of(),
							"Move one commitment, change one to flexible, or adjust times."));
				}
			}
		}
		return out;
	}

	private static String singular(String plural) {
		return plural.endsWith("s") ? plural.substring(0, plural.length() - 1) : plural;
	}
}
