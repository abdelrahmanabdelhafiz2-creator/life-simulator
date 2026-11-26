package com.novaris.lifesimulator.service.report;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.novaris.lifesimulator.dto.decision.DecisionDtos.DecisionDetail;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.ReportDocument;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.ReportRow;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.ReportSection;

import tools.jackson.databind.JsonNode;

/**
 * Assembles a readable report from <b>stored, verified results</b>. It formats and arranges; it never calculates. Every
 * figure is printed exactly as the engine produced it (the same decimal text), so a number in a report always equals the
 * number in the analysis it cites.
 */
public final class ReportBuilder {

	/**
	 * @param steps          results by tool name
	 * @param narrative      the explanation shown to the user, if any
	 * @param partialMetrics keys of the figures the analysis could calculate only from the part that was recorded (lower or upper bounds)
	 */
	public record Input(String title, String subject, String objective, String engineVersion, String promptVersion, Instant createdAt,
			Map<String, JsonNode> steps, JsonNode narrative, List<String> assumptions, List<String> warnings, DecisionDetail decision,
			java.util.Set<String> partialMetrics) {

		public Input {
			partialMetrics = partialMetrics == null ? java.util.Set.of() : java.util.Set.copyOf(partialMetrics);
		}

		public Input(String title, String subject, String objective, String engineVersion, String promptVersion, Instant createdAt,
				Map<String, JsonNode> steps, JsonNode narrative, List<String> assumptions, List<String> warnings, DecisionDetail decision) {
			this(title, subject, objective, engineVersion, promptVersion, createdAt, steps, narrative, assumptions, warnings, decision, java.util.Set.of());
		}
	}

	private ReportBuilder() {
	}

	public static ReportDocument build(Input in) {
		List<ReportSection> sections = new ArrayList<>();
		JsonNode summary = in.steps().get("get_entity_summary");
		JsonNode simulation = in.steps().get("run_simulation");
		JsonNode comparison = in.steps().get("compare_alternatives");
		JsonNode trajectory = in.steps().get("project_trajectory");
		JsonNode risk = in.steps().get("analyze_risk");
		JsonNode priorities = in.steps().get("prioritize_goals");
		JsonNode history = in.steps().get("get_decision_history");

		sections.add(summarySection(in));
		if (summary != null) sections.add(planSection(summary.path("result"), in.partialMetrics()));
		if (simulation != null && simulation.path("scenarios").size() > 0) sections.add(scenarioSection(simulation));
		if (comparison != null) sections.add(comparisonSection(comparison));
		if (trajectory != null) sections.add(trajectorySection(trajectory));
		if (risk != null) sections.add(riskSection(risk));
		if (priorities != null) sections.add(prioritySection(priorities));
		if (history != null) sections.add(historySection(history));
		if (in.decision() != null) sections.add(decisionSection(in.decision()));

		List<String> assumptions = new ArrayList<>(in.assumptions());
		for (JsonNode data : in.steps().values()) {
			for (JsonNode a : data.path("assumptions")) {
				if (!assumptions.contains(a.asString())) assumptions.add(a.asString());
			}
		}
		for (JsonNode a : in.steps().getOrDefault("get_entity_summary", MissingNode.EMPTY).path("result").path("assumptions")) {
			if (!assumptions.contains(a.asString())) assumptions.add(a.asString());
		}
		List<String> limitations = new ArrayList<>(in.warnings());
		if (in.narrative() != null) {
			for (JsonNode l : in.narrative().path("limitations")) limitations.add(l.asString());
		}
		limitations.add("Figures are exact results of Life Simulator's deterministic engine on the saved data at the time of the analysis. Projections are consequences of saved figures and stated assumptions, not predictions.");
		return new ReportDocument(in.title(), in.subject(), in.objective(), in.engineVersion(), in.promptVersion(), in.createdAt(), sections,
				InsightRules.insights(in.steps()), assumptions, limitations);
	}

	/** Shared empty node so optional paths can be read without null checks. */
	private static final class MissingNode {
		static final JsonNode EMPTY = com.novaris.lifesimulator.service.agent.AgentJson.MAPPER.missingNode();
	}

