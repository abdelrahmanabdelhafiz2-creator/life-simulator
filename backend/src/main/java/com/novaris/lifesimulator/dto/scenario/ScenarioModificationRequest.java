package com.novaris.lifesimulator.dto.scenario;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * {@code newValue} is an exact decimal bound to the JSON number's text. It must fit the numeric(12,2) column;
 * values with more than two decimals are rounded half-up to two decimals by the service (unchanged behaviour).
 */
public record ScenarioModificationRequest(
		@NotBlank String fieldName,
		@NotNull @DecimalMin("0.00") @DecimalMax("9999999999.99") BigDecimal newValue) {
}
