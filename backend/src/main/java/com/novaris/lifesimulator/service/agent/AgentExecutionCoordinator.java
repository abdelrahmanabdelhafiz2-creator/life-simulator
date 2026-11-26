package com.novaris.lifesimulator.service.agent;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.service.agent.AgentPlanValidator.ValidatedPlan;
import com.novaris.lifesimulator.service.agent.AgentTool.ExecutionContext;
import com.novaris.lifesimulator.service.agent.AgentTool.StepOutcome;
import com.novaris.lifesimulator.service.agent.AgentTool.ValidatedStep;
import com.novaris.lifesimulator.service.simulation.InputKnowledge;
import com.novaris.lifesimulator.service.simulation.KnownModel;
import com.novaris.lifesimulator.service.simulation.SimulationModel;

import tools.jackson.databind.JsonNode;

/**
 * Runs a validated plan. Steps run in order over the immutable model; a step that fails does not stop the others, so
 * one unavailable analysis never blocks the rest. A time budget bounds the whole run. Only registered tools run, and
 * only with arguments that were already validated.
 */
@Component
public class AgentExecutionCoordinator {

	private static final Logger log = LoggerFactory.getLogger(AgentExecutionCoordinator.class);
	/** Total wall-clock budget for all steps of one analysis. */
	static final long BUDGET_MILLIS = 30_000;

	private final ToolRegistry registry;

	public AgentExecutionCoordinator(ToolRegistry registry) {
		this.registry = registry;
	}

	public record Execution(List<StepOutcome> steps, long elapsedMillis) {
		public boolean allCompleted() {
			return steps.stream().allMatch(s -> s.status() == StepOutcome.Status.COMPLETED);
		}
	}

	public Execution execute(ValidatedPlan plan, SimulationModel model, UUID entityId, UUID userId, LocalDate today, String objective) {
		return execute(plan, new KnownModel(model, InputKnowledge.FULL), entityId, userId, today, objective);
	}

	public Execution execute(ValidatedPlan plan, KnownModel known, UUID entityId, UUID userId, LocalDate today, String objective) {
		SimulationModel model = known.model();
		long started = System.nanoTime();
		List<StepOutcome> outcomes = new ArrayList<>();
		Map<String, JsonNode> prior = new LinkedHashMap<>();
		for (ValidatedStep step : plan.steps()) {
			AgentTool tool = registry.find(step.tool()).orElseThrow(() -> new IllegalStateException("Validated step names an unregistered tool."));
			long elapsed = (System.nanoTime() - started) / 1_000_000;
			if (elapsed > BUDGET_MILLIS) {
				outcomes.add(StepOutcome.skipped(tool.name(), tool.capability(), "Skipped: the time budget for this analysis was used up."));
				continue;
			}
			try {
				StepOutcome outcome = tool.execute(step, new ExecutionContext(model, entityId, userId, today, objective, Map.copyOf(prior), known.knowledge()));
				outcomes.add(outcome);
				if (outcome.status() == StepOutcome.Status.COMPLETED && outcome.data() != null) {
					prior.put(tool.name(), outcome.data());
				}
			}
			catch (RuntimeException e) {
				log.warn("agent_step_failed tool={} error={}", tool.name(), e.getClass().getSimpleName());
				outcomes.add(StepOutcome.failed(tool.name(), tool.capability(), failureMessage(e)));
			}
		}
		return new Execution(outcomes, (System.nanoTime() - started) / 1_000_000);
	}

	private static String failureMessage(RuntimeException e) {
		if (e instanceof IllegalArgumentException && e.getMessage() != null) {
			return e.getMessage();
		}
		return "This analysis step could not be completed.";
	}
}