	/* ---------- sections ---------- */

	private static ReportSection summarySection(Input in) {
		List<ReportRow> rows = new ArrayList<>();
		rows.add(new ReportRow("Subject", in.subject()));
		rows.add(new ReportRow("Objective", in.objective() == null ? "-" : in.objective()));
		rows.add(new ReportRow("Engine version", in.engineVersion()));
		if (in.promptVersion() != null) rows.add(new ReportRow("Master prompt version", in.promptVersion()));
		rows.add(new ReportRow("Analysed at", String.valueOf(in.createdAt())));
		List<String> notes = new ArrayList<>();
		if (in.narrative() != null && !in.narrative().path("summary").asString("").isBlank()) {
			notes.add(in.narrative().path("summary").asString());
			in.narrative().path("keyFindings").forEach(f -> notes.add("Finding: " + f.asString()));
			in.narrative().path("recommendations").forEach(f -> notes.add("Suggestion: " + f.asString()));
		}
		return new ReportSection("summary", "Summary", rows, notes);
	}

	private static ReportSection planSection(JsonNode result, java.util.Set<String> partial) {
		JsonNode b = result.path("baseline");
		List<ReportRow> rows = new ArrayList<>();
		rows.add(new ReportRow("Weekly capacity", hours(b, "weeklyCapacity")));
		rows.add(new ReportRow("Committed", hours(b, "committed")));
		rows.add(new ReportRow("Available", hours(b, "available")));
		rows.add(new ReportRow("Required by active objectives", bound(hours(b, "required"), partial.contains("WEEKLY_TIME_REQUIRED"), "at least")));
		rows.add(new ReportRow("Weekly time balance", bound(hours(b, "timeBalance"), partial.contains("WEEKLY_TIME_BALANCE"), "at most")));
		rows.add(new ReportRow("Monthly inflow", money(b, "monthlyInflow")));
		rows.add(new ReportRow("Monthly outflow", money(b, "monthlyOutflow")));
		rows.add(new ReportRow("Monthly balance", money(b, "monthlyBalance")));
		rows.add(new ReportRow("Reserve target", money(b, "reserveTarget")));
		rows.add(new ReportRow("Balance minus reserve target", money(b, "reserveGap")));
		rows.add(new ReportRow("Active objective cost", bound(money(b, "activeObjectiveCost"), partial.contains("OBJECTIVE_COST"), "at least")));
		rows.add(new ReportRow("Findings", b.path("conflictCount").asString("0")));
		List<String> notes = new ArrayList<>();
		for (JsonNode c : result.path("baselineConflicts")) {
			notes.add(c.path("severity").asString("") + ": " + c.path("title").asString("") + ". " + c.path("explanation").asString(""));
		}
		return new ReportSection("current-plan", "Current plan", rows, notes);
	}

	private static ReportSection scenarioSection(JsonNode sim) {
		List<ReportRow> rows = new ArrayList<>();
		List<String> notes = new ArrayList<>();
		for (JsonNode s : sim.path("scenarios")) {
			String name = s.path("name").asString("Scenario");
			rows.add(new ReportRow(name + ": monthly balance", money(s.path("metrics"), "monthlyBalance") + " (change " + money(s.path("deltas"), "monthlyBalance") + ")"));
			rows.add(new ReportRow(name + ": weekly time balance", hours(s.path("metrics"), "timeBalance") + " (change " + hours(s.path("deltas"), "timeBalance") + ")"));
			rows.add(new ReportRow(name + ": findings", s.path("metrics").path("conflictCount").asString("0") + " (change " + s.path("deltas").path("conflictCount").asString("0") + ")"));
			s.path("addedConflicts").forEach(c -> notes.add(name + " adds: " + c.path("title").asString("")));
			s.path("resolvedConflicts").forEach(c -> notes.add(name + " resolves: " + c.path("title").asString("")));
			s.path("warnings").forEach(w -> notes.add(w.asString()));
		}
		return new ReportSection("scenarios", "What-if scenarios", rows, notes);
	}

