package com.novaris.lifesimulator.service.agent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.dto.agent.AgentDtos;
import com.novaris.lifesimulator.dto.agent.AgentDtos.AgentPlan;
import com.novaris.lifesimulator.dto.agent.AgentDtos.MissingInfo;
import com.novaris.lifesimulator.dto.agent.AgentDtos.PlanStep;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.DataCoverage;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.MetricStatus;
import com.novaris.lifesimulator.service.agent.CapabilityContract.CapabilityId;
import com.novaris.lifesimulator.service.decision.DecisionModelAssembler.Assembled;
import com.novaris.lifesimulator.service.simulation.Change;
import com.novaris.lifesimulator.service.simulation.CoverageAssessor;
import com.novaris.lifesimulator.service.simulation.InputKnowledge;
import com.novaris.lifesimulator.service.simulation.SimulationEngine.Scenario;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Objective;

import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Builds the analysis plan from the decision input, by rules and not by a model: which analyses are worth running follows
 * from which facts exist. A step is included only when what it needs is known, so the plan never contains an analysis that
 * can only say "unknown"; what is missing is reported once, by the summary's coverage and by the follow-up questions. The
 * arguments (alternatives, horizon, opening balance) come from the recorded values, never from a keyword in a sentence.
 * The plan then goes through the same validation as any other plan.
 */
@Component
public class DecisionPlanBuilder {

	public static final int DEFAULT_HORIZON_MONTHS = 12;
	/** Alternatives projected month by month (the plan has at most 8 steps). */
	static final int MAX_PROJECTED_ALTERNATIVES = 2;

	public AgentPlan build(Assembled assembled, String objective) {
		var known = assembled.known();
		InputKnowledge k = known.knowledge();
		List<Scenario> scenarios = assembled.scenarios();
		List<PlanStep> steps = new ArrayList<>();
		List<String> assumptions = new ArrayList<>(assembled.notes());
		steps.add(step("get_entity_summary", AgentJson.MAPPER.createObjectNode()));

		// A savings goal is evaluated only when every input of its contract is recorded (see EngineRequirements).
		boolean savingsGoal = assembled.savingsTarget() != null && assembled.savingsTarget().signum() > 0 && assembled.horizonMonths() != null
				&& assembled.savingsStart() != null && k.inflow() && k.outflow();
		if (savingsGoal) {
			ObjectNode args = AgentJson.MAPPER.createObjectNode();
			args.put("target", assembled.savingsTarget());
			args.put("months", assembled.horizonMonths());
			args.put("startingSavings", assembled.savingsStart().max(BigDecimal.ZERO));
			steps.add(step("evaluate_savings_goal", args));
		}

		if (!scenarios.isEmpty()) {
			steps.add(step("run_simulation", AgentJson.MAPPER.createObjectNode().set("scenarios", scenarioArray(scenarios))));
			steps.add(step("compare_alternatives", AgentJson.MAPPER.createObjectNode().set("alternatives", scenarioArray(scenarios))));
		}
		boolean objectives = known.model().objectives().stream().anyMatch(Objective::active);
		if (objectives) {
			steps.add(step("prioritize_goals", AgentJson.MAPPER.createObjectNode()));
		}
		boolean timeKnown = k.capacity() && k.objectivesPresent();
		boolean anythingProjectable = k.balance() || timeKnown;
		boolean datedObjective = known.model().objectives().stream().anyMatch(o -> o.active() && o.targetDate() != null);
		if (anythingProjectable && (!scenarios.isEmpty() || datedObjective || assembled.horizonMonths() != null)) {
			int months = assembled.horizonMonths() == null ? DEFAULT_HORIZON_MONTHS : assembled.horizonMonths();
			if (assembled.horizonMonths() == null) {
				assumptions.add("No time horizon was given, so the projection looks " + DEFAULT_HORIZON_MONTHS + " months ahead.");
			}
			steps.add(step("project_trajectory", trajectoryArgs(months, assembled.openingBalance(), List.of())));
			int projected = 0;
			for (Scenario s : scenarios) {
				if (projected++ >= MAX_PROJECTED_ALTERNATIVES) {
					assumptions.add("Only the first " + MAX_PROJECTED_ALTERNATIVES + " alternatives are projected month by month; all of them are simulated and compared.");
					break;
				}
				steps.add(step("project_trajectory", trajectoryArgs(months, assembled.openingBalance(), s.changes())));
			}
		}
		if (anythingProjectable || !known.model().risks().isEmpty()) {
			steps.add(step("analyze_risk", AgentJson.MAPPER.createObjectNode()));
		}

		DataCoverage coverage = CoverageAssessor.assess(known.model(), k);
		List<MissingInfo> missing = new ArrayList<>();
		for (MetricStatus m : coverage.metrics()) {
			if ("UNAVAILABLE".equals(m.status()) && !m.needs().isEmpty() && missing.size() < 5 && isCore(m.key())) {
				missing.add(new MissingInfo(m.key(), "QUALITY", "Could you tell me: " + m.needs().get(0).toLowerCase(java.util.Locale.ROOT) + "? (optional; it makes \"" + m.label().toLowerCase(java.util.Locale.ROOT) + "\" possible)"));
			}
		}
		CapabilityId capability = !scenarios.isEmpty() ? CapabilityId.ADVANCED_DECISION_INTELLIGENCE
				: objectives && !savingsGoal ? CapabilityId.GOAL_OPTIMIZATION_PRIORITIZATION : CapabilityId.PERSONAL_DECISION_SIMULATION;
		assumptions.add("This analysis was built from your recorded decision inputs, not from a keyword in a sentence; nothing was assumed beyond what is listed here.");
		return new AgentPlan(AgentDtos.SCHEMA_VERSION, objective == null || objective.isBlank() ? "Analysis of the recorded decision inputs" : objective,
				capability.name(), steps, assumptions, missing, null, List.of("What can be calculated from what you told me", "What could not be calculated and why"));
	}

