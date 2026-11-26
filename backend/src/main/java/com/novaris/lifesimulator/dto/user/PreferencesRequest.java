package com.novaris.lifesimulator.dto.user;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * {@code currencyCode}: the ISO 4217 code the account's amounts are written in. null keeps the stored value (so an older
 * client that does not know the field changes nothing); an empty string removes it (amounts are then shown without a
 * currency). It is a label only: no amount is ever converted.
 */
public record PreferencesRequest(@NotBlank String theme, @NotBlank String language,
		@NotNull Boolean notificationsEnabled,
		@NotNull @DecimalMin("0.00") @DecimalMax("168.00") BigDecimal weeklyCapacityHours,
		@NotNull @DecimalMin("0.00") @DecimalMax("9999999999.99") BigDecimal savingsTarget,
		@Pattern(regexp = "^$|^[A-Za-z]{3}$", message = "must be a three-letter ISO 4217 code") String currencyCode) {

	public PreferencesRequest(String theme, String language, Boolean notificationsEnabled, BigDecimal weeklyCapacityHours,
			BigDecimal savingsTarget) {
		this(theme, language, notificationsEnabled, weeklyCapacityHours, savingsTarget, null);
	}
}
