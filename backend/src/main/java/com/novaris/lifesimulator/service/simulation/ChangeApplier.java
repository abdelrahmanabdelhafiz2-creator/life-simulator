package com.novaris.lifesimulator.service.simulation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.novaris.lifesimulator.service.PlanningCalculator;
import com.novaris.lifesimulator.service.simulation.Change.ChangeType;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Commitment;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Objective;

/**
 * Applies {@link Change}s to a {@link SimulationModel} and returns a new model; the input is never modified. A change
 * whose target cannot be found is skipped and reported as a warning instead of being silently dropped, so a result
 * never looks like it included an edit that did not happen.
 */
public final class ChangeApplier {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private ChangeApplier() {
	}

	public record Applied(SimulationModel model, List<String> warnings) {
	}

	public static Applied apply(SimulationModel base, List<Change> changes, LocalDate today) {
		SimulationModel model = base;
		List<String> warnings = new ArrayList<>();
		int number = 0;
		for (Change change : changes) {
			number++;
			model = applyOne(model, change, number, today, warnings);
		}
		return new Applied(model, List.copyOf(warnings));
	}

	private static SimulationModel applyOne(SimulationModel m, Change c, int number, LocalDate today, List<String> warnings) {
		BigDecimal v = c.value() == null ? BigDecimal.ZERO : c.value();
		switch (c.type()) {
			case SET_CAPACITY:
				return new SimulationModel(m.domain(), m.name(), v, m.commitments(), m.objectives(), m.monthlyInflow(), m.monthlyOutflow(), m.reserveTarget(), m.risks());
			case SET_MONTHLY_INFLOW:
				return new SimulationModel(m.domain(), m.name(), m.capacity(), m.commitments(), m.objectives(), v, m.monthlyOutflow(), m.reserveTarget(), m.risks());
			case SET_MONTHLY_OUTFLOW:
				return new SimulationModel(m.domain(), m.name(), m.capacity(), m.commitments(), m.objectives(), m.monthlyInflow(), v, m.reserveTarget(), m.risks());
			case SET_RESERVE_TARGET:
				return new SimulationModel(m.domain(), m.name(), m.capacity(), m.commitments(), m.objectives(), m.monthlyInflow(), m.monthlyOutflow(), v, m.risks());
			case ADD_MONTHLY_INFLOW:
				return new SimulationModel(m.domain(), m.name(), m.capacity(), m.commitments(), m.objectives(), m.monthlyInflow().add(v), m.monthlyOutflow(), m.reserveTarget(), m.risks());
			case ADD_MONTHLY_OUTFLOW:
				return new SimulationModel(m.domain(), m.name(), m.capacity(), m.commitments(), m.objectives(), m.monthlyInflow(), m.monthlyOutflow().add(v), m.reserveTarget(), m.risks());
			case SCALE_CAPACITY_PERCENT:
				return new SimulationModel(m.domain(), m.name(), scale(m.capacity(), v), m.commitments(), m.objectives(), m.monthlyInflow(), m.monthlyOutflow(), m.reserveTarget(), m.risks());
			case SCALE_INFLOW_PERCENT:
				return new SimulationModel(m.domain(), m.name(), m.capacity(), m.commitments(), m.objectives(), scale(m.monthlyInflow(), v), m.monthlyOutflow(), m.reserveTarget(), m.risks());
			case SCALE_OUTFLOW_PERCENT:
				return new SimulationModel(m.domain(), m.name(), m.capacity(), m.commitments(), m.objectives(), m.monthlyInflow(), scale(m.monthlyOutflow(), v), m.reserveTarget(), m.risks());
			case SCALE_OBJECTIVE_HOURS_PERCENT:
				return withObjectives(m, m.objectives().stream()
						.map(o -> copy(o, o.status(), o.targetDate(), scale(o.weeklyHours(), v), o.cost())).toList());
			case SCALE_OBJECTIVE_COSTS_PERCENT:
				return withObjectives(m, m.objectives().stream()
						.map(o -> copy(o, o.status(), o.targetDate(), o.weeklyHours(), scale(o.cost(), v))).toList());
			case ADD_COMMITMENT: {
				List<Commitment> list = new ArrayList<>(m.commitments());
				String id = "scenario-commitment-" + number;
				list.add(new Commitment(id, nameOf(c, "New commitment"), PlanningCalculator.scale2(v).multiply(BigDecimal.valueOf(60)), null, null, null, false));
				return withCommitments(m, list);
			}
			case REMOVE_COMMITMENT: {
				List<Commitment> list = new ArrayList<>(m.commitments());
				Commitment hit = list.stream().filter(x -> matches(c.target(), x.id(), x.name())).findFirst().orElse(null);
				if (hit == null) {
					warnings.add(skipped(number, c, "no commitment matches"));
					return m;
				}
				list.remove(hit);
				return withCommitments(m, list);
			}
			case ADD_OBJECTIVE: {
				List<Objective> list = new ArrayList<>(m.objectives());
				list.add(new Objective("scenario-objective-" + number, nameOf(c, "New objective"),
						c.priority() == null ? "MEDIUM" : c.priority(), "PLANNING", c.date(), v,
						c.value2() == null ? BigDecimal.ZERO : c.value2(), BigDecimal.ZERO, List.of()));
				return withObjectives(m, list);
			}
			case REMOVE_OBJECTIVE: {
				Objective hit = find(m, c);
				if (hit == null) {
					warnings.add(skipped(number, c, "no objective matches"));
					return m;
				}
				List<Objective> list = new ArrayList<>(m.objectives());
				list.remove(hit);
				// Anything that depended on the removed objective no longer waits for it.
				list = list.stream().map(o -> o.dependsOn().contains(hit.id())
						? new Objective(o.id(), o.name(), o.priority(), o.status(), o.targetDate(), o.weeklyHours(), o.cost(), o.progressPercent(),
								o.dependsOn().stream().filter(d -> !d.equals(hit.id())).toList())
						: o).toList();
				return withObjectives(m, list);
			}
			case COMPLETE_OBJECTIVE:
				return mapObjective(m, c, number, warnings, o -> new Objective(o.id(), o.name(), o.priority(), "COMPLETED", o.targetDate(),
						o.weeklyHours(), o.cost(), HUNDRED, o.dependsOn()));
			case SET_OBJECTIVE_HOURS:
				return mapObjective(m, c, number, warnings, o -> copy(o, o.status(), o.targetDate(), v, o.cost()));
			case SET_OBJECTIVE_COST:
				return mapObjective(m, c, number, warnings, o -> copy(o, o.status(), o.targetDate(), o.weeklyHours(), v));
			case POSTPONE_OBJECTIVE_MONTHS: {
				int months = v.setScale(0, RoundingMode.HALF_UP).intValue();
				return mapObjective(m, c, number, warnings, o -> copy(o, o.status(),
						(o.targetDate() == null ? today : o.targetDate()).plusMonths(months), o.weeklyHours(), o.cost()));
			}
			default:
				throw new IllegalStateException("Unhandled change type " + c.type());
		}
	}

