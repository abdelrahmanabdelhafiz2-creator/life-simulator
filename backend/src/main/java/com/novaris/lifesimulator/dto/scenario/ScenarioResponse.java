package com.novaris.lifesimulator.dto.scenario;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ScenarioResponse(
		UUID id,
		String name,
		List<ScenarioModificationResponse> modifications,
		Instant createdAt,
		Instant updatedAt) {
}
