package com.novaris.lifesimulator.dto.conflict;

import java.util.List;

public record ConflictResponse(
		String id,
		String type,
		String title,
		String severity,
		String explanation,
		List<String> affectedItems,
		List<String> relevantDates,
		String suggestedSolution) {

	public ConflictResponse(String id, String type, String title, String severity, String explanation,
			List<String> affectedItems, String suggestedSolution) {
		this(id, type, title, severity, explanation, affectedItems, List.of(), suggestedSolution);
	}
}
