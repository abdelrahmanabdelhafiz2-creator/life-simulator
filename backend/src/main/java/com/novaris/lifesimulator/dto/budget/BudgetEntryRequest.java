package com.novaris.lifesimulator.dto.budget;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record BudgetEntryRequest(
		@NotBlank @Size(max = 200) String title,
		@NotNull @DecimalMin(value = "0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
		@NotBlank String frequency,
		@NotBlank @Size(max = 100) String category,
		LocalDate entryDate) {

	public BudgetEntryRequest(String title, BigDecimal amount, String frequency, String category) {
		this(title, amount, frequency, category, LocalDate.now());
	}
}
