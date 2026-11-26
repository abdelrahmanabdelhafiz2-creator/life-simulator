package com.novaris.lifesimulator.service.agent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.novaris.lifesimulator.dto.agent.AgentDtos.AnalysisNarrative;
import com.novaris.lifesimulator.dto.agent.AgentDtos.MissingInfo;
import com.novaris.lifesimulator.service.agent.AgentTool.StepOutcome;

import tools.jackson.databind.JsonNode;

/**
 * The explanation Life Simulator writes without a model: plain sentences assembled from the verified results with fixed
 * templates. It is what the user sees when no AI provider can be used, and the fallback when an AI explanation is
 * rejected. Every number is copied from the results as text; nothing is calculated here.
 */
final class DeterministicNarrator {

	private DeterministicNarrator() {
	}

	static AnalysisNarrative narrate(List<StepOutcome> steps, List<MissingInfo> missing, List<String> planAssumptions, List<String> warnings) {
		List<String> findings = new ArrayList<>();
		List<String> recommendations = new ArrayList<>();
		Set<String> assumptions = new LinkedHashSet<>(planAssumptions);
		List<String> limitations = new ArrayList<>(warnings);

		for (StepOutcome s : steps) {
			if (s.status() != StepOutcome.Status.COMPLETED) {
				limitations.add("The step \"" + s.tool() + "\" did not run: " + s.message());
				continue;
			}
			JsonNode d = s.data();
			switch (s.tool()) {
				case "get_entity_summary" -> {
					summary(d.path("result"), findings, recommendations);
					coverageLimits(d.path("result"), limitations);
				}
				case "run_simulation" -> scenarios(d, findings);
				case "compare_alternatives" -> comparison(d, findings);
				case "project_trajectory" -> trajectory(d, findings);
				case "evaluate_savings_goal" -> savings(d, findings, recommendations);
				case "analyze_risk" -> risk(d, findings);
				case "prioritize_goals" -> priorities(d, findings, recommendations);
				case "get_decision_history" -> findings.add("You have " + d.path("decisions").size() + " recent decision record(s) and " + d.path("analyses").size() + " recent analysis run(s).");
				case "build_report" -> findings.add("A report with " + d.path("sections").size() + " section(s) was prepared from these results.");
				default -> { }
			}
			collect(d.path("assumptions"), assumptions);
			collect(d.path("result").path("assumptions"), assumptions);
			collect(d.path("warnings"), limitations);
		}
		List<String> followUps = new ArrayList<>();
		for (MissingInfo m : missing) {
			if (!m.question().isBlank()) {
				followUps.add(m.question());
			}
			if ("REQUIRED".equals(m.severity())) {
				limitations.add("A step could not run because of missing information: " + m.field() + ".");
			}
		}
		String summary = findings.isEmpty()
				? "No analysis step produced a result."
				: "Based on your saved figures: " + String.join(" ", findings.subList(0, Math.min(2, findings.size())));
		return new AnalysisNarrative(summary, findings, recommendations, new ArrayList<>(assumptions), dedupe(limitations), followUps);
	}

	private static void summary(JsonNode r, List<String> findings, List<String> recommendations) {
		JsonNode b = r.path("baseline");
		if (has(b, "available") && has(b, "required")) {
			findings.add("Weekly time: " + n(b, "available") + " h available after " + n(b, "committed") + " h of commitments; active objectives need "
					+ n(b, "required") + " h, so the weekly time balance is " + n(b, "timeBalance") + " h.");
		}
		else if (has(b, "available")) {
			findings.add("Weekly time: " + n(b, "available") + " h available after " + n(b, "committed") + " h of commitments. The time the objectives need could not be calculated.");
		}
		if (has(b, "monthlyInflow") && has(b, "monthlyOutflow")) {
			findings.add("Monthly money: " + n(b, "monthlyInflow") + " in, " + n(b, "monthlyOutflow") + " out, a balance of " + n(b, "monthlyBalance") + ".");
		}
		else if (has(b, "monthlyInflow")) {
			findings.add("Monthly money in: " + n(b, "monthlyInflow") + ". The monthly balance could not be calculated because the monthly money out is not known.");
		}
		else if (has(b, "monthlyOutflow")) {
			findings.add("Monthly money out: " + n(b, "monthlyOutflow") + ". The monthly balance could not be calculated because the monthly money in is not known.");
		}
		int count = b.path("conflictCount").asInt(0);
		if (count > 0) {
			List<String> titles = new ArrayList<>();
			r.path("baselineConflicts").forEach(c -> titles.add(c.path("title").asString("")));
			findings.add(count + " finding(s) in the current plan: " + String.join("; ", titles) + ".");
			int shown = 0;
			for (JsonNode c : r.path("baselineConflicts")) {
				if (shown++ < 3 && !c.path("suggestedSolution").asString("").isBlank()) {
					recommendations.add("Suggestion: " + c.path("suggestedSolution").asString());
				}
			}
		}
		else {
			int checks = 0;
			for (JsonNode m : r.path("coverage").path("metrics")) {
				if (m.path("key").asString("").startsWith("FINDING_") && !"UNAVAILABLE".equals(m.path("status").asString(""))) {
					checks++;
				}
			}
			if (checks > 0) {
				findings.add("No findings were detected by the " + checks + " check(s) that could be run on the recorded data.");
			}
		}
	}