	private static ReportSection comparisonSection(JsonNode c) {
		List<ReportRow> rows = new ArrayList<>();
		for (JsonNode a : c.path("ranking")) {
			rows.add(new ReportRow("#" + a.path("rank").asString("") + " " + a.path("name").asString(""),
					"score " + a.path("totalScore").decimalValue().toPlainString()));
		}
		List<String> notes = new ArrayList<>();
		c.path("tradeOffs").forEach(t -> notes.add(t.asString()));
		notes.add(c.path("rankingStable").asBoolean(true)
				? "The ranking did not change when each criterion was ignored or counted twice."
				: "The ranking changes when criteria weights change; treat it as a prompt for discussion.");
		c.path("rankingChangesWhen").forEach(t -> notes.add(t.asString()));
		return new ReportSection("alternatives", "Alternatives compared", rows, notes);
	}

	private static ReportSection trajectorySection(JsonNode t) {
		List<ReportRow> rows = new ArrayList<>();
		rows.add(new ReportRow("Horizon", t.path("months").asString("") + " months"));
		rows.add(new ReportRow("Opening balance", money(t, "openingBalance") + (t.path("openingBalanceAssumed").asBoolean(false) ? " (assumed)" : "")));
		// A dash means the figure could not be calculated from what was recorded (for example income or expenses are unknown), never zero.
		rows.add(new ReportRow("Ending balance after due objective costs", money(t, "endingFundedBalance")));
		rows.add(new ReportRow("First month with a time deficit", month(t.path("firstTimeDeficitMonth"))));
		rows.add(new ReportRow("First month funding falls short", month(t.path("firstFundingShortfallMonth"))));
		t.path("firstConflictMonthByType").propertyNames().forEach(type -> rows.add(new ReportRow("First " + type, "month " + t.path("firstConflictMonthByType").path(type).asString(""))));
		List<String> notes = new ArrayList<>();
		for (JsonNode o : t.path("objectiveOutlook")) {
			notes.add(o.path("name").asString("") + " (due month " + o.path("dueMonth").asString("") + "): "
					+ triState(o.path("fundedAtDue"), "funded", "not fully funded", "funding not known") + ", "
					+ triState(o.path("timeFeasibleAtDue"), "time available", "time short", "time not known") + ".");
		}
		return new ReportSection("trajectory", "Long-term trajectory", rows, notes);
	}

	private static ReportSection riskSection(JsonNode r) {
		List<ReportRow> rows = new ArrayList<>();
		rows.add(new ReportRow("Money drivers by impact", join(r.path("moneyDriversByImpact"))));
		rows.add(new ReportRow("Time drivers by impact", join(r.path("timeDriversByImpact"))));
		for (JsonNode m : r.path("margins")) {
			rows.add(new ReportRow(m.path("description").asString(""), m.path("value").isNull() ? "not applicable" : m.path("value").decimalValue().toPlainString() + " " + m.path("unit").asString("")));
		}
		JsonNode reg = r.path("register");
		List<String> notes = new ArrayList<>();
		if (!reg.isMissingNode() && !reg.isNull()) {
			rows.add(new ReportRow("Monthly balance if every weighted risk happened as expected", money(reg, "expectedMonthlyBalance")));
			rows.add(new ReportRow("Monthly balance if every listed risk happened", money(reg, "worstCaseMonthlyBalance")));
			reg.path("items").forEach(i -> {
				if (i.path("note").asString("").isBlank() == false) notes.add(i.path("name").asString("") + ": " + i.path("note").asString());
			});
		}
		JsonNode s = r.path("sampling");
		if (!s.isMissingNode() && !s.isNull()) {
			rows.add(new ReportRow("Sampled monthly balance (10th / 50th / 90th percentile)", plain(s.path("monthlyBalance"), "p10") + " / "
					+ plain(s.path("monthlyBalance"), "p50") + " / " + plain(s.path("monthlyBalance"), "p90")));
			rows.add(new ReportRow("Share of draws below the reserve target", plain(s, "probabilityBalanceBelowReserve")));
			notes.add("Sampling estimate from your ranges: " + s.path("samples").asString("") + " draws, seed " + s.path("seed").asString("") + ".");
		}
		return new ReportSection("risks", "Risks and uncertainty", rows, notes);
	}

