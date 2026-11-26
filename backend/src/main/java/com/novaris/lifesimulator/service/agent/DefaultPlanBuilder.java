package com.novaris.lifesimulator.service.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.dto.agent.AgentDtos;
import com.novaris.lifesimulator.dto.agent.AgentDtos.AgentPlan;
import com.novaris.lifesimulator.dto.agent.AgentDtos.MissingInfo;
import com.novaris.lifesimulator.dto.agent.AgentDtos.PlanStep;
import com.novaris.lifesimulator.service.agent.CapabilityContract.CapabilityId;
import com.novaris.lifesimulator.service.simulation.InputKnowledge;
import com.novaris.lifesimulator.service.simulation.SimulationModel;

/**
 * The plan Life Simulator uses when no AI plan is available (no provider, a provider failure, or a plan the backend
 * rejected). It is deterministic and rule-based, runs the standard analyses over the saved data and is always labelled
 * DETERMINISTIC_DEFAULT: it is never presented as something the AI produced. It does not invent scenarios, and it adds an
 * analysis only when the facts it needs exist: a word in the objective ("month", "future") is not a reason to project
 * money that nobody gave.
 */
@Component
public class DefaultPlanBuilder {

	/** Only an explicit request for a report adds the report step. */
	private static final String REPORT_WORD = "report";

	public AgentPlan build(String objective, SimulationModel model) {
		return build(objective, model, InputKnowledge.FULL);
	}

	public AgentPlan build(String objective, SimulationModel model, InputKnowledge knowledge) {
		String text = objective == null ? "" : objective.toLowerCase(Locale.ROOT);
		List<PlanStep> steps = new ArrayList<>();
		steps.add(step("get_entity_summary"));
		if (knowledge.objectivesPresent() && model.objectives().stream().anyMatch(o -> o.active())) {
			steps.add(step("prioritize_goals"));
		}
		if (knowledge.balance() || knowledge.capacity() && knowledge.objectivesPresent() || !model.risks().isEmpty()) {
			steps.add(step("analyze_risk"));
		}
		if (text.contains(REPORT_WORD)) {
			steps.add(step("build_report"));
		}
		List<MissingInfo> missing = new ArrayList<>();
		// Nothing saved: no goal, no commitment, no income entry, no expense entry (a default weekly capacity alone is not data).
		boolean nothingSupplied = model.isEmpty() && !knowledge.inflow() && !knowledge.outflow() && !knowledge.objectivesPresent();
		if (nothingSupplied || model.isEmpty() && knowledge.complete()) {
			missing.add(new MissingInfo("data", "QUALITY",
					"Nothing is saved yet. Tell me about your goals, your weekly commitments or your income and expenses, and I will save them."));
		}
		return new AgentPlan(AgentDtos.SCHEMA_VERSION, "Standard overview of the saved data", CapabilityId.PERSONAL_DECISION_SIMULATION.name(), steps,
				List.of("No AI plan was used. The standard analyses were applied to your saved data; no scenarios were assumed."), missing, null,
				List.of("Current figures and findings", "Priorities", "Risk sensitivity"));
	}

	private static PlanStep step(String tool) {
		return new PlanStep(tool, AgentJson.MAPPER.createObjectNode());
	}
}
