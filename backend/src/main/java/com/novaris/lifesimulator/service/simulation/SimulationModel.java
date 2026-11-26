package com.novaris.lifesimulator.service.simulation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.novaris.lifesimulator.service.PlanningCalculator;

/**
 * The domain-neutral input of the universal engine. An individual's goals and schedule, a company's objectives and
 * costs and a platform's initiatives and load all become this one shape (see {@link ModelAssembler}); the engine
 * never looks at where the data came from.
 *
 * <p>All amounts are exact decimals at scale 2. Time is weekly effort hours; money is per month.
 */
public record SimulationModel(
		DomainConfiguration domain,
		String name,
		BigDecimal capacity,
		List<Commitment> commitments,
		List<Objective> objectives,
		BigDecimal monthlyInflow,
		BigDecimal monthlyOutflow,
		BigDecimal reserveTarget,
		List<RiskFactor> risks) {

	/**
	 * Weekly effort already spoken for. {@code weeklyMinutes} is the exact average minutes per week (recurrence
	 * already applied; a cancelled commitment is 0). {@code dayOfWeek}, {@code startMinute} and
	 * {@code durationMinutes} are present only for fixed, dated commitments and enable the overlap rule.
	 */
	public record Commitment(String id, String name, BigDecimal weeklyMinutes, Integer dayOfWeek, Integer startMinute,
			Integer durationMinutes, boolean fixed) {
		public Commitment {
			weeklyMinutes = weeklyMinutes == null ? BigDecimal.ZERO : weeklyMinutes;
		}

		public static Commitment ofWeeklyHours(String id, String name, BigDecimal hours) {
			return new Commitment(id, name, PlanningCalculator.scale2(hours).multiply(BigDecimal.valueOf(60)), null, null, null, false);
		}
	}

	/** Something being pursued: a personal goal, a company objective, a platform initiative. */
	public record Objective(String id, String name, String priority, String status, LocalDate targetDate,
			BigDecimal weeklyHours, BigDecimal cost, BigDecimal progressPercent, List<String> dependsOn) {
		public Objective {
			priority = priority == null ? "MEDIUM" : priority;
			status = status == null ? "PLANNING" : status;
			weeklyHours = PlanningCalculator.scale2(weeklyHours);
			cost = PlanningCalculator.scale2(cost);
			progressPercent = PlanningCalculator.scale2(progressPercent);
			dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
		}

		public boolean active() {
			return PlanningCalculator.isActiveStatus(status);
		}

		public boolean fundedByPlan() {
			return PlanningCalculator.countsTowardBudgetStatus(status);
		}
	}

	/**
	 * Something that could go wrong. {@code probability} (0..1) is present only when a person supplied it; the engine
	 * never invents one. Impacts are the harm if it happens (money per month, effort hours per week).
	 */
	public record RiskFactor(String id, String name, BigDecimal probability, BigDecimal monthlyImpact,
			BigDecimal weeklyHoursImpact) {
		public RiskFactor {
			monthlyImpact = PlanningCalculator.scale2(monthlyImpact);
			weeklyHoursImpact = PlanningCalculator.scale2(weeklyHoursImpact);
		}
	}

	public SimulationModel {
		capacity = PlanningCalculator.scale2(capacity);
		monthlyInflow = PlanningCalculator.scale2(monthlyInflow);
		monthlyOutflow = PlanningCalculator.scale2(monthlyOutflow);
		reserveTarget = PlanningCalculator.scale2(reserveTarget);
		commitments = commitments == null ? List.of() : List.copyOf(commitments);
		objectives = objectives == null ? List.of() : List.copyOf(objectives);
		risks = risks == null ? List.of() : List.copyOf(risks);
		Set<String> ids = new HashSet<>();
		for (Objective o : objectives) {
			if (!ids.add(o.id())) {
				throw new IllegalArgumentException("Duplicate objective id " + o.id());
			}
		}
	}

	public BigDecimal committedHours() {
		BigDecimal minutes = BigDecimal.ZERO;
		for (Commitment c : commitments) {
			minutes = minutes.add(c.weeklyMinutes());
		}
		return PlanningCalculator.hoursFromMinutes(minutes);
	}

	public BigDecimal availableHours() {
		return PlanningCalculator.availableWeeklyHours(capacity, committedHours());
	}

	public BigDecimal requiredHours() {
		return sumHours(false);
	}

	public BigDecimal highPriorityRequiredHours() {
		return sumHours(true);
	}

	private BigDecimal sumHours(boolean highOnly) {
		BigDecimal total = BigDecimal.ZERO;
		for (Objective o : objectives) {
			if (o.active() && (!highOnly || "HIGH".equals(o.priority()))) {
				total = total.add(o.weeklyHours());
			}
		}
		return PlanningCalculator.scale2(total);
	}

	public BigDecimal activeObjectiveCost() {
		BigDecimal total = BigDecimal.ZERO;
		for (Objective o : objectives) {
			if (o.fundedByPlan()) {
				total = total.add(o.cost());
			}
		}
		return PlanningCalculator.scale2(total);
	}

	public BigDecimal monthlyBalance() {
		return PlanningCalculator.monthlyBalance(monthlyInflow, monthlyOutflow);
	}

	/**
	 * True when nothing has been saved that the plan could be judged on: no objective, commitment, risk or money flow.
	 * A capacity alone (an individual always has a default weekly capacity) does not count as data.
	 */
	public boolean isEmpty() {
		return objectives.isEmpty() && commitments.isEmpty() && risks.isEmpty()
				&& monthlyInflow.signum() == 0 && monthlyOutflow.signum() == 0;
	}
}