	/** Figures that could not be calculated, and why, copied from the engine's own coverage statement. */
	private static void coverageLimits(JsonNode summaryResult, List<String> limitations) {
		for (JsonNode m : summaryResult.path("coverage").path("metrics")) {
			String key = m.path("key").asString("");
			String status = m.path("status").asString("");
			boolean shown = switch (key) {
				case "WEEKLY_TIME_AVAILABLE", "WEEKLY_TIME_REQUIRED", "WEEKLY_TIME_BALANCE", "MONTHLY_INFLOW", "MONTHLY_OUTFLOW", "MONTHLY_BALANCE",
						"RESERVE_GAP", "OBJECTIVE_COST", "FINDING_TIME_DEFICIT", "FINDING_BUDGET", "FINDING_OBJECTIVE_BUDGET" -> true;
				default -> false;
			};
			if (!shown || "AVAILABLE".equals(status)) {
				continue;
			}
			StringBuilder sb = new StringBuilder(m.path("label").asString(key));
			sb.append("PARTIAL".equals(status) ? " was calculated from the known part only: " : " could not be calculated: ").append(m.path("reason").asString(""));
			List<String> needs = new ArrayList<>();
			m.path("needs").forEach(x -> needs.add(x.asString()));
			if (!needs.isEmpty()) {
				sb.append(" Needs: ").append(String.join("; ", needs)).append('.');
			}
			limitations.add(sb.toString());
		}
	}

	private static boolean has(JsonNode node, String field) {
		JsonNode v = node.path(field);
		return !v.isMissingNode() && !v.isNull();
	}
	private static void scenarios(JsonNode d, List<String> findings) {
		for (JsonNode s : d.path("scenarios")) {
			StringBuilder sb = new StringBuilder("\"" + s.path("name").asString("") + "\": monthly balance " + n(s.path("metrics"), "monthlyBalance")
					+ " (change " + n(s.path("deltas"), "monthlyBalance") + "), weekly time balance " + n(s.path("metrics"), "timeBalance")
					+ " h (change " + n(s.path("deltas"), "timeBalance") + "), " + s.path("metrics").path("conflictCount").asString("0") + " finding(s)");
			List<String> added = new ArrayList<>();
			s.path("addedConflicts").forEach(c -> added.add(c.path("title").asString("")));
			List<String> resolved = new ArrayList<>();
			s.path("resolvedConflicts").forEach(c -> resolved.add(c.path("title").asString("")));
			if (!added.isEmpty()) sb.append("; adds: ").append(String.join(", ", added));
			if (!resolved.isEmpty()) sb.append("; resolves: ").append(String.join(", ", resolved));
			findings.add(sb.append('.').toString());
		}
	}

	private static void comparison(JsonNode d, List<String> findings) {
		List<String> scores = new ArrayList<>();
		d.path("ranking").forEach(a -> scores.add("\"" + a.path("name").asString("") + "\" " + a.path("totalScore").decimalValue().toPlainString()));
		findings.add("Highest score under the stated weights: \"" + d.path("highestScoring").asString("") + "\" (" + String.join(", ", scores) + ").");
		findings.add(d.path("rankingStable").asBoolean(true)
				? "That ranking did not change when each criterion was ignored or counted twice."
				: "That ranking changes when the criteria weights change, so it depends on what matters most to you.");
		d.path("tradeOffs").forEach(t -> findings.add("Trade-off: " + t.asString()));
	}

