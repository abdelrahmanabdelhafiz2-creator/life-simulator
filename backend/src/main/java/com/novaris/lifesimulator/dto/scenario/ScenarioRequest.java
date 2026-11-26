package com.novaris.lifesimulator.dto.scenario;

import java.math.BigDecimal;
import java.util.Map;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/scenarios} and {@code PUT /api/v1/scenarios/{id}}.
 *
 * <p>{@code modifications} is optional. When it is absent (null) the scenario's stored values are left untouched,
 * which keeps name-only clients working. When it is present it <em>replaces</em> the stored values: listed fields
 * are set and every other field is removed, so {@code {}} clears all values. Name and values are written in one
 * transaction, so a rejected value can never leave a half-saved scenario behind.
 */
public record ScenarioRequest(
		@NotBlank @Size(max = 200) String name,
		Map<String, @NotNull @DecimalMin("0.00") @DecimalMax("9999999999.99") BigDecimal> modifications) {

	/** Name-only request (values untouched). */
	public ScenarioRequest(String name) {
		this(name, null);
	}
}
