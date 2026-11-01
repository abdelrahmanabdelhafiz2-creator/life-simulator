package com.novaris.lifesimulator.dto.scenario;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.DecimalMin;

public record ScenarioModificationRequest(
		@NotBlank String fieldName,
		@NotNull @DecimalMin("0.0") Double newValue) {
}
