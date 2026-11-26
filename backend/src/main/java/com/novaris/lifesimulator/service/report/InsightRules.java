package com.novaris.lifesimulator.service.report;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * Rule-based insights. Each rule reads stored results, states the evidence it used and says nothing when the evidence
 * is absent. Thresholds are written down here; nothing is learned or guessed.
 */
final class InsightRules {

	/** An income margin below this many percent is worth a warning. */
	static final int THIN_MARGIN_PERCENT = 20;

	private InsightRules() {
	}

	static List<String> insights(Map<String, JsonNode> steps) {
		List<String> out = new ArrayList<>();
		JsonNode baseline = steps.getOrDefault("get_entity_summary", null) == null ? null : steps.get("get_entity_summary").path("result").path("baseline");
		if (baseline != null && !baseline.isMissingNode()) {
			// A balance that could not be calculated is null: no insight is written about it (it is neither short nor fine).
			JsonNode timeBalance = baseline.path("timeBalance");
			if (timeBalance.isNumber() && timeBalance.decimalValue().signum() < 0) {
				out.add("Time is short: the weekly time balance is " + timeBalance.decimalValue().toPlainString() + " h (a negative balance means active objectives need more hours than are available).");
			}
			JsonNode monthlyBalance = baseline.path("monthlyBalance");
			if (monthlyBalance.isNumber() && monthlyBalance.decimalValue().signum() < 0) {
				out.add("Money is short: the monthly balance is $" + monthlyBalance.decimalValue().toPlainString() + ".");
			}
			int conflicts = baseline.path("conflictCount").asInt(0);
			if (conflicts > 0) {
				List<String> titles = new ArrayList<>();
				steps.get("get_entity_summary").path("result").path("baselineConflicts").forEach(c -> titles.add(c.path("title").asString("")));
				out.add(conflicts + " finding(s) in the current plan: " + String.join("; ", titles) + ".");
			}
		}
		JsonNode trajectory = steps.get("project_trajectory");
		if (trajectory != null && !trajectory.path("firstFundingShortfallMonth").isNull() && !trajectory.path("firstFundingShortfallMonth").isMissingNode()) {
			out.add("Funding first falls short in month " + trajectory.path("firstFundingShortfallMonth").asString("") + " of the projection.");
		}
		if (trajectory != null && !trajectory.path("firstTimeDeficitMonth").isNull() && !trajectory.path("firstTimeDeficitMonth").isMissingNode()) {
			out.add("Time first runs short in month " + trajectory.path("firstTimeDeficitMonth").asString("") + " of the projection.");
		}
		JsonNode risk = steps.get("analyze_risk");
		if (risk != null) {
			JsonNode money = risk.path("moneyDriversByImpact");
			if (money.size() > 0) {
				out.add("The input that moves the monthly balance most is " + money.get(0).asString() + ".");
			}
			for (JsonNode m : risk.path("margins")) {
				if ("INFLOW_DROP_BEFORE_NEGATIVE_BALANCE".equals(m.path("name").asString("")) && m.path("value").isNumber()
						&& m.path("value").decimalValue().compareTo(java.math.BigDecimal.valueOf(THIN_MARGIN_PERCENT)) < 0) {
					out.add("The income margin is thin: income can fall by only " + m.path("value").decimalValue().toPlainString() + " percent before the monthly balance turns negative.");
				}
			}
		}
		JsonNode priorities = steps.get("prioritize_goals");
		if (priorities != null) {
			int deferred = 0;
			for (JsonNode o : priorities.path("objectives")) {
				String d = o.path("decision").asString("");
				if (d.equals("DEFER") || d.equals("BLOCKED")) deferred++;
			}
			if (deferred > 0) {
				out.add(deferred + " objective(s) are deferred or blocked under the current hours and funding limits.");
			}
		}
		JsonNode comparison = steps.get("compare_alternatives");
		if (comparison != null && !comparison.path("rankingStable").asBoolean(true)) {
			out.add("The highest-scoring alternative changes when criteria weights change, so the choice depends on what matters most to you.");
		}
		return out;
	}
}
