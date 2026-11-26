package com.novaris.lifesimulator.dto.scenario;

import java.math.BigDecimal;
import java.util.UUID;

public record ScenarioModificationResponse(
		UUID id,
		UUID scenarioId,
		String fieldName,
		BigDecimal newValue) {
}