	private static ReportSection prioritySection(JsonNode p) {
		List<ReportRow> rows = new ArrayList<>();
		for (JsonNode o : p.path("objectives")) {
			rows.add(new ReportRow(o.path("rank").asString("") + ". " + o.path("name").asString(""),
					o.path("decision").asString("") + ": " + o.path("reason").asString("")));
		}
		rows.add(new ReportRow("Selected weekly hours", hours(p, "selectedHours") + " of " + hours(p, "availableHours") + " available"));
		rows.add(new ReportRow("Selected cost", money(p, "selectedCost") + " of " + money(p, "fundingLimit")));
		List<String> notes = new ArrayList<>();
		notes.add(p.path("fundingBasis").asString(""));
		return new ReportSection("priorities", "Priorities", rows, notes);
	}

	private static ReportSection historySection(JsonNode h) {
		List<ReportRow> rows = new ArrayList<>();
		for (JsonNode d : h.path("decisions")) {
			rows.add(new ReportRow(d.path("title").asString(""), d.path("status").asString("") + (d.path("chosenAlternative").isNull() ? "" : ", chose " + d.path("chosenAlternative").asString(""))));
		}
		return new ReportSection("history", "Decision history", rows, List.of());
	}

	private static ReportSection decisionSection(DecisionDetail d) {
		List<ReportRow> rows = new ArrayList<>();
		rows.add(new ReportRow("Decision", d.decision().title()));
		rows.add(new ReportRow("Status", d.decision().status()));
		if (d.decision().chosenAlternative() != null) rows.add(new ReportRow("Chosen alternative", d.decision().chosenAlternative()));
		if (d.decision().rationale() != null) rows.add(new ReportRow("Reason", d.decision().rationale()));
		rows.add(new ReportRow("Analysis versions", String.valueOf(d.analyses().size())));
		d.outcomes().forEach(o -> rows.add(new ReportRow("Outcome " + o.metric(), "planned " + (o.planned() == null ? "not recorded" : o.planned().toPlainString())
				+ ", actual " + o.actual().toPlainString() + (o.error() == null ? "" : ", error " + o.error().toPlainString()))));
		return new ReportSection("decision", "Decision record", rows, List.of());
	}

	/* ---------- formatting (no arithmetic) ---------- */

	private static String money(JsonNode node, String field) {
		// No currency symbol: the stored amounts carry no currency, and the report must not present them as dollars.
		return node.path(field).isMissingNode() || node.path(field).isNull() ? "-" : node.path(field).decimalValue().toPlainString();
	}

	private static String hours(JsonNode node, String field) {
		return node.path(field).isMissingNode() || node.path(field).isNull() ? "-" : node.path(field).decimalValue().toPlainString() + " h";
	}

	/** A figure calculated from only the part that was recorded says so: "(at least)" or "(at most)". A dash stays a dash. */
	private static String bound(String formatted, boolean partial, String word) {
		return partial && !"-".equals(formatted) ? formatted + " (" + word + ")" : formatted;
	}

	/** A bare number, or a dash when the figure could not be calculated. */
	private static String plain(JsonNode node, String field) {
		JsonNode v = node.path(field);
		return v.isMissingNode() || v.isNull() || !v.isNumber() ? "-" : v.decimalValue().toPlainString();
	}

	/** A yes/no finding that may also be "not known": the engine reports null when its inputs were not supplied. */
	private static String triState(JsonNode node, String yes, String no, String unknown) {
		if (node.isMissingNode() || node.isNull()) {
			return unknown;
		}
		return node.asBoolean() ? yes : no;
	}

	private static String month(JsonNode node) {
		return node.isMissingNode() || node.isNull() ? "none within the horizon" : "month " + node.asString("");
	}

	private static String join(JsonNode array) {
		List<String> items = new ArrayList<>();
		array.forEach(n -> items.add(n.asString()));
		return items.isEmpty() ? "none" : String.join(", ", items);
	}
}