	/** current * (100 + percent) / 100, never below zero, exact at two decimals. */
	static BigDecimal scale(BigDecimal current, BigDecimal percent) {
		BigDecimal factor = HUNDRED.add(percent == null ? BigDecimal.ZERO : percent);
		return PlanningCalculator.scale2(current.multiply(factor).divide(HUNDRED, 2, RoundingMode.HALF_UP).max(BigDecimal.ZERO));
	}

	private static SimulationModel mapObjective(SimulationModel m, Change c, int number, List<String> warnings,
			java.util.function.UnaryOperator<Objective> edit) {
		Objective hit = find(m, c);
		if (hit == null) {
			warnings.add(skipped(number, c, "no objective matches"));
			return m;
		}
		return withObjectives(m, m.objectives().stream().map(o -> o == hit ? edit.apply(o) : o).toList());
	}

	private static Objective find(SimulationModel m, Change c) {
		return m.objectives().stream().filter(o -> matches(c.target(), o.id(), o.name())).findFirst().orElse(null);
	}

	private static boolean matches(String target, String id, String name) {
		if (target == null || target.isBlank()) {
			return false;
		}
		String t = target.trim();
		return t.equals(id) || t.toLowerCase(Locale.ROOT).equals(name == null ? "" : name.trim().toLowerCase(Locale.ROOT));
	}

	private static Objective copy(Objective o, String status, LocalDate date, BigDecimal hours, BigDecimal cost) {
		return new Objective(o.id(), o.name(), o.priority(), status, date, hours, cost, o.progressPercent(), o.dependsOn());
	}

	private static SimulationModel withObjectives(SimulationModel m, List<Objective> objectives) {
		return new SimulationModel(m.domain(), m.name(), m.capacity(), m.commitments(), objectives, m.monthlyInflow(), m.monthlyOutflow(), m.reserveTarget(), m.risks());
	}

