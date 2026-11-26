package com.novaris.lifesimulator.service.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import com.novaris.lifesimulator.dto.simulation.SimulationDtos.DataCoverage;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.MetricStatus;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Objective;

/**
 * Decides, from what is known about the inputs, which figures and findings the engine can calculate. This is pure
 * dependency logic: a figure is AVAILABLE when every input it needs was supplied, PARTIAL when it is calculated from the
 * supplied part only, and UNAVAILABLE when a needed input is unknown. The result carries counts of metrics, never a
 * confidence percentage: nothing here estimates how likely anything is.
 */
public final class CoverageAssessor {

	public static final String AVAILABLE = "AVAILABLE";
	public static final String PARTIAL = "PARTIAL";
	public static final String UNAVAILABLE = "UNAVAILABLE";

	private CoverageAssessor() {
	}

	public static DataCoverage assess(SimulationModel m, InputKnowledge k) {
		DomainConfiguration d = m.domain();
		String obj = d.objectives();
		boolean hoursPartial = !k.objectiveHoursUnknown().isEmpty();
		boolean costPartial = !k.objectiveCostUnknown().isEmpty();
		List<MetricStatus> list = new ArrayList<>();

		list.add(!k.capacity()
				? unavailable("WEEKLY_TIME_AVAILABLE", "Weekly time available", "The weekly capacity is not known.", "Weekly capacity")
				: available("WEEKLY_TIME_AVAILABLE", "Weekly time available", "Capacity minus the commitments that were recorded."));
		list.add(!k.objectivesPresent()
				? unavailable("WEEKLY_TIME_REQUIRED", "Weekly time the " + obj + " need", "No active " + singular(obj) + " is recorded.", "At least one active " + singular(obj))
				: hoursPartial
						? partial("WEEKLY_TIME_REQUIRED", "Weekly time the " + obj + " need", "Counts only the " + obj + " whose weekly hours are known, so it is a lower bound.", "Weekly hours of: " + names(m, k.objectiveHoursUnknown()))
						: available("WEEKLY_TIME_REQUIRED", "Weekly time the " + obj + " need", "Sum of the weekly hours of the active " + obj + "."));
		List<String> timeNeeds = new ArrayList<>();
		if (!k.capacity()) {
			timeNeeds.add("Weekly capacity");
		}
		if (!k.objectivesPresent()) {
			timeNeeds.add("At least one active " + singular(obj));
		}
		list.add(!timeNeeds.isEmpty()
				? unavailable("WEEKLY_TIME_BALANCE", "Weekly time balance", "Needs both the capacity and the weekly hours of the " + obj + ".", timeNeeds.toArray(String[]::new))
				: hoursPartial
						? partial("WEEKLY_TIME_BALANCE", "Weekly time balance", "Some " + obj + " have no weekly hours, so the real balance is at most this figure.", "Weekly hours of: " + names(m, k.objectiveHoursUnknown()))
						: available("WEEKLY_TIME_BALANCE", "Weekly time balance", "Available time minus the time the " + obj + " need."));

		list.add(k.inflow()
				? available("MONTHLY_INFLOW", "Monthly " + d.inflow(), "Supplied.")
				: unavailable("MONTHLY_INFLOW", "Monthly " + d.inflow(), "Not known.", "Monthly " + d.inflow()));
		list.add(k.outflow()
				? available("MONTHLY_OUTFLOW", "Monthly " + d.outflow(), "Supplied.")
				: unavailable("MONTHLY_OUTFLOW", "Monthly " + d.outflow(), "Not known.", "Monthly " + d.outflow()));
		List<String> balanceNeeds = new ArrayList<>();
		if (!k.inflow()) {
			balanceNeeds.add("Monthly " + d.inflow());
		}
		if (!k.outflow()) {
			balanceNeeds.add("Monthly " + d.outflow());
		}
		list.add(balanceNeeds.isEmpty()
				? available("MONTHLY_BALANCE", "Monthly balance", d.inflow() + " minus " + d.outflow() + ".")
				: unavailable("MONTHLY_BALANCE", "Monthly balance", "A balance needs both sides; an unknown side is not treated as zero.", balanceNeeds.toArray(String[]::new)));
		list.add(!k.balance()
				? unavailable("RESERVE_GAP", "Monthly balance against the " + d.reserve(), "Needs the monthly balance.", balanceNeeds.toArray(String[]::new))
				: available("RESERVE_GAP", "Monthly balance against the " + d.reserve(),
						k.reserve() ? "Monthly balance minus the " + d.reserve() + "." : "No " + d.reserve() + " was recorded, so the balance is measured against 0."));
		list.add(!k.objectivesPresent()
				? unavailable("OBJECTIVE_COST", "One-time cost of the " + obj, "No active " + singular(obj) + " is recorded.", "At least one active " + singular(obj))
				: costPartial
						? partial("OBJECTIVE_COST", "One-time cost of the " + obj, "Counts only the " + obj + " whose cost is known, so it is a lower bound.", "Cost of: " + names(m, k.objectiveCostUnknown()))
						: available("OBJECTIVE_COST", "One-time cost of the " + obj, "Sum of the costs of the active " + obj + "."));

		boolean timeOk = k.capacity() && k.objectivesPresent();
		list.add(!timeOk
				? unavailable("FINDING_TIME_DEFICIT", "Time shortfall check", "Needs the capacity and the hours of the " + obj + ".", timeNeeds.toArray(String[]::new))
				: hoursPartial
						? partial("FINDING_TIME_DEFICIT", "Time shortfall check", "Can confirm a shortfall; cannot rule one out while some hours are unknown.", "Weekly hours of: " + names(m, k.objectiveHoursUnknown()))
						: available("FINDING_TIME_DEFICIT", "Time shortfall check", "Compares the time needed with the time available."));
		list.add(!k.balance()
				? unavailable("FINDING_BUDGET", "Budget check", "Needs the monthly balance.", balanceNeeds.toArray(String[]::new))
				: available("FINDING_BUDGET", "Budget check", "Compares the monthly balance with the " + d.reserve() + "."));
		list.add(!(k.balance() && k.objectivesPresent())
				? unavailable("FINDING_OBJECTIVE_BUDGET", "Objective funding check", "Needs the monthly balance and the cost of the " + obj + ".",
						concat(balanceNeeds, k.objectivesPresent() ? List.of() : List.of("At least one active " + singular(obj))))
				: costPartial
						? partial("FINDING_OBJECTIVE_BUDGET", "Objective funding check", "Can confirm a funding gap; cannot rule one out while some costs are unknown.", "Cost of: " + names(m, k.objectiveCostUnknown()))
						: available("FINDING_OBJECTIVE_BUDGET", "Objective funding check", "Compares the costs of the " + obj + " with the monthly balance."));
		boolean dated = m.objectives().stream().anyMatch(o -> o.active() && o.targetDate() != null);
		list.add(dated
				? available("FINDING_DEADLINES", "Deadline check", "Checks target dates against today.")
				: unavailable("FINDING_DEADLINES", "Deadline check", "No active " + singular(obj) + " has a target date.", "A target date on a " + singular(obj)));
		boolean dependent = m.objectives().stream().anyMatch(o -> !o.dependsOn().isEmpty());
		list.add(dependent
				? available("FINDING_DEPENDENCIES", "Dependency check", "Checks prerequisites and their dates.")
				: unavailable("FINDING_DEPENDENCIES", "Dependency check", "No " + singular(obj) + " depends on another.", "A " + singular(obj) + " that depends on another"));
		long timed = m.commitments().stream().filter(c -> c.fixed() && c.dayOfWeek() != null && c.startMinute() != null && c.durationMinutes() != null).count();
		list.add(timed >= 2
				? available("FINDING_SCHEDULE_OVERLAP", "Schedule overlap check", "Compares the times of fixed commitments.")
				: unavailable("FINDING_SCHEDULE_OVERLAP", "Schedule overlap check", "Needs at least two fixed commitments with a day and a time.", "Two commitments with day and time"));

		List<String> unknown = new ArrayList<>();
		if (!k.capacity()) {
			unknown.add("Weekly capacity");
		}
		if (!k.inflow()) {
			unknown.add("Monthly " + d.inflow());
		}
		if (!k.outflow()) {
			unknown.add("Monthly " + d.outflow());
		}
		if (!k.objectivesPresent()) {
			unknown.add("Any active " + singular(obj));
		}
		if (hoursPartial) {
			unknown.add("Weekly hours of: " + names(m, k.objectiveHoursUnknown()));
		}
		if (costPartial) {
			unknown.add("Cost of: " + names(m, k.objectiveCostUnknown()));
		}

		List<String> assumptions = new ArrayList<>(k.assumptions());
		if (k.balance() && !k.reserve()) {
			assumptions.add("No " + d.reserve() + " was recorded, so the balance is measured against 0.");
		}
		if (hoursPartial) {
			assumptions.add("A " + singular(obj) + " without weekly hours counts as needing 0 hours, so required time is at least the figure shown.");
		}
		if (costPartial) {
			assumptions.add("A " + singular(obj) + " without a cost counts as costing 0, so the total cost is at least the figure shown.");
		}
		if (k.capacity() && m.commitments().isEmpty() && !k.complete()) {
			assumptions.add("Only " + d.commitments() + " that were recorded are counted; none is recorded, so no time is subtracted from the capacity.");
		}

		int a = 0;
		int p = 0;
		int u = 0;
		for (MetricStatus s : list) {
			switch (s.status()) {
				case AVAILABLE -> a++;
				case PARTIAL -> p++;
				default -> u++;
			}
		}
		return new DataCoverage(List.copyOf(list), List.copyOf(unknown), List.copyOf(assumptions), a, p, u);
	}

	private static MetricStatus available(String key, String label, String reason) {
		return new MetricStatus(key, label, AVAILABLE, reason, List.of());
	}

	private static MetricStatus partial(String key, String label, String reason, String... needs) {
		return new MetricStatus(key, label, PARTIAL, reason, List.of(needs));
	}

	private static MetricStatus unavailable(String key, String label, String reason, String... needs) {
		return new MetricStatus(key, label, UNAVAILABLE, reason, List.of(needs));
	}

	private static String[] concat(List<String> a, List<String> b) {
		List<String> all = new ArrayList<>(a);
		all.addAll(b);
		return all.toArray(String[]::new);
	}

	private static String names(SimulationModel m, java.util.Set<String> ids) {
		return m.objectives().stream().filter(o -> ids.contains(o.id())).map(Objective::name).collect(Collectors.joining(", "));
	}

	private static String singular(String plural) {
		return plural.endsWith("s") ? plural.substring(0, plural.length() - 1) : plural;
	}

	/** Used by tests and tools: whether a named metric can be shown as a number. */
	public static boolean shown(DataCoverage coverage, String key) {
		return coverage.metrics().stream().anyMatch(s -> s.key().equals(key) && !UNAVAILABLE.equals(s.status()));
	}
}
