package com.novaris.lifesimulator.dto.assistant;

import java.util.List;
import java.util.Map;

public record AssistantResponse(
		String intent,
		boolean providerUsed,
		String providerStatus,
		boolean requiresConfirmation,
		DraftPayload draft,
		DeterministicAnalysis analysis,
		List<String> notes,
		List<String> missingFields) {

	public record DraftPayload(
			String kind,
			Map<String, Object> fields,
			List<Integer> days) {
	}

	public record DeterministicAnalysis(
			String title,
			List<String> lines,
			List<NavigationLink> links) {
	}

	public record NavigationLink(String label, String to) {
	}
}