	private static boolean isCore(String key) {
		return switch (key) {
			case "WEEKLY_TIME_AVAILABLE", "MONTHLY_INFLOW", "MONTHLY_OUTFLOW", "MONTHLY_BALANCE", "WEEKLY_TIME_REQUIRED" -> true;
			default -> false;
		};
	}

	private static PlanStep step(String tool, tools.jackson.databind.JsonNode args) {
		return new PlanStep(tool, args);
	}

	private static ObjectNode trajectoryArgs(int months, BigDecimal opening, List<Change> changes) {
		ObjectNode args = AgentJson.MAPPER.createObjectNode();
		args.put("months", months);
		if (opening != null) {
			args.put("openingBalance", opening);
		}
		if (!changes.isEmpty()) {
			ArrayNode array = args.putArray("changes");
			changes.forEach(c -> array.add(changeNode(c)));
		}
		return args;
	}

	private static ArrayNode scenarioArray(List<Scenario> scenarios) {
		ArrayNode array = AgentJson.MAPPER.createArrayNode();
		for (Scenario s : scenarios) {
			ObjectNode node = array.addObject();
			node.put("name", s.name());
			ArrayNode changes = node.putArray("changes");
			s.changes().forEach(c -> changes.add(changeNode(c)));
		}
		return array;
	}

	/** One typed change as plan arguments (the same shape a model's plan uses, so one validator checks both). */
	static ObjectNode changeNode(Change c) {
		ObjectNode node = AgentJson.MAPPER.createObjectNode();
		node.put("type", c.type().name());
		if (c.target() != null) {
			node.put("target", c.target());
		}
		if (c.name() != null) {
			node.put("name", c.name());
		}
		if (c.value() != null) {
			node.put("value", c.value());
		}
		if (c.value2() != null) {
			node.put("value2", c.value2());
		}
		if (c.priority() != null) {
			node.put("priority", c.priority());
		}
		if (c.date() != null) {
			node.put("date", c.date().toString());
		}
		if (c.effectiveMonth() > 0) {
			node.put("effectiveMonth", c.effectiveMonth());
		}
		return node;
	}
}
