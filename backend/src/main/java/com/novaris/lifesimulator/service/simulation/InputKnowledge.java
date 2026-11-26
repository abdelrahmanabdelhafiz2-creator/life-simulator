package com.novaris.lifesimulator.service.simulation;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What is actually known about the inputs of a {@link SimulationModel}. The model itself can only hold numbers, so an
 * input nobody supplied would silently count as zero; this record says which inputs were supplied, so the engine
 * calculates only what the supplied data supports and says plainly what it could not calculate.
 *
 * <ul>
 * <li>{@code capacity}, {@code inflow}, {@code outflow}: the weekly effort capacity, monthly money in and monthly money
 * out were supplied (an explicit zero counts as supplied; absence does not).</li>
 * <li>{@code reserve}: a monthly savings/reserve target was supplied. When it was not, a target of 0 is used and
 * disclosed as an assumption, because "no target" is the domain default.</li>
 * <li>{@code objectivesPresent}: at least one active objective is recorded, so hours and costs of objectives can be
 * judged at all.</li>
 * <li>{@code objectiveHoursUnknown}, {@code objectiveCostUnknown}: ids of objectives whose weekly hours or one-time cost
 * were not supplied. They count as 0 in sums, which makes every such sum a lower bound, and the result says so.</li>
 * </ul>
 * {@link #FULL} means "everything is known": the behaviour of the engine before this record existed, used wherever the
 * data is complete by construction (for example the parity tests against the Conflict Center).
 */
public record InputKnowledge(
		boolean capacity,
		boolean inflow,
		boolean outflow,
		boolean reserve,
		boolean objectivesPresent,
		Set<String> objectiveHoursUnknown,
		Set<String> objectiveCostUnknown,
		List<String> assumptions) {

	public static final InputKnowledge FULL = new InputKnowledge(true, true, true, true, true, Set.of(), Set.of(), List.of());

	public InputKnowledge {
		objectiveHoursUnknown = objectiveHoursUnknown == null ? Set.of() : Set.copyOf(objectiveHoursUnknown);
		objectiveCostUnknown = objectiveCostUnknown == null ? Set.of() : Set.copyOf(objectiveCostUnknown);
		assumptions = assumptions == null ? List.of() : List.copyOf(assumptions);
	}

	/** Both sides of the monthly balance are known. */
	public boolean balance() {
		return inflow && outflow;
	}

	/** Nothing is missing: every figure the engine reports is backed by supplied data. */
	public boolean complete() {
		return capacity && inflow && outflow && reserve && objectivesPresent && objectiveHoursUnknown.isEmpty() && objectiveCostUnknown.isEmpty();
	}

	public InputKnowledge withCapacity(boolean v) {
		return new InputKnowledge(v, inflow, outflow, reserve, objectivesPresent, objectiveHoursUnknown, objectiveCostUnknown, assumptions);
	}

	public InputKnowledge withInflow(boolean v) {
		return new InputKnowledge(capacity, v, outflow, reserve, objectivesPresent, objectiveHoursUnknown, objectiveCostUnknown, assumptions);
	}

	public InputKnowledge withOutflow(boolean v) {
		return new InputKnowledge(capacity, inflow, v, reserve, objectivesPresent, objectiveHoursUnknown, objectiveCostUnknown, assumptions);
	}

	public InputKnowledge withReserve(boolean v) {
		return new InputKnowledge(capacity, inflow, outflow, v, objectivesPresent, objectiveHoursUnknown, objectiveCostUnknown, assumptions);
	}

	public InputKnowledge withObjectivesPresent(boolean v) {
		return new InputKnowledge(capacity, inflow, outflow, reserve, v, objectiveHoursUnknown, objectiveCostUnknown, assumptions);
	}

	public InputKnowledge withoutHoursUnknown(String objectiveId) {
		Set<String> next = new LinkedHashSet<>(objectiveHoursUnknown);
		next.remove(objectiveId);
		return new InputKnowledge(capacity, inflow, outflow, reserve, objectivesPresent, next, objectiveCostUnknown, assumptions);
	}

	public InputKnowledge withoutCostUnknown(String objectiveId) {
		Set<String> next = new LinkedHashSet<>(objectiveCostUnknown);
		next.remove(objectiveId);
		return new InputKnowledge(capacity, inflow, outflow, reserve, objectivesPresent, objectiveHoursUnknown, next, assumptions);
	}

	public InputKnowledge withAssumption(String text) {
		if (text == null || text.isBlank() || assumptions.contains(text)) {
			return this;
		}
		List<String> next = new ArrayList<>(assumptions);
		next.add(text);
		return new InputKnowledge(capacity, inflow, outflow, reserve, objectivesPresent, objectiveHoursUnknown, objectiveCostUnknown, next);
	}
}
