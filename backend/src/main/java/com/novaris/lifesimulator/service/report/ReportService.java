package com.novaris.lifesimulator.service.report;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.novaris.lifesimulator.dto.decision.DecisionDtos.DecisionDetail;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.ReportDocument;
import com.novaris.lifesimulator.entity.AnalysisRun;
import com.novaris.lifesimulator.service.DecisionHistoryService;
import com.novaris.lifesimulator.service.agent.AgentJson;

import tools.jackson.databind.JsonNode;

/** Builds a report for a stored analysis run. The run belongs to the signed-in account or it is a 404. */
@Service
public class ReportService {

	private final DecisionHistoryService history;

	public ReportService(DecisionHistoryService history) {
		this.history = history;
	}

	public ReportDocument forRun(UUID runId) {
		AnalysisRun run = history.getRun(runId);
		JsonNode stored = AgentJson.MAPPER.readTree(run.getResultsJson());
		Map<String, JsonNode> steps = new LinkedHashMap<>();
		for (JsonNode step : stored.path("steps")) {
			if ("COMPLETED".equals(step.path("status").asString("")) && !step.path("data").isMissingNode() && !step.path("data").isNull()) {
				steps.put(step.path("tool").asString(), step.path("data"));
			}
		}
		JsonNode narrative = stored.path("narrative").path("content");
		DecisionDetail decision = run.getDecisionId() == null ? null : history.detail(run.getDecisionId());
		List<String> assumptions = new java.util.ArrayList<>();
		stored.path("assumptions").forEach(a -> assumptions.add(a.asString()));
		List<String> warnings = new java.util.ArrayList<>();
		stored.path("warnings").forEach(a -> warnings.add(a.asString()));
		// What the analysis could not calculate, from the coverage it stored: the report says so instead of leaving a silent gap.
		JsonNode coverage = stored.path("coverage");
		java.util.List<String> unknown = new java.util.ArrayList<>();
		coverage.path("unknownInputs").forEach(u -> unknown.add(u.asString()));
		if (!unknown.isEmpty()) {
			warnings.add("Not calculated, because it was not recorded: " + String.join("; ", unknown) + ". A dash (-) in this report means the figure could not be calculated, not that it is zero.");
		}
		coverage.path("assumptions").forEach(a -> {
			if (!assumptions.contains(a.asString())) assumptions.add(a.asString());
		});
		java.util.Set<String> partial = new java.util.HashSet<>();
		coverage.path("metrics").forEach(m -> {
			if ("PARTIAL".equals(m.path("status").asString(""))) partial.add(m.path("key").asString(""));
		});
		String subject = stored.path("entityName").asString("Your plan") + " (" + stored.path("entityKind").asString("INDIVIDUAL") + ")";
		String title = decision != null ? "Decision report: " + decision.decision().title() + ", version " + run.getVersion()
				: "Analysis report";
		return ReportBuilder.build(new ReportBuilder.Input(title, subject, run.getObjective(), run.getEngineVersion(),
				stored.path("promptVersion").asString(null), run.getCreatedAt(), steps, narrative.isMissingNode() ? null : narrative,
				assumptions, warnings, decision, partial));
	}

	public String export(UUID runId, String format) {
		ReportDocument report = forRun(runId);
		return switch (format == null ? "json" : format.toLowerCase(java.util.Locale.ROOT)) {
			case "csv" -> ReportExporter.csv(report);
			case "html" -> ReportExporter.html(report);
			default -> ReportExporter.json(report);
		};
	}
}