	private static void savings(JsonNode d, List<String> findings, List<String> recommendations) {
		if (d.path("alreadyReached").asBoolean(false)) {
			findings.add("Savings goal: the " + n(d, "target") + " is already covered by the " + n(d, "startingSavings") + " you have saved.");
			return;
		}
		findings.add("Savings goal: " + n(d, "remainingToSave") + " remain to be saved (" + n(d, "target") + " minus the " + n(d, "startingSavings")
				+ " you have), which needs " + n(d, "requiredMonthlySaving") + " per month over " + d.path("months").asString("") + " months.");
		findings.add("Your monthly surplus is " + n(d, "monthlySurplus") + " (" + n(d, "monthlyIncome") + " income minus " + n(d, "monthlyExpenses")
				+ " expenses); at that rate you would have " + n(d, "projectedSavingsAtDeadline") + " after " + d.path("months").asString("") + " months.");
		if (d.path("feasible").asBoolean(false)) {
			findings.add(d.path("monthsNeeded").isNull() ? "The goal is reachable within the time you set."
					: "The goal is reachable: at the current surplus it is reached after " + d.path("monthsNeeded").asString("") + " month(s).");
		}
		else {
			findings.add("The goal is not reachable in that time at the current surplus: you would be " + n(d, "gapAtDeadline") + " away from it at the deadline.");
			recommendations.add("Suggestion: lower expenses, raise income, extend the number of months or reduce the amount to save; Analyze again after changing any of them.");
		}
	}

	private static void trajectory(JsonNode d, List<String> findings) {
		findings.add("Over " + d.path("months").asString("") + " months the balance after due objective costs ends at " + n(d, "endingFundedBalance") + ".");
		findings.add(d.path("firstFundingShortfallMonth").isNull()
				? "Funding does not fall short within the horizon."
				: "Funding first falls short in month " + d.path("firstFundingShortfallMonth").asString("") + ".");
		if (!d.path("firstTimeDeficitMonth").isNull()) {
			findings.add("Weekly time first runs short in month " + d.path("firstTimeDeficitMonth").asString("") + ".");
		}
	}

	private static void risk(JsonNode d, List<String> findings) {
		List<String> money = new ArrayList<>();
		d.path("moneyDriversByImpact").forEach(x -> money.add(x.asString()));
		if (!money.isEmpty()) {
			findings.add("The inputs that move the monthly balance most, in order: " + String.join(", ", money) + ".");
		}
		for (JsonNode m : d.path("margins")) {
			if (!m.path("value").isNull()) {
				findings.add(m.path("description").asString("") + ": " + m.path("value").decimalValue().toPlainString() + " " + m.path("unit").asString("") + ".");
			}
		}
		JsonNode sampling = d.path("sampling");
		if (!sampling.isMissingNode() && !sampling.isNull() && sampling.path("monthlyBalance").isObject()) {
			findings.add("Sampling your ranges (" + sampling.path("samples").asString("") + " draws): leaving out the lowest and the highest tenth of the draws, the monthly balance was between "
					+ sampling.path("monthlyBalance").path("p10").decimalValue().toPlainString() + " and "
					+ sampling.path("monthlyBalance").path("p90").decimalValue().toPlainString() + ". This is an estimate from your ranges, not a forecast.");
		}
	}

	private static void priorities(JsonNode d, List<String> findings, List<String> recommendations) {
		if ("SCORE_ORDER_ONLY".equals(d.path("method").asString(""))) {
			List<String> ordered = new ArrayList<>();
			for (JsonNode o : d.path("objectives")) {
				if ("RANKED".equals(o.path("decision").asString(""))) {
					ordered.add(o.path("name").asString(""));
				}
			}
			findings.add("Objectives ordered by score only, because no weekly capacity or funding limit is known: " + (ordered.isEmpty() ? "none" : String.join(", ", ordered)) + ".");
			return;
		}
		List<String> now = new ArrayList<>();
		List<String> later = new ArrayList<>();
		for (JsonNode o : d.path("objectives")) {
			String decision = o.path("decision").asString("");
			if (decision.equals("PURSUE_NOW")) now.add(o.path("name").asString(""));
			if (decision.equals("DEFER") || decision.equals("BLOCKED")) later.add(o.path("name").asString("") + " (" + o.path("reason").asString("") + ")");
		}
		findings.add("Selected to pursue now: " + (now.isEmpty() ? "none" : String.join(", ", now)) + " using " + n(d, "selectedHours") + " of "
				+ n(d, "availableHours") + " available hours per week.");
		if (!later.isEmpty()) {
			findings.add("Deferred or blocked: " + String.join("; ", later) + ".");
			recommendations.add("Suggestion: consider postponing the deferred items, or free time or funding if they matter more.");
		}
	}

	private static String n(JsonNode node, String field) {
		JsonNode v = node.path(field);
		return v.isMissingNode() || v.isNull() ? "-" : v.decimalValue().toPlainString();
	}

	private static void collect(JsonNode array, java.util.Collection<String> target) {
		if (array != null && array.isArray()) {
			array.forEach(a -> target.add(a.asString()));
		}
	}

	private static List<String> dedupe(List<String> list) {
		return new ArrayList<>(new LinkedHashSet<>(list));
	}
}
