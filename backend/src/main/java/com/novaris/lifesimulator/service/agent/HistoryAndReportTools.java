package com.novaris.lifesimulator.service.agent;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.dto.decision.DecisionDtos.ReportDocument;
import com.novaris.lifesimulator.service.DecisionHistoryService;
import com.novaris.lifesimulator.service.agent.CapabilityContract.CapabilityId;
import com.novaris.lifesimulator.service.report.ReportBuilder;

import tools.jackson.databind.JsonNode;

/** The two tools that read what Life Simulator has stored: the user's decision history and a report of the current results. */
public final class HistoryAndReportTools {

	private HistoryAndReportTools() {
	}

	@Component
	public static class GetDecisionHistoryTool implements AgentTool {

		private final DecisionHistoryService history;

		public GetDecisionHistoryTool(DecisionHistoryService history) {
			this.history = history;
		}

		@Override public String name() { return "get_decision_history"; }
		@Override public CapabilityId capability() { return CapabilityId.DECISION_HISTORY_LEARNING; }
		@Override public String description() { return "Reads the signed-in user's recent decisions, analyses and the accuracy of past plans."; }
		@Override public String arguments() { return "limit: 1..10 (default 5)"; }

		@Override
		public ValidatedStep validate(JsonNode args, ValidationContext context) {
			ArgReader reader = new ArgReader(name(), args);
			Integer limit = reader.integer("limit", false, 1, 10);
			reader.throwIfInvalid();
			return new ValidatedStep(name(), limit == null ? 5 : limit);
		}

		@Override
		public StepOutcome execute(ValidatedStep step, ExecutionContext ctx) {
			// Runs under the authenticated request thread, so the history is the signed-in user's own.
			Map<String, Object> snapshot = history.historySnapshot((Integer) step.args());
			return StepOutcome.completed(name(), capability(), AgentJson.tree(snapshot));
		}
	}

	@Component
	public static class BuildReportTool implements AgentTool {

		@Override public String name() { return "build_report"; }
		@Override public CapabilityId capability() { return CapabilityId.DECISION_REPORTS_INSIGHTS; }
		@Override public String description() { return "Builds a readable report with insights from the results of the other steps of this plan. It never recalculates."; }
		@Override public String arguments() { return "none (must be the last step)"; }

		@Override
		public ValidatedStep validate(JsonNode args, ValidationContext context) {
			new ArgReader(name(), args).throwIfInvalid();
			return new ValidatedStep(name(), Map.of());
		}

		@Override
		public StepOutcome execute(ValidatedStep step, ExecutionContext ctx) {
			if (ctx.priorData().isEmpty()) {
				return StepOutcome.skipped(name(), capability(), "There are no results to report: no earlier step completed.");
			}
			ReportDocument document = ReportBuilder.build(new ReportBuilder.Input("Analysis report",
					ctx.model().name() + " (" + ctx.model().domain().name() + ")", ctx.objective(),
					com.novaris.lifesimulator.service.simulation.SimulationEngine.VERSION, null, Instant.now(), ctx.priorData(), null,
					List.of(), List.of(), null));
			return StepOutcome.completed(name(), capability(), AgentJson.tree(document));
		}
	}
}
