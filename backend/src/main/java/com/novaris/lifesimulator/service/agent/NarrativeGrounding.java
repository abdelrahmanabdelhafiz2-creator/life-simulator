package com.novaris.lifesimulator.service.agent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.novaris.lifesimulator.dto.agent.AgentDtos.AnalysisNarrative;

import tools.jackson.databind.JsonNode;

/**
 * Guards the rule "the AI must not present unverified numbers". An explanation may only contain numbers that appear in
 * the verified results (including digits inside dates and names), plus small counts (0 to 12), 100 (percent) and years.
 * Anything else is reported, and the explanation is discarded by the caller.
 */
final class NarrativeGrounding {

	private NarrativeGrounding() {
	}

	/** Numbers in {@code narrative} that are not in {@code verified} and not a harmless count; empty when the text is grounded. */
	static List<String> ungrounded(AnalysisNarrative narrative, JsonNode verified) {
		Set<BigDecimal> allowed = NumberText.numbersIn(verified);
		Set<String> bad = new LinkedHashSet<>();
		for (String text : texts(narrative)) {
			for (BigDecimal token : NumberText.tokens(text)) {
				if (!allowed.contains(token) && !harmless(token)) {
					bad.add(token.toPlainString());
				}
			}
		}
		return new ArrayList<>(bad);
	}

	private static boolean harmless(BigDecimal v) {
		if (v.scale() > 0) {
			return false;
		}
		int n = v.intValue();
		return (n >= 0 && n <= 12) || n == 100 || (n >= 2000 && n <= 2200);
	}

	private static List<String> texts(AnalysisNarrative n) {
		List<String> all = new ArrayList<>();
		all.add(n.summary());
		all.addAll(n.keyFindings());
		all.addAll(n.recommendations());
		all.addAll(n.assumptions());
		all.addAll(n.limitations());
		all.addAll(n.followUpQuestions());
		return all;
	}
}
