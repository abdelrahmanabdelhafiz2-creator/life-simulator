package com.novaris.lifesimulator.dto.scenario;

import java.util.UUID;

public record ScenarioModificationResponse(
		UUID id,
		UUID scenarioId,
		String fieldName,
		Double newValue) {
}
