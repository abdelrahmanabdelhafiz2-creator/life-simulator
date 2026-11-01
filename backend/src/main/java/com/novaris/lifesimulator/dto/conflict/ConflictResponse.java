package com.novaris.lifesimulator.dto.conflict;

import java.util.List;

public record ConflictResponse(
		String id,
		String type,
		String title,
		String severity,
		String explanation,
		List<String> affectedItems,
		String suggestedSolution) {
}