	private static SimulationModel withCommitments(SimulationModel m, List<Commitment> commitments) {
		return new SimulationModel(m.domain(), m.name(), m.capacity(), commitments, m.objectives(), m.monthlyInflow(), m.monthlyOutflow(), m.reserveTarget(), m.risks());
	}

	private static String nameOf(Change c, String fallback) {
		return c.name() == null || c.name().isBlank() ? fallback : c.name().trim();
	}

	private static String skipped(int number, Change c, String why) {
		return "Change " + number + " (" + c.describe() + ") was not applied: " + why + ".";
	}

	public record AppliedKnown(KnownModel known, List<String> warnings) {
	}

	/**
	 * Applies the changes like {@link #apply} and also carries what is known about the result. A change that sets a
	 * value makes it known; a change that only adds to or scales a value that nobody supplied cannot make it known, and
	 * says so in a warning instead of producing a figure on top of a missing base.
	 */
	public static AppliedKnown applyKnown(KnownModel base, List<Change> changes, LocalDate today) {
		SimulationModel model = base.model();
		InputKnowledge k = base.knowledge();
		List<String> warnings = new ArrayList<>();
		int number = 0;
		for (Change change : changes) {
			number++;
			k = knowledgeAfter(model, k, change, number, warnings);
			model = applyOne(model, change, number, today, warnings);
			if ((change.type() == ChangeType.REMOVE_OBJECTIVE || change.type() == ChangeType.COMPLETE_OBJECTIVE) && k.objectivesPresent()) {
				k = k.withObjectivesPresent(model.objectives().stream().anyMatch(Objective::active));
			}
		}
		return new AppliedKnown(new KnownModel(model, k), List.copyOf(warnings));
	}

	private static InputKnowledge knowledgeAfter(SimulationModel m, InputKnowledge k, Change c, int number, List<String> warnings) {
		switch (c.type()) {
			case SET_CAPACITY:
				return k.withCapacity(true);
			case SET_MONTHLY_INFLOW:
				return k.withInflow(true);
			case SET_MONTHLY_OUTFLOW:
				return k.withOutflow(true);
			case SET_RESERVE_TARGET:
				return k.withReserve(true);
			case ADD_MONTHLY_INFLOW:
			case SCALE_INFLOW_PERCENT:
				if (!k.inflow()) {
					warnings.add(unknownBase(number, c, m.domain().inflow()));
				}
				return k;
			case ADD_MONTHLY_OUTFLOW:
			case SCALE_OUTFLOW_PERCENT:
				if (!k.outflow()) {
					warnings.add(unknownBase(number, c, m.domain().outflow()));
				}
				return k;
			case SCALE_CAPACITY_PERCENT:
				if (!k.capacity()) {
					warnings.add(unknownBase(number, c, "weekly capacity"));
				}
				return k;
			case SCALE_OBJECTIVE_HOURS_PERCENT:
				if (!k.objectiveHoursUnknown().isEmpty()) {
					warnings.add("Change " + number + " (" + c.describe() + ") applies only to the " + m.domain().objectives() + " whose weekly hours are known.");
				}
				return k;
			case SCALE_OBJECTIVE_COSTS_PERCENT:
				if (!k.objectiveCostUnknown().isEmpty()) {
					warnings.add("Change " + number + " (" + c.describe() + ") applies only to the " + m.domain().objectives() + " whose cost is known.");
				}
				return k;
			case ADD_OBJECTIVE:
				return k.withObjectivesPresent(true);
			case SET_OBJECTIVE_HOURS: {
				Objective hit = find(m, c);
				return hit == null ? k : k.withoutHoursUnknown(hit.id());
			}
			case SET_OBJECTIVE_COST: {
				Objective hit = find(m, c);
				return hit == null ? k : k.withoutCostUnknown(hit.id());
			}
			default:
				return k;
		}
	}

	private static String unknownBase(int number, Change c, String what) {
		return "Change " + number + " (" + c.describe() + ") changes the " + what + ", which is not known, so the figures that depend on it stay unavailable.";
	}

	/** Types that need a target naming an existing item. */
	public static boolean needsTarget(ChangeType type) {
		return switch (type) {
			case REMOVE_COMMITMENT, REMOVE_OBJECTIVE, COMPLETE_OBJECTIVE, SET_OBJECTIVE_HOURS, SET_OBJECTIVE_COST,
					POSTPONE_OBJECTIVE_MONTHS -> true;
			default -> false;
		};
	}
}
