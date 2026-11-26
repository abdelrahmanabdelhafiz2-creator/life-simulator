package com.novaris.lifesimulator.service.agent;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.novaris.lifesimulator.service.simulation.Change;
import com.novaris.lifesimulator.service.simulation.Change.ChangeType;
import com.novaris.lifesimulator.service.simulation.ChangeApplier;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;
import com.novaris.lifesimulator.service.simulation.SimulationEngine;
import com.novaris.lifesimulator.service.simulation.SimulationEngine.Scenario;
import com.novaris.lifesimulator.service.simulation.TrajectoryProjector;

import tools.jackson.databind.JsonNode;

/**
 * Turns the untrusted {@code changes} JSON of a plan into typed {@link Change}s. The set of change types is closed;
 * every type has its own required fields and bounds, and unknown keys are refused.
 */
final class ChangeParser {

	static final BigDecimal MAX_MONEY = new BigDecimal("999999999999.99");
	private static final Set<String> PRIORITIES = Set.of("HIGH", "MEDIUM", "LOW");

	private ChangeParser() {
	}

	static List<Change> parseList(String where, JsonNode array, DomainConfiguration domain, ArgReader owner) {
		List<Change> out = new ArrayList<>();
		if (array == null) {
			return out;
		}
		if (array.size() > SimulationEngine.MAX_CHANGES_PER_SCENARIO) {
			owner.error(where + " has more than " + SimulationEngine.MAX_CHANGES_PER_SCENARIO + " changes.");
			return out;
		}
		int n = 0;
		for (JsonNode item : array) {
			n++;
			ArgReader r = new ArgReader(where + ", change " + n, item);
			Change change = parseOne(r, domain);
			owner.addErrors(r.errors());
			if (change != null) {
				out.add(change);
			}
		}
		return out;
	}

	/** Scenario list: {@code [{name, changes:[...]}, ...]}. Names must be unique (case-insensitive). */
	static List<Scenario> parseScenarios(String where, JsonNode array, DomainConfiguration domain, ArgReader owner, int max, boolean requireAtLeastOne) {
		List<Scenario> out = new ArrayList<>();
		if (array == null) {
			return out;
		}
		if (array.size() > max) {
			owner.error(where + " has more than " + max + " entries.");
			return out;
		}
		if (requireAtLeastOne && array.isEmpty()) {
			owner.error(where + " needs at least one entry.");
			return out;
		}
		Set<String> names = new java.util.HashSet<>();
		int n = 0;
		for (JsonNode item : array) {
			n++;
			ArgReader r = new ArgReader(where + " " + n, item);
			String name = r.string("name", true, 120);
			JsonNode changes = r.array("changes", SimulationEngine.MAX_CHANGES_PER_SCENARIO);
			r.finish();
			List<Change> parsed = parseList(where + " " + n, changes, domain, r);
			owner.addErrors(r.errors());
			if (name != null && !names.add(name.toLowerCase(java.util.Locale.ROOT))) {
				owner.error(where + " " + n + ": the name \"" + name + "\" is used twice.");
			}
			if (name != null) {
				out.add(new Scenario(name, parsed));
			}
		}
		return out;
	}

	private static Change parseOne(ArgReader r, DomainConfiguration domain) {
		String typeText = r.string("type", true, 60);
		ChangeType type = null;
		if (typeText != null) {
			try {
				type = ChangeType.valueOf(typeText.toUpperCase(java.util.Locale.ROOT));
			}
			catch (IllegalArgumentException e) {
				r.error("unknown change type \"" + typeText + "\".");
			}
		}
		String target = r.string("target", false, 200);
		String name = r.string("name", false, 120);
		BigDecimal bound = domain.maxCapacity();
		BigDecimal value = null;
		BigDecimal value2 = null;
		if (type != null) {
			switch (type) {
				case SET_CAPACITY, ADD_COMMITMENT, SET_OBJECTIVE_HOURS -> value = r.decimal("value", true, BigDecimal.ZERO, bound);
				case SET_MONTHLY_INFLOW, SET_MONTHLY_OUTFLOW, SET_RESERVE_TARGET, ADD_MONTHLY_INFLOW, ADD_MONTHLY_OUTFLOW,
						SET_OBJECTIVE_COST -> value = r.decimal("value", true, BigDecimal.ZERO, MAX_MONEY);
				case SCALE_CAPACITY_PERCENT, SCALE_INFLOW_PERCENT, SCALE_OUTFLOW_PERCENT, SCALE_OBJECTIVE_HOURS_PERCENT,
						SCALE_OBJECTIVE_COSTS_PERCENT -> value = r.decimal("value", true, BigDecimal.valueOf(-100), BigDecimal.valueOf(1000));
				case ADD_OBJECTIVE -> {
					value = r.decimal("value", false, BigDecimal.ZERO, bound);
					value2 = r.decimal("value2", false, BigDecimal.ZERO, MAX_MONEY);
				}
				case POSTPONE_OBJECTIVE_MONTHS -> {
					Integer months = r.integer("value", true, 1, 120);
					value = months == null ? null : BigDecimal.valueOf(months);
				}
				default -> { }
			}
			if (ChangeApplier.needsTarget(type) && target == null) {
				r.error(type + " needs a \"target\" (the name of an existing item).");
			}
			if ((type == ChangeType.ADD_COMMITMENT || type == ChangeType.ADD_OBJECTIVE) && name == null) {
				r.error(type + " needs a \"name\".");
			}
		}
		String priority = r.oneOf("priority", PRIORITIES, null);
		LocalDate date = r.date("date");
		Integer month = r.integer("effectiveMonth", false, 0, TrajectoryProjector.MAX_MONTHS);
		r.finish();
		if (!r.errors().isEmpty() || type == null) {
			return null;
		}
		return new Change(type, target, name, value, value2, priority, date, month == null ? 0 : month);
	}
}
